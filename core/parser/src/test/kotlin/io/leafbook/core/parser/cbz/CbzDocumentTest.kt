package io.leafbook.core.parser.cbz

import io.leafbook.core.model.BookFormat
import io.leafbook.core.model.ContentBlock
import io.leafbook.core.model.SearchResult
import io.leafbook.core.parser.BookDocumentFactory
import io.leafbook.core.parser.DocumentSearch
import io.leafbook.core.parser.ParseException
import kotlinx.coroutines.runBlocking
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class CbzDocumentTest {
    private val directory: File = Files.createTempDirectory("leafbook-cbz").toFile()

    @AfterTest
    fun tearDown() {
        directory.deleteRecursively()
    }

    private fun png(seed: Int): ByteArray = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, seed.toByte())

    private fun zip(name: String = "comic.cbz", vararg entries: Pair<String, ByteArray>): File {
        val file = File(directory, name)
        ZipOutputStream(file.outputStream()).use { zip ->
            entries.forEach { (path, bytes) ->
                zip.putNextEntry(ZipEntry(path))
                zip.write(bytes)
                zip.closeEntry()
            }
        }
        return file
    }

    private fun comic() = zip(
        entries = arrayOf(
            "comic/page10.png" to png(10),
            "__MACOSX/._page1.png" to byteArrayOf(1, 2, 3),
            "comic/page2.png" to png(2),
            "notes.txt" to "not a page".toByteArray(),
            "comic/page1.png" to png(1),
        ),
    )

    @Test
    fun pagesAreReadInNumericalOrder() = runBlocking {
        CbzDocument(comic(), "漫画").use { document ->
            assertEquals(listOf("page1", "page2", "page10"), document.chapterTitles)
            assertEquals(3, document.chapterCount)
            assertEquals(BookFormat.CBZ, document.metadata.format)
            assertEquals("漫画", document.metadata.title)
            assertEquals(listOf("page1", "page2", "page10"), document.toc.map { it.title })

            val second = document.loadChapter(1)
            val image = second.blocks.single()
            assertIs<ContentBlock.ImageBlock>(image)
            assertEquals("comic/page2.png", image.source)
            assertEquals("page2", second.title)
            // A page has no text, so positions inside it are meaningless but valid.
            assertEquals(0, second.charCount)
        }
    }

    @Test
    fun aPageCanBeOpenedAsAnImageStream() {
        CbzDocument(comic()).use { document ->
            val bytes = document.openImage("comic/page10.png")!!.use { it.readBytes() }
            assertEquals(png(10).toList(), bytes.toList())
            assertEquals(null, document.openImage("comic/missing.png"))
        }
    }

    @Test
    fun theFirstPageBecomesTheCover() {
        CbzDocument(comic()).use { document ->
            assertNotNull(document.metadata.cover)
            assertEquals(png(1).toList(), document.metadata.cover!!.toList())
        }
    }

    @Test
    fun aDirectoryEntryIsNotAPageAndHiddenFilesAreIgnored() {
        CbzDocument(comic()).use { document ->
            assertTrue(document.chapterTitles.none { it.startsWith(".") })
            assertTrue(document.chapterTitles.none { it == "notes" })
        }
    }

    @Test
    fun anArchiveWithoutPicturesIsRefused() {
        val empty = zip("empty.cbz", "notes.txt" to "x".toByteArray())

        val failure = assertFailsWith<ParseException> { CbzDocument(empty) }
        assertTrue(failure.message!!.contains("没有图片"))
    }

    @Test
    fun aBrokenArchiveIsRefusedInsteadOfCrashing() {
        val broken = File(directory, "broken.cbz").apply { writeBytes(byteArrayOf(0x50, 0x4B, 0x03, 0x04, 1, 2, 3)) }

        assertFailsWith<ParseException> { CbzDocument(broken) }
    }

    @Test
    fun theFactoryRecognisesAndOpensAComic() = runBlocking {
        val file = comic()

        assertEquals(BookFormat.CBZ, BookDocumentFactory.detect(file))
        BookDocumentFactory.open(file, fileName = "漫画.cbz").use { document ->
            assertEquals(3, document.chapterCount)
            assertEquals("漫画", document.metadata.title)
        }
    }

    @Test
    fun searchingAComicFindsNothingInsteadOfFailing() = runBlocking {
        CbzDocument(comic()).use { document ->
            val results: List<SearchResult> = DocumentSearch(document).search("page")
            assertTrue(results.isEmpty())
        }
    }
}
