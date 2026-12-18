package io.leafbook.core.parser.build

import io.leafbook.core.model.BlockStyle
import io.leafbook.core.model.ContentBlock
import io.leafbook.core.model.InlineStyle
import io.leafbook.core.model.TextAlignment
import io.leafbook.core.model.TextSpan
import io.leafbook.core.model.text.ChapterTextIndex
import java.util.IdentityHashMap

/**
 * Blocks of a chapter plus, for every element that carried an `id`, the text offset it points at,
 * and the text of the footnotes the reader shows in a popup instead of in the flow of the chapter.
 */
class BuiltBlocks(
    val blocks: List<ContentBlock>,
    val anchors: Map<String, Int>,
    val notes: Map<String, String> = emptyMap(),
)

/**
 * Joins pieces of one chapter that were converted separately. Anchors are offsets into the text
 * of the whole chapter, which neither piece could know about, so each one is re-derived from the
 * block it points at.
 */
fun concatBuilt(first: BuiltBlocks, second: BuiltBlocks): BuiltBlocks {
    if (first.blocks.isEmpty()) return second
    if (second.blocks.isEmpty()) return first
    val blocks = first.blocks + second.blocks
    val index = ChapterTextIndex.build(blocks)
    val positionOf = IdentityHashMap<ContentBlock, Int>()
    blocks.forEachIndexed { position, block -> positionOf[block] = position }
    val anchors = LinkedHashMap<String, Int>(first.anchors.size + second.anchors.size)
    for (piece in listOf(first, second)) {
        val pieceIndex = ChapterTextIndex.build(piece.blocks)
        for ((anchor, offset) in piece.anchors) {
            val position = pieceIndex.locate(offset) ?: continue
            positionOf[piece.blocks[position.blockIndex]]?.let { blockIndex ->
                anchors.putIfAbsent(anchor, index.startOffsetAtOrAfter(blockIndex))
            }
        }
    }
    return BuiltBlocks(blocks, anchors, first.notes + second.notes)
}

/**
 * Accumulates the blocks of one chapter for every format converter.
 *
 * Converters only ever *add* blocks here. Anchors are recorded as "the next block to be added"
 * and translated to character offsets when [build] runs, so converters never deal with offsets.
 */
class BlockBuilder {
    private val blocks = ArrayList<ContentBlock>()
    private val anchorBlocks = LinkedHashMap<String, Int>()
    private val notes = LinkedHashMap<String, String>()

    val blockCount: Int get() = blocks.size

    fun addText(
        text: String,
        spans: List<TextSpan> = emptyList(),
        style: BlockStyle = BlockStyle.BODY,
        align: TextAlignment? = null,
        indent: Boolean? = null,
        keepWithNext: Boolean = false,
        lang: String? = null,
        id: String? = null,
    ) {
        if (text.isBlank()) return
        blocks += ContentBlock.TextBlock(
            text = text,
            spans = clampSpans(spans, text.length),
            style = style,
            align = align,
            lang = lang,
            indent = indent,
            keepWithNext = keepWithNext,
            id = id,
        )
    }

    fun addImage(source: String, alt: String? = null, width: Int? = null, height: Int? = null) {
        blocks += ContentBlock.ImageBlock(source = source, alt = alt, width = width, height = height)
    }

    /** Adds a scene break unless the previous one is still the last block. */
    fun addDivider() {
        if (blocks.isEmpty() || blocks.last() !is ContentBlock.DividerBlock) blocks += ContentBlock.DividerBlock
    }

    /** Records that the element with [id] starts at the next block to be added. */
    fun anchor(id: String?) {
        if (!id.isNullOrBlank() && id !in anchorBlocks) anchorBlocks[id] = blocks.size
    }

    /**
     * Text of a footnote shown in a popup, kept out of the chapter's own flow. Returns false for
     * anything longer than a popup can show: that is a hidden chapter, not a note.
     */
    fun addNote(id: String?, text: String): Boolean {
        val body = text.trim()
        if (id.isNullOrBlank() || body.isEmpty() || body.length > MAX_NOTE_LENGTH) return false
        notes.putIfAbsent(id, body)
        return true
    }

    fun build(): BuiltBlocks {
        // A rule at the very end of a chapter is layout furniture, not a scene break.
        while (blocks.isNotEmpty() && blocks.last() is ContentBlock.DividerBlock) blocks.removeAt(blocks.size - 1)
        while (blocks.isNotEmpty() && blocks.first() is ContentBlock.DividerBlock) blocks.removeAt(0)
        val index = ChapterTextIndex.build(blocks)
        val anchors = anchorBlocks.mapValues { (_, blockIndex) -> index.startOffsetAtOrAfter(blockIndex) }
        return BuiltBlocks(blocks, anchors, notes)
    }

    private fun clampSpans(spans: List<TextSpan>, length: Int): List<TextSpan> {
        if (spans.isEmpty()) return emptyList()
        val result = ArrayList<TextSpan>(spans.size)
        for (span in spans) {
            val start = span.start.coerceIn(0, length)
            val end = span.end.coerceIn(0, length)
            if (end > start && (span.styles.isNotEmpty() || span.link != null)) {
                result += if (start == span.start && end == span.end) span else span.copy(start = start, end = end)
            }
        }
        return result
    }

    private companion object {
        const val MAX_NOTE_LENGTH = 2000
    }
}

/**
 * Text of one paragraph while it is being assembled from text nodes and inline elements.
 *
 * Whitespace handling follows HTML: leading indentation is dropped, runs collapse to a single
 * space, and no space survives a hard break or the end of the paragraph.
 */
internal class ParagraphBuffer(
    private val style: BlockStyle,
    private val align: TextAlignment?,
    private val indent: Boolean?,
    private val keepWithNext: Boolean,
    private val lang: String?,
) {
    private val text = StringBuilder()
    private val spans = ArrayList<TextSpan>()

    fun append(chunk: String, styles: Set<InlineStyle>, link: String?) {
        if (chunk.isEmpty()) return
        var piece = chunk
        if (!hasVisibleText()) {
            piece = piece.trimStart()
            if (piece.isEmpty()) return
        } else {
            val last = text.last()
            if (last.isWhitespace() && (piece[0].isWhitespace() || last == HARD_BREAK)) piece = piece.trimStart()
            if (piece.isEmpty()) return
        }
        val start = text.length
        text.append(piece)
        if (styles.isNotEmpty() || link != null) addSpan(TextSpan(start, start + piece.length, styles, link))
    }

    /** A `<br>`: ends the line, dropping the space that would otherwise trail before it. */
    fun appendLineBreak() {
        if (!hasVisibleText()) return
        while (text.isNotEmpty() && text.last() == ' ') text.setLength(text.length - 1)
        text.append(HARD_BREAK)
    }

    private fun hasVisibleText(): Boolean = text.any { !it.isWhitespace() }

    val isEmpty: Boolean get() = !hasVisibleText()

    fun toBlock(): ContentBlock.TextBlock? {
        var end = text.length
        while (end > 0 && text[end - 1].isWhitespace()) end--
        if (end == 0) return null
        val content = text.substring(0, end)
        val clipped = ArrayList<TextSpan>(spans.size)
        for (span in spans) {
            if (span.start >= end) continue
            val spanEnd = minOf(span.end, end)
            if (spanEnd > span.start && (span.styles.isNotEmpty() || span.link != null)) {
                clipped += if (spanEnd == span.end) span else span.copy(end = spanEnd)
            }
        }
        return ContentBlock.TextBlock(
            text = content,
            spans = clipped,
            style = style,
            align = align,
            lang = lang,
            indent = indent,
            keepWithNext = keepWithNext,
        )
    }

    private fun addSpan(span: TextSpan) {
        val last = spans.lastOrNull()
        if (last != null && last.end == span.start && last.styles == span.styles && last.link == span.link) {
            spans[spans.size - 1] = last.copy(end = span.end)
        } else {
            spans += span
        }
    }

    private companion object {
        const val HARD_BREAK = '\n'
    }
}
