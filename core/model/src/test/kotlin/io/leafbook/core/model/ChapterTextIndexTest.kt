package io.leafbook.core.model

import io.leafbook.core.model.text.BlockRange
import io.leafbook.core.model.text.ChapterTextIndex
import io.leafbook.core.model.text.TextPosition
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ChapterTextIndexTest {
    private val blocks = listOf(
        ContentBlock.TextBlock("Hello"),
        ContentBlock.ImageBlock("a.png"),
        ContentBlock.TextBlock("world"),
        ContentBlock.TextBlock(""), // empty paragraphs carry no characters
        ContentBlock.DividerBlock,
        ContentBlock.TextBlock("!"),
    )
    private val index = ChapterTextIndex.build(blocks)

    @Test
    fun onlyNonEmptyTextBlocksTakeUpTheStream() {
        assertEquals(3, index.textBlockCount)
        assertEquals(13, index.charCount)
        assertEquals(listOf(0, 2, 5), (0 until 3).map(index::blockIndexOf))
        assertEquals(listOf(0, 6, 12), (0 until 3).map(index::startOfTextBlock))
    }

    @Test
    fun localPositionsBecomeChapterOffsets() {
        assertEquals(8, index.toGlobal(2, 2))
        // The local offset is clamped to the block it belongs to.
        assertEquals(6, index.toGlobal(2, -5))
        assertEquals(11, index.toGlobal(2, 500))
        assertFailsWith<IllegalArgumentException> { index.toGlobal(1, 0) }
        assertFailsWith<IllegalArgumentException> { index.toGlobal(4, 0) }
    }

    @Test
    fun offsetsOnASeparatorBelongToTheBlockThatFollows() {
        assertEquals(TextPosition(0, 0), index.locate(0))
        assertEquals(TextPosition(0, 4), index.locate(4))
        // 5 is the separator after "Hello", so it opens the next block rather than ending this one.
        assertEquals(TextPosition(2, 0), index.locate(5))
        assertEquals(TextPosition(2, 0), index.locate(6))
        assertEquals(TextPosition(2, 4), index.locate(10))
        assertEquals(TextPosition(5, 0), index.locate(12))
        assertEquals(TextPosition(5, 1), index.locate(13))
        assertEquals(TextPosition(5, 1), index.locate(999))
        assertEquals(TextPosition(0, 0), index.locate(-1))
    }

    @Test
    fun rangesAreCutPerBlock() {
        assertEquals(listOf(BlockRange(0, 3, 5), BlockRange(2, 0, 3)), index.rangesIn(3, 9))
        assertEquals(listOf(BlockRange(0, 0, 5)), index.rangesIn(0, 5))
        // A range made of separator only touches no block.
        assertEquals(emptyList(), index.rangesIn(5, 6))
        assertEquals(emptyList(), index.rangesIn(6, 6))
        assertEquals(emptyList(), index.rangesIn(20, 30))
        assertEquals(listOf(BlockRange(5, 0, 1)), index.rangesIn(12, 900))
    }

    @Test
    fun substringsKeepTheSeparatorsTheyCut() {
        assertEquals("lo\nwor", index.substring(3, 9))
        assertEquals("Hello\nworld\n!", index.substring(0, 13))
        assertEquals("He", index.substring(-5, 2))
        assertEquals("d\n!", index.substring(10, 100))
        assertEquals("", index.substring(5, 5))
    }

    @Test
    fun chaptersWithoutTextHaveNoPositions() {
        val images = ChapterTextIndex.build(listOf(ContentBlock.ImageBlock("a.png"), ContentBlock.DividerBlock))
        assertEquals(0, images.charCount)
        assertNull(images.locate(0))
        assertEquals("", images.substring(0, 10))
        assertEquals(emptyList(), images.rangesIn(0, 10))
        assertTrue(ChapterTextIndex.build(emptyList()).locate(0) == null)
    }

    @Test
    fun chaptersBuildTheirIndexFromTheirBlocks() {
        val chapter = Chapter(0, "一", blocks)
        assertEquals(13, chapter.charCount)
        assertEquals(TextPosition(2, 0), chapter.textIndex.locate(6))
    }
}

class BookFormatTest {
    @Test
    fun formatsAreRecognisedFromFileNamesAndMimeTypes() {
        assertEquals(BookFormat.EPUB, BookFormat.fromFileName("Some Book.EPUB"))
        assertEquals(BookFormat.MOBI, BookFormat.fromFileName("/a/b/x.azw3"))
        assertEquals(BookFormat.MARKDOWN, BookFormat.fromFileName("notes.markdown"))
        assertEquals(BookFormat.CBZ, BookFormat.fromFileName("1.cbz"))
        assertNull(BookFormat.fromFileName("noextension"))
        assertNull(BookFormat.fromFileName("book.epub.zip"))
        assertEquals(BookFormat.EPUB, BookFormat.fromMimeType("application/epub+zip"))
        assertEquals(BookFormat.FB2, BookFormat.fromMimeType("text/xml; charset=utf-8"))
        assertEquals(BookFormat.TXT, BookFormat.fromMimeType("TEXT/PLAIN"))
        assertNull(BookFormat.fromMimeType("application/zip"))
        assertNull(BookFormat.fromMimeType(null))
        assertTrue(BookFormat.PDF.isReflowable.not())
    }
}
