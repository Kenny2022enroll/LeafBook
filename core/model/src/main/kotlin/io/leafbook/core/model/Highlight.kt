package io.leafbook.core.model

import kotlinx.serialization.Serializable

@Serializable
enum class HighlightColor(val argb: Long) {
    NONE(0x00000000),
    YELLOW(0xFFFFD54F),
    GREEN(0xFF81C784),
    BLUE(0xFF64B5F6),
    PINK(0xFFF48FB1),
    PURPLE(0xFFBA68C8),
    RED(0xFFE57373),
    ORANGE(0xFFFFB74D),
}

@Serializable
enum class HighlightStyle {
    /** Tinted band behind the text. */
    BACKGROUND,

    /** Coloured line under the baseline. */
    UNDERLINE,

    /** Coloured line through the text. */
    STRIKETHROUGH,
}

/**
 * A marked range inside one chapter.
 *
 * `startChar`/`endChar` are UTF-16 offsets into the chapter's text stream (half-open range) so
 * they survive re-pagination, rotation and font changes.
 */
@Serializable
data class Highlight(
    val id: Long,
    val bookId: Long,
    val chapterIndex: Int,
    val startChar: Int,
    val endChar: Int,
    val text: String,
    val note: String = "",
    val color: HighlightColor = HighlightColor.YELLOW,
    val style: HighlightStyle = HighlightStyle.BACKGROUND,
    val createdAt: Long = 0,
    val updatedAt: Long = 0,
) {
    val hasNote: Boolean get() = note.isNotBlank()

    val isEmpty: Boolean get() = startChar >= endChar
}

/** A saved location. [charOffset] is a single offset in the same coordinate system as [Highlight]. */
@Serializable
data class Bookmark(
    val id: Long,
    val bookId: Long,
    val chapterIndex: Int,
    val charOffset: Int,
    val chapterTitle: String = "",
    val excerpt: String = "",
    val createdAt: Long = 0,
)
