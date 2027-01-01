package io.leafbook.core.data

import io.leafbook.core.common.time.AppClock
import io.leafbook.core.database.entity.BookEntity
import io.leafbook.core.database.entity.BookmarkEntity
import io.leafbook.core.database.entity.HighlightEntity
import io.leafbook.core.database.entity.ProgressEntity
import io.leafbook.core.datastore.MemorySettingsStore
import io.leafbook.core.model.AppSettings
import io.leafbook.core.model.WebDavConfig
import io.leafbook.core.network.WebDavClient
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Two devices, one folder: the round trip that matters for sync.
 *
 * The "devices" are two databases in memory; the server is [FakeDavServer]. Between them lies the
 * actual WebDAV protocol: PROPFIND, MKCOL, PUT and GET.
 */
class SyncRepositoryTest {
    private val dav = FakeDavServer()

    private class ManualClock(var value: Long) : AppClock {
        override fun now(): Long = value
    }

    private class Device(
        val db: FakeDatabase,
        val settings: MemorySettingsStore,
        val clock: ManualClock,
        val dav: FakeDavServer,
        minAutoSyncIntervalMillis: Long = SyncRepository.MIN_AUTO_SYNC_INTERVAL_MILLIS,
    ) {
        val sync = SyncRepository(
            settings = settings,
            bookDao = db.bookDao,
            progressDao = db.progressDao,
            highlightDao = db.highlightDao,
            bookmarkDao = db.bookmarkDao,
            syncStateDao = db.syncStateDao,
            clock = clock,
            clientFor = { config -> WebDavClient(config) },
            minAutoSyncIntervalMillis = minAutoSyncIntervalMillis,
        )
    }

    @BeforeTest
    fun setUp() {
        dav.start()
    }

    @AfterTest
    fun tearDown() {
        dav.stop()
    }

    private fun settings(savedAt: Long = 0, columns: Int = 3, fontSize: Float = 18f) = MemorySettingsStore(
        settings = AppSettings(gridColumns = columns, savedAt = savedAt),
        readerConfig = io.leafbook.core.model.ReaderConfig(fontSize = fontSize),
        webDavConfig = WebDavConfig(url = dav.url(), remoteDir = "/leafbook"),
    )

    private fun device(savedAt: Long = 0, columns: Int = 3, fontSize: Float = 18f) =
        Device(FakeDatabase(), settings(savedAt, columns, fontSize), ManualClock(savedAt.coerceAtLeast(1)), dav)

    /** A device whose automatic sync is on, and which does not wait long between two of them. */
    private fun autoDevice() = Device(
        db = FakeDatabase(),
        settings = MemorySettingsStore(
            settings = AppSettings(autoSyncEnabled = true, savedAt = 1_000),
            webDavConfig = WebDavConfig(url = dav.url(), remoteDir = "/leafbook"),
        ),
        clock = ManualClock(1_000),
        dav = dav,
        minAutoSyncIntervalMillis = 0,
    )

    private suspend fun seedBook(db: FakeDatabase, hash: String = HASH, title: String = "三体"): Long = db.bookDao.insert(
        BookEntity(
            filePath = "/books/$hash.epub",
            title = title,
            author = "刘慈欣",
            format = "EPUB",
            sizeBytes = 10,
            hash = hash,
            coverPath = null,
            language = "zh",
            publisher = null,
            description = null,
            publishDate = null,
            isbn = null,
            subjectsJson = "[]",
            seriesName = null,
            seriesIndex = null,
            chapterCount = 10,
            totalChars = 1000,
            addedAt = 1,
            lastReadAt = 0,
            isArchived = false,
        ),
    )

    @Test
    fun whatOneDeviceReadsTheOtherDeviceSees() = runBlocking {
        // A reads to chapter 2, marks a sentence and keeps a bookmark.
        val a = device(savedAt = 1_000, columns = 5)
        val bookA = seedBook(a.db)
        a.db.progressDao.upsert(ProgressEntity(bookA, 2, 100, 0.4f, 900, false))
        a.db.syncStateDao.mark(bookA, progress = true)
        a.db.highlightDao.insert(highlight(bookA, text = "给岁月以文明"))
        a.db.bookmarkDao.insert(BookmarkEntity(bookId = bookA, chapterIndex = 2, charOffset = 100, chapterTitle = "第二章", excerpt = "给岁月以文明", createdAt = 900))
        a.db.syncStateDao.mark(bookA, annotations = true)

        val first = (a.sync.syncNow() as io.leafbook.core.common.AppResult.Success).value
        assertEquals(1, first.uploadedProgress)
        assertTrue(first.settingsPushed)
        assertEquals(3, dav.files().size, "progress, marks and settings")

        // B has the same book file, imported separately, with nothing read yet.
        val b = device()
        val bookB = seedBook(b.db)

        val second = (b.sync.syncNow() as io.leafbook.core.common.AppResult.Success).value
        assertEquals(1, second.downloadedProgress)
        assertTrue(second.settingsPulled)

        val progress = b.db.progressDao.get(bookB)!!
        assertEquals(2, progress.chapterIndex)
        assertEquals(100, progress.charOffset)
        assertEquals(0.4f, progress.percent)
        assertEquals(listOf("给岁月以文明"), b.db.highlightDao.getForBook(bookB).map { it.text })
        assertEquals(1, b.db.bookmarkDao.getForBook(bookB).size)
        // The reading settings followed the progress.
        assertEquals(5, b.settings.settings.first().gridColumns)
    }

    @Test
    fun theNewerPositionWinsAndMarksAreUnited() = runBlocking {
        val a = device(savedAt = 1_000)
        val bookA = seedBook(a.db)
        a.db.progressDao.upsert(ProgressEntity(bookA, 2, 100, 0.4f, 900, false))
        a.db.syncStateDao.mark(bookA, progress = true)
        a.db.highlightDao.insert(highlight(bookA, text = "给岁月以文明", updatedAt = 900))
        a.db.syncStateDao.mark(bookA, annotations = true)
        a.sync.syncNow()

        // B reads further and adds its own mark and its own note on A's mark.
        val b = device()
        val bookB = seedBook(b.db)
        b.sync.syncNow()
        b.clock.value = 1_500
        b.db.progressDao.upsert(ProgressEntity(bookB, 6, 50, 0.8f, 1_400, false))
        b.db.syncStateDao.mark(bookB, progress = true)
        val remoteMark = b.db.highlightDao.getForBook(bookB).single()
        b.db.highlightDao.update(remoteMark.copy(note = "这是我在平板山写的笔记", updatedAt = 1_450))
        b.db.highlightDao.insert(highlight(bookB, text = "弱小和无知不是生存的障碍", start = 500, end = 520, updatedAt = 1_460))
        b.db.syncStateDao.mark(bookB, annotations = true)
        val pushed = b.sync.syncNow()
        assertTrue(pushed is io.leafbook.core.common.AppResult.Success, "device B failed: $pushed")
        assertEquals(1, (pushed as io.leafbook.core.common.AppResult.Success).value.uploadedProgress)
        val remoteProgress = dav.files().filterKeys { it.endsWith(".progress.json") }.values.single().toString(Charsets.UTF_8)
        assertTrue(remoteProgress.contains("\"updatedAt\":1400"), remoteProgress)

        // A comes back later and picks up the further position and both marks.
        a.clock.value = 2_000
        val pulled = a.sync.syncNow()
        assertTrue(pulled is io.leafbook.core.common.AppResult.Success, "sync failed: $pulled")
        assertEquals(1, (pulled as io.leafbook.core.common.AppResult.Success).value.downloadedProgress, "outcome: ${pulled.value}")

        val progress = a.db.progressDao.get(bookA)!!
        assertEquals(6, progress.chapterIndex)
        assertEquals(50, progress.charOffset)
        val marks = a.db.highlightDao.getForBook(bookA)
        assertEquals(2, marks.size)
        assertEquals("这是我在平板山写的笔记", marks.first { it.text == "给岁月以文明" }.note)
    }

    @Test
    fun anOlderPositionDoesNotPushTheNewerOneBack() = runBlocking {
        // A reads to chapter 2 and has not synced yet.
        val a = device(savedAt = 1_000)
        val bookA = seedBook(a.db)
        a.db.progressDao.upsert(ProgressEntity(bookA, 2, 100, 0.4f, 900, false))
        a.db.syncStateDao.mark(bookA, progress = true)

        // B reads further and syncs first: the server holds the further position.
        val b = device()
        val bookB = seedBook(b.db)
        b.clock.value = 1_500
        b.db.progressDao.upsert(ProgressEntity(bookB, 6, 50, 0.8f, 1_400, false))
        b.db.syncStateDao.mark(bookB, progress = true)
        b.sync.syncNow()

        // A syncs now. Its own position is the older one, and it must not be sent: the newer
        // position on the server would be lost, and the other device would read it back.
        a.clock.value = 2_000
        val outcome = a.sync.syncNow()
        assertTrue(outcome is io.leafbook.core.common.AppResult.Success, "sync failed: $outcome")
        val value = (outcome as io.leafbook.core.common.AppResult.Success).value
        assertEquals(0, value.uploadedProgress, "the older position was sent to the server")
        assertEquals(1, value.downloadedProgress, "the newer position was not taken")

        val remote = dav.files().entries.first { it.key.endsWith(".progress.json") }.value.toString(Charsets.UTF_8)
        assertTrue(remote.contains("\"updatedAt\":1400"), remote)

        val progress = a.db.progressDao.get(bookA)!!
        assertEquals(6, progress.chapterIndex)
        assertEquals(50, progress.charOffset)
        assertEquals(1_400L, progress.updatedAt, "the moment of the newer position is kept")
        assertEquals(false, a.db.syncStateDao.get(bookA)?.progressDirty, "the older position is still waiting to be sent")
    }

    @Test
    fun aSyncThatCannotReachTheServerReportsWhyInsteadOfThrowing() = runBlocking {
        val device = device()
        seedBook(device.db)
        dav.stop()

        val result = device.sync.syncNow()

        assertTrue(result is io.leafbook.core.common.AppResult.Failure)
        assertTrue(result.message!!.isNotBlank())
    }

    @Test
    fun anUnconfiguredServerIsRefusedBeforeAnythingHappens() = runBlocking {
        val store = MemorySettingsStore(settings = AppSettings())
        val sync = SyncRepository(store, FakeDatabase().bookDao, FakeDatabase().progressDao, FakeDatabase().highlightDao, FakeDatabase().bookmarkDao, FakeDatabase().syncStateDao)

        val result = sync.syncNow()

        assertTrue(result is io.leafbook.core.common.AppResult.Failure)
        assertTrue(result.message!!.contains("服务器地址"))
    }

    @Test
    fun devicesThatAreInStepDoNotKeepUpdatingEachOther() = runBlocking {
        // A device that changed nothing writes nothing: there is nothing of its own to say.
        val quiet = device()
        repeat(2) {
            val outcome = (quiet.sync.syncNow() as io.leafbook.core.common.AppResult.Success).value
            assertTrue(!outcome.settingsPushed && !outcome.settingsPulled, "outcome: $outcome")
        }

        // Another device made a change; the quiet one takes it once and is then in step again.
        val changed = device(savedAt = 1_000, columns = 5)
        changed.sync.syncNow()
        val pulled = (quiet.sync.syncNow() as io.leafbook.core.common.AppResult.Success).value
        assertTrue(pulled.settingsPulled, "outcome: $pulled")
        assertEquals(5, quiet.settings.settings.first().gridColumns)

        val again = (quiet.sync.syncNow() as io.leafbook.core.common.AppResult.Success).value
        assertTrue(!again.settingsPushed && !again.settingsPulled, "outcome: $again")
        assertTrue(again.changedAnything.not(), "nothing was uploaded back: $again")
    }

    @Test
    fun aFileThatCouldNotBeWrittenSaysWhy() = runBlocking {
        val device = device(savedAt = 1_000)
        seedBook(device.db)
        dav.readOnly = true

        val outcome = (device.sync.syncNow() as io.leafbook.core.common.AppResult.Success).value

        assertTrue(outcome.errors.any { it.contains("settings.json") && it.contains("账号权限") }, "errors: ${outcome.errors}")
    }

    @Test
    fun aFileThatHasNotChangedIsNotReadAgain() = runBlocking {
        val a = device(savedAt = 1_000)
        val bookA = seedBook(a.db)
        a.db.progressDao.upsert(ProgressEntity(bookA, 2, 100, 0.4f, 900, false))
        a.db.syncStateDao.mark(bookA, progress = true)
        a.sync.syncNow()

        val b = device()
        seedBook(b.db)
        b.sync.syncNow()

        // The second time round nothing has changed on the server, and a reader's traffic is
        // not spent on reading the same files again.
        val reads = dav.requests("GET")
        b.sync.syncNow()
        assertEquals(reads, dav.requests("GET"), "a file that had not changed was read again")
    }

    @Test
    fun aServerThatSaysNothingAboutAFileIsReadAgainRatherThanTrusted() = runBlocking {
        // The server says neither when the file changed nor what it is called: a file can
        // change without changing its length - a reading position that moves from one page
        // to the next is often the same number of characters - so it is read again.
        dav.describesFiles = false
        val a = device(savedAt = 1_000)
        val bookA = seedBook(a.db)
        a.db.progressDao.upsert(ProgressEntity(bookA, 2, 100, 0.4f, 900, false))
        a.db.syncStateDao.mark(bookA, progress = true)
        a.sync.syncNow()

        val b = device()
        seedBook(b.db)
        b.sync.syncNow()

        val reads = dav.requests("GET")
        b.sync.syncNow()
        assertTrue(dav.requests("GET") > reads, "a file the server says nothing about was taken for unchanged")
    }

    @Test
    fun theSyncFolderIsMadeOnceAndNotAskedAboutAgain() = runBlocking {
        val device = device(savedAt = 1_000)
        seedBook(device.db)
        device.sync.syncNow()
        val made = dav.requests("MKCOL")
        assertTrue(made > 0, "the sync folder was never made")

        device.sync.syncNow()
        assertEquals(made, dav.requests("MKCOL"), "the sync folder was made again")
    }

    @Test
    fun aChangeThatArrivesWhileASyncIsRunningIsCarriedByTheNextOne() = runBlocking {
        val device = autoDevice()
        val book = seedBook(device.db)
        device.db.progressDao.upsert(ProgressEntity(book, 2, 100, 0.4f, 900, false))
        device.db.syncStateDao.mark(book, progress = true)

        // The write is slow, so the first sync is still at work when the reader has read on.
        dav.putDelayMillis = 400
        device.sync.scheduleSync(0)
        delay(700)
        device.db.progressDao.upsert(ProgressEntity(book, 9, 900, 0.9f, 1_200, false))
        device.db.syncStateDao.mark(book, progress = true)
        device.sync.scheduleSync(0)
        dav.putDelayMillis = 0

        val remote = waitForProgress("1200")
        assertTrue(remote.contains("\"updatedAt\":1200"), "the change that arrived during the sync was lost: $remote")
    }

    /** Waits for the position on the server to say [expected], and gives up after a while. */
    private suspend fun waitForProgress(expected: String): String {
        repeat(60) {
            val remote = dav.files().entries.firstOrNull { it.key.endsWith(".progress.json") }?.value
                ?.toString(Charsets.UTF_8).orEmpty()
            if (remote.contains("\"updatedAt\":$expected\"")) return remote
            delay(100)
        }
        return dav.files().entries.firstOrNull { it.key.endsWith(".progress.json") }?.value
            ?.toString(Charsets.UTF_8).orEmpty()
    }

    private fun highlight(
        bookId: Long,
        text: String,
        start: Int = 100,
        end: Int = 108,
        note: String = "",
        updatedAt: Long = 900,
    ) = HighlightEntity(
        bookId = bookId,
        chapterIndex = 2,
        startChar = start,
        endChar = end,
        text = text,
        note = note,
        color = "YELLOW",
        style = "BACKGROUND",
        createdAt = 800,
        updatedAt = updatedAt,
    )

    @Test
    fun theCompatibilityFormatWritesWhatOtherReadersUnderstand() = runBlocking {
        val device = device(savedAt = 1_000)
        seedBook(device.db)
        device.settings.updateWebDavConfig { it.copy(compatFormat = true) }

        val result = device.sync.syncNow()
        assertTrue(result is io.leafbook.core.common.AppResult.Success, "sync failed: $result")

        val files = decodedFiles()
        val metadata = files.entries.firstOrNull { it.key.endsWith("library/三体 - 刘慈欣.opf") }
        assertTrue(metadata != null, "the metadata of the book was not written: " + files.keys)
        val opf = metadata.value.toString(Charsets.UTF_8)
        assertTrue(opf.contains("<dc:title>三体</dc:title>"), opf)
        assertTrue(opf.contains("../books/" + HASH + ".epub"), opf)

        val catalog = files.entries.firstOrNull { it.key.endsWith("library/opds.xml") }
        assertTrue(catalog != null, "the catalog was not written: " + files.keys)
        val feed = catalog.value.toString(Charsets.UTF_8)
        assertTrue(feed.contains("<title>三体</title>"), feed)
        assertTrue(feed.contains("../books/" + HASH + ".epub"), feed)
    }

    @Test
    fun theProgressCarriesTheNamesOtherReadersGiveTheBook() = runBlocking {
        val device = device(savedAt = 1_000)
        val book = seedBook(device.db)
        device.db.progressDao.upsert(ProgressEntity(book, 2, 100, 0.4f, 900, false))
        device.db.syncStateDao.mark(book, progress = true)

        device.sync.syncNow()

        val progress = decodedFiles().entries.first { it.key.endsWith(".progress.json") }.value.toString(Charsets.UTF_8)
        assertTrue(progress.contains("\"documentIds\""), progress)
        assertTrue(progress.contains("\"displayFileName\""), progress)
    }

    @Test
    fun aBookPutAwayOnOneDeviceIsPutAwayOnTheOtherToo() = runBlocking {
        val a = device(savedAt = 1_000)
        val bookA = seedBook(a.db)
        a.clock.value = 2_000
        a.db.bookDao.setArchived(listOf(bookA), archived = true, archivedAt = 2_000)

        val pushed = a.sync.syncNow()
        assertTrue(pushed is io.leafbook.core.common.AppResult.Success, "device A failed: $pushed")
        assertEquals(1, (pushed as io.leafbook.core.common.AppResult.Success).value.archivedPushed)
        assertTrue(dav.files().keys.any { it.endsWith(".shelf.json") }, "the place of the book is sent")

        val b = device()
        val bookB = seedBook(b.db)
        val pulled = b.sync.syncNow()
        assertTrue(pulled is io.leafbook.core.common.AppResult.Success, "device B failed: $pulled")
        assertEquals(1, (pulled as io.leafbook.core.common.AppResult.Success).value.archivedPulled)

        val book = b.db.bookDao.getById(bookB)!!
        assertTrue(book.isArchived, "the book is in the box on this device too")
        assertEquals(2_000L, book.archivedAt, "the moment it was put away is the same one")
    }

    @Test
    fun aBookTakenOutOfTheBoxOnOneDeviceComesBackOnTheOther() = runBlocking {
        val a = device(savedAt = 1_000)
        val bookA = seedBook(a.db)
        a.clock.value = 2_000
        a.db.bookDao.setArchived(listOf(bookA), archived = true, archivedAt = 2_000)
        a.sync.syncNow()

        // The other device takes the book out of the box.
        val b = device()
        val bookB = seedBook(b.db)
        b.sync.syncNow()
        b.clock.value = 3_000
        b.db.bookDao.setArchived(listOf(bookB), archived = false, archivedAt = 3_000)
        b.sync.syncNow()

        // The first device hears about it, and the book is back on its shelf.
        a.clock.value = 4_000
        a.sync.syncNow()
        val book = a.db.bookDao.getById(bookA)!!
        assertFalse(book.isArchived, "the book is back on the shelf")
        assertEquals(3_000L, book.archivedAt, "the newer moment is the one that counts")
    }

    /** The files on the server, with the names they are really called by. */
    private fun decodedFiles(): Map<String, ByteArray> =
        dav.files().entries.associate { (path, bytes) ->
            java.net.URLDecoder.decode(path, "UTF-8") to bytes
        }

    private companion object {
        const val HASH = "a1b2c3d4e5f6"
    }
}
