package io.leafbook.core.layout

/** What the paginator may move to make pages read well. Both can be switched off by the reader. */
data class PageBreakRules(
    /** A heading never ends a page with its text on the next one. */
    val keepHeadingsWithNext: Boolean = true,
    /** A paragraph does not leave a single line behind at the bottom or the top of a page. */
    val widowsAndOrphans: Boolean = true,
)

/**
 * Cuts the lines of a chapter into pages.
 *
 * The lines arrive measured, so this is pure arithmetic and never looks at the text. It fills each
 * page from the top and then moves as few lines as possible to the next page to keep headings with
 * what follows them and to spare paragraphs a lone first or last line. A row that is taller than a
 * page (a full-page picture) gets a page of its own.
 */
object Paginator {
    private const val EPSILON = 0.01f

    fun paginate(lines: List<LayoutLine>, pageHeight: Float, rules: PageBreakRules = PageBreakRules()): ChapterLayout {
        require(pageHeight > 0f && !pageHeight.isNaN()) { "pageHeight must be positive" }
        val kept = ArrayList<LayoutLine>(lines.size)
        val keptIndices = ArrayList<Int>(lines.size)
        val pages = ArrayList<Page>(lines.size / 4)
        for (bounds in rawPages(lines, pageHeight, rules)) {
            var from = bounds[0]
            var to = bounds[1]
            // A scene break at the edge of a page says nothing the page break does not say already.
            while (from < to && lines[from].kind == LineKind.DIVIDER) from++
            while (to > from && lines[to - 1].kind == LineKind.DIVIDER) to--
            if (from == to) continue
            val firstLine = kept.size
            for (index in from until to) keptIndices += index
            kept.addAll(lines.subList(from, to))
            val lastLine = kept.size - 1
            pages += Page(
                index = pages.size,
                firstLine = firstLine,
                lineCount = lastLine - firstLine + 1,
                height = heightFor(kept, firstLine, lastLine),
                startOffset = kept[firstLine].start,
                endOffset = kept[lastLine].end,
            )
        }
        return ChapterLayout(kept, pages, pageHeight, keptIndices.toIntArray())
    }

    /** Half-open `[from, to)` line ranges of the pages, still with scene breaks on their edges. */
    private fun rawPages(lines: List<LayoutLine>, pageHeight: Float, rules: PageBreakRules): List<IntArray> {
        val pages = ArrayList<IntArray>()
        var start = 0
        while (start < lines.size) {
            var end = fill(lines, start, pageHeight)
            // A row taller than a page cannot be split: it gets a page to itself.
            if (end == start) end = start + 1
            end = polish(lines, start, end, rules)
            pages += intArrayOf(start, end)
            start = end
        }
        return pages
    }

    /** Fills a page from [start] until the next row no longer fits. */
    private fun fill(lines: List<LayoutLine>, start: Int, pageHeight: Float): Int {
        var used = 0f
        var index = start
        while (index < lines.size) {
            val line = lines[index]
            // The first row sits at the top of the page and needs no gap above it.
            val cost = if (index == start) line.height else line.height + line.spaceBefore
            if (index > start && used + cost > pageHeight + EPSILON) break
            used += cost
            index++
        }
        return index
    }

    /** Moves the end of the page back until no rule objects to it. */
    private fun polish(lines: List<LayoutLine>, start: Int, end: Int, rules: PageBreakRules): Int {
        var settled = end
        while (true) {
            var next = settled
            if (rules.keepHeadingsWithNext) next = keepHeadingWithNext(lines, start, next)
            if (rules.widowsAndOrphans) {
                next = avoidOrphanAtBottom(lines, start, next)
                next = avoidWidowAtTop(lines, start, next)
            }
            // Each rule only ever moves the end back, so this ends with the page no fuller than before.
            if (next >= settled) return settled
            settled = next
        }
    }

    private fun keepHeadingWithNext(lines: List<LayoutLine>, start: Int, end: Int): Int {
        if (end >= lines.size || end <= start + 1) return end
        val last = lines[end - 1]
        if (!last.keepWithNext || lines[end].blockIndex == last.blockIndex) return end
        val blockStart = startOfBlockOnPage(lines, start, end - 1)
        // A heading that opens the page stays: there is nowhere earlier on this page to put it.
        return if (blockStart == start) end else blockStart
    }

    /** The first line of a paragraph does not stay behind alone at the bottom of the page. */
    private fun avoidOrphanAtBottom(lines: List<LayoutLine>, start: Int, end: Int): Int {
        if (end >= lines.size || end <= start + 1) return end
        val last = lines[end - 1]
        if (lines[end].blockIndex != last.blockIndex) return end
        val blockStart = startOfBlockOnPage(lines, start, end - 1)
        return if (blockStart == end - 1 && blockStart > start) blockStart else end
    }

    /** The last line of a paragraph does not end up alone at the top of the next page. */
    private fun avoidWidowAtTop(lines: List<LayoutLine>, start: Int, end: Int): Int {
        if (end >= lines.size || end <= start + 1) return end
        val next = lines[end]
        val blockEndsThere = end + 1 >= lines.size || lines[end + 1].blockIndex != next.blockIndex
        if (!blockEndsThere || lines[end - 1].blockIndex != next.blockIndex) return end
        val blockStart = startOfBlockOnPage(lines, start, end - 1)
        val onThisPage = end - blockStart
        return when {
            // Three or more lines here: hand one over, two stay and two open the next page.
            onThisPage >= 3 -> end - 1
            // Two lines here: both go, unless that would leave the page empty.
            blockStart > start -> blockStart
            else -> end
        }
    }

    /** Index of the first line that the block of [line] has on the page that starts at [start]. */
    private fun startOfBlockOnPage(lines: List<LayoutLine>, start: Int, line: Int): Int {
        val block = lines[line].blockIndex
        var index = line
        while (index > start && lines[index - 1].blockIndex == block) index--
        return index
    }

    private fun heightFor(lines: List<LayoutLine>, first: Int, last: Int): Float {
        var height = 0f
        for (index in first..last) height += lines[index].height + (if (index == first) 0f else lines[index].spaceBefore)
        return height
    }
}
