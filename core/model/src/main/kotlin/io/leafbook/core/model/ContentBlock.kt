package io.leafbook.core.model

import kotlinx.serialization.Serializable

/** Character-level formatting. A range may carry several of these at once. */
@Serializable
enum class InlineStyle {
    BOLD,
    ITALIC,
    UNDERLINE,
    STRIKE,
    SUPERSCRIPT,
    SUBSCRIPT,
    MONOSPACE,
    SMALL,
    /** Accent colour, used for links and anything the source renders in the theme's accent colour. */
    ACCENT,
}

/** Block-level alignment. [null] on a block means "follow the reader setting". */
@Serializable
enum class TextAlignment {
    START,
    CENTER,
    END,
    JUSTIFY,
}

/**
 * Visual class of a paragraph. The renderer maps each to a scale factor of the base font size,
 * a weight and spacing; keeping them semantic lets themes reinterpret them.
 */
@Serializable
enum class BlockStyle {
    BODY,
    HEADING1,
    HEADING2,
    HEADING3,
    TITLE,
    SUBTITLE,
    QUOTE,
    LIST_ITEM,
    /** Verse: indented block, no first-line indent, line breaks are meaningful. */
    POEM,
    CAPTION,
    CODE,
    /** Footnotes and endnotes: rendered smaller. */
    NOTE,
}

/** A half-open `[start, end)` range of UTF-16 units inside a [ContentBlock.TextBlock]. */
@Serializable
data class TextSpan(
    val start: Int,
    val end: Int,
    val styles: Set<InlineStyle> = emptySet(),
    /** Target for navigation spans, as written in the source (possibly relative). */
    val link: String? = null,
    /** Inline note body for sources that embed footnotes as popups (EPUB 2 `epub:type="noteref"`). */
    val note: String? = null,
)

/** One layable unit of a chapter. */
sealed interface ContentBlock {
    /**
     * A paragraph-like run of text. Line breaks inside [text] are hard breaks (`<br>`) and must be
     * preserved by the renderer.
     */
    data class TextBlock(
        val text: String,
        val spans: List<TextSpan> = emptyList(),
        val style: BlockStyle = BlockStyle.BODY,
        val align: TextAlignment? = null,
        /** BCP-47 tag when the source declares one, used to pick fonts and hyphenation. */
        val lang: String? = null,
        /** `null` follows the reader setting, otherwise forces the first-line indent on or off. */
        val indent: Boolean? = null,
        /** Keep this block on the same page as the one that follows it (headings). */
        val keepWithNext: Boolean = false,
        /** Value of the source element's `id` attribute, if any. */
        val id: String? = null,
    ) : ContentBlock {
        val length: Int get() = text.length
    }

    /**
     * An image. [source] is resolved by the format-specific document, never treated as a URL by
     * the renderer. [width]/[height] are the intrinsic pixel size when the source declares one.
     */
    data class ImageBlock(
        val source: String,
        val alt: String? = null,
        val width: Int? = null,
        val height: Int? = null,
    ) : ContentBlock

    /** A scene break (`<hr>`, `* * *`). */
    data object DividerBlock : ContentBlock
}
