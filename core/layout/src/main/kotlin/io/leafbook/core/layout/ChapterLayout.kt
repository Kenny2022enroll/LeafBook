package io.leafbook.core.layout

/** A page of a chapter: a run of consecutive lines of the chapter's [ChapterLayout]. */
class Page internal constructor(
    val index: Int,
    val firstLine: Int,
    val lineCount: Int,
    /** What the lines of the page take up, gaps included; the page height only when it is full. */
    val height: Float,
    /** Chapter offset of the first character on the page. */
    val startOffset: Int,
    /** Chapter offset just past the last character on the page. */
    val endOffset: Int,
) {
    init {
        require(lineCount > 0) { "a page needs at least one line" }
    }

    val lastLine: Int get() = firstLine + lineCount - 1
}

/**
 * A chapter arranged for a screen: its lines, the pages they form, and the ways back and forth
 * between text positions and what is shown.
 *
 * Everything here is derived from [lines] and works in chapter text offsets, which do not change
 * with the font size, the screen or the margins. A position saved on one device therefore lands
 * on the same passage on another, even though the page numbers differ.
 */
class ChapterLayout internal constructor(
    val lines: List<LayoutLine>,
    val pages: List<Page>,
    /** Height available to the lines on one page. */
    val pageHeight: Float,
    /**
     * Which rows of the chapter ended up on the pages, in reading order.
     *
     * A scene break at the edge of a page is left out, so the pages hold fewer rows than the
     * chapter has and their numbers no longer line up. These indices say which rows the pages
     * hold, which is what lets the reader put the right words on the right page.
     */
    val keptIndices: IntArray = IntArray(lines.size) { it },
) {
    /** Top of each line when the chapter flows without page breaks (scroll mode). */
    private val tops: FloatArray

    /** Height of the whole chapter without page breaks (scroll mode). */
    val contentHeight: Float

    init {
        val tops = FloatArray(lines.size)
        var y = 0f
        for ((index, line) in lines.withIndex()) {
            if (index > 0) y += line.spaceBefore
            tops[index] = y
            y += line.height
        }
        this.tops = tops
        contentHeight = y
    }

    val isEmpty: Boolean get() = lines.isEmpty()

    val pageCount: Int get() = pages.size

    /**
     * The page that shows the character at [offset]: the last page that starts at or before it.
     * A picture-only page and the page after it share an offset, and that offset is the text that
     * follows the picture, so it is the later page that is meant. Returns -1 for an empty chapter.
     */
    fun pageFor(offset: Int): Int {
        if (pages.isEmpty()) return -1
        var low = 0
        var high = pages.lastIndex
        while (low < high) {
            val middle = (low + high + 1) ushr 1
            if (pages[middle].startOffset <= offset) low = middle else high = middle - 1
        }
        return low
    }

    /**
     * The first page that starts exactly at [offset], or -1 if none does. Progress is saved as the
     * first offset of the page being read; reopening with this lands on that very page, where
     * [pageFor] would skip a picture-only page and open the one after it.
     */
    fun pageStartingAt(offset: Int): Int {
        var low = 0
        var high = pages.size
        while (low < high) {
            val middle = (low + high) ushr 1
            if (pages[middle].startOffset < offset) low = middle + 1 else high = middle
        }
        return if (low < pages.size && pages[low].startOffset == offset) low else -1
    }

    /**
     * The line that shows the character at [offset], or the last line with text for an offset at
     * or past the end of the chapter; -1 when the chapter has no text. An offset between two lines
     * (a separator) belongs to the line that follows.
     */
    fun lineAt(offset: Int): Int {
        val line = firstLineEndingAfter(offset)
        if (line < lines.size) return line
        // Past the end: the last line that carries characters, if there is one.
        return lines.indexOfLast { it.hasText }
    }

    /** The first line that ends after [offset], or [lines.size] when none does. */
    private fun firstLineEndingAfter(offset: Int): Int {
        var low = 0
        var high = lines.size
        while (low < high) {
            val middle = (low + high) ushr 1
            if (lines[middle].end > offset) high = middle else low = middle + 1
        }
        return low
    }

    /** The lines that show any character of `[start, end)`, or null when none does. */
    fun linesIn(start: Int, end: Int): IntRange? {
        if (end <= start) return null
        val first = firstLineEndingAfter(start)
        if (first >= lines.size || lines[first].start >= end) return null
        var last = first
        while (last + 1 < lines.size && lines[last + 1].start < end) last++
        return first..last
    }

    /** Distance from the top of the chapter to the top of [line] when the chapter flows without pages. */
    fun topOfLine(line: Int): Float = if (lines.isEmpty()) 0f else tops[line.coerceIn(0, tops.lastIndex)]

    /** The line at height [y] in scroll mode, or -1 when the chapter is empty. */
    fun lineAtY(y: Float): Int {
        if (lines.isEmpty()) return -1
        var low = 0
        var high = lines.lastIndex
        while (low < high) {
            val middle = (low + high + 1) ushr 1
            if (tops[middle] <= y) low = middle else high = middle - 1
        }
        return low
    }

    /** The chapter offset shown at height [y] in scroll mode; 0 when the chapter is empty. */
    fun offsetAtY(y: Float): Int = lines.getOrNull(lineAtY(y))?.start ?: 0
}
