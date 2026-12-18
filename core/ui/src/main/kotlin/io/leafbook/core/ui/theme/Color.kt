package io.leafbook.core.ui.theme

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color

/**
 * LeafBook's own colours: paper, ink and one accent.
 *
 * The palette is not built from Material's tonal buckets, because in a reading app "surface" and
 * "background" are not the same thing. The background is the desk a book lies on; a card is a
 * leaf of paper resting on that desk. So the colours are named after what they do:
 *
 * - [paper] — the desk. Painted over the whole screen.
 * - [leaf] — a sheet resting on the desk: panels, cards, sheets.
 * - [leafHigh] — a control that sits on a leaf: a chip, a switch track, a field.
 * - [ink], [inkMuted], [inkFaint] — three weights of writing.
 * - [rule] — the hairline that separates one thing from another.
 * - [board] — the plank the books stand on, with [boardEdge] for the light on its front edge.
 * - [river] — the only colour that means "you can touch this".
 *
 * Every pair that carries text is contrast-checked in
 * `core/ui/src/test/kotlin/io/leafbook/core/ui/theme/ContrastTest.kt`.
 */
@Immutable
data class LeafBookColors(
    /** The desk: the colour the whole screen is painted with. */
    val paper: Color,
    /** A leaf: a raised card or panel. Always a step away from [paper]. */
    val leaf: Color,
    /** A control on a leaf: chips, switch tracks, text fields. */
    val leafHigh: Color,
    /** Primary writing. */
    val ink: Color,
    /** Secondary writing: subtitles, explanations. */
    val inkMuted: Color,
    /** Tertiary writing: hints, counts, running heads. */
    val inkFaint: Color,
    /** A hairline. */
    val rule: Color,
    /** The plank a shelf is made of. */
    val board: Color,
    /** The light that catches the front edge of the plank. */
    val boardEdge: Color,
    /** The accent. Everything tappable wears it. */
    val river: Color,
    /** Writing on the accent. */
    val riverInk: Color,
    /** A quiet accent fill: a selected chip, a soft badge. */
    val riverSoft: Color,
    /** Writing on [riverSoft]. */
    val riverInkSoft: Color,
    /** Destructive actions. */
    val ember: Color,
    /** Writing on [ember]. */
    val emberInk: Color,
    /** The veil over a sheet or a dialog. */
    val scrim: Color,
    /** The shadow a lifted leaf casts. Warm in daylight, plain black at night. */
    val shadow: Color,
)

/**
 * Daylight: warm paper, near-black ink, a deep jade for what can be touched.
 *
 * The paper is warm rather than pure white so that a screen full of text does not glare, and the
 * ink is warm too, so that the page reads as printed rather than as a document.
 */
val LeafBookLightColors = LeafBookColors(
    paper = Color(0xFFFBF7F0),
    leaf = Color(0xFFFFFDF9),
    leafHigh = Color(0xFFF1EADE),
    ink = Color(0xFF1B1917),
    inkMuted = Color(0xFF5C554B),
    inkFaint = Color(0xFF6E6659),
    rule = Color(0x141B1917),
    board = Color(0xFFCDB492),
    boardEdge = Color(0xFFE6D6BC),
    river = Color(0xFF1F6A5E),
    riverInk = Color(0xFFFFFFFF),
    riverSoft = Color(0xFFDCEAE6),
    riverInkSoft = Color(0xFF0E3A33),
    ember = Color(0xFFB3261E),
    emberInk = Color(0xFFFFFFFF),
    scrim = Color(0x99181410),
    shadow = Color(0x1F2A1F12),
)

/**
 * Night: warm near-black, warm white ink, a jade that glows instead of glowing blue.
 *
 * Dark mode in a reading app is not "the light theme, inverted". The paper keeps a trace of
 * warmth so that a page at three in the morning does not look like a screen with the lights off.
 */
val LeafBookDarkColors = LeafBookColors(
    paper = Color(0xFF141311),
    leaf = Color(0xFF1D1C19),
    leafHigh = Color(0xFF272521),
    ink = Color(0xFFECE6DA),
    inkMuted = Color(0xFFA9A196),
    inkFaint = Color(0xFF968D80),
    rule = Color(0x1FFFFFFF),
    board = Color(0xFF3B3228),
    boardEdge = Color(0xFF5E4E3D),
    river = Color(0xFF7FC9B9),
    riverInk = Color(0xFF06231F),
    riverSoft = Color(0xFF1E3B36),
    riverInkSoft = Color(0xFFB8E4DA),
    ember = Color(0xFFF2B8B5),
    emberInk = Color(0xFF601410),
    scrim = Color(0xCC000000),
    shadow = Color(0x59000000),
)
