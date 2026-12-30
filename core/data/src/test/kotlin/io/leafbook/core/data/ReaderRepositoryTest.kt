package io.leafbook.core.data

import io.leafbook.core.common.time.AppClock
import io.leafbook.core.files.BookStorage
import io.leafbook.core.model.Book
import io.leafbook.core.model.BookFormat
import io.leafbook.core.model.BookMetadata
import io.leafbook.core.model.Chapter
import io.leafbook.core.model.ContentBlock
import io.leafbook.core.model.TocEntry
import io.leafbook.core.parser.InMemoryDocument
import io.leafbook.core.parser.ParseException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import java.io.ByteArrayInputStream
import java.io.File
import java.io.InputStream
import java.nio.file.Files
import java.time.ZoneOffset
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ReaderRepositoryTest {
    private val root: File = Files.createTempDirectory("leafbook-reader").toFile()
    private val storage = BookStorage(root).apply { prepare() }
    private val db = FakeDatabase()
    private val clock = AppClock { 1_700_000_000_000L }

    @AfterTest
    fun tearDown() {
        root.deleteRecursively()
    }

    private fun document() = InMemoryDocument(
        metadata = BookMetadata(title = "书", format = BookFormat.TXT, chapterCount = 3),
        chapters = List(3) { index -> Chapter(index, "第${index + 1}章", listOf(ContentBlock.TextBlock("x".repeat(100 * (index + 1))))) },
        toc = listOf(TocEntry("第1章", 0)),
    )

    private fun repository(
        opener: DocumentOpener = DocumentOpener { _, _ -> document() },
        prewarmer: BookPrewarmer = BookPrewarmer(),
    ) = ReaderRepository(
        bookDao = db.bookDao,
        progressDao = db.progressDao,
        readingLogDao = db.readingLogDao,
        syncStateDao = db.syncStateDao,
        storage = storage,
        opener = opener,
        clock = clock,
        zone = { ZoneOffset.UTC },
        prewarmer = prewarmer,
    )

    /** Puts a real file on the shelf and returns its id, the way the importer would. */
    private suspend fun shelfBook(content: String = "第一章\n正文。\n"): Book {
        val source = object : ImportSource {
            override val name: String = "书.txt"
            override val size: Long = content.toByteArray().size.toLong()
            override fun open(): InputStream = ByteArrayInputStream(content.toByteArray())
        }
        val importer = BookImporter(storage, db.bookDao, DocumentOpener { _, _ -> document() }, clock)
        return (importer.import(source) as ImportResult.Imported).book
    }

    @Test
    fun openingAFreshBookStartsAtTheBeginningAndTouchesTheShelf() = runBlocking {
        val book = shelfBook()

        val opened = repository().open(book.id)

        val session = (opened as OpenBookResult.Opened).session
        assertEquals(0, session.startLocation.chapterIndex)
        assertEquals(0, session.startLocation.charOffset)
        assertEquals(3, session.document.chapterCount)
        assertEquals(clock.now(), db.books.getValue(book.id).lastReadAt)
        session.close()
    }

    @Test
    fun thePositionIsWhereTheReaderLeftIt() = runBlocking {
        val book = shelfBook()
        run {
            val session = (repository().open(book.id) as OpenBookResult.Opened).session
            session.moveTo(2, 30)
            session.finish()
        }

        val session = (repository().open(book.id) as OpenBookResult.Opened).session

        assertEquals(2, session.startLocation.chapterIndex)
        assertEquals(30, session.startLocation.charOffset)
        session.close()
    }

    @Test
    fun aFinishedBookOpensAtItsBeginningAgain() = runBlocking {
        val book = shelfBook()
        val repository = repository()
        run {
            val session = (repository.open(book.id) as OpenBookResult.Opened).session
            session.moveTo(2, 300, atEnd = true)
            session.finish()
        }
        assertTrue(db.progress.getValue(book.id).isFinished)

        val session = (repository.open(book.id) as OpenBookResult.Opened).session

        assertEquals(0, session.startLocation.charOffset)
        session.close()
    }

    @Test
    fun readingIsRecordedPerDayAndMarkedForSync() = runBlocking {
        val book = shelfBook()
        val session = (repository().open(book.id) as OpenBookResult.Opened).session

        session.moveTo(1, 10)
        session.addReadingTime(120_000)
        session.finish()

        val logs = db.readingLogDao.getForBook(book.id)
        assertEquals(1, logs.size)
        assertEquals(120_000, logs.single().durationMillis)
        assertTrue(logs.single().charsRead > 0)
        // 2023-11-14 in UTC.
        assertEquals(StatsMath.dayOf(1_700_000_000_000L, ZoneOffset.UTC), logs.single().dayEpoch)
        assertTrue(db.syncStates.getValue(book.id).progressDirty)
        assertEquals(1_700_000_000_000L, db.books.getValue(book.id).lastReadAt)
    }

    @Test
    fun restartingPutsTheBookBackAtItsBeginning() = runBlocking {
        val book = shelfBook()
        db.progress[book.id] = io.leafbook.core.database.entity.ProgressEntity(book.id, 2, 10, 0.9f, 1, false)

        repository().restart(book.id)

        assertNull(db.progress[book.id])
        assertTrue(db.syncStates.getValue(book.id).progressDirty)
    }

    @Test
    fun markingABookFinishedUsesTheLastPositionWhenItIsKnown() = runBlocking {
        val book = shelfBook()
        db.progress[book.id] = io.leafbook.core.database.entity.ProgressEntity(book.id, 1, 50, 0.4f, 1, false)

        repository().markFinished(book.id)

        val progress = db.progress.getValue(book.id)
        assertTrue(progress.isFinished)
        assertEquals(1f, progress.percent)
        assertEquals(1, progress.chapterIndex)
    }

    /**
     * A book that was prepared in the background is not parsed again when it is opened: the
     * reader is let into a book that is already there.
     */
    @Test
    fun aBookThatWasPreparedIsNotParsedAgain() = runBlocking {
        val book = shelfBook()
        var parses = 0
        val prewarmer = BookPrewarmer(scope = CoroutineScope(UnconfinedTestDispatcher() + SupervisorJob()))
        val repository = repository(DocumentOpener { _, _ -> parses++; document() }, prewarmer)

        repository.prewarm(book.id)
        val session = (repository.open(book.id) as OpenBookResult.Opened).session

        assertEquals(1, parses, "the book was parsed again although it had been prepared")
        session.close()
    }

    @Test
    fun aBookWhoseFileIsGoneIsReportedAsMissing() = runBlocking {
        val book = shelfBook()
        File(book.filePath).delete()

        assertEquals(OpenBookResult.FileMissing, repository().open(book.id))
    }

    @Test
    fun aFileThatCannotBeParsedIsReportedAsUnreadable() = runBlocking {
        val book = shelfBook()

        val opened = repository(DocumentOpener { _, _ -> throw ParseException("broken") }).open(book.id)

        assertEquals(OpenBookResult.Unreadable("broken"), opened)
    }

    @Test
    fun aBookThatIsNotOnTheShelfIsNotFound() = runBlocking {
        assertEquals(OpenBookResult.NotFound, repository().open(999))
    }

    @Test
    fun progressCanBeObservedWhileTheBookIsRead() = runBlocking {
        val book = shelfBook()
        val repository = repository()
        val observed = mutableListOf<io.leafbook.core.model.ReadingProgress?>()
        val job = launch(Dispatchers.Unconfined) { repository.observeProgress(book.id).collect { observed += it } }
        try {
            val session = (repository.open(book.id) as OpenBookResult.Opened).session
            session.moveTo(1, 10)
            session.finish()
        } finally {
            job.cancel()
        }
        assertNotNull(observed.last())
        assertEquals(1, observed.last()!!.chapterIndex)
        assertFalse(observed.last()!!.isFinished)
    }
}
