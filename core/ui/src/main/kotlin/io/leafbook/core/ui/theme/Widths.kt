package io.leafbook.core.ui.theme

import androidx.compose.ui.unit.dp

/**
 * How wide the furniture of a screen may be.
 *
 * A phone has one width, and everything fits on it. A tablet or a foldable has several, and
 * furniture that stretches with them stops being furniture: a title at one edge and its
 * buttons at the other are two things that have drifted apart, and a sheet stretched across
 * a wide screen is a wall rather than a sheet.
 *
 * So the bars and the sheets keep their own width and sit in the middle of the paper.
 */
object Widths {
    /** The width a bar's contents may take. */
    val content = 760.dp

    /** The width a sheet may take. */
    val sheet = 560.dp
}
