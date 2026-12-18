package io.leafbook.core.parser.txt

import io.leafbook.core.common.text.CharUtils
import io.leafbook.core.model.BlockStyle
import io.leafbook.core.model.BookFormat
import io.leafbook.core.model.BookMetadata
import io.leafbook.core.model.Chapter
import io.leafbook.core.model.ContentBlock
import io.leafbook.core.model.TocEntry
import io.leafbook.core.parser.InMemoryDocument
import io.leafbook.core.parser.encoding.CharsetDetector

/**
 * Plain-text books, the dominant format of Chinese web novels.
 *
 * There is no markup to rely on, so structure is recovered from conventions:
 *  - chapters start with a heading line such as `第一章 …`, `第3回 …`, `Chapter 12 …` or `12、…`;
 *  - otherwise the text is cut into evenly sized parts at paragraph boundaries;
 *  - each line is a paragraph, unless the text is hard-wrapped at a fixed column, in which case
 *    consecutive lines are joined back into paragraphs.
 */
object TxtParser {
    fun parse(bytes: ByteArray, fileName: String): InMemoryDocument {
        val text = CharsetDetector.decode(bytes)
            .replace("\r\n", "\n")
            .replace('\r', '\n')
            .withoutControlCharacters()
        val lines = text.split('\n')
        val hints = readHints(lines, fileName)
        val headings = HeadingDetector().detect(lines)
        val groups = paragraphGroups(lines, headings, detectWrapping(lines))

        val chapters: List<Chapter>
        val toc: List<TocEntry>
        if (headings.size >= MIN_HEADINGS) {
            val built = buildFromHeadings(headings, groups, hints)
            chapters = built.first
            toc = built.second
        } else {
            chapters = buildBySize(groups, hints)
            toc = chapters.mapIndexed { index, chapter -> TocEntry(title = chapter.title, chapterIndex = index) }
        }

        val metadata = BookMetadata(
            title = hints.title,
            author = hints.author,
            format = BookFormat.TXT,
            chapterCount = chapters.size,
            chapterSizes = chapters.map { it.charCount.toLong() },
        )
        return InMemoryDocument(metadata, chapters, toc)
    }

    // ---- structure ---------------------------------------------------------------------------------------------

    private enum class HeadingKind { VOLUME, CHAPTER }

    private class Heading(val line: Int, val title: String, val kind: HeadingKind, val level: Int, val numbered: Boolean)

    private class HeadingMatch(val kind: HeadingKind, val numbered: Boolean = false, val number: Int = 0)

    /** One paragraph: a single line, or several consecutive lines when the text is hard-wrapped. */
    private class Group(val firstLine: Int, val text: String)

    private class Hints(var title: String, var author: String)

    private fun buildFromHeadings(headings: List<Heading>, groups: List<Group>, hints: Hints): Pair<List<Chapter>, List<TocEntry>> {
        val chapters = ArrayList<Chapter>()
        val toc = ArrayList<TocEntry>()
        val cjk = CharUtils.startsWithCjk(hints.title) || headings.first().title.any { CharUtils.isIdeograph(it.code) }

        // Text before the first heading becomes a short preamble chapter when it says anything.
        val preamble = groups.filter { it.firstLine < headings.first().line && !isHeaderLine(it.text) }
        if (preamble.sumOf { it.text.length } >= MIN_PREAMBLE_CHARS) {
            val title = if (cjk) PREAMBLE_TITLE_CJK else PREAMBLE_TITLE_LATIN
            toc += TocEntry(title = title, chapterIndex = chapters.size)
            chapters += Chapter(chapters.size, title, preamble.map(::paragraphBlock))
        }

        var carryOver = ArrayList<Heading>()
        for ((position, heading) in headings.withIndex()) {
            val end = headings.getOrNull(position + 1)?.line ?: Int.MAX_VALUE
            // A heading with nothing under it (a bare volume title) belongs to the chapter that follows.
            if (groups.none { it.firstLine in (heading.line + 1) until end } && position < headings.lastIndex) {
                carryOver += heading
                toc += TocEntry(title = heading.title, chapterIndex = chapters.size, level = heading.level)
                continue
            }
            val blocks = ArrayList<ContentBlock>()
            for (pending in carryOver) {
                blocks += ContentBlock.TextBlock(text = pending.title, style = BlockStyle.HEADING1, indent = false, keepWithNext = true)
            }
            carryOver = ArrayList()
            blocks += ContentBlock.TextBlock(
                text = heading.title,
                style = BlockStyle.HEADING1,
                indent = false,
                keepWithNext = true,
            )
            groups.filter { it.firstLine in (heading.line + 1) until end }.forEach { blocks += paragraphBlock(it) }
            toc += TocEntry(title = heading.title, chapterIndex = chapters.size, level = heading.level)
            chapters += Chapter(chapters.size, heading.title, blocks)
        }
        return chapters to toc
    }

    private fun buildBySize(groups: List<Group>, hints: Hints): List<Chapter> {
        val cjk = CharUtils.startsWithCjk(hints.title) || groups.firstOrNull()?.text?.let(CharUtils::startsWithCjk) == true
        fun partTitle(number: Int): String = if (cjk) "$PART_LABEL_CJK$number$PART_SUFFIX_CJK" else "$PART_LABEL_LATIN $number"

        if (groups.sumOf { it.text.length } <= TARGET_PART_CHARS * 2) {
            val title = hints.title.ifBlank { FALLBACK_TITLE }
            return listOf(Chapter(0, title, groups.map(::paragraphBlock)))
        }
        val chapters = ArrayList<Chapter>()
        var current = ArrayList<ContentBlock>()
        var currentChars = 0
        for (group in groups) {
            if (currentChars >= TARGET_PART_CHARS) {
                chapters += Chapter(chapters.size, partTitle(chapters.size + 1), current)
                current = ArrayList()
                currentChars = 0
            }
            current += paragraphBlock(group)
            currentChars += group.text.length
        }
        if (current.isNotEmpty()) chapters += Chapter(chapters.size, partTitle(chapters.size + 1), current)
        return chapters
    }

    private fun paragraphBlock(group: Group): ContentBlock.TextBlock = ContentBlock.TextBlock(text = group.text)

    /** Paragraphs in reading order; heading lines always separate them. */
    private fun paragraphGroups(lines: List<String>, headings: List<Heading>, wrap: WrapInfo): List<Group> {
        val headingLines = headings.mapTo(HashSet()) { it.line }
        val groups = ArrayList<Group>()
        var start = -1
        fun close(end: Int) {
            if (start < 0) return
            val text = joinLines(lines, start, end, wrap.wrapped)
            if (text.isNotEmpty()) groups += Group(start, text)
            start = -1
        }
        for (index in lines.indices) {
            if (index in headingLines || lines[index].isBlank()) {
                close(index)
            } else if (start < 0) {
                start = index
            } else if (!wrap.wrapped || lines[index - 1].trim().length < wrap.shortLine) {
                close(index)
                start = index
            }
        }
        close(lines.size)
        return groups
    }

    private class WrapInfo(val wrapped: Boolean, val shortLine: Int)

    /**
     * Hard-wrapping shows in adjacent lines that keep a sentence going: the previous line does not
     * end a sentence and the next one starts in lower case. Chinese text is never wrapped this way.
     * In such a text a line that stops well short of the usual column ends its paragraph, which is
     * how a heading or a paragraph's last line is told apart from the ones in the middle of it.
     */
    private fun detectWrapping(lines: List<String>): WrapInfo {
        var adjacent = 0
        var continuesSentence = 0
        for (index in lines.indices) {
            val line = lines[index]
            if (line.isBlank()) continue
            val next = lines.getOrNull(index + 1) ?: continue
            if (next.isBlank()) continue
            adjacent++
            if (line.last() !in SENTENCE_ENDS && next.first().isLowerCase()) continuesSentence++
        }
        val wrapped = adjacent >= MIN_WRAPPED_SAMPLE && continuesSentence.toDouble() / adjacent >= WRAP_RATIO
        if (!wrapped) return WrapInfo(wrapped = false, shortLine = 0)
        val lengths = lines.filter { it.isNotBlank() }.map { it.trim().length }.sorted()
        val typical = lengths[(lengths.size - 1) * TYPICAL_LINE_PERCENTILE / 100]
        return WrapInfo(wrapped = true, shortLine = typical * SHORT_LINE_SHARE / 100)
    }

    private fun joinLines(lines: List<String>, from: Int, to: Int, wrapped: Boolean): String {
        val pieces = ArrayList<String>()
        for (index in from until to) lines[index].trim().takeIf { it.isNotEmpty() }?.let(pieces::add)
        if (pieces.isEmpty()) return ""
        if (pieces.size == 1 || !wrapped) return pieces.first()
        val out = StringBuilder()
        for (piece in pieces) {
            when {
                out.isEmpty() -> out.append(piece)
                // A word hyphenated at the end of a line is one word.
                out.last() == '-' && out.length > 1 && out[out.length - 2].isLetter() && piece[0].isLetter() -> {
                    out.setLength(out.length - 1)
                    out.append(piece)
                }
                else -> out.append(' ').append(piece)
            }
        }
        return out.toString()
    }

    // ---- heading detection -------------------------------------------------------------------------------------

    private class HeadingDetector {
        fun detect(lines: List<String>): List<Heading> {
            val candidates = ArrayList<Heading>()
            var lastNumbered = -1
            var seenVolume = false
            var nonEmpty = 0
            for (index in lines.indices) {
                val line = lines[index].trim()
                if (line.isEmpty()) continue
                nonEmpty++
                if (line.length > MAX_HEADING_LENGTH) continue
                val match = classify(line) ?: continue
                if (match.numbered) {
                    // Numbered headings only count while they keep counting up, which rules out lists.
                    val allowed = if (lastNumbered < 0) {
                        match.number <= FIRST_NUMBERED_TOLERANCE
                    } else {
                        match.number in (lastNumbered + 1)..(lastNumbered + GAP_TOLERANCE)
                    }
                    if (!allowed) continue
                    lastNumbered = match.number
                }
                if (match.kind == HeadingKind.VOLUME) seenVolume = true
                candidates += Heading(
                    line = index,
                    title = line,
                    kind = match.kind,
                    level = when {
                        match.kind == HeadingKind.VOLUME -> 0
                        seenVolume -> 1
                        else -> 0
                    },
                    numbered = match.numbered,
                )
            }
            // A book "structured" only by two numbered lines is more likely to contain a list.
            val structural = candidates.count { !it.numbered }
            if (structural < MIN_HEADINGS && candidates.size < MIN_NUMBERED_HEADINGS) return emptyList()
            // A text where a quarter of all lines "look like headings" has no headings at all – once there
            // are enough lines to tell; a two-chapter story is mostly headings by nature.
            val mostlyHeadings = nonEmpty >= MIN_LINES_FOR_SHARE_RULE && candidates.size > nonEmpty * MAX_HEADING_SHARE
            return if (mostlyHeadings) emptyList() else candidates
        }
    }

    private fun classify(line: String): HeadingMatch? {
        val first = line[0]
        return when {
            first == '第' || first == '卷' -> classifyChineseNumbered(line)
            first.isDigit() -> classifyNumbered(line)
            first in 'A'..'Z' -> classifyEnglish(line)
            else -> classifyNamed(line)
        }
    }

    /** `第一章 风起`, `第 12 回`, `第一卷 …`, and `卷三 …` where the number follows the word. */
    private fun classifyChineseNumbered(line: String): HeadingMatch? {
        val hasDi = line[0] == '第'
        var i = skipSpaces(line, 1)
        val numberStart = i
        while (i < line.length && line[i] in NUMBER_CHARACTERS) i++
        if (i == numberStart) return null
        i = skipSpaces(line, i)
        val marker = line.getOrNull(i) ?: return null
        val kind = when {
            hasDi && marker in VOLUME_MARKERS -> HeadingKind.VOLUME
            hasDi && marker in CHAPTER_MARKERS -> HeadingKind.CHAPTER
            hasDi -> return null
            else -> HeadingKind.VOLUME
        }
        val remainder = line.substring(i + if (hasDi) 1 else 0).trimStart { it in TITLE_SEPARATORS }.trim()
        if (!plausibleTitle(remainder)) return null
        return HeadingMatch(kind)
    }

    /** `12、标题`, `3. 标题`, `7：标题`. */
    private fun classifyNumbered(line: String): HeadingMatch? {
        if (line.length > MAX_NUMBERED_LENGTH) return null
        var i = 0
        while (i < line.length && line[i] in '0'..'9') i++
        if (i !in 1..4 || i >= line.length || line[i] !in NUMBERED_SEPARATORS) return null
        val remainder = line.substring(i + 1).trimStart { it in TITLE_SEPARATORS }.trim()
        if (remainder.isEmpty() || remainder.first().isDigit() || !plausibleTitle(remainder)) return null
        return HeadingMatch(HeadingKind.CHAPTER, numbered = true, number = line.substring(0, i).toInt())
    }

    /** `Chapter 1`, `PART II`, `Book Three`, `Prologue`. */
    private fun classifyEnglish(line: String): HeadingMatch? {
        if (line in ENGLISH_SOLO_KEYWORDS) return HeadingMatch(HeadingKind.CHAPTER)
        val match = ENGLISH_HEADING.matchAt(line, 0) ?: return null
        val remainder = match.groupValues[3].trimStart { it in TITLE_SEPARATORS }.trim()
        if (!plausibleTitle(remainder)) return null
        val keyword = match.groupValues[1].lowercase()
        return HeadingMatch(if (keyword in ENGLISH_VOLUME_KEYWORDS) HeadingKind.VOLUME else HeadingKind.CHAPTER)
    }

    /** `楔子`, `序章`, `后记`, `番外三 小剧场` – the keyword must stand alone or be followed by a title. */
    private fun classifyNamed(line: String): HeadingMatch? {
        for (keyword in NAMED_HEADINGS) {
            if (!line.startsWith(keyword)) continue
            val rest = line.substring(keyword.length)
            val numbers = rest.takeWhile { it in NUMBER_CHARACTERS }.length
            val remainder = rest.substring(numbers)
            // A word directly after the keyword makes this an ordinary sentence ("后记中他写道").
            if (remainder.isNotEmpty() && Character.isLetter(remainder.codePointAt(0))) continue
            if (remainder.length > MAX_TITLE_LENGTH || remainder.any { it in SENTENCE_BREAKS }) continue
            return HeadingMatch(HeadingKind.CHAPTER)
        }
        return null
    }

    private fun skipSpaces(line: String, from: Int): Int {
        var i = from
        while (i < line.length && line[i].isWhitespace()) i++
        return i
    }

    private fun plausibleTitle(title: String): Boolean =
        title.length <= MAX_TITLE_LENGTH && title.none { it in SENTENCE_BREAKS }

    // ---- title and author --------------------------------------------------------------------------------------

    private fun readHints(lines: List<String>, fileName: String): Hints {
        val baseName = fileName.substringBeforeLast('.').trim()
        val hints = Hints(title = baseName.ifBlank { FALLBACK_TITLE }, author = "")

        // From the file name: "《书名》作者", "书名_作者", "书名 - 作者" (also "作者-书名", see below).
        val parts = splitNameParts(baseName)
        val quoted = QUOTED_TITLE.find(baseName)
        if (quoted != null) {
            hints.title = quoted.groupValues[1].trim()
            hints.author = authorLabel(quoted.groupValues[2])
        } else if (parts.size == 2) {
            hints.title = parts[0]
            hints.author = parts[1]
        }

        // The first lines often state title and author outright; they beat the file name.
        var headerTitle: String? = null
        var headerAuthor: String? = null
        for (line in lines.asSequence().map { it.trim() }.filter { it.isNotEmpty() }.take(HEADER_SCAN_LINES)) {
            val match = HEADER_LINE.matchAt(line, 0) ?: continue
            val value = match.groupValues[2].trim()
            if (match.groupValues[1].lowercase() in AUTHOR_LABELS) headerAuthor = value else headerTitle = value
        }
        if (headerAuthor != null) {
            // "作者-书名" is as common as "书名_作者": the header tells the two apart.
            if (parts.size == 2 && parts[0].contains(headerAuthor)) hints.title = parts[1]
            hints.author = headerAuthor
        }
        if (headerTitle != null) hints.title = headerTitle
        return hints
    }

    /**
     * Splits "书名_作者", "书名 - 作者", "《书名》作者"-style names into their parts. A bare hyphen only
     * separates Chinese names ("作者-书名"), because Western titles are full of hyphenated words.
     */
    private fun splitNameParts(baseName: String): List<String> {
        val separators = NAME_SEPARATORS + if (baseName.any { CharUtils.isIdeograph(it.code) }) charArrayOf('-') else CharArray(0)
        return baseName.split(*separators)
            .flatMap { it.split(" - ", " – ") }
            .map { it.trim() }
            .filter { it.isNotEmpty() }
    }

    private val NAME_SEPARATORS = charArrayOf('_', '—', '－', '|', '【', '】', '[', ']', '(', ')', '（', '）', '・')

    private fun isHeaderLine(text: String): Boolean = HEADER_LINE.matches(text)

    /** Strips the decorations around an author as written in a file name: `（作者：X）`, `[X]`, `- X`. */
    private fun authorLabel(raw: String): String = raw
        .removePrefix("作者").removePrefix("author")
        .trim(' ', '(', '（', '[', '【', '-', '—', ':', '：', ')', '）', ']', '】')
        .trim(' ', '(', '（', '[', '【', '-', '—', ':', '：', ')', '）', ']', '】')

    private fun String.withoutControlCharacters(): String {
        var invalid = false
        for (c in this) {
            if ((c < ' ' && c != '\n' && c != '\r' && c != '\t') || c == '\uFFFE' || c == '\uFFFF') {
                invalid = true
                break
            }
        }
        if (!invalid) return this
        val out = StringBuilder(length)
        for (c in this) if (c >= ' ' || c == '\n' || c == '\r' || c == '\t') out.append(c)
        return out.toString()
    }

    private const val MIN_HEADINGS = 2
    private const val MIN_NUMBERED_HEADINGS = 3
    private const val MIN_PREAMBLE_CHARS = 40
    private const val TARGET_PART_CHARS = 6000
    private const val MAX_HEADING_LENGTH = 120
    private const val MAX_NUMBERED_LENGTH = 56
    private const val MAX_TITLE_LENGTH = 40
    private const val MAX_HEADING_SHARE = 0.25
    private const val MIN_LINES_FOR_SHARE_RULE = 16
    private const val TYPICAL_LINE_PERCENTILE = 90
    private const val SHORT_LINE_SHARE = 60
    private const val FIRST_NUMBERED_TOLERANCE = 2
    private const val GAP_TOLERANCE = 3
    private const val HEADER_SCAN_LINES = 60
    private const val MIN_WRAPPED_SAMPLE = 4
    private const val WRAP_RATIO = 0.25

    private const val PREAMBLE_TITLE_CJK = "前言"
    private const val PREAMBLE_TITLE_LATIN = "Introduction"
    private const val PART_LABEL_CJK = "第 "
    private const val PART_SUFFIX_CJK = " 部分"
    private const val PART_LABEL_LATIN = "Part"
    private const val FALLBACK_TITLE = "Untitled"

    private const val NUMBER_CHARACTERS = "0123456789０１２３４５６７８９零〇一二三四五六七八九十百千万两"
    private const val CHAPTER_MARKERS = "章回节集话幕折"
    private const val VOLUME_MARKERS = "卷部篇"
    private const val TITLE_SEPARATORS = " \t:：.．,，、·・-－—–|"
    private const val NUMBERED_SEPARATORS = "、.．,，:：-－—–"
    private const val SENTENCE_BREAKS = "。，；：！？…、"
    private const val SENTENCE_ENDS = ".!?。！？…\"'”’）)」』"

    private val NAMED_HEADINGS = listOf(
        "完本感言", "序章", "序言", "楔子", "引子", "前言", "自序", "引言", "后记", "后序", "尾声", "终章", "终卷", "附录", "番外", "编外",
    )

    private val ENGLISH_HEADING = Regex(
        "^(Chapter|PART|Part|BOOK|Book|Prologue|PROLOGUE|Epilogue|EPILOGUE|Preface|PREFACE|Introduction|INTRODUCTION|Interlude|Section|SECTION|Act|ACT)\\s+" +
            "(\\d{1,4}|[IVXLC]{1,7}|[A-Z][a-z]+)\\b[\\s:.\\-–—]*(.*)$",
    )
    private val ENGLISH_SOLO_KEYWORDS = setOf("Prologue", "PROLOGUE", "Epilogue", "EPILOGUE", "Preface", "PREFACE", "Introduction", "INTRODUCTION", "Interlude")
    private val ENGLISH_VOLUME_KEYWORDS = setOf("part", "book", "act")

    private val QUOTED_TITLE = Regex("""^[《「“"](.+?)[》」”"]\s*(.*)$""")
    private val HEADER_LINE = Regex("^(书名|标题|作者|著者|author|title|book)\\s*[:：]\\s*(.+)$", RegexOption.IGNORE_CASE)
    private val AUTHOR_LABELS = setOf("作者", "著者", "author")
}
