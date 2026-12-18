package io.leafbook.core.parser.markdown

import io.leafbook.core.model.BlockStyle
import io.leafbook.core.model.BookFormat
import io.leafbook.core.model.BookMetadata
import io.leafbook.core.model.Chapter
import io.leafbook.core.model.ContentBlock
import io.leafbook.core.model.InlineStyle
import io.leafbook.core.model.TextAlignment
import io.leafbook.core.model.TextSpan
import io.leafbook.core.model.TocEntry
import io.leafbook.core.model.text.ChapterTextIndex
import io.leafbook.core.parser.CURRENT_CHAPTER
import io.leafbook.core.parser.InMemoryDocument
import io.leafbook.core.parser.LinkTarget
import io.leafbook.core.parser.build.BlockBuilder
import io.leafbook.core.parser.build.BuiltBlocks
import io.leafbook.core.parser.build.ParagraphBuffer
import io.leafbook.core.parser.encoding.CharsetDetector
import io.leafbook.core.parser.util.ChapterSplitter
import io.leafbook.core.parser.util.ResourcePaths

/**
 * CommonMark-flavoured Markdown, for notes and manuscripts.
 *
 * Covers what makes sense in a reader: headings (with `#` or underlined), paragraphs, lists,
 * quotes, code blocks, tables, rules, and inline emphasis and links. Images are not loaded (a
 * Markdown file rarely arrives with its pictures); their alternative text is shown as a caption
 * instead.
 */
object MarkdownParser {
    fun parse(bytes: ByteArray, fileName: String): InMemoryDocument {
        val text = CharsetDetector.decode(bytes).replace("\r\n", "\n").replace('\r', '\n')
        val built = LineReader(text.split('\n')).read()
        val title = firstTitle(built) ?: fileName.substringBeforeLast('.').ifBlank { FALLBACK_TITLE }
        val (chapters, entries) = splitChapters(built, title)
        val split = ChapterSplitter.split(chapters)
        val toc = split.remapToc(entries)
        // A link to `#heading` may point into another chapter, so anchors are resolved book-wide.
        val anchorChapters = HashMap<String, Int>()
        for (chapter in split.chapters) for (anchor in chapter.anchors.keys) anchorChapters.putIfAbsent(anchor, chapter.index)
        return InMemoryDocument(
            metadata = BookMetadata(
                title = title,
                format = BookFormat.MARKDOWN,
                chapterCount = split.chapters.size,
                chapterSizes = split.chapters.map { it.charCount.toLong() },
            ),
            chapters = split.chapters,
            toc = toc,
            linkResolver = { link ->
                when {
                    link.startsWith("#") -> {
                        val anchor = link.substring(1)
                        LinkTarget.Internal(anchorChapters[anchor] ?: CURRENT_CHAPTER, anchor)
                    }
                    // A relative link names a file next to the document, which the reader cannot open.
                    ResourcePaths.isAbsoluteUrl(link) -> LinkTarget.External(link)
                    else -> null
                }
            },
        )
    }

    private fun firstTitle(built: BuiltBlocks): String? = built.blocks
        .filterIsInstance<ContentBlock.TextBlock>()
        .firstOrNull { it.style == BlockStyle.TITLE || it.style == BlockStyle.HEADING1 }
        ?.text

    /**
     * `##` headings start chapters when the document has more than one of them; `###` headings
     * become entries below the chapter in the table of contents. `#` is the document's title, but a
     * document that uses it for every chapter (and so has several) is split at those instead.
     */
    private fun splitChapters(built: BuiltBlocks, title: String): Pair<List<Chapter>, List<TocEntry>> {
        val index = ChapterTextIndex.build(built.blocks)
        val headings = built.blocks.filterIsInstance<ContentBlock.TextBlock>()
        val splitAtTitles = headings.count { it.style == BlockStyle.TITLE } >= 2 && headings.count { it.style == BlockStyle.HEADING1 } < 2
        val starts = built.blocks.withIndex().filter { (_, block) ->
            block is ContentBlock.TextBlock && (block.style == BlockStyle.HEADING1 || (splitAtTitles && block.style == BlockStyle.TITLE))
        }
        // Half-open block ranges of the chapters: the preamble, then everything up to the next heading.
        val ranges = ArrayList<Pair<Int, Int>>()
        if (starts.size < 2) {
            ranges += 0 to built.blocks.size
        } else {
            if (starts.first().index > 0) ranges += 0 to starts.first().index
            for ((position, entry) in starts.withIndex()) {
                ranges += entry.index to (starts.getOrNull(position + 1)?.index ?: built.blocks.size)
            }
        }

        val chapters = ArrayList<Chapter>()
        val toc = ArrayList<TocEntry>()
        for ((from, to) in ranges) {
            val blocks = built.blocks.subList(from, to).dropWhile { it is ContentBlock.DividerBlock }.dropLastWhile { it is ContentBlock.DividerBlock }
            if (blocks.isEmpty()) continue
            val start = index.startOffsetAtOrAfter(from)
            val end = index.startOffsetAtOrAfter(to)
            val name = (starts.firstOrNull { it.index == from }?.value as ContentBlock.TextBlock?)?.text ?: title
            val chapterIndex = chapters.size
            val anchors = built.anchors.filterValues { it in start until end }.mapValues { it.value - start }
            chapters += Chapter(chapterIndex, name, blocks, anchors)
            toc += TocEntry(title = name, chapterIndex = chapterIndex)
            for (blockIndex in from until to) {
                val block = built.blocks[blockIndex]
                if (block is ContentBlock.TextBlock && block.style == BlockStyle.HEADING2) {
                    toc += TocEntry(title = block.text, chapterIndex = chapterIndex, charOffset = index.startOffsetAtOrAfter(blockIndex) - start, level = 1)
                }
            }
        }
        if (chapters.isEmpty()) chapters += Chapter(0, title, built.blocks, built.anchors)
        return chapters to toc
    }

    /** One pass over the lines of a document (or of a block quote). */
    private class LineReader(private val lines: List<String>) {
        private val out = BlockBuilder()
        private var index = 0
        private var paragraph: ParagraphBuffer? = null
        private var paragraphStyle = BlockStyle.BODY
        private var paragraphKeep = false

        fun read(): BuiltBlocks {
            while (index < lines.size) {
                val line = lines[index]
                val underlined = underlinedHeading()
                val startsBlock = FENCE.matches(line) || HEADING.matches(line) || HORIZONTAL_RULE.matches(line) ||
                    line.trimStart().startsWith('>') || underlined != null ||
                    (line.contains('|') && TABLE_SEPARATOR.matches(lines.getOrNull(index + 1).orEmpty()))
                when {
                    line.isBlank() -> {
                        flush()
                        index++
                    }
                    startsBlock -> {
                        flush()
                        when {
                            FENCE.matches(line) -> readFencedCode()
                            HEADING.matches(line) -> readHeading()
                            underlined != null -> readHeading(underlined)
                            HORIZONTAL_RULE.matches(line) -> {
                                out.addDivider()
                                index++
                            }
                            line.trimStart().startsWith('>') -> readQuote()
                            else -> readTable()
                        }
                    }
                    else -> readParagraph()
                }
            }
            flush()
            return out.build()
        }

        private fun startParagraph(style: BlockStyle, keepWithNext: Boolean = false) {
            flush()
            paragraphStyle = style
            paragraphKeep = keepWithNext
            paragraph = ParagraphBuffer(style, null, false, keepWithNext, null)
        }

        private fun flush() {
            val buffer = paragraph ?: return
            paragraph = null
            val block = buffer.toBlock() ?: return
            out.addText(
                text = block.text,
                spans = block.spans,
                style = paragraphStyle,
                align = block.align,
                indent = if (paragraphStyle == BlockStyle.BODY) null else false,
                keepWithNext = paragraphKeep,
            )
        }

        /**
         * A heading. Without [underline] the current line carries `#` marks; with it, the current
         * line is the text and the next one underlines it (`===`, `---`), as README files often do.
         */
        private fun readHeading(underline: BlockStyle? = null) {
            val match = if (underline == null) HEADING.matchAt(lines[index], 0) ?: return else null
            val text = match?.groupValues?.get(2)?.trim() ?: lines[index].trim()
            val style = underline ?: when (match?.groupValues?.get(1)?.length) {
                1 -> BlockStyle.TITLE
                2 -> BlockStyle.HEADING1
                3 -> BlockStyle.HEADING2
                else -> BlockStyle.HEADING3
            }
            startParagraph(style, keepWithNext = true)
            val buffer = paragraph ?: return
            render(text, emptySet(), null, buffer)
            buffer.toBlock()?.text?.let { out.anchor(headingAnchor(it)) }
            index += if (underline == null) 1 else 2
        }

        /** Style of the heading made of the current line and a `===`/`---` line below it, if there is one. */
        private fun underlinedHeading(): BlockStyle? {
            val line = lines[index]
            if (line.isBlank() || line.contains('|') || FENCE.matches(line) || HEADING.matches(line) || line.trimStart().startsWith('>')) return null
            val underline = lines.getOrNull(index + 1) ?: return null
            if (!SETEXT_UNDERLINE.matches(underline)) return null
            return if (underline.trimStart()[0] == '=') BlockStyle.TITLE else BlockStyle.HEADING1
        }

        private fun readFencedCode() {
            val fence = FENCE.matchAt(lines[index], 0)?.groupValues?.get(1) ?: return
            index++
            val body = ArrayList<String>()
            while (index < lines.size && !isClosingFence(lines[index], fence)) {
                body += lines[index]
                index++
            }
            if (index < lines.size) index++ // the closing fence; an unterminated fence runs to the end
            val text = body.joinToString("\n").trim('\n')
            if (text.isBlank()) return
            out.addText(
                text = text,
                spans = listOf(TextSpan(0, text.length, setOf(InlineStyle.MONOSPACE))),
                style = BlockStyle.CODE,
                align = TextAlignment.START,
                indent = false,
            )
        }

        private fun isClosingFence(line: String, fence: String): Boolean {
            val trimmed = line.trim()
            return trimmed.length >= fence.length && trimmed.all { it == fence[0] }
        }

        /** Block quotes are parsed recursively and their text is restyled as quoted matter. */
        private fun readQuote() {
            val inner = ArrayList<String>()
            while (index < lines.size && lines[index].trimStart().startsWith('>')) {
                inner += lines[index].trimStart().removePrefix(">").removePrefix(" ")
                index++
            }
            for (block in LineReader(inner).read().blocks) {
                when (block) {
                    is ContentBlock.TextBlock -> out.addText(block.text, block.spans, BlockStyle.QUOTE, block.align, indent = false)
                    ContentBlock.DividerBlock -> out.addDivider()
                    is ContentBlock.ImageBlock -> Unit
                }
            }
        }

        private fun readTable() {
            val rows = ArrayList<String>()
            while (index < lines.size && lines[index].contains('|') && !TABLE_SEPARATOR.matches(lines[index])) {
                rows += lines[index]
                index++
            }
            index++ // the separator row
            while (index < lines.size && lines[index].contains('|') && lines[index].isNotBlank()) {
                rows += lines[index]
                index++
            }
            for ((rowIndex, row) in rows.withIndex()) {
                val text = splitCells(row).joinToString(" | ")
                val spans = if (rowIndex == 0) listOf(TextSpan(0, text.length, setOf(InlineStyle.BOLD))) else emptyList()
                out.addText(text, spans, BlockStyle.LIST_ITEM, TextAlignment.START, indent = false)
            }
        }

        private fun splitCells(row: String): List<String> = row.trim().trim('|')
            .split(Regex("(?<!\\\\)\\|"))
            .map { it.trim().replace("\\|", "|") }

        /** Paragraphs, list items and image captions: everything made of consecutive text lines. */
        private fun readParagraph() {
            while (index < lines.size) {
                val line = lines[index]
                // Lines underlined together are one heading.
                if (paragraphStyle == BlockStyle.BODY && paragraph != null && SETEXT_UNDERLINE.matches(line)) {
                    paragraphStyle = if (line.trimStart()[0] == '=') BlockStyle.TITLE else BlockStyle.HEADING1
                    paragraphKeep = true
                    paragraph?.toBlock()?.text?.let { out.anchor(headingAnchor(it)) }
                    index++
                    break
                }
                // A heading underline after a list item or a caption ends it; alone it is ordinary text.
                if (line.isBlank() || isOtherBlockStart(line) || (SETEXT_UNDERLINE.matches(line) && paragraph != null)) break
                val image = IMAGE_LINE.matchAt(line, 0)
                if (image != null) {
                    val caption = image.groupValues[1].trim()
                    if (caption.isNotEmpty()) {
                        startParagraph(BlockStyle.CAPTION)
                        paragraph?.append(caption, emptySet(), null)
                    }
                    index++
                    continue
                }
                val item = LIST_ITEM.matchAt(line, 0)
                if (item != null) {
                    val marker = item.groupValues[1]
                    val prefix = if (marker.first().isDigit()) "$marker " else "$BULLET "
                    startParagraph(BlockStyle.LIST_ITEM)
                    paragraph?.append(prefix, emptySet(), null)
                    render(item.groupValues[2], emptySet(), null, paragraph!!)
                    index++
                    // An indented continuation line belongs to the same item.
                    if (index < lines.size && lines[index].startsWith("  ") && lines[index].isNotBlank() && !isBlockStart(lines[index])) {
                        paragraph?.append(" ", emptySet(), null)
                        render(lines[index].trim(), emptySet(), null, paragraph!!)
                        index++
                    }
                    continue
                }
                val hardBreak = line.endsWith("  ") || line.endsWith("\\")
                val text = if (line.endsWith("\\")) line.dropLast(1) else line
                if (paragraph == null) startParagraph(BlockStyle.BODY)
                render(text.trim(), emptySet(), null, paragraph!!)
                index++
                if (index < lines.size && !lines[index].isBlank() && !isBlockStart(lines[index])) {
                    if (hardBreak) paragraph?.appendLineBreak() else paragraph?.append(" ", emptySet(), null)
                }
            }
            flush()
        }

        /** Whether [line] can only start something new, never continue the block before it. */
        private fun isBlockStart(line: String): Boolean = isOtherBlockStart(line) || SETEXT_UNDERLINE.matches(line) ||
            LIST_ITEM.matches(line) || IMAGE_LINE.matches(line)

        /**
         * Block starts that end whatever came before them. List items and image captions are left
         * out on purpose: [readParagraph] consumes those itself, so breaking on them would leave
         * the reader circling over the same line.
         */
        private fun isOtherBlockStart(line: String): Boolean = FENCE.matches(line) || HEADING.matches(line) ||
            HORIZONTAL_RULE.matches(line) || line.trimStart().startsWith('>')
    }

    // ---- inline syntax -----------------------------------------------------------------------------------------

    /** The anchor of a heading, derived the way GitHub does: lower case, punctuation dropped, spaces as hyphens. */
    private fun headingAnchor(heading: String): String = heading.lowercase()
        .filter { it.isLetterOrDigit() || it == ' ' || it == '-' || it == '_' }
        .trim()
        .replace(' ', '-')

    private class LinkEnd(val labelEnd: Int, val url: String, val end: Int)

    private class Emphasis(val delimiterLength: Int, val close: Int, val style: InlineStyle)

    /** CommonMark-ish inline syntax: emphasis, code spans, links, images and backslash escapes. */
    private fun render(text: String, styles: Set<InlineStyle>, link: String?, out: ParagraphBuffer) {
        var i = 0
        val n = text.length
        val plain = StringBuilder()
        fun flushPlain() {
            if (plain.isNotEmpty()) {
                out.append(plain.toString(), styles, link)
                plain.setLength(0)
            }
        }
        while (i < n) {
            val c = text[i]
            if (c == '\\' && i + 1 < n && text[i + 1] in ESCAPABLE) {
                plain.append(text[i + 1])
                i += 2
            } else if (c == '`') {
                var runLength = 0
                while (i + runLength < n && text[i + runLength] == '`') runLength++
                val closing = text.indexOf("`".repeat(runLength), i + runLength)
                if (closing < 0) {
                    plain.append(c)
                    i++
                } else {
                    val code = text.substring(i + runLength, closing)
                    // A span that both starts and ends with a space drops exactly one of each.
                    val content = if (code.length >= 2 && code.startsWith(' ') && code.endsWith(' ') && code.isNotBlank()) {
                        code.substring(1, code.length - 1)
                    } else {
                        code
                    }
                    flushPlain()
                    out.append(content.ifBlank { " " }, styles + InlineStyle.MONOSPACE, null)
                    i = closing + runLength
                }
            } else if (c == '!' && i + 1 < n && text[i + 1] == '[') {
                val parsed = findLinkEnd(text, i + 1)
                if (parsed == null) {
                    plain.append(c)
                    i++
                } else {
                    flushPlain()
                    out.append(text.substring(i + 2, parsed.labelEnd).trim(), styles, null)
                    i = parsed.end
                }
            } else if (c == '[') {
                val parsed = findLinkEnd(text, i)
                if (parsed == null) {
                    plain.append(c)
                    i++
                } else {
                    flushPlain()
                    render(text.substring(i + 1, parsed.labelEnd), styles, parsed.url.ifBlank { null }, out)
                    i = parsed.end
                }
            } else {
                val emphasis = matchEmphasis(text, i)
                if (emphasis == null) {
                    plain.append(c)
                    i++
                } else {
                    flushPlain()
                    render(text.substring(i + emphasis.delimiterLength, emphasis.close), styles + emphasis.style, link, out)
                    i = emphasis.close + emphasis.delimiterLength
                }
            }
        }
        flushPlain()
    }

    /** Parses `[label](url)` whose opening bracket is at [from]; null when the brackets do not form a link. */
    private fun findLinkEnd(text: String, from: Int): LinkEnd? {
        var depth = 0
        var labelEnd = -1
        var k = from
        while (k < text.length) {
            when (text[k]) {
                '\\' -> k++
                '[' -> depth++
                ']' -> {
                    depth--
                    if (depth == 0) {
                        labelEnd = k
                        break
                    }
                }
            }
            k++
        }
        if (labelEnd < 0 || text.getOrNull(labelEnd + 1) != '(') return null
        var parenDepth = 0
        k = labelEnd + 1
        while (k < text.length) {
            when (text[k]) {
                '\\' -> k++
                '(' -> parenDepth++
                ')' -> {
                    parenDepth--
                    if (parenDepth == 0) return LinkEnd(labelEnd, text.substring(labelEnd + 2, k).substringBefore(' ').trim(), k + 1)
                }
            }
            k++
        }
        return null
    }

    /** `**bold**`, `__bold__`, `*italic*`, `~~strike~~`. The closing delimiter must follow non-space. */
    private fun matchEmphasis(text: String, at: Int): Emphasis? {
        val c = text[at]
        if (c != '*' && c != '_' && c != '~') return null
        val double = at + 1 < text.length && text[at + 1] == c
        val length = if (double) 2 else 1
        val style = when {
            !double && c == '~' -> return null
            double && c == '~' -> InlineStyle.STRIKE
            double -> InlineStyle.BOLD
            else -> InlineStyle.ITALIC
        }
        val contentStart = at + length
        // An opening delimiter is followed by content, and `_` must not sit inside a word.
        if (contentStart >= text.length || text[contentStart].isWhitespace()) return null
        if (c == '_' && at > 0 && text[at - 1].isLetterOrDigit()) return null
        var k = contentStart
        while (k < text.length) {
            if (text[k] == '\\') {
                k += 2
                continue
            }
            val matchesHere = (0 until length).all { k + it < text.length && text[k + it] == c }
            if (matchesHere && k > contentStart && !text[k - 1].isWhitespace()) {
                // The first mark of a double run ("*a **b** c*") never closes a single one.
                if (!double && k + 1 < text.length && text[k + 1] == c) {
                    k += 2
                    continue
                }
                return Emphasis(length, k, style)
            }
            k++
        }
        return null
    }

    private const val FALLBACK_TITLE = "Untitled"
    private const val BULLET = "•"
    private const val ESCAPABLE = "\\`*_{}[]()#+-.!|~>"

    private val FENCE = Regex("^ {0,3}(`{3,}|~{3,})\\s*(.*)$")
    private val HEADING = Regex("^ {0,3}(#{1,6})\\s+(.*?)\\s*#*\\s*$")
    private val HORIZONTAL_RULE = Regex("^ {0,3}([-*_])(\\s*\\1){2,} {0,3}$")
    private val SETEXT_UNDERLINE = Regex("^ {0,3}(=+|-+)[ \\t]*$")
    private val LIST_ITEM = Regex("^\\s*([-*+]|\\d{1,3}[.)])\\s+(.*)$")
    private val TABLE_SEPARATOR = Regex("^\\s*\\|?\\s*:?-{1,}:?\\s*(\\|\\s*:?-{1,}:?\\s*)*\\|?\\s*$")
    private val IMAGE_LINE = Regex("^\\s*!\\[([^\\]]*)]\\(.*\\)\\s*$")
}
