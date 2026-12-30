package io.leafbook.core.data

import io.leafbook.core.common.time.AppClock
import io.leafbook.core.files.BookStorage
import io.leafbook.core.model.BookFormat
import io.leafbook.core.model.Chapter
import io.leafbook.core.model.ContentBlock
import io.leafbook.core.model.TocEntry
import io.leafbook.core.parser.InMemoryDocument
import io.leafbook.core.parser.ParseException
import io.leafbook.core.model.BookMetadata
import kotlinx.coroutines.runBlocking
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class BookImporterTest {
    private val root: File = Files.createTempDirectory("leafbook-import").toFile()
    private val storage = BookStorage(root).apply { prepare() }
    private val db = FakeDatabase()
    private val clock = AppClock { 1_700_000_000_000L }

    @AfterTest
    fun tearDown() {
        root.deleteRecursively()
    }

    private fun importer(opener: DocumentOpener = DocumentOpener { _, _ -> textDocument() }) =
        BookImporter(storage, db.bookDao, opener, clock)

    private fun source(name: String, bytes: ByteArray): ImportSource = object : ImportSource {
        override val name: String = name
        override val size: Long = bytes.size.toLong()
        override fun open(): InputStream = ByteArrayInputStream(bytes)
    }

    private fun textDocument(title: String = "测试书", cover: ByteArray? = null) = InMemoryDocument(
        metadata = BookMetadata(title = title, author = "某人", format = BookFormat.TXT, chapterCount = 1, cover = cover),
        chapters = listOf(Chapter(0, "第一章 开始", listOf(ContentBlock.TextBlock("正文第一段。"), ContentBlock.TextBlock("第二段。"))), ),
        toc = listOf(TocEntry("第一章 开始", 0)),
    )

    @Test
    fun aFileIsStoredHashedAndReadableAfterwards() = runBlocking {
        val bytes = "第一章 开始\n正文第一段。\n第二段。\n".toByteArray()

        val result = importer().import(source("测试书.txt", bytes))

        val imported = result as ImportResult.Imported
        val book = imported.book
        assertEquals("测试书", book.title)
        assertEquals("某人", book.author)
        assertEquals(BookFormat.TXT, book.format)
        assertEquals(bytes.size.toLong(), book.sizeBytes)
        assertEquals(1_700_000_000_000L, book.addedAt)
        assertEquals(1, book.chapterCount)
        assertTrue(book.totalChars > 0, "characters were counted while importing")
        assertEquals(bytes.toList(), File(book.filePath).readBytes().toList())
        assertEquals(book.hash, File(book.filePath).name.substringBefore('.'))
        assertEquals(1, db.books.size)
    }

    @Test
    fun theBookGetsItsCoverFromTheFile() = runBlocking {
        val png = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0, 0)

        val book = (importer(DocumentOpener { _, _ -> textDocument(cover = png) }).import(source("a.txt", "text\n".toByteArray())) as ImportResult.Imported).book

        assertNotNull(book.coverPath)
        assertTrue(File(book.coverPath!!).isFile)
        assertTrue(book.coverPath!!.endsWith(".png"))
    }

    @Test
    fun theSameContentTwiceIsOnlyStoredOnce() = runBlocking {
        val bookImporter = importer()
        val bytes = "第一章 开始\n正文。\n".toByteArray()

        val first = bookImporter.import(source("一.txt", bytes)) as ImportResult.Imported
        val second = bookImporter.import(source("另一个名字.txt", bytes))

        assertEquals(first.book.id, (second as ImportResult.Duplicate).book.id)
        assertEquals(1, db.books.size)
        assertEquals(1, File(root, "books").listFiles()?.size, "no second copy of the file")
    }

    @Test
    fun importingADeletedFileAgainPutsItBack() = runBlocking {
        val bookImporter = importer()
        val bytes = "第一章 开始\n正文。\n".toByteArray()
        val book = (bookImporter.import(source("一.txt", bytes)) as ImportResult.Imported).book
        File(book.filePath).delete()

        val again = bookImporter.import(source("一.txt", bytes))

        assertTrue(again is ImportResult.Duplicate)
        assertTrue(File(book.filePath).isFile, "the shelf entry's file is restored")
    }

    @Test
    fun anArchivedBookComesBackWhenItsFileIsImportedAgain() = runBlocking {
        val bookImporter = importer()
        val bytes = "第一章 开始\n正文。\n".toByteArray()
        val book = (bookImporter.import(source("一.txt", bytes)) as ImportResult.Imported).book
        db.books[book.id] = db.books.getValue(book.id).copy(isArchived = true)

        val again = bookImporter.import(source("一.txt", bytes)) as ImportResult.Duplicate

        assertTrue(!again.book.isArchived)
        assertTrue(!db.books.getValue(book.id).isArchived)
    }

    @Test
    fun bytesThatAreNotABookAreRefused() = runBlocking {
        val binary = ByteArray(256) { 0x01 }

        val result = importer().import(source("photo.bin", binary))

        assertEquals(ImportProblem.NotAnEbook, (result as ImportResult.Failed).problem)
        assertEquals("photo.bin", result.fileName)
        assertTrue(db.books.isEmpty())
        assertTrue(File(root, "books").listFiles().isNullOrEmpty(), "nothing was kept")
        assertTrue(File(root, "tmp").listFiles().isNullOrEmpty())
    }

    @Test
    fun aFormatThisBuildCannotReadIsNamed() = runBlocking {
        val pdf = "%PDF-1.7\nsome pdf body\n".toByteArray()

        val result = importer().import(source("paper.pdf", pdf))

        assertEquals(ImportProblem.Unsupported(BookFormat.PDF), (result as ImportResult.Failed).problem)
        assertTrue(db.books.isEmpty())
    }

    @Test
    fun aDamagedBookLeavesNothingBehind() = runBlocking {
        val failing = DocumentOpener { _, _ -> throw ParseException("This EPUB has no readable content") }

        val result = importer(failing).import(source("broken.epub", "not really a zip at all".toByteArray()))

        assertEquals(ImportProblem.Damaged("This EPUB has no readable content"), (result as ImportResult.Failed).problem)
        assertTrue(db.books.isEmpty())
        assertTrue(File(root, "books").listFiles().isNullOrEmpty())
        assertTrue(File(root, "tmp").listFiles().isNullOrEmpty())
    }

    @Test
    fun aFileThatCannotBeReadIsReportedWithItsReason() = runBlocking {
        val unreadable = object : ImportSource {
            override val name: String = "gone.epub"
            override val size: Long = 10
            override fun open(): InputStream = throw IOException("No such file")
        }

        val result = importer().import(unreadable)

        assertEquals(ImportProblem.Unreadable("No such file"), (result as ImportResult.Failed).problem)
        assertTrue(db.books.isEmpty())
    }

    @Test
    fun aNameWithNoTitleFallsBackToTheFileName() = runBlocking {
        val book = (importer(DocumentOpener { _, _ -> textDocument(title = "") }).import(source("无名之书.txt", "正文。\n".toByteArray())) as ImportResult.Imported).book

        assertEquals("无名之书", book.title)
    }

    @Test
    fun theStoredFileKeepsTheSuffixTheUserSaw() = runBlocking {
        // A file that says it is a text file but is called .md: the suffix is part of what the user sees.
        val book = (importer().import(source("笔记.md", "正文。\n".toByteArray())) as ImportResult.Imported).book

        assertTrue(book.filePath.endsWith(".md"))
    }

    @Test
    fun batchImportsReportEveryStepAndSurviveFailures() = runBlocking {
        val bookImporter = importer()
        val sources = listOf(
            source("一.txt", "第一本\n".toByteArray()),
            source("坏.bin", ByteArray(64) { 0x02 }),
            source("二.txt", "第二本\n".toByteArray()),
            source("一.txt", "第一本\n".toByteArray()),
        )

        val steps = mutableListOf<ImportBatchProgress>()
        bookImporter.importAll(sources).collect { steps += it }

        assertEquals(5, steps.size)
        assertEquals(ImportBatchProgress(4, 0), steps.first())
        val last = steps.last()
        assertEquals(4, last.done)
        assertEquals(2, last.imported)
        assertEquals(1, last.duplicates)
        assertEquals(1, last.failed)
        assertTrue(last.isComplete)
        assertEquals(2, db.books.size)
        assertEquals(1, last.failures.size)
        assertEquals(ImportProblem.NotAnEbook, last.failures.single().problem)
    }

    @Test
    fun aFileTooBigForTheLimitIsRefusedBeforeItIsOpened() = runBlocking {
        val huge = object : ImportSource {
            override val name: String = "huge.txt"
            override val size: Long = BookImporter.MAX_BOOK_BYTES + 1
            override fun open(): InputStream = object : InputStream() {
                private var remaining = BookImporter.MAX_BOOK_BYTES + 2
                override fun read(): Int = if (remaining-- > 0) 'a'.code else -1
                override fun read(b: ByteArray, off: Int, len: Int): Int {
                    if (remaining <= 0) return -1
                    val count = minOf(len.toLong(), remaining).toInt()
                    java.util.Arrays.fill(b, off, off + count, 'a'.code.toByte())
                    remaining -= count
                    return count
                }
            }
        }

        val result = importer().import(huge)

        assertEquals(ImportProblem.TooLarge, (result as ImportResult.Failed).problem)
        assertTrue(File(root, "books").listFiles().isNullOrEmpty())
        assertTrue(File(root, "tmp").listFiles().isNullOrEmpty())
    }

    @Test
    fun aRealEpubIsImportedEndToEnd() = runBlocking {
        val bytes = epubBytes()
        val result = importer(DocumentOpener.Default).import(source("book.epub", bytes))
        assertTrue(result is ImportResult.Imported, "import failed: ${(result as? ImportResult.Failed)?.problem}")
        val book = (result as ImportResult.Imported).book
        assertEquals(BookFormat.EPUB, book.format)
        assertEquals(1, book.chapterCount)
    }

    private fun epubBytes(): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            fun add(path: String, text: String) {
                zip.putNextEntry(ZipEntry(path))
                zip.write(text.toByteArray())
                zip.closeEntry()
            }
            add("META-INF/container.xml", """<?xml version="1.0"?><container version="1.0"><rootfiles><rootfile full-path="OPS/content.opf" media-type="application/oebps-package+xml"/></rootfiles></container>""")
            add("OPS/content.opf", """<?xml version="1.0"?><package xmlns="http://www.idpf.org/2007/opf" version="3.0"><metadata xmlns:dc="http://purl.org/dc/elements/1.1/"><dc:title>测试EPUB</dc:title></metadata><manifest><item id="c1" href="ch1.xhtml" media-type="application/xhtml+xml"/></manifest><spine><itemref idref="c1"/></spine></package>""")
            add("OPS/ch1.xhtml", "<html><body><p>正文。</p></body></html>")
        }
        return out.toByteArray()
    }

    @Test
    fun suffixesAreKeptOnlyWhenTheyArePlain() {
        assertEquals(".epub", BookImporter.suffixOf("a.EPUB".lowercase()))
        assertEquals("", BookImporter.suffixOf("noext"))
        assertEquals("", BookImporter.suffixOf(".hidden"))
        assertEquals("", BookImporter.suffixOf("weird.<script>"))
        assertEquals(".epub", BookImporter.storedSuffix("book.epub", BookFormat.EPUB))
        assertEquals(".epub3", BookImporter.storedSuffix("book.epub3", BookFormat.EPUB))
        assertEquals(".txt", BookImporter.storedSuffix("book", BookFormat.TXT))
    }
}

class ImportSourceTest {
    @Test
    fun aFileSourceReportsWhatTheFileSays() {
        val file = Files.createTempFile("leafbook", ".txt").toFile().apply { writeText("hello") }
        try {
            val source = FileImportSource(file)
            assertEquals(file.name, source.name)
            assertEquals(5L, source.size)
            assertEquals("hello", source.open().use { it.readBytes().toString(Charsets.UTF_8) })
        } finally {
            file.delete()
        }
    }
}
