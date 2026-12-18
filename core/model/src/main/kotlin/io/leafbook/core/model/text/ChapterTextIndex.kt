package io.leafbook.core.model.text

import io.leafbook.core.model.ContentBlock

/** A block together with an offset inside that block's text. */
data class TextPosition(val blockIndex: Int, val offset: Int)

/** A clamped range `[start, end)` inside a single text block. */
data class BlockRange(val blockIndex: Int, val start: Int, val end: Int)

/**
 * Maps between chapter-wide character offsets and `(block, local offset)` pairs.
 *
 * The chapter text stream is the text of every [ContentBlock.TextBlock] in reading order joined
 * by one `'\n'`. Images and dividers contribute no characters. Every offset persisted for a book
 * (progress, highlights, bookmarks, search results) uses this stream, which keeps them stable
 * across font sizes, screens and pagination changes.
 */
class ChapterTextIndex private constructor(
    val blocks: List<ContentBlock>,
    private val textBlockIndices: IntArray,
    private val starts: IntArray,
    val charCount: Int,
) {
    private val ordinalByBlock = IntArray(blocks.size) { -1 }.also { table ->
        textBlockIndices.forEachIndexed { ordinal, blockIndex -> table[blockIndex] = ordinal }
    }

    /** Number of text blocks in the chapter. */
    val textBlockCount: Int get() = starts.size

    fun startOfTextBlock(ordinal: Int): Int = starts[ordinal]

    /** The block index of the n-th text block. */
    fun blockIndexOf(ordinal: Int): Int = textBlockIndices[ordinal]

    /** Chapter offset of a local position; clamps [localOffset] to the block. */
    fun toGlobal(blockIndex: Int, localOffset: Int): Int {
        val ordinal = ordinalByBlock.getOrElse(blockIndex) { -1 }
        require(ordinal >= 0) { "Block $blockIndex is not an indexed text block" }
        val block = blocks[blockIndex] as ContentBlock.TextBlock
        return starts[ordinal] + localOffset.coerceIn(0, block.length)
    }

    /**
     * Chapter offset where the first text block at or after [blockIndex] begins, or [charCount]
     * when none follows. Turns an element anchor into a text position.
     */
    fun startOffsetAtOrAfter(blockIndex: Int): Int {
        for (ordinal in starts.indices) {
            if (textBlockIndices[ordinal] >= blockIndex) return starts[ordinal]
        }
        return charCount
    }

    private fun ordinalAtOrBefore(offset: Int): Int =
        starts.binarySearch(offset).let { if (it >= 0) it else -it - 2 }.coerceIn(0, starts.lastIndex)

    /**
     * Resolves a chapter offset to a position inside a text block.
     *
     * Offsets that fall on a separator resolve to the *start of the following block*, so that a
     * saved "end of page" offset reopens on the page after it. Returns null for chapters without
     * text (image-only chapters).
     */
    fun locate(globalOffset: Int): TextPosition? {
        if (starts.isEmpty()) return null
        val offset = globalOffset.coerceIn(0, charCount)
        val last = starts.lastIndex
        val ordinal = ordinalAtOrBefore(offset)
        val blockIndex = textBlockIndices[ordinal]
        val length = (blocks[blockIndex] as ContentBlock.TextBlock).length
        val local = offset - starts[ordinal]
        // Past the end of this block means "in the separator": hand over to the next block.
        if (local >= length && ordinal < last) {
            return TextPosition(textBlockIndices[ordinal + 1], 0)
        }
        return TextPosition(blockIndex, local.coerceIn(0, length))
    }

    /** Every text block overlapping `[start, end)`, with its local clamped range. */
    fun rangesIn(start: Int, end: Int): List<BlockRange> {
        if (starts.isEmpty() || end <= start) return emptyList()
        val from = start.coerceIn(0, charCount)
        val to = end.coerceIn(0, charCount)
        if (to <= from) return emptyList()

        val result = ArrayList<BlockRange>()
        for (ordinal in ordinalAtOrBefore(from) until starts.size) {
            val blockStart = starts[ordinal]
            if (blockStart >= to) break
            val blockIndex = textBlockIndices[ordinal]
            val length = (blocks[blockIndex] as ContentBlock.TextBlock).length
            if (blockStart + length <= from) continue
            result += BlockRange(
                blockIndex = blockIndex,
                start = (from - blockStart).coerceAtLeast(0),
                end = (to - blockStart).coerceAtMost(length),
            )
        }
        return result
    }

    /** Text of the chapter stream in `[start, end)`, separators included where they were cut. */
    fun substring(start: Int, end: Int): String {
        if (starts.isEmpty()) return ""
        val from = start.coerceIn(0, charCount)
        val to = end.coerceIn(0, charCount)
        if (to <= from) return ""

        val sb = StringBuilder((to - from).coerceAtLeast(0))
        var previousOrdinal = -1
        var ordinal = ordinalAtOrBefore(from)
        while (ordinal < starts.size && starts[ordinal] < to) {
            val blockStart = starts[ordinal]
            val block = blocks[textBlockIndices[ordinal]] as ContentBlock.TextBlock
            if (blockStart + block.length > from) {
                if (previousOrdinal >= 0) repeat(ordinal - previousOrdinal) { sb.append('\n') }
                sb.append(block.text, (from - blockStart).coerceAtLeast(0), (to - blockStart).coerceAtMost(block.length))
                previousOrdinal = ordinal
            }
            ordinal++
        }
        return sb.toString()
    }

    companion object {
        /** Empty paragraphs carry no characters and are skipped, so every indexed block is non-empty. */
        fun build(blocks: List<ContentBlock>): ChapterTextIndex {
            val textIndices = ArrayList<Int>()
            val starts = ArrayList<Int>()
            var cursor = 0
            blocks.forEachIndexed { index, block ->
                if (block is ContentBlock.TextBlock && block.length > 0) {
                    if (textIndices.isNotEmpty()) cursor++ // separator before every block but the first
                    textIndices += index
                    starts += cursor
                    cursor += block.length
                }
            }
            return ChapterTextIndex(
                blocks = blocks,
                textBlockIndices = textIndices.toIntArray(),
                starts = starts.toIntArray(),
                charCount = cursor,
            )
        }
    }
}
