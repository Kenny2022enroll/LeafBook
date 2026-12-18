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
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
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

    private companion object {
        const val HASH = "a1b2c3d4e5f6"
    }
}
