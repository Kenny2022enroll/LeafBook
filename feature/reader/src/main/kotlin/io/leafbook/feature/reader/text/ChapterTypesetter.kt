package io.leafbook.feature.reader.text

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.BaselineShift
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextIndent
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.sp
import io.leafbook.core.layout.BlockTypography
import io.leafbook.core.layout.ChapterLayout
import io.leafbook.core.layout.LayoutLine
import io.leafbook.core.layout.LineKind
import io.leafbook.core.layout.Paginator
import io.leafbook.core.layout.Typography
import io.leafbook.core.model.BlockStyle
import io.leafbook.core.model.Chapter
import io.leafbook.core.model.ContentBlock
import io.leafbook.core.model.InlineStyle
import io.leafbook.core.model.ReaderConfig
import io.leafbook.core.model.TextAlignment
import io.leafbook.core.model.TextSpan
import io.leafbook.core.model.text.ChapterTextIndex
import io.leafbook.core.ui.theme.ReaderPalette

/** How one laid-out row is drawn. */
sealed interface LineRender {
    /** A line of a paragraph: the measured paragraph, which of its lines this is, and where it starts. */
    data class Text(
        val layout: TextLayoutResult,
        val lineIndex: Int,
        /** Distance from the top of the paragraph to the top of this line. */
        val paragraphTop: Float,
    ) : LineRender

    /**
     * A picture; [image] is null when it could not be decoded, which draws a placeholder.
     * [altLayout] is the measured alternative text drawn inside that placeholder, when there is any.
     */
    data class Picture(val image: ImageBitmap?, val alt: String?, val altLayout: TextLayoutResult? = null) : LineRender

    data object Rule : LineRender
}

/** One row of a laid-out chapter with what is needed to draw it. */
class TypesetLine(
    val line: LayoutLine,
    val render: LineRender,
    /** Left edge of the row inside the text area. */
    val x: Float,
    /** Width available to the row. */
    val width: Float,
)

/**
 * A chapter measured for one size, font, set of pictures and page height.
 *
 * Measuring and pagination are separate: this class knows where every line is, `layout` knows
 * which lines form a page. Nothing here depends on the chapter having been read before.
 */
class TypesetChapter(
    val chapter: Chapter,
    val textIndex: ChapterTextIndex,
    val lines: List<TypesetLine>,
    val layout: ChapterLayout,
) {
    val pages get() = layout.pages

    /**
     * The distance from the top of the chapter to the top of every row.
     *
     * It is computed once and kept: the scroll mode needs it on every frame to know which rows
     * are on the screen, and walking the chapter again for that would cost more than drawing it.
     */
    val chapterTops: FloatArray by lazy {
        val tops = FloatArray(lines.size)
        var y = 0f
        for ((index, row) in lines.withIndex()) {
            if (index > 0) y += row.line.spaceBefore
            tops[index] = y
            y += row.line.height
        }
        tops
    }

    /**
     * The lines shown on [page], in reading order.
     *
     * The rows of a chapter and the rows of its pages are the same list: the paginator leaves out
     * a scene break at the edge of a page, and the chapter keeps the same rows it does, so a page
     * and the chapter never disagree about which words are where.
     */
    fun linesOn(page: Int): List<TypesetLine> {
        val pageInfo = pages.getOrNull(page) ?: return emptyList()
        return lines.subList(pageInfo.firstLine, pageInfo.firstLine + pageInfo.lineCount)
    }

    /**
     * Distance from the top of the page to the top of each row on [page].
     *
     * The first row sits at the very top – the paginator already ignores its gap – so this is not
     * the same as the continuous `topOfLine`, which carries the gap of every line.
     */
    fun topsOn(page: Int): FloatArray {
        val rows = linesOn(page)
        val tops = FloatArray(rows.size)
        var y = 0f
        for ((index, row) in rows.withIndex()) {
            if (index > 0) y += row.line.spaceBefore
            tops[index] = y
            y += row.line.height
        }
        return tops
    }

    /** How tall the rows of [page] are, gaps included. */
    fun heightOn(page: Int): Float = topsOn(page).lastOrNull()?.plus(linesOn(page).lastOrNull()?.line?.height ?: 0f) ?: 0f

    /** The chapter offset at a point on [page]; [point] is relative to the top-left of the text area. */
    fun offsetAt(page: Int, point: Offset): Int {
        val rows = linesOn(page)
        if (rows.isEmpty()) return 0
        val tops = topsOn(page)
        for ((index, row) in rows.withIndex()) {
            val top = tops[index]
            val bottom = top + row.line.height
            if (point.y < bottom || index == rows.lastIndex) {
                val render = row.render as? LineRender.Text ?: return row.line.start
                val localY = (point.y - top + render.paragraphTop).coerceAtLeast(0f)
                val hit = render.layout.getOffsetForPosition(Offset((point.x - row.x).coerceAtLeast(0f), localY))
                val lineStart = render.layout.getLineStart(render.lineIndex)
                val lineEnd = render.layout.getLineEnd(render.lineIndex, visibleEnd = true)
                val clamped = hit.coerceIn(lineStart, lineEnd)
                return (row.line.start + (clamped - lineStart)).coerceIn(row.line.start, row.line.end)
            }
        }
        return rows.last().line.end
    }

    /**
     * The rectangle that the range `[start, end)` covers on [page], in the pixels the page is
     * drawn in.
     *
     * This is what lets a floating bar sit on the words it belongs to instead of at the bottom of
     * the screen. It is null when the range is not on this page at all.
     */
    fun selectionBounds(page: Int, start: Int, end: Int): Rect? {
        val rows = linesOn(page)
        if (rows.isEmpty()) return null
        val tops = topsOn(page)
        var left = Float.MAX_VALUE
        var top = Float.MAX_VALUE
        var right = -Float.MAX_VALUE
        var bottom = -Float.MAX_VALUE
        for ((index, row) in rows.withIndex()) {
            val render = row.render as? LineRender.Text ?: continue
            val from = maxOf(start, row.line.start)
            val to = minOf(end, row.line.end)
            if (to <= from) continue
            val x1 = row.x + horizontalOffset(render, from - row.line.start)
            val x2 = row.x + horizontalOffset(render, to - row.line.start)
            val y = tops[index]
            left = minOf(left, x1, x2)
            right = maxOf(right, x1, x2)
            top = minOf(top, y)
            bottom = maxOf(bottom, y + row.line.height)
        }
        if (right < left) return null
        return Rect(left, top, right, bottom)
    }

    /** The link target or inline note of the span at [offset], if there is one. */
    fun spanAt(offset: Int): TextSpan? {
        val position = textIndex.locate(offset) ?: return null
        val block = chapter.blocks.getOrNull(position.blockIndex) as? ContentBlock.TextBlock ?: return null
        return block.spans.firstOrNull { position.offset >= it.start && position.offset < it.end }
    }
}

/**
 * Measures a chapter into lines for an area of [widthPx] by [pageHeightPx].
 *
 * The reader's sizes are in dp on purpose (they must not change with the system font size, or
 * pagination would shift under the reader): dividing by the font scale before handing them to
 * Compose, whose `sp` applies that scale, keeps the physical size exactly as chosen.
 */
class ChapterTypesetter(
    private val measurer: TextMeasurer,
    private val config: ReaderConfig,
    private val palette: ReaderPalette,
    private val fontScale: Float,
    /** The density of the screen: the gaps between the rows are measured in pixels. */
    private val density: Float,
    private val images: Map<String, ImageBitmap?>,
    private val fonts: ReaderFonts = ReaderFonts,
) {
    private val family = fonts.resolve(config.fontId)

    /** Base size in `sp` units that renders at the size the reader chose. */
    private val baseSize: Float = config.fontSize / fontScale.coerceAtLeast(0.1f)

    /**
     * The size of the type in pixels.
     *
     * The reader chooses the size in dp, so that the pagination does not move with the system
     * font size; on the screen it is that many pixels times the density of the screen. The gaps
     * between the rows are made of this, and a screen twice as dense needs twice the room.
     */
    private val basePx: Float get() = config.fontSize * density

    fun typeset(chapter: Chapter, widthPx: Float, pageHeightPx: Float): TypesetChapter {
        val index = chapter.textIndex
        val rows = ArrayList<TypesetLine>(256)
        var previous: BlockTypography? = null

        chapter.blocks.forEachIndexed { blockIndex, block ->
            when (block) {
                is ContentBlock.TextBlock -> {
                    if (block.length == 0) return@forEachIndexed
                    val typography = Typography.of(block.style, config.paragraphSpacing)
                    val gapEm = previous?.let { Typography.gapBetween(it, typography) } ?: typography.spaceBeforeEm
                    previous = typography
                    val gap = gapEm.coerceAtLeast(0f) * basePx
                    val indentLeft = typography.indentLeftEm * basePx
                    val indentRight = typography.indentRightEm * basePx
                    val blockWidth = (widthPx - indentLeft - indentRight).coerceAtLeast(1f)
                    val result = measurer.measure(
                        text = annotate(block),
                        style = textStyle(block, typography),
                        overflow = TextOverflow.Clip,
                        softWrap = true,
                        constraints = Constraints(maxWidth = blockWidth.toInt().coerceAtLeast(1)),
                    )
                    for (lineIndex in 0 until result.lineCount) {
                        val localStart = result.getLineStart(lineIndex)
                        val localEnd = result.getLineEnd(lineIndex, visibleEnd = true)
                        val height = (result.getLineBottom(lineIndex) - result.getLineTop(lineIndex)).coerceAtLeast(basePx * 0.5f)
                        rows += TypesetLine(
                            line = LayoutLine(
                                blockIndex = blockIndex,
                                start = index.toGlobal(blockIndex, localStart),
                                end = index.toGlobal(blockIndex, localEnd),
                                height = height,
                                baseline = result.getLineBaseline(lineIndex) - result.getLineTop(lineIndex),
                                spaceBefore = if (lineIndex == 0) gap else 0f,
                                kind = LineKind.TEXT,
                                keepWithNext = block.keepWithNext,
                            ),
                            render = LineRender.Text(result, lineIndex, result.getLineTop(lineIndex)),
                            x = indentLeft,
                            width = blockWidth,
                        )
                    }
                }

                is ContentBlock.ImageBlock -> {
                    previous = null
                    val image = images[block.source]
                    val offset = index.startOffsetAtOrAfter(blockIndex)
                    val (rowWidth, height) = pictureSize(image, block.width, block.height, widthPx, pageHeightPx)
                    val altLayout = if (image == null) measureAlt(block.alt, height) else null
                    rows += TypesetLine(
                        line = LayoutLine(
                            blockIndex = blockIndex,
                            start = offset,
                            end = offset,
                            height = height,
                            spaceBefore = basePx * 0.8f,
                            kind = LineKind.IMAGE,
                        ),
                        render = LineRender.Picture(image, block.alt, altLayout),
                        x = 0f,
                        width = rowWidth,
                    )
                }

                ContentBlock.DividerBlock -> {
                    previous = null
                    val offset = index.startOffsetAtOrAfter(blockIndex)
                    rows += TypesetLine(
                        line = LayoutLine(
                            blockIndex = blockIndex,
                            start = offset,
                            end = offset,
                            height = basePx * 1.6f,
                            spaceBefore = basePx * 0.8f,
                            kind = LineKind.DIVIDER,
                        ),
                        render = LineRender.Rule,
                        x = 0f,
                        width = widthPx,
                    )
                }
            }
        }

        val layout = Paginator.paginate(rows.map { it.line }, pageHeightPx)
        // The paginator leaves out a scene break at the edge of a page. The chapter keeps the
        // same rows it does, so that the rows of a page and the rows of the chapter are one
        // list and a mark is never read against a different set of words.
        val kept = layout.keptIndices.map { rows[it] }
        return TypesetChapter(chapter, index, kept, layout)
    }

    /** The alternative text of a picture that could not be shown, measured to fit inside its row. */
    private fun measureAlt(alt: String?, height: Float): TextLayoutResult? {
        val text = alt?.trim().orEmpty()
        if (text.isEmpty()) return null
        val size = (baseSize * 0.78f)
        return measurer.measure(
            text = text,
            style = TextStyle(
                color = palette.secondaryText,
                fontFamily = family,
                fontSize = size.sp,
                fontWeight = if (config.bold) FontWeight.Bold else FontWeight.Normal,
                lineHeight = (size * 1.35f).sp,
                textAlign = TextAlign.Center,
                platformStyle = PlatformTextStyle(includeFontPadding = false),
            ),
            overflow = TextOverflow.Ellipsis,
            softWrap = true,
            maxLines = 4,
            constraints = Constraints(maxWidth = (basePx * 12f).toInt().coerceAtLeast(1)),
        )
    }

    /**
     * The row a picture takes: width and height in pixels.
     *
     * A picture that declares its own size (an inline formula, a small diagram) is drawn at that
     * size — CSS pixels scaled to the screen and never wider than the column — rather than blown
     * up to the full column width. A picture without a declared size is drawn at its own pixel
     * size (never enlarged beyond it, never wider than the column): a small formula image stays
     * small, while a comic page or a plate that is as wide as the column fills it. The height is
     * capped so a tall picture never swallows the whole page.
     */
    private fun pictureSize(image: ImageBitmap?, declaredWidth: Int?, declaredHeight: Int?, columnWidth: Float, pageHeight: Float): Pair<Float, Float> {
        val maxHeight = (pageHeight * 0.85f).coerceAtLeast(basePx * 4)
        val declared = declaredWidth != null && declaredHeight != null && declaredHeight > 0 && declaredWidth > 0
        if (image == null || image.width == 0 || image.height == 0) {
            // A missing picture still takes space, so that the page break after it does not move.
            val height = (maxHeight * 0.3f).coerceAtMost(basePx * 8f)
            return if (declared) {
                // The declared size keeps its shape even when the image failed to decode.
                val w = (declaredWidth!! * density * CSS_PX_TO_DP).coerceAtMost(columnWidth)
                w to (w * declaredHeight!! / declaredWidth).coerceAtMost(maxHeight)
            } else {
                columnWidth to height
            }
        }
        if (declared) {
            // CSS pixels (96 dpi) become screen pixels: one CSS pixel is 1/96 in, a dp is 1/160 in.
            val cssWidth = declaredWidth!! * density * CSS_PX_TO_DP
            val cssHeight = declaredHeight!! * density * CSS_PX_TO_DP
            // Never grow a small picture past its own resolution, and never past the column.
            val fit = minOf(1f, columnWidth / cssWidth, maxHeight / cssHeight)
            val w = (cssWidth * fit).coerceAtLeast(1f)
            val h = (cssHeight * fit).coerceAtLeast(1f)
            return w to h
        }
        // Natural size: a picture without a declared size is drawn at its own pixel width, one
        // source pixel per dp (the size it was made for at the book's original text size), never
        // enlarged and never wider than the column. A large picture (a plate, a comic page) is
        // as wide as the column is, so it fills it.
        val aspect = image.height.toFloat() / image.width
        val naturalWidth = image.width * density
        val w = naturalWidth.coerceAtMost(columnWidth)
        val h = (w * aspect).coerceAtMost(maxHeight)
        // A picture that had to be shortened by the height cap is narrowed to keep its shape.
        val finalWidth = if (h < w * aspect) (h / aspect).coerceAtLeast(1f) else w
        return finalWidth to h
    }

    private fun textStyle(block: ContentBlock.TextBlock, typography: BlockTypography): TextStyle {
        val size = baseSize * typography.scale
        val align = when (block.align ?: config.alignment) {
            TextAlignment.START -> TextAlign.Start
            TextAlignment.CENTER -> TextAlign.Center
            TextAlignment.END -> TextAlign.End
            TextAlignment.JUSTIFY ->
                if (block.style == BlockStyle.POEM || block.style == BlockStyle.CODE || typography.monospace) TextAlign.Start else TextAlign.Justify
        }
        val indent = if (shouldIndent(block)) TextIndent(firstLine = (config.firstLineIndent * size).sp) else TextIndent.None
        return TextStyle(
            color = if (typography.secondaryColour) palette.secondaryText else palette.text,
            fontFamily = if (typography.monospace) FontFamily.Monospace else family,
            fontSize = size.sp,
            fontWeight = if (typography.bold || config.bold) FontWeight.Bold else FontWeight.Normal,
            fontStyle = if (typography.italic) FontStyle.Italic else FontStyle.Normal,
            lineHeight = (size * config.lineHeight * typography.lineHeightFactor).sp,
            letterSpacing = (config.letterSpacing * size).sp,
            textAlign = align,
            textIndent = indent,
            // Chinese text breaks by its own rules: a line never starts with a closing mark, and
            // a paragraph never ends with a character that has to stay with the one before it.
            lineBreak = LineBreak.Paragraph,
            // The extra space Android puts around a font is of no use on a page of paper.
            platformStyle = PlatformTextStyle(includeFontPadding = false),
        )
    }

    private fun shouldIndent(block: ContentBlock.TextBlock): Boolean {
        val bodyLike = block.style == BlockStyle.BODY || block.style == BlockStyle.LIST_ITEM
        return bodyLike && (block.indent ?: false || config.firstLineIndent > 0f)
    }

    private fun annotate(block: ContentBlock.TextBlock): AnnotatedString {
        if (block.spans.isEmpty()) return AnnotatedString(block.text)
        return buildAnnotatedString {
            append(block.text)
            for (span in block.spans) {
                val start = span.start.coerceIn(0, block.text.length)
                val end = span.end.coerceIn(start, block.text.length)
                if (end <= start) continue
                val styles = span.styles
                val raised = InlineStyle.SUPERSCRIPT in styles
                val lowered = InlineStyle.SUBSCRIPT in styles
                val isLink = !span.link.isNullOrBlank()
                val decoration = when {
                    InlineStyle.UNDERLINE in styles && InlineStyle.STRIKE in styles ->
                        TextDecoration.combine(listOf(TextDecoration.Underline, TextDecoration.LineThrough))
                    InlineStyle.UNDERLINE in styles || isLink -> TextDecoration.Underline
                    InlineStyle.STRIKE in styles -> TextDecoration.LineThrough
                    else -> null
                }
                addStyle(
                    SpanStyle(
                        fontWeight = if (InlineStyle.BOLD in styles) FontWeight.Bold else null,
                        fontStyle = if (InlineStyle.ITALIC in styles) FontStyle.Italic else null,
                        textDecoration = decoration,
                        fontFamily = if (InlineStyle.MONOSPACE in styles) FontFamily.Monospace else null,
                        // A raised or lowered mark is smaller, as it is in print.
                        fontSize = if (InlineStyle.SMALL in styles || raised || lowered) {
                            (baseSize * if (raised || lowered) 0.68f else 0.8f).sp
                        } else {
                            TextUnit.Unspecified
                        },
                        baselineShift = when {
                            raised -> BaselineShift.Superscript
                            lowered -> BaselineShift.Subscript
                            else -> null
                        },
                        color = if (InlineStyle.ACCENT in styles || isLink) palette.accent else androidx.compose.ui.graphics.Color.Unspecified,
                    ),
                    start,
                    end,
                )
            }
        }
    }

    private companion object {
        /**
         * One CSS pixel (1/96 in) is this many dp (1/160 in) — `160 / 96`. An image's declared
         * `width`/`height` in an EPUB is in CSS pixels, so a `width="60"` formula sits at 60 CSS
         * pixels on the page, not at 60 device pixels.
         */
        const val CSS_PX_TO_DP = 160f / 96f
    }
}
