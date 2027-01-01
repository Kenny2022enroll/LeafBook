package io.leafbook.core.data

import io.leafbook.core.common.time.AppClock
import io.leafbook.core.files.BookStorage
import io.leafbook.core.model.Book
import io.leafbook.core.model.BookFormat
import io.leafbook.core.model.BookMetadata
import io.leafbook.core.model.Chapter
import io.leafbook.core.model.ContentBlock
import io.leafbook.core.model.Highlight
import io.leafbook.core.model.HighlightColor
import io.leafbook.core.parser.InMemoryDocument
import io.leafbook.core.sync.AnnotationsDocument
import io.leafbook.core.sync.ProgressDocument
import kotlinx.coroutines.runBlocking
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.File
import java.io.InputStream
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The phone's own shelf, served to the network: what a browser sees, and what the browser
 * leaves behind on the phone.
 */
class PhoneBookSourceTest {
    private val root: File = Files.createTempDirectory("leafbook-phone-source").toFile()
    private val storage = BookStorage(root).apply { prepare() }
    private val db = FakeDatabase()
    private val clock = AppClock { 1_700_000_000_000L }

    @AfterTest
    fun tearDown() {
        root.deleteRecursively()
    }

    private fun document() = InMemoryDocument(
        metadata = BookMetadata(title = "书", format = BookFormat.TXT, chapterCount = 1),
        chapters = listOf(Chapter(0, "第1章", listOf(ContentBlock.TextBlock("正文第一段。")))),
        toc = emptyList(),
    )

    private val importer = BookImporter(storage, db.bookDao, DocumentOpener { _, _ -> document() }, clock)

    private val source = PhoneBookSource(
        books = BookRepository(db.bookDao, db.progressDao, db.groupDao, importer, storage, clock),
        reader = ReaderRepository(
            bookDao = db.bookDao,
            progressDao = db.progressDao,
            readingLogDao = db.readingLogDao,
            syncStateDao = db.syncStateDao,
            storage = storage,
            clock = clock,
        ),
        annotations = AnnotationRepository(db.highlightDao, db.bookmarkDao, db.syncStateDao, clock),
        storage = storage,
    )

    /** Puts a real file on the shelf and returns it, the way the importer would. */
    private suspend fun shelfBook(content: String = "第一章\n正文。\n", name: String = "书.txt"): Book {
        val from = object : ImportSource {
            override val name: String = name
            override val size: Long = content.toByteArray().size.toLong()
            override fun open(): InputStream = ByteArrayInputStream(content.toByteArray())
        }
        return (importer.import(from) as ImportResult.Imported).book
    }

    @Test
    fun `the shelf is the one on the phone`() = runBlocking {
        val book = shelfBook()

        val books = source.books()

        assertEquals(1, books.size)
        assertEquals(book.hash, books[0].hash)
        assertEquals(book.title, books[0].title)
    }

    @Test
    fun `a book in the box is not served`() = runBlocking {
        val book = shelfBook()
        db.bookDao.setArchived(listOf(book.id), archived = true, archivedAt = 1L)

        assertTrue(source.books().isEmpty(), "归档箱里的书不摆在网页版的书架上")
    }

    @Test
    fun `the reading position of the browser lands on the phone`() = runBlocking {
        val book = shelfBook()

        source.writeProgress(
            book.hash,
            ProgressDocument(
                bookHash = book.hash,
                chapterIndex = 2,
                charOffset = 120,
                percent = 0.4f,
                updatedAt = clock.now(),
            ),
        )

        val progress = db.progressDao.get(book.id)
        assertEquals(2, progress?.chapterIndex)
        assertEquals(120, progress?.charOffset)
        assertEquals(0.4f, progress?.percent)
        assertEquals(true, db.syncStateDao.get(book.id)?.progressDirty)
        assertEquals(clock.now(), progress?.updatedAt, "记下的时刻就是位置被报告的时刻")
    }

    @Test
    fun `the marks of the browser land on the phone`() = runBlocking {
        val book = shelfBook()
        val highlight = Highlight(
            id = 0,
            bookId = book.id,
            chapterIndex = 0,
            startChar = 2,
            endChar = 6,
            text = "正文第一段",
            color = HighlightColor.GREEN,
            createdAt = 10,
            updatedAt = 10,
        )

        source.writeMarks(
            book.hash,
            AnnotationsDocument(updatedAt = 10, bookHash = book.hash, highlights = listOf(highlight)),
        )

        val stored = db.highlightDao.getForBook(book.id)
        assertEquals(1, stored.size)
        assertEquals("正文第一段", stored[0].text)
        assertEquals("GREEN", stored[0].color)
        assertEquals(true, db.syncStateDao.get(book.id)?.annotationsDirty)

        // The browser took the mark away again: the phone has to forget it too.
        source.writeMarks(
            book.hash,
            AnnotationsDocument(updatedAt = 20, bookHash = book.hash, highlights = emptyList()),
        )

        assertTrue(db.highlightDao.getForBook(book.id).isEmpty(), "划线没了，手机上也不能留着")
    }
}