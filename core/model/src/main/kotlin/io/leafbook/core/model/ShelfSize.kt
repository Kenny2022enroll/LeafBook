package io.leafbook.core.model

import kotlin.math.ceil
import kotlin.math.ln
import kotlin.math.max

/**
 * How big a book stands on the shelf.
 *
 * [width] and [height] are both measured against the same thing - the room one cell of the
 * shelf gives a book - so that the two can be read together.
 */
data class ShelfSize(
    /** How much room the book takes along the shelf. */
    val width: Float,
    /** How tall the book stands. */
    val height: Float,
)

/**
 * The rules that decide how big a book stands on the shelf.
 *
 * A shelf of books is not a grid of clones: a thick volume stands taller than a pamphlet and
 * takes more room along the shelf. These numbers follow the book itself - how much is in it and
 * what kind of book it is - so that a shelf looks like a shelf and not like a spreadsheet with
 * covers pasted onto it.
 *
 * A cover is never stretched. The width and the height always keep the same ratio, so a small
 * book on the shelf is a smaller book and not a squashed one.
 */
object ShelfSizes {
    /** The shape of a book seen from the front: its width is this much of its height. */
    const val COVER_RATIO = 0.68f

    /** The smallest book that still counts as a book and not as a note. */
    private const val SMALLEST_VOLUME = 5_000.0

    /** The volume at which a book has filled its place and stands full height. */
    private const val LARGEST_VOLUME = 4_000_000.0

    /** The narrowest a book may stand. */
    private const val MIN_WIDTH = 0.76f

    /** The widest a book may stand. */
    private const val MAX_WIDTH = 1.0f

    /** The widest a book on the shelf may be, so that a cover keeps the size a cover should have. */
    private const val MAX_CELL_DP = 180f

    /** The room the shelf keeps at its edges. */
    private const val SHELF_PADDING_DP = 24f

    /** The fewest books a shelf may hold in one row when the reader has named the number. */
    private const val MIN_COLUMNS = 2

    /** The fewest a shelf holds in one row when it decides for itself. */
    private const val MIN_AUTO_COLUMNS = 3

    /** The most books a shelf may hold in one row. */
    private const val MAX_COLUMNS = 8

    /** The choice that hands the number of books to a row back to the shelf. */
    const val AUTO_COLUMNS = 0

    /**
     * How big the book stands, in multiples of the room one cell of the shelf gives it.
     */
    fun sizeOf(book: Book): ShelfSize {
        val width = MIN_WIDTH + (MAX_WIDTH - MIN_WIDTH) * bulk(book)
        val height = width / COVER_RATIO * slenderness(book)
        return ShelfSize(width = width, height = height)
    }

    /**
     * How many books a shelf holds in one row on a screen of [widthDp].
     *
     * Left to itself, the shelf follows the screen: a phone holds three however it is turned,
     * and a wider screen holds more, so that a cover keeps the size a cover should have instead
     * of being stretched across the whole shelf. A number the reader has named is that number,
     * whatever the screen.
     */
    fun columnsOn(automatic: Boolean, chosen: Int, widthDp: Float): Int {
        if (!automatic) return chosen.coerceIn(MIN_COLUMNS, MAX_COLUMNS)
        val fitted = ceil((widthDp - SHELF_PADDING_DP) / MAX_CELL_DP).toInt()
        return fitted.coerceIn(MIN_AUTO_COLUMNS, MAX_COLUMNS)
    }

    /**
     * How slim the book is.
     *
     * A printed book is a slab; a file of plain text is a sheet of paper. The kind of book
     * decides how tall it stands for the room it takes.
     */
    private fun slenderness(book: Book): Float = when (book.format) {
        BookFormat.EPUB, BookFormat.MOBI -> 1.00f
        BookFormat.PDF -> 0.96f
        BookFormat.FB2 -> 0.92f
        BookFormat.DOCX, BookFormat.HTML -> 0.89f
        BookFormat.CBZ -> 0.88f
        else -> 0.85f
    }

    /**
     * How much is in the book, on a scale from a pamphlet to a long novel.
     *
     * The scale is logarithmic, because the difference between a short text and a long text is
     * a hundredfold and the difference between two long texts is not.
     */
    private fun bulk(book: Book): Float {
        val volume = max(book.totalChars, book.sizeBytes / 2).coerceAtLeast(1L).toDouble()
        val span = ln(LARGEST_VOLUME) - ln(SMALLEST_VOLUME)
        return ((ln(volume) - ln(SMALLEST_VOLUME)) / span).coerceIn(0.0, 1.0).toFloat()
    }
}
