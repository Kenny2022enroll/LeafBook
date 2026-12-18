package io.leafbook.core.parser.util

import io.leafbook.core.model.Chapter
import io.leafbook.core.model.ContentBlock
import io.leafbook.core.model.TocEntry
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ChapterSplitterTest {
    private fun paragraph(text: String) = ContentBlock.TextBlock(text)

    @Test
    fun smallChaptersPassThroughUntouched() {
        val first = Chapter(0, "一", listOf(paragraph("a"), paragraph("b")))
        val second = Chapter(1, "二", listOf(ContentBlock.DividerBlock, paragraph("c")))
        val empty = Chapter(2, "空", emptyList())
        val result = ChapterSplitter.split(listOf(first, second, empty))
        assertTrue(result.chapters[0] === first)
        assertTrue(result.chapters[1] === second)
        assertTrue(result.chapters[2] === empty)
        assertEquals(listOf(0, 1, 2), result.firstPartOf.toList())
    }

    @Test
    fun hugeChaptersAreCutAtBlockBoundaries() {
        val paragraphs = (0 until 700).map { paragraph("字".repeat(99) + "。") }
        val chapter = Chapter(0, "上", paragraphs, anchors = mapOf("p350" to 101 * 350))
        val result = ChapterSplitter.split(listOf(chapter, Chapter(1, "下", listOf(paragraph("结尾。")))))

        assertEquals(listOf("上", "(2) 上", "(3) 上", "下"), result.chapters.map { it.title })
        assertEquals(listOf(0, 1, 2, 3), result.chapters.map { it.index })
        // Parts are closed once they reach the target, always between two paragraphs.
        assertEquals(listOf(300, 300, 100), result.chapters.take(3).map { it.blocks.size })
        assertEquals(101 * 300 - 1, result.chapters[0].charCount)
        assertEquals(listOf(0, 3), result.firstPartOf.toList())
        // An anchor lives in the part that holds its block, at that block's offset inside the part.
        assertEquals(mapOf("p350" to 101 * 50), result.chapters[1].anchors)
        assertTrue(result.chapters[0].anchors.isEmpty())
    }

    @Test
    fun anchorsAndTableOfContentsFollowTheirBlocks() {
        val paragraphs = (0 until 700).map { paragraph("字".repeat(99) + "。") }
        fun offsetOf(paragraph: Int) = 9 + 101 * paragraph // "序言。" and "带锚点。" come first
        val chapter = Chapter(
            0,
            "上",
            listOf(paragraph("序言。"), paragraph("带锚点。"), ContentBlock.ImageBlock("x.jpg")) + paragraphs,
            anchors = mapOf("note" to 4, "p350" to offsetOf(350), "p699" to offsetOf(699)),
        )
        val last = Chapter(1, "下", listOf(paragraph("结尾。")), anchors = mapOf("end" to 0))
        val result = ChapterSplitter.split(listOf(chapter, last))

        assertEquals(mapOf("note" to 4), result.chapters[0].anchors)
        assertEquals(mapOf("p350" to 101 * 50), result.chapters[1].anchors)
        assertEquals(mapOf("p699" to 101 * 99), result.chapters[2].anchors)
        assertEquals(mapOf("end" to 0), result.chapters[3].anchors)

        val boundary = result.chapters[0].charCount // the separator after the last block of the first part
        assertEquals(
            listOf(
                TocEntry("上", 0),
                TocEntry("小节", 1, charOffset = 101 * 50, level = 1),
                TocEntry("结尾", 2, charOffset = 101 * 99),
                TocEntry("边界", 1, charOffset = 0),
                TocEntry("下", 3),
            ),
            result.remapToc(
                listOf(
                    TocEntry("上", 0),
                    TocEntry("小节", 0, charOffset = offsetOf(350), level = 1),
                    TocEntry("结尾", 0, charOffset = offsetOf(699)),
                    TocEntry("边界", 0, charOffset = boundary),
                    TocEntry("下", 1),
                ),
            ),
        )
    }

    @Test
    fun limitsCanBeChosen() {
        val chapter = Chapter(0, "章", (0 until 5).map { paragraph("字".repeat(9) + "。") })
        val result = ChapterSplitter.split(listOf(chapter), maxChars = 40, targetChars = 20)
        assertEquals(listOf(2, 2, 1), result.chapters.map { it.blocks.size })
        assertEquals(listOf("章", "(2) 章", "(3) 章"), result.chapters.map { it.title })
    }
}
