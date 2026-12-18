package io.leafbook.core.layout

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * How wide a line of text may be.
 *
 * A wide screen is given wider margins and not longer lines; that is the whole point of these
 * numbers.
 */
class MeasureTest {
    @Test
    fun `a narrow screen keeps the reader's own margin`() {
        val column = Measures.textColumn(available = 360f, margin = 20f, fontSizePx = 18f)
        assertEquals(320f, column.width, 0.01f)
        assertEquals(20f, column.sideMargin, 0.01f)
    }

    @Test
    fun `a wide screen is given margins and not longer lines`() {
        val column = Measures.textColumn(available = 1200f, margin = 20f, fontSizePx = 18f)
        // Thirty-six characters of eighteen pixels each.
        assertEquals(648f, column.width, 0.01f)
        assertEquals(276f, column.sideMargin, 0.01f)
    }

    @Test
    fun `the measure follows the size of the type`() {
        val small = Measures.textColumn(available = 1200f, margin = 20f, fontSizePx = 18f)
        val large = Measures.textColumn(available = 1200f, margin = 20f, fontSizePx = 30f)
        assertTrue(large.width > small.width, "large=" + large.width + " small=" + small.width)
        // The number of characters on the line is the same either way.
        assertEquals(Measures.CHARACTERS_PER_LINE, small.width / 18f, 0.01f)
        assertEquals(Measures.CHARACTERS_PER_LINE, large.width / 30f, 0.01f)
    }

    @Test
    fun `a screen narrower than the measure keeps its own width`() {
        val column = Measures.textColumn(available = 300f, margin = 20f, fontSizePx = 60f)
        assertEquals(260f, column.width, 0.01f)
        assertEquals(20f, column.sideMargin, 0.01f)
    }

    @Test
    fun `a screen with no room still has a column`() {
        val column = Measures.textColumn(available = 10f, margin = 20f, fontSizePx = 18f)
        assertTrue(column.width > 0f)
        assertTrue(column.sideMargin >= 0f)
    }
}
