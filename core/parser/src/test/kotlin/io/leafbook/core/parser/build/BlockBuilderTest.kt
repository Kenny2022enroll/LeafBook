package io.leafbook.core.parser.build

import io.leafbook.core.model.BlockStyle
import io.leafbook.core.model.ContentBlock
import io.leafbook.core.model.InlineStyle
import io.leafbook.core.model.TextSpan
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BlockBuilderTest {
    private fun buffer() = ParagraphBuffer(BlockStyle.BODY, null, null, false, null)

    private fun List<ContentBlock>.texts() = map { (it as ContentBlock.TextBlock).text }

    @Test
    fun paragraphWhitespaceFollowsHtml() {
        val paragraph = buffer()
        paragraph.append("  Hello ", emptySet(), null)
        paragraph.append("  ", setOf(InlineStyle.BOLD), null)
        paragraph.append(" world  ", emptySet(), null)
        val block = paragraph.toBlock()!!
        assertEquals("Hello world", block.text)
        // Whitespace on its own is not styled.
        assertEquals(emptyList(), block.spans)
    }

    @Test
    fun spansFollowTheTrimmedText() {
        val paragraph = buffer()
        paragraph.append("First ", emptySet(), null)
        paragraph.append("bold", setOf(InlineStyle.BOLD), null)
        paragraph.append(" and ", emptySet(), null)
        paragraph.append("italic", setOf(InlineStyle.ITALIC), null)
        paragraph.append(" tail", emptySet(), null)
        val block = paragraph.toBlock()!!
        assertEquals("First bold and italic tail", block.text)
        assertEquals(listOf(TextSpan(6, 10, setOf(InlineStyle.BOLD)), TextSpan(15, 21, setOf(InlineStyle.ITALIC))), block.spans)
    }

    @Test
    fun hardBreaksEndTheLineWithoutTrailingSpaces() {
        val paragraph = buffer()
        paragraph.appendLineBreak()
        assertTrue(paragraph.isEmpty)
        paragraph.append("line one  ", emptySet(), null)
        paragraph.appendLineBreak()
        paragraph.append("  line two", emptySet(), null)
        paragraph.appendLineBreak()
        assertEquals("line one\nline two", paragraph.toBlock()!!.text)
    }

    @Test
    fun nothingVisibleMeansNoBlock() {
        val paragraph = buffer()
        paragraph.append("  \n ", emptySet(), null)
        assertTrue(paragraph.isEmpty)
        assertNull(paragraph.toBlock())
    }

    @Test
    fun spansAreClippedToTheVisibleText() {
        val paragraph = buffer()
        paragraph.append("word", setOf(InlineStyle.BOLD), null)
        paragraph.append("   ", setOf(InlineStyle.ITALIC), null)
        assertEquals(listOf(TextSpan(0, 4, setOf(InlineStyle.BOLD))), paragraph.toBlock()!!.spans)
    }

    @Test
    fun equalNeighbouringSpansMerge() {
        val paragraph = buffer()
        paragraph.append("ab", setOf(InlineStyle.BOLD), null)
        paragraph.append("c", setOf(InlineStyle.BOLD), null)
        paragraph.append("d", setOf(InlineStyle.BOLD), "link")
        paragraph.append("e", emptySet(), null)
        assertEquals(
            listOf(TextSpan(0, 3, setOf(InlineStyle.BOLD)), TextSpan(3, 4, setOf(InlineStyle.BOLD), "link")),
            paragraph.toBlock()!!.spans,
        )
    }

    @Test
    fun builderDropsBlankBlocksAndClampsSpans() {
        val built = BlockBuilder().apply {
            addText("   ")
            addText("ok", spans = listOf(TextSpan(0, 99, setOf(InlineStyle.BOLD)), TextSpan(2, 2, setOf(InlineStyle.ITALIC)), TextSpan(0, 2, emptySet())))
        }.build()
        val block = built.blocks.single() as ContentBlock.TextBlock
        assertEquals("ok", block.text)
        assertEquals(listOf(TextSpan(0, 2, setOf(InlineStyle.BOLD))), block.spans)
    }

    @Test
    fun anchorsPointAtTheNextTextBlock() {
        val built = BlockBuilder().apply {
            anchor("title")
            anchor("title")
            addText("one")
            anchor("image")
            addImage("a.png")
            anchor("after-image")
            addText("two")
            anchor("trailing")
            anchor(null)
        }.build()
        // The anchor in front of the image resolves to the text that follows it.
        assertEquals(mapOf("title" to 0, "image" to 4, "after-image" to 4, "trailing" to 7), built.anchors)
    }

    @Test
    fun rulesAtBothEndsAreDroppedAndRunsCollapse() {
        val built = BlockBuilder().apply {
            addDivider()
            addDivider()
            addText("a")
            addDivider()
            addDivider()
            addText("b")
            addDivider()
        }.build()
        assertEquals(listOf("a", ContentBlock.DividerBlock, "b"), built.blocks.map { if (it is ContentBlock.TextBlock) it.text else it })
    }

    @Test
    fun joiningPiecesKeepsAnchorsOnTheirBlocks() {
        val head = BlockBuilder().apply { anchor("a"); addText("same"); anchor("b"); addText("same") }.build()
        val middle = BlockBuilder().apply { addText("mid") }.build()
        val tail = BlockBuilder().apply { anchor("z"); addText("last") }.build()
        val joined = concatBuilt(concatBuilt(head, middle), tail)
        assertEquals(listOf("same", "same", "mid", "last"), joined.blocks.texts())
        assertEquals(mapOf("a" to 0, "b" to 5, "z" to 14), joined.anchors)
        // Blocks are told apart by identity: two equal paragraphs are still two of them.
        assertEquals(mapOf("a" to 0, "b" to 5), concatBuilt(head, BuiltBlocks(emptyList(), emptyMap())).anchors)
        assertTrue(concatBuilt(BuiltBlocks(emptyList(), emptyMap()), tail) === tail)
    }
}
