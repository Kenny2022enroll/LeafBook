package io.leafbook.core.layout

/**
 * The column of text on a screen: how wide it is, and how much room is left on either side.
 */
data class TextColumn(val width: Float, val sideMargin: Float)

/**
 * How wide a line of text may be.
 *
 * A line of type has a comfortable length, and past it the eye loses its place and has to look
 * twice. The length is counted in characters rather than in pixels, because a character is
 * what the eye actually follows: a line of thirty-six characters is thirty-six characters
 * whether the type is small or large.
 *
 * A wide screen is therefore not given longer lines. It is given a wider margin, the way a
 * book on a wide desk has more room beside it and no more words on the line.
 */
object Measures {
    /** How many characters a line may hold before the eye has to look twice. */
    const val CHARACTERS_PER_LINE = 36f

    /**
     * The column of text on a screen of [available] pixels.
     *
     * The reader's own [margin] is always kept. When the screen is wider than the measure
     * allows, the extra room becomes margin on both sides and the column sits in the middle.
     *
     * [fontSizePx] is the size of the type in pixels, so that the measure follows the size the
     * reader chose.
     */
    fun textColumn(available: Float, margin: Float, fontSizePx: Float): TextColumn {
        val room = (available - margin * 2f).coerceAtLeast(1f)
        val measure = (fontSizePx * CHARACTERS_PER_LINE).coerceAtLeast(1f)
        val width = minOf(room, measure)
        return TextColumn(width = width, sideMargin = (available - width) / 2f)
    }
}
