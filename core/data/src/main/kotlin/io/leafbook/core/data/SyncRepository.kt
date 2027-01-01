package io.leafbook.core.data

import io.leafbook.core.common.AppResult
import io.leafbook.core.common.appResult
import io.leafbook.core.common.coroutines.AppDispatchers
import io.leafbook.core.common.coroutines.DefaultAppDispatchers
import io.leafbook.core.common.io.Hashing
import io.leafbook.core.common.time.AppClock
import io.leafbook.core.common.time.SystemAppClock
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
import io.leafbook.core.files.BookStorage
import io.leafbook.core.model.Bookmark
import io.leafbook.core.model.Highlight
import io.leafbook.core.model.ShelfState
import io.leafbook.core.model.WebDavConfig
import io.leafbook.core.network.WebDavClient
import io.leafbook.core.network.WebDavException
import io.leafbook.core.sync.AnnotationsDocument
import io.leafbook.core.sync.BookMetaDocument
import io.leafbook.core.sync.DocumentIds
import io.leafbook.core.sync.InteropBook
import io.leafbook.core.sync.InteropLibrary
import io.leafbook.core.sync.ProgressDocument
import io.leafbook.core.sync.SettingsDocument
import io.leafbook.core.sync.ShelfStateDocument
import io.leafbook.core.sync.SyncedSettings
import io.leafbook.core.sync.SyncCache
import io.leafbook.core.sync.SyncMerge
import io.leafbook.core.sync.SyncOutcome
import io.leafbook.core.sync.SyncPaths
import io.leafbook.core.sync.SyncStatus
import kotlinx.coroutines.CancellationException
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
import kotlinx.serialization.json.Json
import java.io.File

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
    /** The shortest time between two automatic syncs. */
    private val minAutoSyncIntervalMillis: Long = MIN_AUTO_SYNC_INTERVAL_MILLIS,
) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val mutex = Mutex()
    private val cache = SyncCache.load(cacheFile, json)
    private val autoScope = CoroutineScope(SupervisorJob() + dispatchers.io)
    /** The waiting timer. It is dropped whenever a new change arrives. */
    private var pendingAutoSync: Job? = null
    /** When the last sync ended. */
    private var lastAutoSyncAt: Long = 0L
    /** When the last sync began: a sync that began after a change has already carried it. */
    private var lastSyncStartedAt: Long = 0L
    /** True while a sync is at work. */
    @Volatile
    private var syncRunning: Boolean = false
    /** Whether another sync is wanted once the one that is running is done. */
    @Volatile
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
            client.ensureDirectory(SyncPaths.folder(config.remoteDir))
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
        val changedAt = clock.now()
        if (syncRunning) {
            // A sync is at work. It may have taken its picture before this change, so it is
            // asked to run once more when it is done: the one that is running is not cut
            // short, and the change is not lost.
            resyncRequested = true
            return
        }
        pendingAutoSync?.cancel()
        pendingAutoSync = autoScope.launch {
            val autoEnabled = settings.settings.first().autoSyncEnabled
            val config = settings.webDavConfig.first()
            if (!autoEnabled || !config.isConfigured) return@launch

            delay(debounceMillis.coerceAtLeast(MIN_DEBOUNCE_MILLIS))

            // A cooldown is waited out rather than dropped: a change that arrives during one
            // must not be lost.
            val cooling = rateLimitedUntil - clock.now()
            if (cooling > 0) {
                _status.value = SyncStatus.Cooldown(rateLimitedUntil, rateLimitReason)
                delay(cooling)
            }

            val elapsed = clock.now() - lastAutoSyncAt
            if (lastAutoSyncAt > 0 && elapsed < minAutoSyncIntervalMillis) {
                delay(minAutoSyncIntervalMillis - elapsed)
            }

            mutex.withLock {
                // A sync that began after this change has already carried it.
                if (lastSyncStartedAt > changedAt) return@withLock
                syncRunning = true
                try {
                    _status.value = SyncStatus.Syncing
                    lastSyncStartedAt = clock.now()
                    val result = attempt { syncBlocking(isAuto = true) }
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
                } finally {
                    syncRunning = false
                }
            }
            val again = resyncRequested
            resyncRequested = false
            // The change that asked for this is already known, so the next round does not
            // wait as long as a fresh one would.
            if (again) scheduleSync(MIN_DEBOUNCE_MILLIS)
        }
    }

    suspend fun syncNow(): AppResult<SyncOutcome> = appResult {
        // The waiting timer is dropped: this sync is the one that was wanted. A sync that is
        // already at work is left alone - it is not cut in half to make room for this one.
        if (!syncRunning) {
            pendingAutoSync?.cancel()
            pendingAutoSync = null
        }
        resyncRequested = false
        val outcome = mutex.withLock {
            syncRunning = true
            try {
                _status.value = SyncStatus.Syncing
                lastSyncStartedAt = clock.now()
                val outcome = withContext(dispatchers.io) { syncBlocking(isAuto = false) }
                lastAutoSyncAt = clock.now()
                if (rateLimitedUntil > clock.now()) {
                    _status.value = SyncStatus.Cooldown(rateLimitedUntil, rateLimitReason)
                } else if (outcome.errors.isNotEmpty()) {
                    _status.value = SyncStatus.Error(outcome.errors.first())
                } else {
                    _status.value = SyncStatus.Synced(clock.now())
                }
                outcome
            } catch (t: Throwable) {
                // A cancelled sync is not a failure; it says nothing about the server.
                if (t !is CancellationException) _status.value = SyncStatus.Error(reason(t))
                throw t
            } finally {
                syncRunning = false
            }
        }
        // A change that arrived while this sync was at work is carried by the next one.
        val again = resyncRequested
        resyncRequested = false
        if (again) scheduleSync(MIN_DEBOUNCE_MILLIS)
        outcome
    }

    /**
     * Runs [block] and keeps a cancellation a cancellation.
     *
     * The usual way of running something and catching what it throws also catches the
     * cancellation, and a sync that has been cancelled would go on counting its failures
     * instead of stopping.
     */
    private inline fun <T> attempt(block: () -> T): Result<T> =
        try {
            Result.success(block())
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            Result.failure(e)
        }

    private suspend fun syncBlocking(isAuto: Boolean): SyncOutcome {
        val now = clock.now()
        if (isAuto && now < rateLimitedUntil) {
            return SyncOutcome(errors = listOf(rateLimitReason.ifBlank { "WebDAV 额度/频率冷却中，稍后自动重试" }))
        }

        val config = settings.webDavConfig.first()
        if (!config.isConfigured) throw WebDavException(null, "还没有填写服务器地址")
        val client = clientFor(config)
        val folder = SyncPaths.folder(config.remoteDir)
        var cacheDirty = false
        // The folder is made once and then left alone: asking the server every time whether
        // it is still there is a round-trip the reader pays for nothing.
        if (!cache.folders.contains(folder)) {
            client.ensureDirectory(folder)
            cache.folders.add(folder)
            cacheDirty = true
        }
        // The first sync is often the one that finds out which scheme the server speaks; keep
        // what it found, so the next one does not start by guessing wrong again.
        rememberWorkingAddress(config, client)

        val entries = try {
            client.list(folder)
        } catch (e: WebDavException) {
            if (e.isNotFound) {
                // The folder is gone from the server; it is made again next time.
                cache.folders.remove(folder)
                cacheDirty = true
            }
            throw e
        }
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
        var archivedPushed = 0
        var archivedPulled = 0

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
        // The position on the server is read before anything is sent: the newer of the two is
        // the one that is kept, and a device that has not read on must not push its older
        // position over the newer one that is already there.
        val states = syncStateDao.getAll().associateBy { it.bookId }
        val localBooks = bookDao.getAll()
        for (book in localBooks) {
            if (rateLimitedUntil > clock.now()) break
            val name = book.hash + ProgressDocument.SUFFIX
            val local = progressDao.get(book.id)?.toDomain()
            val remoteEntry = remoteByName[name]
            // Quota-saving: a file that has not changed since it was read last time is not read
            // again - the position it holds is the one this device already knows.
            val changed = remoteEntry != null &&
                !cache.isUnchanged(name, remoteEntry.etag, remoteEntry.lastModified)
            val remote = if (changed) {
                attempt {
                    json.decodeFromString(ProgressDocument.serializer(), client.download(SyncPaths.path(folder, name)).toString(Charsets.UTF_8))
                }.getOrElse {
                    errors += "读取 $name 失败：${reason(it)}"
                    recordQuotaLimit(it)
                    null
                }
            } else {
                null
            }
            if (remote != null && remoteEntry != null) {
                cache.record(name, remoteEntry.etag, remoteEntry.lastModified ?: -1L, remoteEntry.size)
                cacheDirty = true
            }

            // The other device read further: its position is the newer one, so it is the one
            // that is kept. What this device has is not sent - it would undo the newer one.
            if (remote != null && SyncMerge.remoteIsNewer(local, remote)) {
                progressDao.upsert(SyncMerge.mergeProgress(book.id, local, remote).toEntity())
                downloadedProgress++
                // The position of this device is the one the server holds now: nothing of ours
                // is left to send.
                val taken = syncStateDao.get(book.id) ?: SyncStateEntity(book.id, false, false, 0)
                syncStateDao.upsert(taken.copy(progressDirty = false, syncedAt = now))
                continue
            }

            if (local == null) continue
            if (states[book.id]?.progressDirty != true) continue
            val document = ProgressDocument(
                bookHash = book.hash,
                chapterIndex = local.chapterIndex,
                charOffset = local.charOffset,
                percent = local.percent,
                updatedAt = local.updatedAt,
                isFinished = local.isFinished,
                // The other names this book may have, so that a position can be recognised
                // by a reader that identifies books in another way.
                documentIds = DocumentIds.of(
                    File(book.filePath),
                    InteropLibrary.displayFileName(interopBook(book)),
                ),
            )
            val payload = json.encodeToString(ProgressDocument.serializer(), document).toByteArray()
            attempt {
                client.upload(SyncPaths.path(folder, name), payload, "application/json")
            }.onSuccess { etag ->
                uploadedProgress++
                cache.recordUpload(name, etag, payload.size.toLong())
                cacheDirty = true
                // Reload: the row may have changed since the snapshot was taken, and writing the
                // snapshot back would resurrect a flag another part of this sync has cleared.
                val latest = syncStateDao.get(book.id) ?: SyncStateEntity(book.id, false, false, 0)
                // The reader may have read on while the file was being written. The flag is
                // only cleared when what was written is still what is stored: clearing it
                // for a position that has already moved on would lose that position.
                val stored = progressDao.get(book.id)
                val stillStored = stored == null || stored.updatedAt <= document.updatedAt
                syncStateDao.upsert(latest.copy(progressDirty = !stillStored, syncedAt = now))
            }.onFailure {
                errors += "上传 $name 失败：${reason(it)}"
                recordQuotaLimit(it)
            }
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
            val shouldDownload = remoteEntry != null && !cache.isUnchanged(name, remoteEntry.etag, remoteEntry.lastModified)
            val remote = if (shouldDownload) {
                attempt {
                    json.decodeFromString(AnnotationsDocument.serializer(), client.download(SyncPaths.path(folder, name)).toString(Charsets.UTF_8))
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
                val payload = json.encodeToString(AnnotationsDocument.serializer(), document).toByteArray()
                attempt {
                    client.upload(SyncPaths.path(folder, name), payload, "application/json")
                }.onSuccess { etag ->
                    cache.recordUpload(name, etag, payload.size.toLong())
                    cacheDirty = true
                }.onFailure {
                    errors += "上传 $name 失败：${reason(it)}"
                    recordQuotaLimit(it)
                }
            }
            if (isDirty && rateLimitedUntil <= clock.now()) {
                val latest = syncStateDao.get(book.id) ?: SyncStateEntity(book.id, false, false, 0)
                // A mark may have been added while the file was being written. The flag is
                // only cleared when what was written is still what is stored: clearing it
                // for a mark that has already been added would lose that mark.
                val stillStored = SyncMerge.sameHighlights(highlightDao.getForBook(book.id).map { it.toDomain() }, merged.highlights) &&
                    SyncMerge.sameBookmarks(bookmarkDao.getForBook(book.id).map { it.toDomain() }, merged.bookmarks)
                syncStateDao.upsert(latest.copy(annotationsDirty = !stillStored, syncedAt = now))
            }
        }

        // ---- settings ---------------------------------------------------------------------
        if (rateLimitedUntil <= clock.now()) {
            val localSettings = settings.settings.first()
            val settingsName = SettingsDocument.FILE_NAME
            val remoteSettingsEntry = remoteByName[settingsName]
            val shouldDownloadSettings = remoteSettingsEntry != null && !cache.isUnchanged(settingsName, remoteSettingsEntry.etag, remoteSettingsEntry.lastModified)
            val remoteSettings = if (shouldDownloadSettings) {
                attempt {
                    json.decodeFromString(SettingsDocument.serializer(), client.download(SyncPaths.path(folder, settingsName)).toString(Charsets.UTF_8))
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
                // The settings that were taken are now the settings this device has: they are
                // not a change of its own, and must not be sent straight back.
                cache.lastSettingsPulledAt = remoteSettings.savedAt
                cacheDirty = true
                settingsPulled = true
            } else if (rateLimitedUntil <= clock.now()) {
                val readerChangedLocally = readerConfig.savedAt > cache.lastReaderConfigPushedAt
                // A change of this device's own: newer than what it last sent, newer than what
                // it last took, and newer than what the server has.
                val appSettingsChangedLocally = localSettings.savedAt > maxOf(
                    remoteSettings?.savedAt ?: 0,
                    cache.lastSettingsPushedAt,
                    cache.lastSettingsPulledAt,
                )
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
                    val payload = json.encodeToString(SettingsDocument.serializer(), document).toByteArray()
                    attempt {
                        client.upload(SyncPaths.path(folder, settingsName), payload, "application/json")
                    }.onSuccess { etag ->
                        cache.lastSettingsPushedAt = document.savedAt
                        cache.lastReaderConfigPushedAt = currentReader.savedAt
                        cache.recordUpload(settingsName, etag, payload.size.toLong())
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

        // ---- where the book stands on the shelf ----------------------------------------------
        // The archive is shared: a book put away in the box on one device is put away on the
        // other one too. Every book has one small file that says where it stands and when
        // that was decided; when the two sides disagree, the newer moment is the right one.
        if (rateLimitedUntil <= clock.now()) {
            for (book in bookDao.getAll()) {
                if (rateLimitedUntil > clock.now()) break
                val name = SyncPaths.shelfStateFile(book.hash)
                val remoteEntry = remoteByName[name]
                val pushedAt = cache.shelfPushedAt[book.hash] ?: 0L
                var remote: ShelfStateDocument? = null
                if (remoteEntry != null && !cache.isUnchanged(name, remoteEntry.etag, remoteEntry.lastModified)) {
                    remote = attempt {
                        json.decodeFromString(
                            ShelfStateDocument.serializer(),
                            client.download(SyncPaths.path(folder, name)).toString(Charsets.UTF_8),
                        )
                    }.getOrElse {
                        errors += "读取 $name 失败：${reason(it)}"
                        recordQuotaLimit(it)
                        null
                    }
                    if (remote != null) {
                        cache.record(name, remoteEntry.etag, remoteEntry.lastModified ?: -1L, remoteEntry.size)
                        cacheDirty = true
                    }
                }
                val local = ShelfState(archived = book.isArchived, updatedAt = book.archivedAt)
                val merged = if (remote != null) SyncMerge.mergeShelfState(local, remote) else local
                if (merged != local) {
                    // The other device put the book away, or took it out of the box: the same
                    // moment decides for both, so the book follows it here too.
                    bookDao.setArchived(listOf(book.id), merged.archived, merged.updatedAt)
                    archivedPulled++
                }
                // What the server has: the file it holds, or the one this device left there last.
                val serverAt = remote?.updatedAt ?: pushedAt
                if (merged.updatedAt <= serverAt) {
                    if (remote != null) cache.shelfPushedAt[book.hash] = maxOf(pushedAt, remote.updatedAt)
                    continue
                }
                val document = ShelfStateDocument(
                    bookHash = book.hash,
                    archived = merged.archived,
                    updatedAt = merged.updatedAt,
                )
                val payload = json.encodeToString(ShelfStateDocument.serializer(), document).toByteArray()
                attempt {
                    client.upload(SyncPaths.path(folder, name), payload, "application/json")
                }.onSuccess { etag ->
                    cache.recordUpload(name, etag, payload.size.toLong())
                    cache.shelfPushedAt[book.hash] = document.updatedAt
                    cacheDirty = true
                    archivedPushed++
                }.onFailure {
                    errors += "上传 $name 失败：${reason(it)}"
                    recordQuotaLimit(it)
                }
            }
        }

        // ---- the files other readers understand ---------------------------------------------
        if (config.compatFormat && rateLimitedUntil <= clock.now()) {
            if (syncInterop(client, folder, localBooks, errors)) cacheDirty = true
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
            archivedPushed = archivedPushed,
            archivedPulled = archivedPulled,
            errors = errors,
        )
    }

    /**
     * Writes what other readers understand: the metadata of every book, a copy of its cover,
     * and one catalog of the whole library.
     *
     * These files go into a folder of their own, next to the sync data. The format this app
     * uses is not touched - the books stay where they are, and these files only describe them.
     */
    private suspend fun syncInterop(
        client: WebDavClient,
        folder: String,
        localBooks: List<BookEntity>,
        errors: MutableList<String>,
    ): Boolean {
        var cacheDirty = false
        val libraryFolder = InteropLibrary.folder(folder)
        try {
            client.ensureDirectory(libraryFolder)
        } catch (e: Throwable) {
            errors += "建不出兼容文件夹：" + reason(e)
            return false
        }
        val remoteNames = try {
            client.list(libraryFolder).filterNot { it.isCollection }.map { it.name }.toSet()
        } catch (e: Throwable) {
            errors += "读取兼容文件夹失败：" + reason(e)
            return false
        }
        val books = localBooks.filterNot { it.isArchived }.map { interopBook(it) }
        val names = InteropLibrary.names(books)
        for (book in books) {
            val name = names[book.hash] ?: InteropLibrary.baseName(book)
            val coverPath = InteropLibrary.coverPath(folder, book, name)
            val coverName = coverPath?.substringAfterLast('/')
            // The cover comes first: the metadata names it, and a name without a file behind it
            // is a promise the folder cannot keep.
            var haveCover = coverName != null && remoteNames.contains(coverName)
            if (coverPath != null && !haveCover) {
                val source = SyncPaths.path(folder, BookMetaDocument.BOOKS_DIR) + "/" +
                    book.hash + ".cover" + (book.coverExtension ?: "")
                try {
                    val bytes = client.download(source)
                    client.upload(coverPath, bytes, InteropLibrary.mediaType(book.coverExtension ?: ""))
                    haveCover = true
                    cacheDirty = true
                } catch (e: Throwable) {
                    // A cover that was never uploaded has nothing to copy, and nothing to say.
                    if ((e as? WebDavException)?.isNotFound != true) {
                        errors += "复制《" + book.title + "》的封面失败：" + reason(e)
                    }
                }
            }
            val opfPath = InteropLibrary.opfPath(folder, book, name)
            val opfBytes = InteropLibrary.opf(book, if (haveCover) coverName else null).toByteArray(Charsets.UTF_8)
            val opfHash = Hashing.sha256(opfBytes)
            // A file that says the same thing is not written again: a server that counts every
            // request should not be charged for the same words twice.
            if (cache.interopFiles[opfPath] != opfHash || !remoteNames.contains(opfPath.substringAfterLast('/'))) {
                try {
                    client.upload(opfPath, opfBytes, "application/xml")
                    cache.interopFiles[opfPath] = opfHash
                    cacheDirty = true
                } catch (e: Throwable) {
                    errors += "写入 " + opfPath + " 失败：" + reason(e)
                }
            }
        }
        // The catalog says which books are in the library, so an unchanged library leaves it
        // alone instead of writing it again on every sync.
        val opdsPath = InteropLibrary.opdsPath(folder)
        val opdsBytes = InteropLibrary.opds(books, names).toByteArray(Charsets.UTF_8)
        val opdsHash = Hashing.sha256(opdsBytes)
        if (cache.interopFiles[opdsPath] != opdsHash || !remoteNames.contains(InteropLibrary.OPDS_NAME)) {
            try {
                client.upload(opdsPath, opdsBytes, "application/atom+xml;profile=opds-catalog")
                cache.interopFiles[opdsPath] = opdsHash
                cacheDirty = true
            } catch (e: Throwable) {
                errors += "写入 " + opdsPath + " 失败：" + reason(e)
            }
        }
        return cacheDirty
    }

    /** The book as the compatibility files describe it. */
    private fun interopBook(book: BookEntity): InteropBook = InteropBook(
        hash = book.hash,
        title = book.title,
        author = book.author,
        fileExtension = File(book.filePath).extension.takeIf { it.isNotBlank() }?.let { ".$it" }
            ?: ".${book.format.lowercase()}",
        language = book.language,
        publisher = book.publisher,
        description = book.description,
        publishDate = book.publishDate,
        isbn = book.isbn,
        subjects = decodeSubjects(book.subjectsJson),
        seriesName = book.seriesName,
        seriesIndex = book.seriesIndex,
        coverExtension = book.coverPath
            ?.let { File(it).extension.takeIf { extension -> extension.isNotBlank() } }
            ?.let { ".$it" },
        addedAt = book.addedAt,
    )

    /** The subjects of a book, as they were written down. */
    private fun decodeSubjects(text: String): List<String> =
        runCatching { json.decodeFromString<List<String>>(text) }.getOrDefault(emptyList())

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
        } catch (e: CancellationException) {
            throw e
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

            val uploadOk = attempt {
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
            if (cache.isUnchanged("$booksFolder/$name", entry.etag, entry.lastModified)) continue

            val meta = attempt {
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

            val tempBook = attempt { bookStorage.newTempFile(meta.fileExtension) }.getOrNull() ?: continue
            val downloadedOk = attempt {
                client.downloadTo("$booksFolder/$remoteBookName", tempBook)
                val published = bookStorage.publish(tempBook, meta.bookHash, meta.fileExtension)

                var localCoverPath: String? = null
                val coverExt = meta.coverExtension
                if (!coverExt.isNullOrBlank()) {
                    val remoteCoverName = "${meta.bookHash}.cover$coverExt"
                    if (remoteCoverName in remoteBooksByName) {
                        val tempCover = runCatching { bookStorage.newTempFile(coverExt) }.getOrNull()
                        if (tempCover != null) {
                            attempt {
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
        val highlights = SyncMerge.mergeHighlights(localHighlights, remote.highlights)
        val bookmarks = SyncMerge.mergeBookmarks(localBookmarks, remote.bookmarks)
        val changed = !SyncMerge.sameHighlights(highlights, SyncMerge.sortedHighlights(localHighlights)) ||
            !SyncMerge.sameBookmarks(bookmarks, SyncMerge.sortedBookmarks(localBookmarks))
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

    companion object {
        const val DEFAULT_DEBOUNCE_MILLIS = 4_000L
        /** No automatic sync waits less than this, however urgent the change was. */
        const val MIN_DEBOUNCE_MILLIS = 500L
        const val URGENT_DEBOUNCE_MILLIS = 1_500L
        const val MIN_AUTO_SYNC_INTERVAL_MILLIS = 15_000L
        private const val RATE_LIMIT_COOLDOWN_MILLIS = 60_000L
        private const val QUOTA_COOLDOWN_MILLIS = 600_000L
    }
}
