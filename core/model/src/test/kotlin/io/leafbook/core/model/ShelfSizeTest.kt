package io.leafbook.core.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The rules that decide how big a book stands on the shelf.
 *
 * These numbers are the difference between a shelf and a spreadsheet: a cover must never be
 * stretched, a bigger book must stand bigger, and nothing may leave its bounds.
 */
class ShelfSizeTest {
    private fun book(
        format: BookFormat = BookFormat.EPUB,
        totalChars: Long = 0,
        sizeBytes: Long = 0,
    ) = Book(
        id = 1,
        filePath = "/books/a." + format.extensions.first(),
        title = "一本书",
        format = format,
        totalChars = totalChars,
        sizeBytes = sizeBytes,
    )

    @Test
    fun `a cover is never stretched`() {
        val size = ShelfSizes.sizeOf(book(totalChars = 500_000L))
        assertEquals(1f / ShelfSizes.COVER_RATIO, size.height / size.width, 0.001f)
    }

    @Test
    fun `a long book stands taller and takes more room than a short one`() {
        val short = ShelfSizes.sizeOf(book(totalChars = 5_000L))
        val long = ShelfSizes.sizeOf(book(totalChars = 3_000_000L))
        assertTrue(long.width > short.width, "width did not grow")
        assertTrue(long.height > short.height, "height did not grow")
    }

    @Test
    fun `a plain text is slimmer than a printed book of the same size`() {
        val epub = ShelfSizes.sizeOf(book(format = BookFormat.EPUB, totalChars = 500_000L))
        val text = ShelfSizes.sizeOf(book(format = BookFormat.TXT, totalChars = 500_000L))
        assertEquals(epub.width, text.width, 0.001f)
        assertTrue(epub.height > text.height, "text=" + text.height + " epub=" + epub.height)
    }

    @Test
    fun `width stays inside its bounds`() {
        for (chars in listOf(0L, 1_000L, 50_000L, 1_000_000L, 900_000_000L)) {
            val width = ShelfSizes.sizeOf(book(totalChars = chars)).width
            assertTrue(width >= 0.76f, "too narrow: " + width)
            assertTrue(width <= 1.0f, "too wide: " + width)
        }
    }

    @Test
    fun `height stays inside its bounds`() {
        for (chars in listOf(0L, 1_000L, 50_000L, 1_000_000L, 900_000_000L)) {
            val height = ShelfSizes.sizeOf(book(totalChars = chars)).height
            assertTrue(height >= 0.949f, "too short: " + height)
            assertTrue(height <= 1.471f, "too tall: " + height)
        }
    }

    @Test
    fun `file size stands in for the text when the text was never counted`() {
        val byBytes = ShelfSizes.sizeOf(book(sizeBytes = 8_000_000L))
        val byChars = ShelfSizes.sizeOf(book(totalChars = 4_000_000L))
        assertEquals(byChars.width, byBytes.width, 0.001f)
        assertEquals(byChars.height, byBytes.height, 0.001f)
    }

    @Test
    fun `an empty book still stands`() {
        val size = ShelfSizes.sizeOf(book())
        assertTrue(size.width > 0f)
        assertTrue(size.height > 0f)
    }

    @Test
    fun `a phone holds three books to a row however narrow it is`() {
        assertEquals(3, ShelfSizes.columnsOn(automatic = true, chosen = 3, widthDp = 320f))
        assertEquals(3, ShelfSizes.columnsOn(automatic = true, chosen = 3, widthDp = 360f))
        assertEquals(3, ShelfSizes.columnsOn(automatic = true, chosen = 3, widthDp = 411f))
    }

    @Test
    fun `a wider screen holds more books to a row`() {
        assertEquals(4, ShelfSizes.columnsOn(automatic = true, chosen = 3, widthDp = 600f))
        assertEquals(5, ShelfSizes.columnsOn(automatic = true, chosen = 3, widthDp = 900f))
        assertEquals(8, ShelfSizes.columnsOn(automatic = true, chosen = 3, widthDp = 1600f))
    }

    @Test
    fun `a number the reader named is that number, whatever the screen`() {
        assertEquals(2, ShelfSizes.columnsOn(automatic = false, chosen = 2, widthDp = 360f))
        assertEquals(3, ShelfSizes.columnsOn(automatic = false, chosen = 3, widthDp = 1600f))
        assertEquals(8, ShelfSizes.columnsOn(automatic = false, chosen = 8, widthDp = 360f))
    }

    @Test
    fun `a named number stays inside what a shelf can hold`() {
        assertEquals(2, ShelfSizes.columnsOn(automatic = false, chosen = 1, widthDp = 360f))
        assertEquals(8, ShelfSizes.columnsOn(automatic = false, chosen = 9, widthDp = 360f))
    }

    @Test
    fun `a longer book never stands shorter than a shorter one of the same kind`() {
        var previous = 0f
        for (chars in listOf(0L, 10_000L, 100_000L, 1_000_000L, 10_000_000L)) {
            val height = ShelfSizes.sizeOf(book(totalChars = chars)).height
            assertTrue(height >= previous, "height fell at " + chars)
            previous = height
        }
    }
}
