package io.leafbook.core.parser

import io.leafbook.core.model.BookFormat
import io.leafbook.core.parser.epub.EpubDocument
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNull

class BookDocumentFactoryTest {
    /** Files carry their real names here, because the name is the second hint after the content. */
    private val directory: File = Files.createTempDirectory("leafbook-test").toFile()
    private val novel = "第一章 起\n正文内容。\n第二章 落\n更多内容。\n"
    private val picture = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte())

    private val docx = zip(
        "word/document.xml" to (
            "<?xml version=\"1.0\"?><w:document xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\">" +
                "<w:body><w:p><w:pPr><w:pStyle w:val=\"Heading1\"/></w:pPr><w:r><w:t>第一章</w:t></w:r></w:p>" +
                "<w:p><w:r><w:t>正文。</w:t></w:r></w:p></w:body></w:document>"
            ).toByteArray(),
        "docProps/core.xml" to (
            "<?xml version=\"1.0\"?><cp:coreProperties xmlns:dc=\"http://purl.org/dc/elements/1.1/\">" +
                "<dc:title>Word 书</dc:title><dc:creator>作者</dc:creator></cp:coreProperties>"
            ).toByteArray(),
    )

    @AfterTest
    fun deleteTempFiles() {
        directory.deleteRecursively()
    }

    private fun file(name: String, bytes: ByteArray): File = File(directory, name).apply { writeBytes(bytes) }

    private fun zip(vararg entries: Pair<String, ByteArray>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            for ((path, bytes) in entries) {
                zip.putNextEntry(ZipEntry(path))
                zip.write(bytes)
                zip.closeEntry()
            }
        }
        return out.toByteArray()
    }

    private fun detect(name: String, bytes: ByteArray, hint: BookFormat? = null): BookFormat? =
        BookDocumentFactory.detect(file(name, bytes), hint)

    @Test
    fun contentDecidesWhenTheNameIsWrong() {
        val epub = zip("META-INF/container.xml" to "<container/>".toByteArray())
        assertEquals(BookFormat.EPUB, detect("book.epub", epub))
        assertEquals(BookFormat.EPUB, detect("book.txt", epub))
        assertEquals(BookFormat.EPUB, detect("book.pdf", epub))

        assertEquals(BookFormat.TXT, detect("novel.txt", novel.toByteArray()))
        assertEquals(BookFormat.TXT, detect("novel.epub", novel.toByteArray()))
        assertEquals(BookFormat.TXT, detect("novel.txt", "\uFEFF$novel".toByteArray(Charsets.UTF_16LE)))
        assertEquals(BookFormat.TXT, detect("novel.txt", "\uFEFF$novel".toByteArray(Charsets.UTF_16BE)))
        assertEquals(BookFormat.TXT, detect("novel.txt", "\uFEFF$novel".toByteArray()))
        assertEquals(BookFormat.MARKDOWN, detect("notes.md", novel.toByteArray()))
        assertEquals(BookFormat.MARKDOWN, detect("notes.txt", novel.toByteArray(), hint = BookFormat.MARKDOWN))
        val page = "<!DOCTYPE html><html><head><title>网页</title></head><body><p>正文</p></body></html>"
        assertEquals(BookFormat.HTML, detect("page.bin", page.toByteArray()))
        assertEquals(BookFormat.HTML, detect("page.htm", "正文".toByteArray()))

        assertEquals(BookFormat.PDF, detect("book.txt", "%PDF-1.7\n% fake".toByteArray()))
        val mobi = ByteArray(200).also { "BOOKMOBI".toByteArray().copyInto(it, 60) }
        assertEquals(BookFormat.MOBI, detect("book.txt", mobi))
        assertEquals(
            BookFormat.FB2,
            detect("book.zip", "<?xml version=\"1.0\"?><FictionBook><body/></FictionBook>".toByteArray()),
        )
    }

    @Test
    fun zipsAreSortedByWhatTheyContain() {
        assertEquals(BookFormat.EPUB, detect("book.epub", zip("META-INF/container.xml" to "<c/>".toByteArray())))
        assertEquals(BookFormat.EPUB, detect("book.zip", zip("OEBPS/content.opf" to "<package/>".toByteArray(), "a.txt" to "x".toByteArray())))
        assertEquals(
            BookFormat.EPUB,
            detect("book.zip", zip("mimetype" to "application/epub+zip".toByteArray(), "a.txt" to "x".toByteArray())),
        )
        assertEquals(BookFormat.DOCX, detect("book.docx", docx))
        assertEquals(BookFormat.CBZ, detect("comic.cbz", zip("001.jpg" to picture, "002.png" to picture)))
        assertEquals(BookFormat.CBZ, detect("comic.cbz", zip("001.jpg" to picture, "note.txt" to "x".toByteArray())))
        val fictionBook = zip("novel.fb2" to "<FictionBook><body/></FictionBook>".toByteArray())
        assertEquals(BookFormat.FB2, detect("novel.fb2.zip", fictionBook))
        assertEquals(BookFormat.FB2, detect("novel.zip", fictionBook))
        // A zip named like an EPUB is handed to the EPUB reader, which explains what is wrong with it.
        assertEquals(BookFormat.EPUB, detect("book.epub", zip("a.txt" to "x".toByteArray())))
    }

    @Test
    fun filesThatAreNoBookAreNotDetected() {
        assertNull(detect("data.bin", ByteArray(4096) { 7 }))
        assertNull(detect("empty.txt", ByteArray(0)))
        assertNull(detect("archive.zip", zip("a.txt" to "x".toByteArray())))
        assertNull(detect("readme", zip("__MACOSX/x.opf" to "x".toByteArray())))
    }

    @Test
    fun filesOpenWithTheirDetectedFormat() {
        BookDocumentFactory.open(file("novel.epub", novel.toByteArray())).use { document ->
            assertEquals(BookFormat.TXT, document.metadata.format)
            assertEquals("novel", document.metadata.title)
            assertEquals(listOf("第一章 起", "第二章 落"), document.chapterTitles)
        }
        for (charset in listOf(Charsets.UTF_16LE, Charsets.UTF_16BE)) {
            BookDocumentFactory.open(file("novel.txt", "\uFEFF$novel".toByteArray(charset))).use { document ->
                assertEquals(listOf("第一章 起", "第二章 落"), document.chapterTitles)
            }
        }

        val fictionBook = "<?xml version=\"1.0\"?><FictionBook><body><section><title><p>一</p></title><p>正文。</p></section></body></FictionBook>"
        BookDocumentFactory.open(file("novel.fb2.zip", zip("novel.fb2" to fictionBook.toByteArray()))).use { document ->
            assertEquals(BookFormat.FB2, document.metadata.format)
            assertEquals("novel", document.metadata.title)
            assertEquals(listOf("一"), document.chapterTitles)
        }

        BookDocumentFactory.open(file("notes.md", "# 标题\n\n## 一\n\n内容。\n\n## 二\n\n内容二。\n".toByteArray())).use { document ->
            assertEquals(BookFormat.MARKDOWN, document.metadata.format)
            assertEquals(listOf("标题", "一", "二"), document.chapterTitles)
        }

        BookDocumentFactory.open(file("page.html", "<html><head><title>网页书</title></head><body><h1>第一章</h1><p>正文。</p></body></html>".toByteArray())).use { document ->
            assertEquals(BookFormat.HTML, document.metadata.format)
            assertEquals("网页书", document.metadata.title)
            assertEquals(listOf("网页书"), document.chapterTitles)
        }

        val docx = zip(
            "word/document.xml" to (
                "<?xml version=\"1.0\"?><w:document xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\">" +
                    "<w:body><w:p><w:pPr><w:pStyle w:val=\"Heading1\"/></w:pPr><w:r><w:t>第一章</w:t></w:r></w:p>" +
                    "<w:p><w:r><w:t>正文。</w:t></w:r></w:p></w:body></w:document>"
                ).toByteArray(),
            "docProps/core.xml" to (
                "<?xml version=\"1.0\"?><cp:coreProperties xmlns:dc=\"http://purl.org/dc/elements/1.1/\">" +
                    "<dc:title>Word 书</dc:title><dc:creator>作者</dc:creator></cp:coreProperties>"
                ).toByteArray(),
        )
        BookDocumentFactory.open(file("book.docx", docx)).use { document ->
            assertEquals(BookFormat.DOCX, document.metadata.format)
            assertEquals("Word 书", document.metadata.title)
            assertEquals("作者", document.metadata.author)
            assertEquals(listOf("第一章"), document.chapterTitles)
        }

        val epub = zip(
            "META-INF/container.xml" to """<container><rootfiles><rootfile full-path="content.opf"/></rootfiles></container>""".toByteArray(),
            "content.opf" to (
                "<package xmlns=\"http://www.idpf.org/2007/opf\" version=\"3.0\" xmlns:dc=\"http://purl.org/dc/elements/1.1/\">" +
                    "<metadata><dc:identifier id=\"i\">x</dc:identifier><dc:title>Zip book</dc:title></metadata>" +
                    "<manifest><item id=\"a\" href=\"a.xhtml\" media-type=\"application/xhtml+xml\"/></manifest>" +
                    "<spine><itemref idref=\"a\"/></spine></package>"
                ).toByteArray(),
            "a.xhtml" to "<html><body><p>Hello.</p></body></html>".toByteArray(),
        )
        BookDocumentFactory.open(file("book.epub", epub)).use { document ->
            assertIs<EpubDocument>(document)
            assertEquals("Zip book", document.metadata.title)
            assertEquals(listOf("a"), document.chapterTitles)
        }
    }

    @Test
    fun unreadableFilesExplainWhy() {
        fun failureOf(file: File): String = assertFailsWith<ParseException>(block = { BookDocumentFactory.open(file) }).message ?: ""

        assertEquals("This file format is not supported yet", failureOf(file("book.pdf", "%PDF-1.7".toByteArray())))
        assertEquals("This file is not a supported e-book", failureOf(file("data.bin", ByteArray(4096) { 7 })))
        assertEquals(
            "This file is not an EPUB: META-INF/container.xml is missing",
            failureOf(file("broken.epub", zip("a.txt" to "x".toByteArray()))),
        )
        assertEquals(
            setOf(BookFormat.EPUB, BookFormat.TXT, BookFormat.FB2, BookFormat.MARKDOWN, BookFormat.HTML, BookFormat.DOCX, BookFormat.CBZ),
            BookDocumentFactory.supportedFormats,
        )
    }
}
