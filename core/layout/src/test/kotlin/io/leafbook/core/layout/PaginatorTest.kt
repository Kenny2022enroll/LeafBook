package io.leafbook.core.layout

import io.leafbook.core.model.BlockStyle
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PaginatorTest {
    /** [count] lines of [charsPerLine] characters for a block, starting at chapter offset [start]. */
    private fun paragraph(block: Int, count: Int, start: Int = block * 1000, height: Float = 20f, spaceBefore: Float = 0f, charsPerLine: Int = 10, keep: Boolean = false): List<LayoutLine> =
        (0 until count).map { line ->
            LayoutLine(
                blockIndex = block,
                start = start + line * charsPerLine,
                end = start + (line + 1) * charsPerLine,
                height = height,
                baseline = height * 0.8f,
                spaceBefore = if (line == 0) spaceBefore else 0f,
                keepWithNext = keep,
            )
        }

    private fun divider(height: Float = 20f, at: Int = 0) = LayoutLine(-1, at, at, height, kind = LineKind.DIVIDER)

    private fun image(at: Int, height: Float) = LayoutLine(-2, at, at, height, kind = LineKind.IMAGE)

    private fun lineCounts(layout: ChapterLayout) = layout.pages.map { it.lineCount }

    @Test
    fun emptyChapterHasNoPages() {
        val layout = Paginator.paginate(emptyList(), 500f)
        assertTrue(layout.isEmpty)
        assertEquals(0, layout.pageCount)
        assertEquals(-1, layout.pageFor(0))
        assertEquals(-1, layout.pageStartingAt(0))
        assertEquals(-1, layout.lineAt(0))
        assertNull(layout.linesIn(0, 5))
        assertEquals(0f, layout.contentHeight)
        assertEquals(0f, layout.topOfLine(0))
        assertEquals(-1, layout.lineAtY(10f))
    }

    @Test
    fun linesFillPagesUpToTheHeight() {
        val layout = Paginator.paginate(paragraph(0, 12), 100f)
        assertEquals(listOf(5, 5, 2), lineCounts(layout))
        assertEquals(listOf(100f, 100f, 40f), layout.pages.map { it.height })
        assertEquals(listOf(0, 50, 100), layout.pages.map { it.startOffset })
        assertEquals(listOf(50, 100, 120), layout.pages.map { it.endOffset })
        assertEquals(listOf(0, 1, 2), layout.pages.map { it.index })
        assertEquals(4 to 9, layout.pages[0].lastLine to layout.pages[1].lastLine)
    }

    @Test
    fun aGapAboveABlockIsKeptInsideAPageButNotAtItsTop() {
        val lines = paragraph(0, 3) + paragraph(1, 2, start = 30, spaceBefore = 30f)
        val onePage = Paginator.paginate(lines, 130f)
        assertEquals(listOf(5), lineCounts(onePage))
        assertEquals(130f, onePage.pages.single().height)

        // The next block no longer fits and starts the following page flush with its top.
        val twoPages = Paginator.paginate(lines, 100f)
        assertEquals(listOf(3, 2), lineCounts(twoPages))
        assertEquals(listOf(60f, 40f), twoPages.pages.map { it.height })
        assertEquals(30, twoPages.pages[1].startOffset)
    }

    @Test
    fun aHeadingNeverEndsAPage() {
        val heading = paragraph(1, 1, start = 30, spaceBefore = 10f, keep = true)
        val layout = Paginator.paginate(paragraph(0, 3) + heading + paragraph(2, 4, start = 40), 100f)
        // The heading would have fitted at the bottom of page 0; it moves to the text it announces.
        assertEquals(listOf(3, 5), lineCounts(layout))
        assertEquals(30, layout.pages[1].startOffset)
        assertEquals(30, layout.pages[0].endOffset)
    }

    @Test
    fun aStackedHeadingTakesTheSubtitleWithIt() {
        val title = paragraph(1, 1, start = 30, spaceBefore = 10f, keep = true)
        val subtitle = paragraph(2, 1, start = 40, keep = true)
        val layout = Paginator.paginate(paragraph(0, 2) + title + subtitle + paragraph(3, 4, start = 50, height = 30f), 100f)
        // Page 0: two lines (40) + title (10 + 20) = 70; the 30-point line after the subtitle does not fit,
        // so both heading lines move together and open the next page.
        assertEquals(listOf(2, 4, 2), lineCounts(layout))
        assertEquals(30, layout.pages[1].startOffset)
    }

    @Test
    fun aLoneFirstLineMovesToTheNextPage() {
        // Paragraph 1 would put one line on page 0 and three on page 1.
        val layout = Paginator.paginate(paragraph(0, 3) + paragraph(1, 4, start = 30), 80f)
        assertEquals(listOf(3, 4), lineCounts(layout))
        assertEquals(30, layout.pages[1].startOffset)
    }

    @Test
    fun aLoneLastLineIsGivenCompany() {
        // Two lines of paragraph 1 fit on page 0; with three lines the last one would stand alone on page 1.
        val three = Paginator.paginate(paragraph(0, 3) + paragraph(1, 3, start = 30), 100f)
        assertEquals(listOf(3, 3), lineCounts(three))

        // With four lines, three fit on page 0 and one is handed over to join the fourth.
        val four = Paginator.paginate(paragraph(0, 3) + paragraph(1, 4, start = 30), 120f)
        assertEquals(listOf(5, 2), lineCounts(four))
    }

    @Test
    fun nothingIsMovedWhenThePageWouldBeLeftEmpty() {
        // The first line of paragraph 1 opens the page: there is nowhere to move it to.
        val layout = Paginator.paginate(paragraph(1, 3, start = 30) , 20f)
        assertEquals(listOf(1, 1, 1), lineCounts(layout))
    }

    @Test
    fun rulesCanBeSwitchedOff() {
        val lines = paragraph(0, 3) + paragraph(1, 1, start = 30, spaceBefore = 10f, keep = true) + paragraph(2, 4, start = 40)
        val plain = Paginator.paginate(lines, 100f, PageBreakRules(keepHeadingsWithNext = false, widowsAndOrphans = false))
        // 60 + 30 leaves no room for the heading's text, so the heading sits at the bottom.
        assertEquals(listOf(4, 4), lineCounts(plain))
        assertEquals(40, plain.pages[0].endOffset)

        val onlyWidows = Paginator.paginate(lines, 100f, PageBreakRules(keepHeadingsWithNext = false))
        assertEquals(listOf(4, 4), lineCounts(onlyWidows))
    }

    @Test
    fun aRowTallerThanAPageGetsAPageOfItsOwn() {
        val lines = paragraph(0, 1) + image(at = 10, height = 700f) + paragraph(1, 2, start = 10)
        val layout = Paginator.paginate(lines, 500f)
        assertEquals(listOf(1, 1, 2), lineCounts(layout))
        assertEquals(700f, layout.pages[1].height)
        assertEquals(LineKind.IMAGE, layout.lines[layout.pages[1].firstLine].kind)

        val opening = Paginator.paginate(listOf(image(at = 0, height = 700f)) + paragraph(1, 2, start = 0), 500f)
        assertEquals(listOf(1, 2), lineCounts(opening))
        assertEquals(0, opening.pages[0].startOffset)
    }

    @Test
    fun sceneBreaksDoNotSitOnTheEdgesOfPages() {
        // Page 0 is exactly full, so the scene break would open page 1.
        val opening = Paginator.paginate(paragraph(0, 5) + divider(at = 50) + paragraph(1, 4, start = 50), 100f)
        assertEquals(listOf(5, 4), lineCounts(opening))
        assertTrue(opening.lines.none { it.kind == LineKind.DIVIDER })
        assertEquals(50, opening.pages[1].startOffset)

        // At the bottom of a page the break is just as redundant.
        val closing = Paginator.paginate(paragraph(0, 4) + divider(height = 10f, at = 40) + paragraph(1, 4, start = 40), 100f)
        assertEquals(listOf(4, 4), lineCounts(closing))
        assertEquals(80f, closing.pages[0].height)

        // In the middle of a page it stays.
        val inside = Paginator.paginate(paragraph(0, 1) + divider(at = 10) + paragraph(1, 1, start = 10), 100f)
        assertEquals(1, inside.pageCount)
        assertEquals(listOf(LineKind.TEXT, LineKind.DIVIDER, LineKind.TEXT), inside.lines.map { it.kind })
    }

    @Test
    fun picturePagesAndTheTextAfterThemAreToldApart() {
        val layout = Paginator.paginate(paragraph(0, 1) + image(at = 10, height = 700f) + paragraph(1, 2, start = 10), 500f)
        // The picture and the text after it both start at offset 10.
        assertEquals(listOf(0, 10, 10), layout.pages.map { it.startOffset })
        assertEquals(2, layout.pageFor(10)) // the character at 10 is on the page that shows it
        assertEquals(1, layout.pageStartingAt(10)) // the page that was being read
        assertEquals(0, layout.pageFor(9))
        assertEquals(0, layout.pageStartingAt(0))
        assertEquals(-1, layout.pageStartingAt(5))
    }

    @Test
    fun positionsSurviveBeingLaidOutAgain() {
        val chapter = paragraph(0, 7) + paragraph(1, 1, start = 70, keep = true) + paragraph(2, 9, start = 80, height = 30f) +
            image(at = 170, height = 90f) + paragraph(3, 5, start = 170, spaceBefore = 15f) + divider(at = 220) + paragraph(4, 6, start = 220)
        val end = 280
        for (pageHeight in listOf(140f, 200f, 333f, 700f)) {
            val layout = Paginator.paginate(chapter, pageHeight)
            // Every line is on exactly one page, in order.
            assertEquals(layout.lines.indices.toList(), layout.pages.flatMap { it.firstLine..it.lastLine })
            var previous = -1
            for (offset in 0..end) {
                val page = layout.pageFor(offset)
                val line = layout.lineAt(offset)
                assertTrue(page >= previous, "pages go backwards at $offset")
                previous = page
                assertTrue(layout.pages[page].firstLine <= line && line <= layout.pages[page].lastLine, "offset $offset")
                assertTrue(layout.pages[page].startOffset <= offset, "offset $offset before its page")
            }
            // A page is found again from the offset it was saved with. Only a picture-only page and the
            // text page after it share an offset, and there it is the picture page that keeps it.
            for (saved in layout.pages) {
                val restored = layout.pageStartingAt(saved.startOffset)
                assertTrue(restored in 0..saved.index, "page ${saved.index} restores to $restored")
                assertEquals(saved.startOffset, layout.pages[restored].startOffset)
            }
        }
    }

    @Test
    fun linesAndOffsetsAreFoundBothWays() {
        val layout = Paginator.paginate(paragraph(0, 2) + paragraph(1, 2, start = 20, spaceBefore = 8f), 100f)
        assertEquals(0, layout.lineAt(0))
        assertEquals(0, layout.lineAt(9))
        assertEquals(1, layout.lineAt(10)) // 10 opens the second line
        assertEquals(3, layout.lineAt(40)) // past the end: the last line with text
        assertEquals(0..0, layout.linesIn(0, 1))
        assertEquals(0..1, layout.linesIn(5, 15))
        assertEquals(1..3, layout.linesIn(15, 60)) // 15 is still inside the second line
        assertNull(layout.linesIn(40, 60))
        assertNull(layout.linesIn(5, 5))
        assertTrue(Paginator.paginate(listOf(image(at = 0, height = 50f)), 100f).let { it.lineAt(0) == -1 && it.linesIn(0, 5) == null })
    }

    @Test
    fun scrollModeMeasuresInPixels() {
        val layout = Paginator.paginate(paragraph(0, 2) + paragraph(1, 2, start = 20, spaceBefore = 8f), 100f)
        assertEquals(0f, layout.topOfLine(0))
        assertEquals(20f, layout.topOfLine(1))
        assertEquals(48f, layout.topOfLine(2)) // 20 + 20 + the gap of 8
        assertEquals(68f, layout.topOfLine(3))
        assertEquals(88f, layout.contentHeight)
        assertEquals(0, layout.lineAtY(0f))
        assertEquals(1, layout.lineAtY(35f))
        assertEquals(1, layout.lineAtY(47f)) // in the gap: the line above is still the one on screen
        assertEquals(3, layout.lineAtY(500f))
        assertEquals(0, layout.offsetAtY(10f))
        assertEquals(20, layout.offsetAtY(60f))
    }

    @Test(timeout = 30000)
    fun everyLineLandsOnExactlyOnePageWhateverComes() {
        val random = Sequence(7)
        repeat(300) { round ->
            val lines = ArrayList<LayoutLine>()
            var offset = 0
            for (block in 0..random.nextInt(12)) {
                val space = random.nextInt(20).toFloat()
                when (random.nextInt(6)) {
                    0 -> lines += LayoutLine(-1, offset, offset, 10f + random.nextInt(20), spaceBefore = space, kind = LineKind.DIVIDER)
                    1 -> lines += LayoutLine(-2, offset, offset, 100f + random.nextInt(300), spaceBefore = space, kind = LineKind.IMAGE)
                    else -> {
                        val keep = random.nextInt(4) == 0
                        repeat(1 + random.nextInt(6)) {
                            val length = 1 + random.nextInt(40)
                            lines += LayoutLine(block, offset, offset + length, 10f + random.nextInt(30), spaceBefore = space, keepWithNext = keep)
                            offset += length
                        }
                    }
                }
            }
            val pageHeight = 80f + random.nextInt(300)
            val layout = Paginator.paginate(lines, pageHeight)
            val placed = layout.pages.flatMap { it.firstLine..it.lastLine }
            assertEquals(layout.lines.indices.toList(), placed, "round $round: lines must be on one page each, in order")
            for (page in layout.pages) {
                assertTrue(page.height <= pageHeight + 0.01f || page.lineCount == 1, "round $round: page ${page.index} overfull")
                assertTrue(page.startOffset <= page.endOffset, "round $round: page ${page.index} runs backwards")
            }
            // Only scene breaks are ever left out: what remains is the input itself, in order.
            var next = 0
            for (line in layout.lines) {
                while (lines[next] !== line) {
                    assertTrue(lines[next].kind == LineKind.DIVIDER, "round $round: a ${lines[next].kind} line went missing")
                    next++
                }
                next++
            }
        }
    }

    /** A fixed arithmetic sequence: the same "random" chapters on every run. */
    private class Sequence(seed: Long) {
        private var state = seed

        fun nextInt(bound: Int): Int {
            state = state * 6364136223846793005L + 1442695040888963407L
            return ((state ushr 33) % bound).toInt()
        }
    }
}

class TypographyTest {
    @Test
    fun everyStyleHasAReadableSetting() {
        for (style in BlockStyle.entries) {
            val typography = Typography.of(style)
            assertTrue(typography.scale > 0.5f && typography.scale <= 2.1f, "$style has an odd size")
            assertTrue(typography.lineHeightFactor >= 1f, "$style")
        }
        assertEquals(1f, Typography.of(BlockStyle.BODY).scale)
        assertTrue(Typography.of(BlockStyle.HEADING1).bold && Typography.of(BlockStyle.HEADING1).scale > Typography.of(BlockStyle.HEADING2).scale)
        assertTrue(Typography.of(BlockStyle.CODE).monospace)
        assertTrue(Typography.of(BlockStyle.POEM).indentLeftEm > 0f && Typography.of(BlockStyle.POEM).indentRightEm > 0f)
    }

    @Test
    fun gapsCollapseToTheLargerOne() {
        val heading = Typography.of(BlockStyle.HEADING1)
        val body = Typography.of(BlockStyle.BODY)
        assertEquals(heading.spaceBeforeEm, Typography.gapBetween(body, heading))
        assertEquals(body.spaceAfterEm, Typography.gapBetween(body, body))
        assertEquals(0.4f, Typography.of(BlockStyle.BODY, paragraphSpacingEm = 0.4f).spaceAfterEm)
    }
}
