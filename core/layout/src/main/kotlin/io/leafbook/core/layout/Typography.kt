package io.leafbook.core.layout

import io.leafbook.core.model.BlockStyle

/**
 * How one paragraph style is set, as multipliers of the reader's base font size. The reader owns
 * the typography: the source only says *what* a block is, this table says how that looks.
 */
data class BlockTypography(
    /** Font size relative to the base size. */
    val scale: Float,
    val bold: Boolean = false,
    val italic: Boolean = false,
    val monospace: Boolean = false,
    /** Space kept above and below the block, in em of the base size. */
    val spaceBeforeEm: Float = 0f,
    val spaceAfterEm: Float = 0f,
    /** Factor on the line height; headings stand a little tighter than body text. */
    val lineHeightFactor: Float = 1f,
    /** How far the block is set in from the left and right edge of the text area, in em. */
    val indentLeftEm: Float = 0f,
    val indentRightEm: Float = 0f,
    /** Drawn in the theme's secondary colour rather than the text colour. */
    val secondaryColour: Boolean = false,
)

object Typography {
    /**
     * The look of a block of [style]. [paragraphSpacingEm] is the reader's own setting for the
     * gap between paragraphs, which body text and list items use.
     */
    fun of(style: BlockStyle, paragraphSpacingEm: Float = DEFAULT_PARAGRAPH_SPACING_EM): BlockTypography = when (style) {
        BlockStyle.BODY -> BlockTypography(scale = 1f, spaceAfterEm = paragraphSpacingEm)
        BlockStyle.HEADING1 -> BlockTypography(scale = 1.6f, bold = true, spaceBeforeEm = 1.5f, spaceAfterEm = 0.8f, lineHeightFactor = 1.15f)
        BlockStyle.HEADING2 -> BlockTypography(scale = 1.35f, bold = true, spaceBeforeEm = 1.2f, spaceAfterEm = 0.6f, lineHeightFactor = 1.15f)
        BlockStyle.HEADING3 -> BlockTypography(scale = 1.17f, bold = true, spaceBeforeEm = 1f, spaceAfterEm = 0.5f, lineHeightFactor = 1.1f)
        BlockStyle.TITLE -> BlockTypography(scale = 2f, bold = true, spaceBeforeEm = 2f, spaceAfterEm = 1f, lineHeightFactor = 1.1f)
        BlockStyle.SUBTITLE -> BlockTypography(scale = 1.25f, italic = true, spaceBeforeEm = 0.3f, spaceAfterEm = 1f, secondaryColour = true)
        BlockStyle.QUOTE -> BlockTypography(scale = 0.95f, italic = true, spaceBeforeEm = 0.6f, spaceAfterEm = 0.6f, indentLeftEm = 1.2f, indentRightEm = 0.8f, secondaryColour = true)
        BlockStyle.LIST_ITEM -> BlockTypography(scale = 1f, spaceAfterEm = paragraphSpacingEm * 0.5f)
        BlockStyle.POEM -> BlockTypography(scale = 1f, italic = true, spaceBeforeEm = 0.6f, spaceAfterEm = 0.6f, indentLeftEm = 1.5f, indentRightEm = 1.5f)
        BlockStyle.CAPTION -> BlockTypography(scale = 0.85f, italic = true, spaceBeforeEm = 0.4f, spaceAfterEm = 0.4f, secondaryColour = true)
        BlockStyle.CODE -> BlockTypography(scale = 0.85f, monospace = true, spaceBeforeEm = 0.6f, spaceAfterEm = 0.6f, lineHeightFactor = 1.1f)
        BlockStyle.NOTE -> BlockTypography(scale = 0.8f, spaceBeforeEm = 0.4f, spaceAfterEm = 0.4f, indentLeftEm = 0.8f, secondaryColour = true)
    }

    /**
     * Gap between two consecutive blocks: the larger of the space the first asks for below it and
     * the space the second asks for above it, the way adjacent margins collapse in a browser.
     */
    fun gapBetween(above: BlockTypography, below: BlockTypography): Float =
        maxOf(above.spaceAfterEm, below.spaceBeforeEm)

    const val DEFAULT_PARAGRAPH_SPACING_EM = 0.8f
}
