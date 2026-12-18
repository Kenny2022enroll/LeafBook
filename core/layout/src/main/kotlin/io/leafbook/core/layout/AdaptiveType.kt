package io.leafbook.core.layout

import io.leafbook.core.common.text.CharUtils
import io.leafbook.core.model.ReaderConfig
import kotlin.math.pow

/**
 * The typography a page is actually set with.
 *
 * The reader's settings are numbers they may never look at; this is what the page is set with
 * after the screen and the book have had their say.
 */
data class AdaptiveTypography(
    /** The size of the type, in dp. */
    val fontSize: Float,
    /** The height of a line, as a multiple of the size of the type. */
    val lineHeight: Float,
    /** The gap between paragraphs, in em of the type. */
    val paragraphSpacing: Float,
    /** The indent of the first line of a paragraph, in em of the type. */
    val firstLineIndent: Float,
    /** The tracking between letters, in em of the type. */
    val letterSpacing: Float,
    /** The margin on either side of the column of text, in dp. */
    val marginHorizontal: Float,
)

/**
 * The typography that suits a screen and a book.
 *
 * Nobody should have to know what a line height of 1.65 means to read comfortably, and the same
 * book should read the same way on a small phone and on a tablet. So the type is worked out from
 * the room the screen has and from the script of the book: Chinese text wants a taller line, a
 * wider gap between paragraphs and an indented first line; Latin text wants a tighter line and
 * no indent.
 *
 * The reader still says how big the type should be. Their stored size is read as a preference
 * against the size this screen would ask for, so a reader who asked for larger type gets larger
 * type on every screen.
 */
object AdaptiveType {
    /** The size the type has when the reader has not asked for anything, in dp. */
    const val REFERENCE_FONT_SIZE = 18f

    /** The width of the screen the reference size was chosen for, in dp. */
    const val REFERENCE_WIDTH_DP = 360f

    /** How much of the screen's width is left as a margin on either side of the text. */
    private const val MARGIN_SHARE = 0.045f
    private const val MIN_MARGIN_DP = 12f
    private const val MAX_MARGIN_DP = 30f

    /** The spacing that suits a script. */
    private const val LINE_HEIGHT_CJK = 1.62f
    private const val LINE_HEIGHT_LATIN = 1.42f
    private const val PARAGRAPH_SPACING_CJK = 0.72f
    private const val PARAGRAPH_SPACING_LATIN = 0.45f
    private const val FIRST_LINE_INDENT_CJK = 2f
    private const val LETTER_SPACING_CJK = 0.02f
    private const val LETTER_SPACING_LATIN = 0.01f

    /** How far the reader may ask for larger or smaller type than the screen suggests. */
    private const val MIN_SCALE = 0.6f
    private const val MAX_SCALE = 1.6f

    /** How much the size of the type follows the width of the screen. */
    private const val WIDTH_EXPONENT = 0.4f

    /** How much of the book is looked at to find out what script it is written in. */
    private const val SAMPLE_CHARS = 400

    /**
     * Whether the book is written in Chinese, Japanese or Korean.
     *
     * The language the book carries is the first answer; when it says nothing, the text itself
     * is looked at, because a book without a language tag is still written in something.
     */
    fun isCjk(language: String?, sample: String): Boolean {
        val tag = language?.trim()?.lowercase()?.takeWhile { it != '-' && it != '_' }
        if (!tag.isNullOrEmpty()) return tag == "zh" || tag == "ja" || tag == "ko"
        return CharUtils.startsWithCjk(sample.take(SAMPLE_CHARS))
    }

    /**
     * The typography in force for [config] on a screen [widthPx] wide, for a book written in a
     * CJK script when [cjk] is true.
     *
     * When the reader has turned the adaptation off, the numbers they chose are used as they
     * are: a manual setting is never thrown away.
     */
    fun typography(config: ReaderConfig, widthPx: Float, density: Float, cjk: Boolean): AdaptiveTypography {
        if (!config.autoTypography) return manual(config)
        val scale = (config.fontSize / REFERENCE_FONT_SIZE).coerceIn(MIN_SCALE, MAX_SCALE)
        return AdaptiveTypography(
            fontSize = (baseFontSize(widthPx, density) * scale)
                .coerceIn(ReaderConfig.MIN_FONT_SIZE, ReaderConfig.MAX_FONT_SIZE),
            lineHeight = if (cjk) LINE_HEIGHT_CJK else LINE_HEIGHT_LATIN,
            paragraphSpacing = if (cjk) PARAGRAPH_SPACING_CJK else PARAGRAPH_SPACING_LATIN,
            firstLineIndent = if (cjk) FIRST_LINE_INDENT_CJK else 0f,
            letterSpacing = if (cjk) LETTER_SPACING_CJK else LETTER_SPACING_LATIN,
            marginHorizontal = marginFor(widthPx, density),
        )
    }

    /** The typography the reader's own numbers ask for. */
    fun manual(config: ReaderConfig): AdaptiveTypography = AdaptiveTypography(
        fontSize = config.fontSize,
        lineHeight = config.lineHeight,
        paragraphSpacing = config.paragraphSpacing,
        firstLineIndent = config.firstLineIndent,
        letterSpacing = config.letterSpacing,
        marginHorizontal = config.marginHorizontal,
    )

    /**
     * The size of the type, in dp, that a screen of [widthPx] asks for.
     *
     * A wider screen is given slightly larger type - a tablet is held further away than a
     * phone - but not proportionally: the type does not grow as fast as the screen does, so a
     * line of text does not run the whole width of a tablet.
     */
    fun baseFontSize(widthPx: Float, density: Float): Float {
        val widthDp = widthPx / density.coerceAtLeast(0.1f)
        val grown = REFERENCE_FONT_SIZE *
            (widthDp / REFERENCE_WIDTH_DP).coerceAtLeast(0.1f).pow(WIDTH_EXPONENT)
        return grown.coerceIn(ReaderConfig.MIN_FONT_SIZE, ReaderConfig.MAX_FONT_SIZE)
    }

    /**
     * The margin on either side of the column of text, in dp.
     *
     * It is a share of the screen, within reason: a narrow screen needs less of it, and a wide
     * one can spare more.
     */
    fun marginFor(widthPx: Float, density: Float): Float {
        val widthDp = widthPx / density.coerceAtLeast(0.1f)
        return (widthDp * MARGIN_SHARE).coerceIn(MIN_MARGIN_DP, MAX_MARGIN_DP)
    }
}

/**
 * The configuration the page is set with.
 *
 * Everything else in the reader's settings stays as it is; only the typography is replaced.
 */
fun ReaderConfig.withTypography(typography: AdaptiveTypography): ReaderConfig = copy(
    fontSize = typography.fontSize,
    lineHeight = typography.lineHeight,
    paragraphSpacing = typography.paragraphSpacing,
    firstLineIndent = typography.firstLineIndent,
    letterSpacing = typography.letterSpacing,
    marginHorizontal = typography.marginHorizontal,
)
