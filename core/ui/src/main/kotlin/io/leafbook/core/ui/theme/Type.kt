package io.leafbook.core.ui.theme

import androidx.compose.runtime.Immutable
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * LeafBook's two voices.
 *
 * Titles are set in the system serif — the way a book is set — and everything that is furniture
 * (buttons, labels, numbers) uses the system sans, which is tuned for small sizes on a phone.
 * Running text in the interface is sans as well: the book's own text is set by the reader, in the
 * reader's font, and the two must never be confused with one another.
 */
@Immutable
data class LeafBookType(
    /** A screen's name. Serif, large, tight. */
    val display: TextStyle,
    /** A heading inside a screen. Serif. */
    val title: TextStyle,
    /** A heading on a card. Sans, medium. */
    val titleSmall: TextStyle,
    /** Running text in the interface. */
    val body: TextStyle,
    /** Running text, quieter. */
    val bodySmall: TextStyle,
    /** A running head: a section label, letterspaced like the small caps of a printed page. */
    val label: TextStyle,
    /** The quietest label. */
    val labelSmall: TextStyle,
    /** A number that stands on its own: a reading time, a count. */
    val numeric: TextStyle,
    /** An excerpt of a book, in the reader's own serif. */
    val excerpt: TextStyle,
    /** The label on a button: sans, medium, a little tighter than body text. */
    val button: TextStyle,
)

/**
 * The type scale.
 *
 * Sizes are deliberately small: a phone held at reading distance does not need 16sp body text
 * when the paragraph is one column of Chinese. Line heights are generous instead, which is what
 * makes a long stretch of interface text tiring to read.
 */
val LeafBookTypeScale = LeafBookType(
    display = TextStyle(
        fontFamily = FontFamily.Serif,
        fontWeight = FontWeight.Medium,
        fontSize = 26.sp,
        lineHeight = 34.sp,
        letterSpacing = 0.sp,
    ),
    title = TextStyle(
        fontFamily = FontFamily.Serif,
        fontWeight = FontWeight.Medium,
        fontSize = 20.sp,
        lineHeight = 28.sp,
        letterSpacing = 0.sp,
    ),
    titleSmall = TextStyle(
        fontWeight = FontWeight.Medium,
        fontSize = 16.sp,
        lineHeight = 23.sp,
        letterSpacing = 0.1.sp,
    ),
    body = TextStyle(
        fontSize = 15.sp,
        lineHeight = 23.sp,
        letterSpacing = 0.2.sp,
    ),
    bodySmall = TextStyle(
        fontSize = 13.sp,
        lineHeight = 20.sp,
        letterSpacing = 0.2.sp,
    ),
    label = TextStyle(
        fontWeight = FontWeight.Medium,
        fontSize = 12.sp,
        lineHeight = 16.sp,
        letterSpacing = 1.1.sp,
    ),
    labelSmall = TextStyle(
        fontWeight = FontWeight.Medium,
        fontSize = 11.sp,
        lineHeight = 15.sp,
        letterSpacing = 0.8.sp,
    ),
    numeric = TextStyle(
        fontFamily = FontFamily.Serif,
        fontWeight = FontWeight.Medium,
        fontSize = 24.sp,
        lineHeight = 30.sp,
        letterSpacing = 0.sp,
    ),
    excerpt = TextStyle(
        fontFamily = FontFamily.Serif,
        fontSize = 15.sp,
        lineHeight = 24.sp,
        letterSpacing = 0.sp,
    ),
    button = TextStyle(
        fontWeight = FontWeight.Medium,
        fontSize = 15.sp,
        lineHeight = 20.sp,
        letterSpacing = 0.3.sp,
    ),
)

/** The spacing scale everything in the interface uses. */
object Spacing {
    val hairline = 1.dp
    val xs = 4.dp
    val s = 8.dp
    val m = 12.dp
    val l = 16.dp
    val xl = 24.dp
    val xxl = 32.dp
    val huge = 48.dp

    /** Minimum size for anything a finger is meant to hit. */
    val touch = 48.dp
}

/** The corners. Nothing in LeafBook is fully square; nothing is fully round either. */
object Radii {
    val sm = 8.dp
    val md = 12.dp
    val lg = 16.dp
    val xl = 22.dp
    val pill = 999.dp
}
