package io.leafbook.core.parser.epub

import io.leafbook.core.model.TocEntry
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * A book with many chapters.
 *
 * The table of contents of such a book is read once and not once per chapter: a book with
 * a thousand chapters and a thousand entries would otherwise be read a million times over, which
 * is the slowest part of opening a big book by far.
 */
class EpubBigBookTest {
    private fun bigEpub(chapters: Int): File {
        val file = File.createTempFile("leafbook-big-", ".epub")
        ZipOutputStream(FileOutputStream(file)).use { zip ->
            fun put(path: String, text: String) {
                zip.putNextEntry(ZipEntry(path))
                zip.write(text.toByteArray())
                zip.closeEntry()
            }
            put("mimetype", "application/epub+zip")
            put("META-INF/container.xml", "<?xml version=\"1.0\"?><container version=\"1.0\" xmlns=\"urn:oasis:names:tc:opendocument:xmlns:container\"><rootfiles><rootfile full-path=\"OEBPS/content.opf\" media-type=\"application/oebps-package+xml\"/></rootfiles></container>")
            val manifest = (0 until chapters).joinToString("") {
                "<item id=\"c" + it + "\" href=\"text/ch" + it + ".xhtml\" media-type=\"application/xhtml+xml\"/>"
            }
            val spine = (0 until chapters).joinToString("") { "<itemref idref=\"c" + it + "\"/>" }
            put("OEBPS/content.opf", "<?xml version=\"1.0\"?><package xmlns=\"http://www.idpf.org/2007/opf\" version=\"3.0\" unique-identifier=\"uid\"><metadata xmlns:dc=\"http://purl.org/dc/elements/1.1/\"><dc:identifier id=\"uid\">x</dc:identifier><dc:title>Big</dc:title></metadata><manifest><item id=\"nav\" href=\"nav.xhtml\" media-type=\"application/xhtml+xml\" properties=\"nav\"/>" + manifest + "</manifest><spine>" + spine + "</spine></package>")
            val nav = (0 until chapters).joinToString("") {
                "<li><a href=\"text/ch" + it + ".xhtml\">Chapter " + (it + 1) + "</a></li>"
            }
            put("OEBPS/nav.xhtml", "<?xml version=\"1.0\"?><html xmlns=\"http://www.w3.org/1999/xhtml\" xmlns:epub=\"http://www.idpf.org/2007/ops\"><body><nav epub:type=\"toc\"><ol>" + nav + "</ol></nav></body></html>")
            (0 until chapters).forEach {
                put("OEBPS/text/ch" + it + ".xhtml", "<?xml version=\"1.0\"?><html xmlns=\"http://www.w3.org/1999/xhtml\"><body><h1>Chapter " + (it + 1) + "</h1><p>body</p></body></html>")
            }
        }
        return file
    }

    /** What the old way of naming the chapters did: the whole table of contents, per chapter. */
    private fun titlesTheOldWay(chapterCount: Int, toc: List<TocEntry>): List<String> =
        List(chapterCount) { index ->
            val fromToc = toc.filter { it.chapterIndex == index }.minByOrNull { it.level }?.title
            if (!fromToc.isNullOrBlank()) fromToc else "ch" + index
        }

    @Test
    fun everyChapterOfABigBookIsNamedTheSameWayAsBefore() {
        val chapters = 400
        val file = bigEpub(chapters)
        try {
            EpubDocument(file).use { document ->
                assertEquals(chapters, document.chapterCount)
                assertEquals(titlesTheOldWay(chapters, document.toc), document.chapterTitles)
                assertEquals("Chapter 1", document.chapterTitles.first())
                assertEquals("Chapter " + chapters, document.chapterTitles.last())
            }
        } finally {
            file.delete()
        }
    }
}