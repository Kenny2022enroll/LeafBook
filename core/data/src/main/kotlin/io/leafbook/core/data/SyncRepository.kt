package io.leafbook.core.data

import io.leafbook.core.common.AppResult
import io.leafbook.core.common.appResult
import io.leafbook.core.common.coroutines.AppDispatchers
import io.leafbook.core.common.coroutines.DefaultAppDispatchers
import io.leafbook.core.common.time.AppClock
import io.leafbook.core.common.time.SystemAppClock
import io.leafbook.core.data.sync.AnnotationsDocument
import io.leafbook.core.data.sync.BookMetaDocument
import io.leafbook.core.data.sync.ProgressDocument
import io.leafbook.core.data.sync.SettingsDocument
import io.leafbook.core.data.sync.SyncedSettings
import io.leafbook.core.database.dao.BookDao
import io.leafbook.core.database.dao.BookmarkDao
import io.leafbook.core.database.dao.HighlightDao
import io.leafbook.core.database.dao.ProgressDao
import io.leafbook.core.database.dao.SyncStateDao
import io.leafbook.core.database.entity.BookEntity
import io.leafbook.core.database.entity.BookmarkEntity
import io.leafbook.core.database.entity.HighlightEntity
import io.leafbook.core.database.entity.SyncStateEntity
import io.leafbook.core.database.mapper.toDomain
import io.leafbook.core.database.mapper.toEntity
import io.leafbook.core.datastore.SettingsStore
import io.leafbook.core.model.Bookmark
import io.leafbook.core.model.Highlight
import io.leafbook.core.model.ReadingProgress
import io.leafbook.core.model.WebDavConfig
import io.leafbook.core.network.RemoteEntry
import io.leafbook.core.network.WebDavClient
import io.leafbook.core.network.WebDavException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File

/** What one sync did. [errors] names the files that could not be read or written, without stopping the rest. */
data class SyncOutcome(
    val uploadedProgress: Int = 0,
    val downloadedProgress: Int = 0,
    val mergedMarks: Int = 0,
    val settingsPulled: Boolean = false,
    val settingsPushed: Boolean = false,
    val uploadedBooks: Int = 0,
    val downloadedBooks: Int = 0,
    val errors: List<String> = emptyList(),
) {
    val changedAnything: Boolean
        get() = uploadedProgress + downloadedProgress + mergedMarks + uploadedBooks + downloadedBooks > 0 ||
            settingsPulled || settingsPushed
}

/** Background sync status, observed by Settings without interrupting the reader. */
sealed interface SyncStatus {
    data object Idle : SyncStatus
    data object Syncing : SyncStatus
    data class Synced(val at: Long) : SyncStatus
    data class Cooldown(val until: Long, val reason: String) : SyncStatus
    data class Error(val message: String) : SyncStatus
}

/**
 * Sync through a folder on a WebDAV server.
 *
 * What travels: where the reader stopped in each book, highlights, notes, bookmarks, reading
 * settings, and (when [WebDavConfig.syncBooks] is enabled) original book files and covers
 * deduplicated by SHA-256 content hash.
 *
 * Quota protection for services like Jianguoyun (坚果云):
 * - Remote ETags / sizes / timestamps are cached locally so unchanged files are never re-downloaded.
 * - Newly uploaded files store their returned ETag so the next sync does not re-fetch them.
 * - Book originals are content-addressed by SHA-256: a book already present locally or remotely
 *   is never transferred again.
 * - Real-time changes are debounced and coalesced via [scheduleSync], with a minimum interval
 *   between automatic syncs and automatic cooldown on HTTP 429 / 507.
 */
class SyncRepository(
    private val settings: SettingsStore,
    private val bookDao: BookDao,
    private val progressDao: ProgressDao,
    private val highlightDao: HighlightDao,
    private val bookmarkDao: BookmarkDao,
    private val syncStateDao: SyncStateDao,
    private val storage: BookStorage? = null,
    private val cacheFile: File? = null,
    private val clock: AppClock = SystemAppClock,
    private val dispatchers: AppDispatchers = DefaultAppDispatchers,
    private val clientFor: (WebDavConfig) -> WebDavClient = { WebDavClient(it) },
) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val mutex = Mutex()
    private val cache = SyncCache.load(cacheFile, json)
    private val autoScope = CoroutineScope(SupervisorJob() + dispatchers.io)
    private var pendingAutoSync: Job? = null
    private var lastAutoSyncAt: Long = 0L
    private var resyncRequested: Boolean = false

    @Volatile
    private var rateLimitedUntil: Long = 0L

    @Volatile
    private var rateLimitReason: String = ""

    private val _status = MutableStateFlow<SyncStatus>(SyncStatus.Idle)
    val status: StateFlow<SyncStatus> = _status.asStateFlow()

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
     * Schedules a debounced, quota-friendly background sync whenever local data changes
     * (progress, highlights, notes, bookmarks, settings, or imported books).
     *
     * Rapid edits are coalesced into a single WebDAV round-trip, and automatic syncs respect
     * [MIN_AUTO_SYNC_INTERVAL_MILLIS] and any active 429/507 cooldown.
     */
    fun scheduleSync(debounceMillis: Long = DEFAULT_DEBOUNCE_MILLIS) {
        pendingAutoSync?.cancel()
        pendingAutoSync = autoScope.launch {
            val autoEnabled = settings.settings.first().autoSyncEnabled
            val config = settings.webDavConfig.first()
            if (!autoEnabled || !config.isConfigured) return@launch

            delay(debounceMillis.coerceAtLeast(500L))

            val now = clock.now()
            if (now < rateLimitedUntil) {
                _status.value = SyncStatus.Cooldown(rateLimitedUntil, rateLimitReason)
                return@launch
            }

            val elapsed = now - lastAutoSyncAt
            if (lastAutoSyncAt > 0 && elapsed < MIN_AUTO_SYNC_INTERVAL_MILLIS) {
                delay(MIN_AUTO_SYNC_INTERVAL_MILLIS - elapsed)
            }

            mutex.withLock {
                if (resyncRequested) {
                    resyncRequested = false
                }
                _status.value = SyncStatus.Syncing
                val result = runCatching { syncBlocking(isAuto = true) }
                lastAutoSyncAt = clock.now()
                result.onSuccess { outcome ->
                    if (rateLimitedUntil > clock.now()) {
                        _status.value = SyncStatus.Cooldown(rateLimitedUntil, rateLimitReason)
                    } else if (outcome.errors.isNotEmpty()) {
                        _status.value = SyncStatus.Error(outcome.errors.first())
                    } else {
                        _status.value = SyncStatus.Synced(clock.now())
                    }
                }.onFailure {
                    _status.value = SyncStatus.Error(reason(it))
                }
                if (resyncRequested) {
                    resyncRequested = false
                    scheduleSync(DEFAULT_DEBOUNCE_MILLIS)
                }
            }
        }
    }

    suspend fun syncNow(): AppResult<SyncOutcome> = appResult {
        pendingAutoSync?.cancel()
        mutex.withLock {
            _status.value = SyncStatus.Syncing
            try {
                val outcome = withContext(dispatchers.io) { syncBlocking(isAuto = false) }
                if (rateLimitedUntil > clock.now()) {
                    _status.value = SyncStatus.Cooldown(rateLimitedUntil, rateLimitReason)
                } else if (outcome.errors.isNotEmpty()) {
                    _status.value = SyncStatus.Error(outcome.errors.first())
                } else {
                    _status.value = SyncStatus.Synced(clock.now())
                }
                outcome
            } catch (t: Throwable) {
                _status.value = SyncStatus.Error(reason(t))
                throw t
            }
        }
    }

    private suspend fun syncBlocking(isAuto: Boolean): SyncOutcome {
        val now = clock.now()
        if (isAuto && now < rateLimitedUntil) {
            return SyncOutcome(errors = listOf(rateLimitReason.ifBlank { "WebDAV 额度/频率冷却中，稍后自动重试" }))
        }

        val config = settings.webDavConfig.first()
        if (!config.isConfigured) throw WebDavException(null, "还没有填写服务器地址")
        val client = clientFor(config)
        val folder = folder(config)
        client.ensureDirectory(folder)
        // The first sync is often the one that finds out which scheme the server speaks; keep
        // what it found, so the next one does not start by guessing wrong again.
        rememberWorkingAddress(config, client)

        val entries = client.list(folder)
        val remoteFiles = entries.filterNot { it.isCollection }
        val remoteByName = remoteFiles.associateBy { it.name }
        val errors = mutableListOf<String>()
        var uploadedProgress = 0
        var downloadedProgress = 0
        var mergedMarks = 0
        var settingsPulled = false
        var settingsPushed = false
        var uploadedBooks = 0
        var downloadedBooks = 0
        var cacheDirty = false

        fun recordQuotaLimit(e: Throwable): Boolean {
            val dav = e as? WebDavException ?: return false
            return when {
                dav.status == 429 -> {
                    rateLimitedUntil = clock.now() + RATE_LIMIT_COOLDOWN_MILLIS
                    rateLimitReason = dav.message ?: "请求过于频繁（429），已暂停自动同步 1 分钟"
                    errors += rateLimitReason
                    true
                }
                dav.isOutOfSpace -> {
                    rateLimitedUntil = clock.now() + QUOTA_COOLDOWN_MILLIS
                    rateLimitReason = dav.message ?: "WebDAV 空间/流量额度不足（507），已暂停自动同步 10 分钟"
                    errors += rateLimitReason
                    true
                }
                else -> false
            }
        }

        // ---- progress ---------------------------------------------------------------------
        val states = syncStateDao.getAll().associateBy { it.bookId }
        val localBooks = bookDao.getAll()
        for (book in localBooks) {
            if (rateLimitedUntil > clock.now()) break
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
            runCatching {
                client.upload(path(folder, name), json.encodeToString(ProgressDocument.serializer(), document).toByteArray(), "application/json")
            }.onSuccess { etag ->
                uploadedProgress++
                cache.record(name, etag, document.updatedAt, -1L)
                cacheDirty = true
                // Reload: the row may have changed since the snapshot was taken, and writing the
                // snapshot back would resurrect a flag another part of this sync has cleared.
                val latest = syncStateDao.get(book.id) ?: SyncStateEntity(book.id, false, false, 0)
                syncStateDao.upsert(latest.copy(progressDirty = false, syncedAt = now))
            }.onFailure {
                errors += "上传 $name 失败：${reason(it)}"
                recordQuotaLimit(it)
            }
        }

        for (entry in remoteFiles.filter { it.name.endsWith(ProgressDocument.SUFFIX) }) {
            if (rateLimitedUntil > clock.now()) break
            val name = entry.name
            val hash = name.removeSuffix(ProgressDocument.SUFFIX)
            val book = bookDao.getByHash(hash) ?: continue
            // Quota-saving: skip downloading if remote ETag/size/mtime hasn't changed since last sync.
            if (cache.isUnchanged(name, entry)) continue
            val document = runCatching {
                json.decodeFromString(ProgressDocument.serializer(), client.download(path(folder, name)).toString(Charsets.UTF_8))
            }.getOrElse {
                errors += "读取 $name 失败：${reason(it)}"
                recordQuotaLimit(it)
                continue
            }
            cache.record(name, entry.etag, entry.lastModified ?: -1L, entry.size)
            cacheDirty = true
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

        // ---- marks (highlights, notes, bookmarks) -----------------------------------------
        val dirtyBookIds = states.filterValues { it.annotationsDirty }.keys
        for (book in localBooks) {
            if (rateLimitedUntil > clock.now()) break
            val name = book.hash + AnnotationsDocument.SUFFIX
            val remoteEntry = remoteByName[name]
            val localHighlights = highlightDao.getForBook(book.id).map { it.toDomain() }
            val localBookmarks = bookmarkDao.getForBook(book.id).map { it.toDomain() }

            // Quota-saving: only download marks if remote file is new or its ETag/size/mtime changed.
            val shouldDownload = remoteEntry != null && !cache.isUnchanged(name, remoteEntry)
            val remote = if (shouldDownload) {
                runCatching {
                    json.decodeFromString(AnnotationsDocument.serializer(), client.download(path(folder, name)).toString(Charsets.UTF_8))
                }.getOrElse {
                    errors += "读取 $name 失败：${reason(it)}"
                    recordQuotaLimit(it)
                    null
                }
            } else {
                null
            }
            if (shouldDownload && remote != null && remoteEntry != null) {
                cache.record(name, remoteEntry.etag, remoteEntry.lastModified ?: -1L, remoteEntry.size)
                cacheDirty = true
            }

            val merged = mergeMarks(book.id, localHighlights, localBookmarks, remote)
            val isDirty = book.id in dirtyBookIds
            val shouldUpload = merged.changed || isDirty || (remote == null && remoteEntry == null && (localHighlights.isNotEmpty() || localBookmarks.isNotEmpty()))
            if (merged.changed) {
                saveMarks(book.id, merged.highlights, merged.bookmarks)
                mergedMarks++
            }
            if (shouldUpload && rateLimitedUntil <= clock.now()) {
                val document = AnnotationsDocument(
                    updatedAt = maxOf(remote?.updatedAt ?: 0, merged.updatedAt, now),
                    bookHash = book.hash,
                    highlights = merged.highlights,
                    bookmarks = merged.bookmarks,
                )
                runCatching {
                    client.upload(path(folder, name), json.encodeToString(AnnotationsDocument.serializer(), document).toByteArray(), "application/json")
                }.onSuccess { etag ->
                    cache.record(name, etag, document.updatedAt, -1L)
                    cacheDirty = true
                }.onFailure {
                    errors += "上传 $name 失败：${reason(it)}"
                    recordQuotaLimit(it)
                }
            }
            if (isDirty && rateLimitedUntil <= clock.now()) {
                val latest = syncStateDao.get(book.id) ?: SyncStateEntity(book.id, false, false, 0)
                syncStateDao.upsert(latest.copy(annotationsDirty = false, syncedAt = now))
            }
        }

        // ---- settings ---------------------------------------------------------------------
        if (rateLimitedUntil <= clock.now()) {
            val localSettings = settings.settings.first()
            val settingsName = SettingsDocument.FILE_NAME
            val remoteSettingsEntry = remoteByName[settingsName]
            val shouldDownloadSettings = remoteSettingsEntry != null && !cache.isUnchanged(settingsName, remoteSettingsEntry)
            val remoteSettings = if (shouldDownloadSettings) {
                runCatching {
                    json.decodeFromString(SettingsDocument.serializer(), client.download(path(folder, settingsName)).toString(Charsets.UTF_8))
                }.getOrElse {
                    errors += "读取 $settingsName 失败：${reason(it)}"
                    recordQuotaLimit(it)
                    null
                }
            } else {
                null
            }
            if (shouldDownloadSettings && remoteSettings != null && remoteSettingsEntry != null) {
                cache.record(settingsName, remoteSettingsEntry.etag, remoteSettingsEntry.lastModified ?: -1L, remoteSettingsEntry.size)
                cacheDirty = true
            }

            val readerConfig = settings.readerConfig.first()
            val ttsConfig = settings.ttsConfig.first()
            // Typography and the shelf's look can change independently on two devices, so they are
            // compared separately: the newer side of each wins, rather than one dragging the other.
            val remoteReader = remoteSettings?.settings?.readerConfig
            if (remoteReader != null && remoteReader.savedAt > readerConfig.savedAt) {
                settings.updateReaderConfig { remoteReader }
                settingsPulled = true
            }
            val remoteTts = remoteSettings?.settings?.ttsConfig
            if (remoteTts != null && remoteTts != ttsConfig && remoteSettings.savedAt > localSettings.savedAt) {
                settings.updateTtsConfig { remoteTts }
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
            } else if (rateLimitedUntil <= clock.now()) {
                val readerChangedLocally = readerConfig.savedAt > cache.lastReaderConfigPushedAt
                val appSettingsChangedLocally = localSettings.savedAt > maxOf(remoteSettings?.savedAt ?: 0, cache.lastSettingsPushedAt)
                if (appSettingsChangedLocally || readerChangedLocally) {
                    val currentReader = settings.readerConfig.first()
                    val currentTts = settings.ttsConfig.first()
                    val document = SettingsDocument(
                        savedAt = maxOf(localSettings.savedAt, now),
                        settings = SyncedSettings(
                            readerConfig = currentReader,
                            ttsConfig = currentTts,
                            gridColumns = localSettings.gridColumns,
                            shelfAutoColumns = localSettings.shelfAutoColumns,
                            sort = localSettings.sort,
                            dailyGoalMinutes = localSettings.dailyGoalMinutes,
                        ),
                    )
                    runCatching {
                        client.upload(path(folder, settingsName), json.encodeToString(SettingsDocument.serializer(), document).toByteArray(), "application/json")
                    }.onSuccess { etag ->
                        cache.lastSettingsPushedAt = document.savedAt
                        cache.lastReaderConfigPushedAt = currentReader.savedAt
                        cache.record(settingsName, etag, document.savedAt, -1L)
                        cacheDirty = true
                        settingsPushed = true
                    }.onFailure {
                        errors += "上传 $settingsName 失败：${reason(it)}"
                        recordQuotaLimit(it)
                    }
                }
            }
        }

        // ---- book originals & covers (SHA-256 deduplicated) -------------------------------
        val bookStorage = storage
        if (config.syncBooks && bookStorage != null && rateLimitedUntil <= clock.now()) {
            val booksResult = syncBooksBlocking(client, folder, bookStorage, errors, cacheDirtyUpdater = { cacheDirty = true })
            uploadedBooks = booksResult.first
            downloadedBooks = booksResult.second
        }

        if (cacheDirty) {
            cache.save(cacheFile, json)
        }

        return SyncOutcome(
            uploadedProgress = uploadedProgress,
            downloadedProgress = downloadedProgress,
            mergedMarks = mergedMarks,
            settingsPulled = settingsPulled,
            settingsPushed = settingsPushed,
            uploadedBooks = uploadedBooks,
            downloadedBooks = downloadedBooks,
            errors = errors,
        )
    }

    private suspend fun syncBooksBlocking(
        client: WebDavClient,
        folder: String,
        bookStorage: BookStorage,
        errors: MutableList<String>,
        cacheDirtyUpdater: () -> Unit,
    ): Pair<Int, Int> {
        var uploaded = 0
        var downloaded = 0
        val booksFolder = if (folder.isEmpty()) BookMetaDocument.BOOKS_DIR else "$folder/${BookMetaDocument.BOOKS_DIR}"
        val localBooks = bookDao.getAll()

        // Ensure books/ directory and list it once.
        val remoteBooksByName = try {
            client.ensureDirectory(booksFolder)
            client.list(booksFolder).filterNot { it.isCollection }.associateBy { it.name }
        } catch (e: Throwable) {
            errors += "访问远端书库目录失败：${reason(e)}"
            return 0 to 0
        }

        // 1. Upload local books that are not yet on the server (deduplicated by SHA-256 hash).
        for (book in localBooks) {
            if (rateLimitedUntil > clock.now()) break
            val ext = File(book.filePath).extension.takeIf { it.isNotBlank() }?.let { ".$it" } ?: ".${book.format.lowercase()}"
            val bookFileName = book.hash + ext
            val metaFileName = book.hash + BookMetaDocument.SUFFIX
            if (bookFileName in remoteBooksByName || book.hash in cache.uploadedBookHashes) {
                cache.uploadedBookHashes.add(book.hash)
                continue
            }
            val localFile = File(book.filePath)
            if (!localFile.isFile) continue

            val coverFile = book.coverPath?.takeIf { it.isNotBlank() }?.let { File(it) }?.takeIf { it.isFile }
            val coverExt = coverFile?.extension?.takeIf { it.isNotBlank() }?.let { ".$it" }
            val coverFileName = if (coverExt != null) "${book.hash}.cover$coverExt" else null

            val uploadOk = runCatching {
                client.upload("$booksFolder/$bookFileName", localFile, "application/octet-stream")
                if (coverFile != null && coverFileName != null && coverFileName !in remoteBooksByName) {
                    runCatching { client.upload("$booksFolder/$coverFileName", coverFile, "image/*") }
                }
                val meta = BookMetaDocument(
                    bookHash = book.hash,
                    title = book.title,
                    author = book.author,
                    format = book.format,
                    fileExtension = ext,
                    sizeBytes = localFile.length(),
                    language = book.language,
                    publisher = book.publisher,
                    description = book.description,
                    publishDate = book.publishDate,
                    isbn = book.isbn,
                    subjectsJson = book.subjectsJson,
                    seriesName = book.seriesName,
                    seriesIndex = book.seriesIndex,
                    chapterCount = book.chapterCount,
                    totalChars = book.totalChars,
                    addedAt = book.addedAt,
                    coverExtension = coverExt,
                )
                client.upload(
                    "$booksFolder/$metaFileName",
                    json.encodeToString(BookMetaDocument.serializer(), meta).toByteArray(),
                    "application/json",
                )
            }.onFailure {
                errors += "上传书籍《${book.title}》失败：${reason(it)}"
            }.isSuccess

            if (uploadOk) {
                cache.uploadedBookHashes.add(book.hash)
                cacheDirtyUpdater()
                uploaded++
            }
        }

        // 2. Download remote books not present locally.
        for ((name, entry) in remoteBooksByName) {
            if (rateLimitedUntil > clock.now()) break
            if (!name.endsWith(BookMetaDocument.SUFFIX)) continue
            if (cache.isUnchanged("$booksFolder/$name", entry)) continue

            val meta = runCatching {
                json.decodeFromString(BookMetaDocument.serializer(), client.download("$booksFolder/$name").toString(Charsets.UTF_8))
            }.getOrElse {
                errors += "读取书籍元数据 $name 失败：${reason(it)}"
                continue
            }
            cache.record("$booksFolder/$name", entry.etag, entry.lastModified ?: -1L, entry.size)
            cacheDirtyUpdater()

            // Already on this device (or file already exists in storage): skip download completely!
            if (bookDao.getByHash(meta.bookHash) != null || bookStorage.findBook(meta.bookHash) != null) {
                cache.uploadedBookHashes.add(meta.bookHash)
                continue
            }

            val remoteBookName = meta.bookHash + meta.fileExtension
            if (remoteBookName !in remoteBooksByName) continue

            val tempBook = runCatching { bookStorage.newTempFile(meta.fileExtension) }.getOrNull() ?: continue
            val downloadedOk = runCatching {
                client.downloadTo("$booksFolder/$remoteBookName", tempBook)
                val published = bookStorage.publish(tempBook, meta.bookHash, meta.fileExtension)

                var localCoverPath: String? = null
                val coverExt = meta.coverExtension
                if (!coverExt.isNullOrBlank()) {
                    val remoteCoverName = "${meta.bookHash}.cover$coverExt"
                    if (remoteCoverName in remoteBooksByName) {
                        val tempCover = runCatching { bookStorage.newTempFile(coverExt) }.getOrNull()
                        if (tempCover != null) {
                            runCatching {
                                client.downloadTo("$booksFolder/$remoteCoverName", tempCover)
                                val targetCover = bookStorage.coverFile(meta.bookHash, coverExt)
                                bookStorage.place(tempCover, targetCover)
                                localCoverPath = targetCover.absolutePath
                            }.onFailure { tempCover.delete() }
                        }
                    }
                }

                bookDao.insert(
                    BookEntity(
                        filePath = published.absolutePath,
                        title = meta.title,
                        author = meta.author,
                        format = meta.format,
                        sizeBytes = published.length(),
                        hash = meta.bookHash,
                        coverPath = localCoverPath,
                        language = meta.language,
                        publisher = meta.publisher,
                        description = meta.description,
                        publishDate = meta.publishDate,
                        isbn = meta.isbn,
                        subjectsJson = meta.subjectsJson,
                        seriesName = meta.seriesName,
                        seriesIndex = meta.seriesIndex,
                        chapterCount = meta.chapterCount,
                        totalChars = meta.totalChars,
                        addedAt = meta.addedAt.takeIf { it > 0 } ?: clock.now(),
                        lastReadAt = 0,
                        isArchived = false,
                    ),
                )
            }.onFailure {
                tempBook.delete()
                errors += "下载书籍《${meta.title}》失败：${reason(it)}"
            }.isSuccess

            if (downloadedOk) {
                cache.uploadedBookHashes.add(meta.bookHash)
                downloaded++
            }
        }

        return uploaded to downloaded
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

    @Serializable
    private data class CachedRemoteMeta(
        val etag: String? = null,
        val lastModified: Long = -1L,
        val size: Long = -1L,
    )

    @Serializable
    private data class SyncCache(
        val files: MutableMap<String, CachedRemoteMeta> = mutableMapOf(),
        val uploadedBookHashes: MutableSet<String> = mutableSetOf(),
        var lastSettingsPushedAt: Long = 0L,
        var lastReaderConfigPushedAt: Long = 0L,
    ) {
        fun isUnchanged(key: String, entry: RemoteEntry): Boolean {
            val prev = files[key] ?: return false
            if (!entry.etag.isNullOrBlank() && !prev.etag.isNullOrBlank()) {
                return entry.etag == prev.etag
            }
            return entry.size >= 0 && entry.size == prev.size && entry.lastModified == prev.lastModified
        }

        fun record(key: String, etag: String?, lastModified: Long, size: Long) {
            val existing = files[key]
            files[key] = CachedRemoteMeta(
                etag = etag ?: existing?.etag,
                lastModified = if (lastModified >= 0) lastModified else (existing?.lastModified ?: -1L),
                size = if (size >= 0) size else (existing?.size ?: -1L),
            )
        }

        fun save(file: File?, json: Json) {
            if (file == null) return
            runCatching {
                file.parentFile?.mkdirs()
                file.writeText(json.encodeToString(serializer(), this))
            }
        }

        companion object {
            fun load(file: File?, json: Json): SyncCache {
                if (file == null || !file.isFile) return SyncCache()
                return runCatching {
                    json.decodeFromString(serializer(), file.readText())
                }.getOrDefault(SyncCache())
            }
        }
    }

    companion object {
        const val DEFAULT_DEBOUNCE_MILLIS = 4_000L
        const val URGENT_DEBOUNCE_MILLIS = 1_500L
        const val MIN_AUTO_SYNC_INTERVAL_MILLIS = 15_000L
        private const val RATE_LIMIT_COOLDOWN_MILLIS = 60_000L
        private const val QUOTA_COOLDOWN_MILLIS = 600_000L
    }
}
