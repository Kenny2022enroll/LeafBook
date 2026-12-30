package io.leafbook.core.sync

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The files other readers understand: what they are called, and what they say.
 */
class InteropLibraryTest {
    private val book = InteropBook(
        hash = "abc123",
        title = "三体",
        author = "刘慈欣",
        fileExtension = ".epub",
        language = "zh",
        publisher = "重庆出版社",
        description = "地球往事",
        isbn = "9787536692930",
        subjects = listOf("科幻"),
        seriesName = "地球三部曲",
        seriesIndex = 1.0,
        coverExtension = ".jpg",
        addedAt = 1_700_000_000_000,
    )

    @Test
    fun aBookIsNamedAfterItsTitleAndItsAuthor() {
        assertEquals("三体 - 刘慈欣", InteropLibrary.baseName(book))
    }

    @Test
    fun aNameAServerWouldRefuseIsCleaned() {
        val odd = book.copy(title = "A/B:C*D?E\"F<G>H|I", author = "刘/慈欣")

        assertEquals("A_B_C_D_E_F_G_H_I - 刘_慈欣", InteropLibrary.baseName(odd))
    }

    @Test
    fun aBookWithoutATitleIsNamedAfterItsHash() {
        assertTrue(InteropLibrary.baseName(book.copy(title = "")).startsWith("abc123"))
    }

    @Test
    fun aBookWithoutAnAuthorStillHasAName() {
        assertEquals("三体 - 未知作者", InteropLibrary.baseName(book.copy(author = "")))
    }

    @Test
    fun aVeryLongTitleIsShortened() {
        val long = book.copy(title = "书".repeat(200))

        val name = InteropLibrary.baseName(long)
        assertTrue(name.length <= 86, "the name is too long: " + name.length)
        assertTrue(name.endsWith(" - 刘慈欣"), name)
    }

    @Test
    fun twoBooksWithTheSameNameDoNotShareAFile() {
        val other = book.copy(hash = "def456", coverExtension = null)
        val names = InteropLibrary.names(listOf(book, other))

        assertEquals(2, names.values.toSet().size, names.toString())
        assertTrue(names.getValue("abc123").startsWith("三体 - 刘慈欣"), names.toString())
        assertTrue(names.getValue("def456").startsWith("三体 - 刘慈欣 ("), names.toString())
    }

    @Test
    fun theFilesLiveInAFolderOfTheirOwn() {
        assertEquals("leafbook/library", InteropLibrary.folder("/leafbook"))
        assertEquals("library", InteropLibrary.folder(""))
        assertEquals("leafbook/library/opds.xml", InteropLibrary.opdsPath("/leafbook"))
    }

    @Test
    fun theMetadataNamesTheBookAndWhereItIs() {
        val opf = InteropLibrary.opf(book, "三体 - 刘慈欣.jpg")

        assertTrue(opf.contains("<dc:title>三体</dc:title>"), opf)
        assertTrue(opf.contains("<dc:creator opf:role=\"aut\">刘慈欣</dc:creator>"), opf)
        assertTrue(opf.contains("<dc:language>zh</dc:language>"), opf)
        assertTrue(opf.contains("../books/abc123.epub"), opf)
        assertTrue(opf.contains("三体 - 刘慈欣.jpg"), opf)
        assertTrue(opf.contains("calibre:series"), opf)
    }

    @Test
    fun aBookWithoutACoverIsDescribedWithoutOne() {
        val opf = InteropLibrary.opf(book, null)

        assertTrue(!opf.contains("cover-image"), opf)
    }

    @Test
    fun theCatalogListsEveryBookAndLinksToWhereItIs() {
        val feed = InteropLibrary.opds(listOf(book))

        assertTrue(feed.contains("<title>三体</title>"), feed)
        assertTrue(feed.contains("../books/abc123.epub"), feed)
        assertTrue(feed.contains("application/epub+zip"), feed)
        assertTrue(feed.contains("三体 - 刘慈欣.jpg"), feed)
    }

    @Test
    fun whatAFileIsCalledInTheWorld() {
        assertEquals("application/epub+zip", InteropLibrary.mediaType(".epub"))
        assertEquals("application/epub+zip", InteropLibrary.mediaType("epub"))
        assertEquals("application/pdf", InteropLibrary.mediaType(".pdf"))
        assertEquals("image/jpeg", InteropLibrary.mediaType(".jpg"))
        // The name of the file is accepted as well: a cover is called "三体 - 刘慈欣.jpg".
        assertEquals("image/jpeg", InteropLibrary.mediaType("三体 - 刘慈欣.jpg"))
        assertEquals("application/epub+zip", InteropLibrary.mediaType("三体 - 刘慈欣.epub"))
    }
}
