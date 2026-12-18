package io.leafbook.core.data

import io.leafbook.core.common.AppResult
import io.leafbook.core.common.appResult
import io.leafbook.core.common.coroutines.AppDispatchers
import io.leafbook.core.common.coroutines.DefaultAppDispatchers
import io.leafbook.core.common.time.AppClock
import io.leafbook.core.common.time.SystemAppClock
import io.leafbook.core.data.sync.AnnotationsDocument
import io.leafbook.core.data.sync.ProgressDocument
import io.leafbook.core.data.sync.SettingsDocument
import io.leafbook.core.data.sync.SyncedSettings
import io.leafbook.core.database.dao.BookDao
import io.leafbook.core.database.dao.BookmarkDao
import io.leafbook.core.database.dao.HighlightDao
import io.leafbook.core.database.dao.ProgressDao
import io.leafbook.core.database.dao.SyncStateDao
import io.leafbook.core.database.entity.BookmarkEntity
import io.leafbook.core.database.entity.HighlightEntity
import io.leafbook.core.database.entity.ProgressEntity
import io.leafbook.core.database.entity.SyncStateEntity
import io.leafbook.core.database.mapper.toDomain
import io.leafbook.core.database.mapper.toEntity
import io.leafbook.core.datastore.SettingsStore
import io.leafbook.core.model.Bookmark
import io.leafbook.core.model.Highlight
import io.leafbook.core.model.ReadingProgress
import io.leafbook.core.model.WebDavConfig
import io.leafbook.core.network.WebDavClient
import io.leafbook.core.network.WebDavException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json

/** What one sync did. [errors] names the files that could not be read or written, without stopping the rest. */
data class SyncOutcome(
    val uploadedProgress: Int = 0,
    val downloadedProgress: Int = 0,
    val mergedMarks: Int = 0,
    val settingsPulled: Boolean = false,
    val settingsPushed: Boolean = false,
    val errors: List<String> = emptyList(),
) {
    val changedAnything: Boolean
        get() = uploadedProgress + downloadedProgress + mergedMarks > 0 || settingsPulled || settingsPushed
}

/**
 * Sync through a folder on a WebDAV server.
 *
 * What travels: where the reader stopped in each book, the highlights, notes and bookmarks, and
 * the reading settings. Books themselves do not: they are matched by their content hash, so the
 * same file imported on a phone and a tablet meets in the middle, and no server ever holds a copy
 * of a book that was never meant to leave the device.
 *
 * Merging is last-writer-wins per book for progress, a union for marks (a mark made on one device
 * is not deleted by another device that has not seen it), and last-writer-wins for settings.
 */
class SyncRepository(
    private val settings: SettingsStore,
    private val bookDao: BookDao,
    private val progressDao: ProgressDao,
    private val highlightDao: HighlightDao,
    private val bookmarkDao: BookmarkDao,
    private val syncStateDao: SyncStateDao,
    private val clock: AppClock = SystemAppClock,
    private val dispatchers: AppDispatchers = DefaultAppDispatchers,
    private val clientFor: (WebDavConfig) -> WebDavClient = { WebDavClient(it) },
) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val mutex = Mutex()

    /** Throws nothing: a failure is reported as an [AppResult.Failure] so the settings screen can show it. */
    suspend fun testConnection(): AppResult<Unit> = appResult {
        val config = settings.webDavConfig.first()
        if (!config.isConfigured) throw WebDavException(null, "还没有填写服务器地址")
        val client = clientFor(config)
        // Two questions, asked apart: can we talk to the server at all, and can we write there.
        client.checkConnection()
        rememberWorkingAddress(config, client)
        try {
            client.ensureDirectory(folder(config))
        } catch (e: WebDavException) {
            val reason = e.message ?: "未知原因"
            throw WebDavException(e.status, "连上了服务器，但建不出同步文件夹「" + config.remoteDir + "」：" + reason)
        }
    }

    /**
     * Keeps the address in the form that worked.
     *
     * A reader who types `192.168.1.5:5006/dav` should not have to learn that the app speaks
     * HTTPS first and HTTP second: once one of them answered, that is the address to remember,
     * and it is also the address the reader sees in the settings.
     */
    private suspend fun rememberWorkingAddress(config: WebDavConfig, client: WebDavClient) {
        val working = client.activeUrl
        if (working.isNotBlank() && working != config.url) {
            settings.updateWebDavConfig { it.copy(url = working) }
        }
    }

    suspend fun syncNow(): AppResult<SyncOutcome> = appResult {
        mutex.withLock {
            withContext(dispatchers.io) { syncBlocking() }
        }
    }

    private suspend fun syncBlocking(): SyncOutcome {
        val config = settings.webDavConfig.first()
        if (!config.isConfigured) throw WebDavException(null, "还没有填写服务器地址")
        val client = clientFor(config)
        val folder = folder(config)
        client.ensureDirectory(folder)
        // The first sync is often the one that finds out which scheme the server speaks; keep
        // what it found, so the next one does not start by guessing wrong again.
        rememberWorkingAddress(config, client)

        val entries = client.list(folder)
        val remoteNames = entries.filterNot { it.isCollection }.map { it.name }.toSet()
        val errors = mutableListOf<String>()
        var uploadedProgress = 0
        var downloadedProgress = 0
        var mergedMarks = 0
        var settingsPulled = false
        var settingsPushed = false
        val now = clock.now()

        // ---- progress ---------------------------------------------------------------------
        val states = syncStateDao.getAll().associateBy { it.bookId }
        for (book in bookDao.getAll()) {
            if (states[book.id]?.progressDirty != true) continue
            val progress = progressDao.get(book.id) ?: continue
            val document = ProgressDocument(
                bookHash = book.hash,
                chapterIndex = progress.chapterIndex,
                charOffset = progress.charOffset,
                percent = progress.percent,
                updatedAt = progress.updatedAt,
                isFinished = progress.isFinished,
            )
            val name = book.hash + ProgressDocument.SUFFIX
            if (runCatching { client.upload(path(folder, name), json.encodeToString(ProgressDocument.serializer(), document).toByteArray(), "application/json") }
                    .onFailure { errors += "上传 $name 失败：${reason(it)}" }
                    .isSuccess) {
                uploadedProgress++
                // Reload: the row may have changed since the snapshot was taken, and writing the
                // snapshot back would resurrect a flag another part of this sync has cleared.
                val latest = syncStateDao.get(book.id) ?: SyncStateEntity(book.id, false, false, 0)
                syncStateDao.upsert(latest.copy(progressDirty = false, syncedAt = now))
            }
        }

        for (name in remoteNames.filter { it.endsWith(ProgressDocument.SUFFIX) }) {
            val document = runCatching {
                json.decodeFromString(ProgressDocument.serializer(), client.download(path(folder, name)).toString(Charsets.UTF_8))
            }.getOrElse {
                errors += "读取 $name 失败：${reason(it)}"
                continue
            }
            val book = bookDao.getByHash(document.bookHash) ?: continue
            val local = progressDao.get(book.id)?.toDomain()
            if (local != null && local.updatedAt >= document.updatedAt) continue
            progressDao.upsert(
                ReadingProgress(
                    bookId = book.id,
                    chapterIndex = document.chapterIndex,
                    charOffset = document.charOffset,
                    percent = document.percent,
                    updatedAt = document.updatedAt,
                    isFinished = document.isFinished,
                ).toEntity(),
            )
            downloadedProgress++
        }

        // ---- marks ------------------------------------------------------------------------
        val localBooks = bookDao.getAll()
        val dirtyBookIds = states.filterValues { it.annotationsDirty }.keys
        for (book in localBooks) {
            val name = book.hash + AnnotationsDocument.SUFFIX
            val remote = if (name in remoteNames) {
                runCatching {
                    json.decodeFromString(AnnotationsDocument.serializer(), client.download(path(folder, name)).toString(Charsets.UTF_8))
                }.getOrElse {
                    errors += "读取 $name 失败：${reason(it)}"
                    null
                }
            } else {
                null
            }
            val localHighlights = highlightDao.getForBook(book.id).map { it.toDomain() }
            val localBookmarks = bookmarkDao.getForBook(book.id).map { it.toDomain() }
            val merged = mergeMarks(book.id, localHighlights, localBookmarks, remote)
            val shouldUpload = merged.changed || book.id in dirtyBookIds || (remote == null && (localHighlights.isNotEmpty() || localBookmarks.isNotEmpty()))
            if (merged.changed) {
                saveMarks(book.id, merged.highlights, merged.bookmarks)
                mergedMarks++
            }
            if (shouldUpload) {
                val document = AnnotationsDocument(
                    updatedAt = maxOf(remote?.updatedAt ?: 0, merged.updatedAt, now),
                    bookHash = book.hash,
                    highlights = merged.highlights,
                    bookmarks = merged.bookmarks,
                )
                runCatching { client.upload(path(folder, name), json.encodeToString(AnnotationsDocument.serializer(), document).toByteArray(), "application/json") }
                    .onFailure { errors += "上传 $name 失败：${reason(it)}" }
            }
            if (book.id in dirtyBookIds) {
                val latest = syncStateDao.get(book.id) ?: SyncStateEntity(book.id, false, false, 0)
                syncStateDao.upsert(latest.copy(annotationsDirty = false, syncedAt = now))
            }
        }

        // ---- settings ---------------------------------------------------------------------
        val localSettings = settings.settings.first()
        val remoteSettings = if (SettingsDocument.FILE_NAME in remoteNames) {
            runCatching {
                json.decodeFromString(SettingsDocument.serializer(), client.download(path(folder, SettingsDocument.FILE_NAME)).toString(Charsets.UTF_8))
            }.getOrElse {
                errors += "读取 ${SettingsDocument.FILE_NAME} 失败：${reason(it)}"
                null
            }
        } else {
            null
        }
        val readerConfig = settings.readerConfig.first()
        // Typography and the shelf's look can change independently on two devices, so they are
        // compared separately: the newer side of each wins, rather than one dragging the other.
        val remoteReader = remoteSettings?.settings?.readerConfig
        if (remoteReader != null && remoteReader.savedAt > readerConfig.savedAt) {
            settings.updateReaderConfig { remoteReader }
            settingsPulled = true
        }
        if (remoteSettings != null && remoteSettings.savedAt > localSettings.savedAt) {
            val pulled = remoteSettings.settings
            settings.updateSettings {
                it.copy(
                    gridColumns = pulled.gridColumns,
                    shelfAutoColumns = pulled.shelfAutoColumns,
                    sort = pulled.sort,
                    dailyGoalMinutes = pulled.dailyGoalMinutes,
                    savedAt = remoteSettings.savedAt,
                )
            }
            settingsPulled = true
        } else if (localSettings.savedAt > (remoteSettings?.savedAt ?: 0)) {
            // Only a change made here is worth sending. Two devices that are already in step
            // stay that way, instead of taking turns at "updating" each other with every sync.
            val currentReader = settings.readerConfig.first()
            val document = SettingsDocument(
                savedAt = maxOf(localSettings.savedAt, now),
                settings = SyncedSettings(
                    readerConfig = currentReader,
                    gridColumns = localSettings.gridColumns,
                    shelfAutoColumns = localSettings.shelfAutoColumns,
                    sort = localSettings.sort,
                    dailyGoalMinutes = localSettings.dailyGoalMinutes,
                ),
            )
            runCatching { client.upload(path(folder, SettingsDocument.FILE_NAME), json.encodeToString(SettingsDocument.serializer(), document).toByteArray(), "application/json") }
                .onFailure { errors += "上传 ${SettingsDocument.FILE_NAME} 失败：${reason(it)}" }
                .onSuccess { settingsPushed = true }
        }

        return SyncOutcome(
            uploadedProgress = uploadedProgress,
            downloadedProgress = downloadedProgress,
            mergedMarks = mergedMarks,
            settingsPulled = settingsPulled,
            settingsPushed = settingsPushed,
            errors = errors,
        )
    }

    /** Why a file could not be read or written, in the words the client chose for the reader. */
    private fun reason(failure: Throwable): String =
        (failure as? WebDavException)?.message ?: failure.message ?: failure.javaClass.simpleName

    private class MergeResult(
        val highlights: List<Highlight>,
        val bookmarks: List<Bookmark>,
        val changed: Boolean,
        val updatedAt: Long,
    )

    /** Union of both sides' marks, where the newer copy of a mark wins. */
    private fun mergeMarks(
        bookId: Long,
        localHighlights: List<Highlight>,
        localBookmarks: List<Bookmark>,
        remote: AnnotationsDocument?,
    ): MergeResult {
        if (remote == null) {
            return MergeResult(localHighlights, localBookmarks, changed = false, updatedAt = localHighlights.maxOfOrNull { it.updatedAt } ?: 0)
        }
        val remoteHighlights = remote.highlights.map { it.copy(id = 0, bookId = bookId) }
        val byRange = LinkedHashMap<String, Highlight>()
        for (highlight in localHighlights + remoteHighlights) {
            val key = "${highlight.chapterIndex}:${highlight.startChar}:${highlight.endChar}"
            val existing = byRange[key]
            if (existing == null || highlight.updatedAt > existing.updatedAt) byRange[key] = highlight
        }
        val highlights = byRange.values.sortedWith(compareBy({ it.chapterIndex }, { it.startChar }))

        val remoteBookmarks = remote.bookmarks.map { it.copy(id = 0, bookId = bookId) }
        val byPlace = LinkedHashMap<Long, Bookmark>()
        for (bookmark in localBookmarks + remoteBookmarks) {
            val key = (bookmark.chapterIndex.toLong() shl 32) or (bookmark.charOffset.toLong() and 0xFFFFFFFFL)
            val existing = byPlace[key]
            if (existing == null || bookmark.createdAt < existing.createdAt) byPlace[key] = bookmark
        }
        val bookmarks = byPlace.values.sortedWith(compareBy({ it.chapterIndex }, { it.charOffset }))

        val sortedLocalHighlights = localHighlights.sortedWith(compareBy({ it.chapterIndex }, { it.startChar }))
        val sortedLocalBookmarks = localBookmarks.sortedWith(compareBy({ it.chapterIndex }, { it.charOffset }))
        val changed = highlights != sortedLocalHighlights || bookmarks != sortedLocalBookmarks
        return MergeResult(highlights, bookmarks, changed, maxOf(remote.updatedAt, highlights.maxOfOrNull { it.updatedAt } ?: 0))
    }

    private suspend fun saveMarks(bookId: Long, highlights: List<Highlight>, bookmarks: List<Bookmark>) {
        highlightDao.deleteByIds(highlightDao.getForBook(bookId).map { it.id })
        bookmarkDao.getForBook(bookId).forEach { existing -> bookmarkDao.deleteById(existing.id) }
        highlights.forEach { highlight ->
            highlightDao.insert(
                HighlightEntity(
                    bookId = bookId,
                    chapterIndex = highlight.chapterIndex,
                    startChar = highlight.startChar,
                    endChar = highlight.endChar,
                    text = highlight.text,
                    note = highlight.note,
                    color = highlight.color.name,
                    style = highlight.style.name,
                    createdAt = highlight.createdAt,
                    updatedAt = highlight.updatedAt,
                ),
            )
        }
        bookmarks.forEach { bookmark ->
            bookmarkDao.insert(
                BookmarkEntity(
                    bookId = bookId,
                    chapterIndex = bookmark.chapterIndex,
                    charOffset = bookmark.charOffset,
                    chapterTitle = bookmark.chapterTitle,
                    excerpt = bookmark.excerpt,
                    createdAt = bookmark.createdAt,
                ),
            )
        }
    }

    private fun folder(config: WebDavConfig): String = config.remoteDir.trim('/')

    private fun path(folder: String, name: String): String = if (folder.isEmpty()) name else "$folder/$name"

    private companion object {
        const val TAG = "SyncRepository"
    }
}
