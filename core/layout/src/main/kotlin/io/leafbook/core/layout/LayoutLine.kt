package io.leafbook.core.layout

/** What a row of a laid-out chapter shows. */
enum class LineKind {
    /** Part of a paragraph, heading or other text. */
    TEXT,

    /** A picture, scaled by whoever measured the chapter to fit the width of a page. */
    IMAGE,

    /** A scene break. */
    DIVIDER,
}

/**
 * One row of a laid-out chapter: a line of text, a picture, or a scene break.
 *
 * Offsets are chapter text offsets (the stream described by `ChapterTextIndex`), so that pages
 * can be found again from saved positions after the text has been laid out anew for another font
 * size or screen. Pictures and scene breaks have no characters; both their offsets are those of
 * the text that follows them.
 *
 * The platform layer measures the text and creates these; [Paginator] only arranges them.
 */
class LayoutLine(
    val blockIndex: Int,
    val start: Int,
    /** Offset just past the last character of the line; equal to [start] for rows without text. */
    val end: Int,
    val height: Float,
    /** Distance from the top of the row to the text baseline; pictures put it at the bottom. */
    val baseline: Float = height,
    /** Gap to keep above this row when another row precedes it on the same page or screen. */
    val spaceBefore: Float = 0f,
    val kind: LineKind = LineKind.TEXT,
    /** The block this row belongs to must not be the last thing on a page (headings). */
    val keepWithNext: Boolean = false,
) {
    init {
        require(height >= 0f && !height.isNaN()) { "height must not be negative" }
        require(spaceBefore >= 0f && !spaceBefore.isNaN()) { "spaceBefore must not be negative" }
        require(end >= start) { "end must not be before start" }
        require(baseline >= 0f) { "baseline must not be negative" }
    }

    val hasText: Boolean get() = end > start
}
