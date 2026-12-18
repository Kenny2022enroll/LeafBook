package io.leafbook.feature.reader.text

import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.text.drawText
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import io.leafbook.core.model.Highlight
import io.leafbook.core.model.HighlightStyle
import io.leafbook.core.ui.theme.ReaderPalette
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * A mark that is being pointed at, so that the page shows where it is.
 *
 * [progress] runs from 0 to 1 while the mark fades, which is what the reader sees when a tap
 * opens the note of a mark that is somewhere else in the paragraph.
 */
data class HighlightPulse(val startChar: Int, val endChar: Int, val progress: Float)

/**
 * Draws the rows of one page.
 *
 * Text is measured once for the whole chapter and only clipped here, so turning a page draws
 * lines and pictures and never measures anything again. That is what keeps a page turn instant
 * even on an old phone with a large book.
 */
fun DrawScope.drawTypesetPage(
    typeset: TypesetChapter,
    page: Int,
    palette: ReaderPalette,
    highlights: List<Highlight> = emptyList(),
    selection: IntRange? = null,
    pulse: HighlightPulse? = null,
    /** The screen is an ink panel: the bands are flat shades, not blended ones. */
    eink: Boolean = false,
) {
    val rows = typeset.linesOn(page)
    if (rows.isEmpty()) return
    val tops = typeset.topsOn(page)
    drawRows(typeset, rows, tops, palette, highlights, selection, pulse, eink = eink)
}

/**
 * Draws the chapter as one long column, for scroll mode.
 *
 * Only the rows inside the window are drawn. [viewportTop] is how far the reader has scrolled and
 * [viewportHeight] how tall the window is; the rest of the chapter is off the screen, and drawing
 * it would cost a whole frame for nothing.
 */
fun DrawScope.drawTypesetChapter(
    typeset: TypesetChapter,
    palette: ReaderPalette,
    highlights: List<Highlight> = emptyList(),
    selection: IntRange? = null,
    viewportTop: Float = 0f,
    viewportHeight: Float = Float.MAX_VALUE,
    /** The screen is an ink panel: the bands are flat shades, not blended ones. */
    eink: Boolean = false,
) {
    val rows = typeset.lines
    if (rows.isEmpty()) return
    val tops = typeset.chapterTops
    val from = viewportTop - OverscanPx
    val to = viewportTop + viewportHeight + OverscanPx
    var first = 0
    while (first < rows.size && tops[first] + rows[first].line.height < from) first++
    if (first >= rows.size) return
    var last = first
    while (last < rows.size && tops[last] < to) last++
    if (last <= first) return
    val visibleTops = FloatArray(last - first)
    for (index in first until last) visibleTops[index - first] = tops[index]
    drawRows(typeset, rows.subList(first, last), visibleTops, palette, highlights, selection, pulse = null, yOffset = -viewportTop, eink = eink)
}

private fun DrawScope.drawRows(
    typeset: TypesetChapter,
    rows: List<TypesetLine>,
    tops: FloatArray,
    palette: ReaderPalette,
    highlights: List<Highlight>,
    selection: IntRange?,
    pulse: HighlightPulse?,
    yOffset: Float = 0f,
    eink: Boolean = false,
) {
    val lineColour = palette.secondaryText.copy(alpha = 0.5f)

    // The tinted bands go under the text, so they are drawn in a pass of their own. The marks and
    // the rows both run from the beginning of the chapter to its end, so one sweep finds the
    // marks that touch a row instead of looking at every mark for every row.
    val sorted = highlights.sortedBy { it.startChar }
    var cursor = 0
    for ((index, row) in rows.withIndex()) {
        val render = row.render as? LineRender.Text ?: continue
        val rowStart = row.line.start
        val rowEnd = row.line.end
        while (cursor < sorted.size && sorted[cursor].endChar <= rowStart) cursor++
        var probe = cursor
        while (probe < sorted.size && sorted[probe].startChar < rowEnd) {
            drawMark(sorted[probe], row, render, tops[index] + yOffset, palette, eink)
            probe++
        }
        // The rows come in order, so a mark that ends before the next row begins is done with
        // and never has to be looked at again.
        while (cursor < sorted.size && sorted[cursor].endChar <= rowEnd) cursor++
    }
    if (selection != null && !selection.isEmpty()) {
        // A panel has no transparency: the band is one flat shade of the paper.
        val band = if (eink) palette.accentSoftFlat else palette.accentSoft
        drawBand(rows, tops, selection.first, selection.last + 1, band, yOffset)
    }
    if (pulse != null && pulse.progress < 1f) {
        val strength = 0.55f * (1f - pulse.progress)
        val colour = if (eink) palette.flatMark(palette.accent, strength) else palette.accent.copy(alpha = strength)
        drawBand(rows, tops, pulse.startChar, pulse.endChar, colour, yOffset)
    }

    for ((index, row) in rows.withIndex()) {
        val top = tops[index] + yOffset
        when (val render = row.render) {
            is LineRender.Text -> {
                clipRect(left = row.x, top = top, right = row.x + row.width, bottom = top + row.line.height) {
                    drawText(
                        textLayoutResult = render.layout,
                        topLeft = Offset(row.x, top - render.paragraphTop),
                    )
                }
            }
            is LineRender.Picture -> drawPicture(render, top, row, palette)
            LineRender.Rule -> {
                val centre = top + row.line.height / 2f
                drawLine(
                    color = lineColour,
                    start = Offset(row.width * 0.38f, centre),
                    end = Offset(row.width * 0.62f, centre),
                    strokeWidth = row.line.height * 0.06f,
                )
            }
        }
    }
}

private fun DrawScope.drawPicture(render: LineRender.Picture, top: Float, row: TypesetLine, palette: ReaderPalette) {
    val image = render.image
    if (image == null) {
        // A frame instead of nothing: the reader knows something was there but could not be shown.
        val inset = row.line.height * 0.08f
        val frameTop = top + inset
        val frameHeight = row.line.height - inset * 2
        drawRect(
            color = palette.secondaryText.copy(alpha = 0.12f),
            topLeft = Offset(0f, frameTop),
            size = Size(row.width, frameHeight),
        )
        drawLine(
            color = palette.secondaryText.copy(alpha = 0.35f),
            start = Offset(row.width * 0.42f, top + row.line.height / 2f),
            end = Offset(row.width * 0.58f, top + row.line.height / 2f),
            strokeWidth = 2f,
        )
        val alt = render.altLayout
        if (alt != null) {
            // The alternative text sits centred in the frame, below the dash.
            val left = ((row.width - alt.size.width) / 2f).coerceAtLeast(0f) + row.x
            val textTop = top + row.line.height / 2f - alt.size.height / 2f
            clipRect(left = 0f, top = frameTop, right = row.width, bottom = frameTop + frameHeight) {
                drawText(textLayoutResult = alt, topLeft = Offset(left, textTop))
            }
        }
        return
    }
    // Fit the picture inside its row without distorting it, and centre it horizontally.
    val scale = minOf(row.width / image.width, row.line.height / image.height)
    val drawWidth = (image.width * scale).roundToInt().coerceAtLeast(1)
    val drawHeight = (image.height * scale).roundToInt().coerceAtLeast(1)
    val left = ((row.width - drawWidth) / 2f).roundToInt()
    drawImage(
        image = image,
        srcOffset = IntOffset.Zero,
        srcSize = IntSize(image.width, image.height),
        dstOffset = IntOffset(left, top.roundToInt()),
        dstSize = IntSize(drawWidth, drawHeight),
    )
}

/** The band of one mark over one row. */
private fun DrawScope.drawMark(
    highlight: Highlight,
    row: TypesetLine,
    render: LineRender.Text,
    top: Float,
    palette: ReaderPalette,
    eink: Boolean,
) {
    val from = maxOf(highlight.startChar, row.line.start)
    val to = minOf(highlight.endChar, row.line.end)
    if (to <= from) return
    val x1 = row.x + horizontalOffset(render, from - row.line.start)
    val x2 = row.x + horizontalOffset(render, to - row.line.start)
    val colour = Color(highlight.color.argb)
    when (highlight.style) {
        HighlightStyle.BACKGROUND -> {
            val bandTop = top + row.line.height * 0.08f
            val bandBottom = top + row.line.height * 0.94f
            drawRoundRect(
                color = if (eink) palette.flatMark(colour, 0.42f) else colour.copy(alpha = 0.42f),
                topLeft = Offset(minOf(x1, x2), bandTop),
                size = Size(abs(x2 - x1).coerceAtLeast(1f), bandBottom - bandTop),
                cornerRadius = CornerRadius(row.line.height * 0.12f),
            )
        }
        HighlightStyle.UNDERLINE -> {
            val y = top + row.line.height * 0.92f
            drawLine(colour, Offset(x1, y), Offset(x2, y), strokeWidth = row.line.height * 0.07f)
        }
        HighlightStyle.STRIKETHROUGH -> {
            val y = top + row.line.height * 0.55f
            drawLine(colour, Offset(x1, y), Offset(x2, y), strokeWidth = row.line.height * 0.07f)
        }
    }
}

/** A tinted band behind `[start, end)`; text that shares a line with the band stays readable. */
private fun DrawScope.drawBand(
    rows: List<TypesetLine>,
    tops: FloatArray,
    start: Int,
    end: Int,
    colour: Color,
    yOffset: Float,
) {
    for ((index, row) in rows.withIndex()) {
        val render = row.render as? LineRender.Text ?: continue
        val from = maxOf(start, row.line.start)
        val to = minOf(end, row.line.end)
        if (to <= from) continue
        val x1 = row.x + horizontalOffset(render, from - row.line.start)
        val x2 = row.x + horizontalOffset(render, to - row.line.start)
        val top = tops[index] + yOffset + row.line.height * 0.08f
        val bottom = tops[index] + yOffset + row.line.height * 0.94f
        drawRoundRect(
            color = colour,
            topLeft = Offset(minOf(x1, x2), top),
            size = Size(abs(x2 - x1).coerceAtLeast(1f), bottom - top),
            cornerRadius = CornerRadius(row.line.height * 0.12f),
        )
    }
}

/**
 * The x position of a character inside its paragraph, clamped to the line that is drawn.
 *
 * The end of a line is not a place a character can stand: the layout answers a question about it
 * with the left edge of the *next* line. A band that ends at the end of a line would therefore
 * reach back to the left edge of the page and swallow the words before the marked ones - and on
 * the first line of a paragraph it would swallow the indent instead. The right edge of the line
 * is what the end of a mark really is.
 */
internal fun horizontalOffset(render: LineRender.Text, blockOffset: Int): Float {
    val layout = render.layout
    val lineStart = layout.getLineStart(render.lineIndex)
    val lineEnd = layout.getLineEnd(render.lineIndex, visibleEnd = true)
    val local = (blockOffset + lineStart).coerceIn(lineStart, lineEnd)
    return if (local >= lineEnd) {
        layout.getLineRight(render.lineIndex)
    } else {
        layout.getHorizontalPosition(local, usePrimaryDirection = true)
    }
}

/** How much of the chapter is drawn beyond the window, so that a scroll never shows a seam. */
private const val OverscanPx = 96f
