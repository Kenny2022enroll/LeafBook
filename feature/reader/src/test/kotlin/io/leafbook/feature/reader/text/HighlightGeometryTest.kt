package io.leafbook.feature.reader.text

import androidx.compose.runtime.Composable
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import io.leafbook.core.model.BlockStyle
import io.leafbook.core.model.Chapter
import io.leafbook.core.model.ContentBlock
import io.leafbook.core.model.Highlight
import io.leafbook.core.model.HighlightColor
import io.leafbook.core.model.HighlightStyle
import io.leafbook.core.model.ReaderConfig
import io.leafbook.core.model.TextAlignment
import io.leafbook.core.ui.theme.ReaderPalette
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Where the bands of a mark and of a selection actually land.
 *
 * The reader keeps a position as an offset into the chapter's text. The band under that text is
 * drawn from the measured paragraph, and the two coordinate systems have to agree: when they do
 * not, the band lands next to the words instead of under them, swallows the words before the
 * marked ones, or reaches back to the edge of the page.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w1280dp-h800dp-xhdpi")
class HighlightGeometryTest {
    @get:Rule
    val compose = createComposeRule()

    private var measurer: TextMeasurer? = null

    private val palette = ReaderPalette(
        background = Color(0xFF0B0B0D),
        text = Color(0xFFE8E4DA),
        secondaryText = Color(0xFF9A968C),
        isDark = true,
        accent = Color(0xFF7FC9B9),
    )

    private val config = ReaderConfig(
        fontSize = 20f,
        firstLineIndent = 2f,
        alignment = TextAlignment.JUSTIFY,
        paragraphSpacing = 0.8f,
    )

    /** A chapter with three paragraphs, two scene breaks and a first line that is indented. */
    private fun chapter(): Chapter = Chapter(
        index = 0,
        title = "第三章",
        blocks = listOf(
            ContentBlock.TextBlock(
                text = "在网络泡沫爆裂之前，无论谁嘲讽\"新经济\"的潜力，都是无可救药的抵制使用新技术。" +
                    "高盛发布的那份报告不期而然地也有正确之处，网络公司快速烧钱不是长期风险，而是短期风险。" +
                    "这份报告的作者在第一章里并没有说出他的结论。",
                style = BlockStyle.BODY,
            ),
            ContentBlock.DividerBlock,
            ContentBlock.TextBlock(
                text = "新技术的勒德分子把机器看作敌人。如图4-1所示，基本上可以代表高科技新经济公司" +
                    "的纳斯达克指数，从1998年后期到2000年3月上涨了2倍有余。" +
                    "该指数中有盈利的成分股的市盈率飙升到了100多倍。这是一段用来把页面填满的文字。",
                style = BlockStyle.BODY,
            ),
            ContentBlock.DividerBlock,
            ContentBlock.TextBlock(
                text = "最后一章的第一段话，用来看看段首缩进落在哪里。" +
                    "缩进只加在第一行，后面的行都从版心的左边开始。",
                style = BlockStyle.BODY,
            ),
        ),
    )

    @Composable
    private fun Probe() {
        measurer = rememberTextMeasurer()
    }

    private fun typeset(chapter: Chapter = chapter(), pageHeight: Float = 1500f): TypesetChapter {
        val m = measurer ?: error("no measurer")
        return ChapterTypesetter(m, config, palette, fontScale = 1f, density = 2f, images = emptyMap())
            .typeset(chapter, widthPx = 1200f, pageHeightPx = pageHeight)
    }

    private fun render(
        ts: TypesetChapter,
        highlights: List<Highlight>,
        selection: IntRange?,
    ): android.graphics.Bitmap {
        val bitmap = ImageBitmap(1200, 1500)
        val canvas = androidx.compose.ui.graphics.Canvas(bitmap)
        CanvasDrawScope().draw(Density(2f), LayoutDirection.Ltr, canvas, Size(1200f, 1500f)) {
            drawRect(palette.background)
            drawTypesetPage(ts, 0, palette, highlights, selection)
        }
        return bitmap.asAndroidBitmap()
    }

    /**
     * The end of a line is not a place a character can stand.
     *
     * Asked for the position of the last character of a line, the layout answers with the left
     * edge of the next line. A band that ended there would reach back to the edge of the page
     * and cover the words that come before the marked ones.
     */
    @Test
    fun theEndOfALineIsTheRightEdgeOfThatLine() {
        compose.setContent { Probe() }
        val ts = typeset()
        ts.linesOn(0).forEach { row ->
            val render = row.render as? LineRender.Text ?: return@forEach
            val end = horizontalOffset(render, row.line.end - row.line.start)
            assertTrue(
                "the end of a line fell back to the start of the next line: $end",
                end > row.width * 0.5f,
            )
            assertEquals(
                "the end of a line is the right edge of the line",
                render.layout.getLineRight(render.lineIndex),
                end,
                0.01f,
            )
        }
    }

    /** The words of a mark start where the mark starts, indent included. */
    @Test
    fun aMarkStartsAtItsFirstWord() {
        compose.setContent { Probe() }
        val ts = typeset()
        val row = ts.linesOn(0).first()
        val render = row.render as LineRender.Text
        val first = horizontalOffset(render, 4)
        val second = horizontalOffset(render, 5)
        assertTrue("the first word of the mark stands at the left edge: $first", first > 0f)
        assertTrue("the words of the mark do not move: $first -> $second", second > first)
    }

    /**
     * A mark paints the words it was made from, and nothing before them.
     *
     * The band used to start at the left edge of the page, which put the words before the marked
     * ones inside the band as well.
     */
    @Test
    fun aMarkDoesNotCoverTheWordsBeforeIt() {
        compose.setContent { Probe() }
        val ts = typeset()
        val highlight = Highlight(
            id = 1,
            bookId = 1,
            chapterIndex = 0,
            startChar = 4,
            endChar = 29,
            text = "",
            color = HighlightColor.YELLOW,
            style = HighlightStyle.BACKGROUND,
        )
        val bitmap = render(ts, listOf(highlight), null)
        val paper = palette.background.toArgb()
        assertNotEquals("the band of the mark is not painted at all", paper, bitmap.getPixel(600, 30))
        assertEquals("the band reaches back over the words before the mark", paper, bitmap.getPixel(4, 30))
    }

    /** A selection paints the words it covers, and nothing before them. */
    @Test
    fun aSelectionDoesNotCoverTheWordsBeforeIt() {
        compose.setContent { Probe() }
        val ts = typeset()
        val bitmap = render(ts, emptyList(), 4 until 29)
        val paper = palette.background.toArgb()
        assertNotEquals("the band of the selection is not painted at all", paper, bitmap.getPixel(600, 30))
        assertEquals("the band of the selection reaches back over the words before it", paper, bitmap.getPixel(4, 30))
    }

    /**
     * A page holds the rows the paginator gave it.
     *
     * The paginator leaves out a scene break at the edge of a page, so the rows of a page are
     * not simply the first rows of the chapter; reading them as if they were put the wrong words
     * on the page.
     */
    @Test
    fun aPageHoldsTheRowsThePaginatorGaveIt() {
        compose.setContent { Probe() }
        val chapter = Chapter(
            index = 0,
            title = "很多段",
            blocks = buildList {
                repeat(12) { index ->
                    add(
                        ContentBlock.TextBlock(
                            text = "第" + index + "段。" + "这是一段用来把书页填满的文字，每段都一样长，为的是让分页落在奇怪的地方。",
                            style = BlockStyle.BODY,
                        ),
                    )
                    add(ContentBlock.DividerBlock)
                }
            },
        )
        val ts = typeset(chapter, pageHeight = 400f)
        assertEquals(
            "the chapter and the pages disagree about the rows",
            ts.layout.lines.size,
            ts.lines.size,
        )
        ts.pages.forEach { page ->
            val rows = ts.linesOn(page.index)
            assertEquals(page.lineCount, rows.size)
            rows.forEach { row ->
                assertTrue(
                    "a page holds a row that is not on it",
                    page.startOffset <= row.line.start && row.line.end <= page.endOffset + 1,
                )
            }
        }
    }

    /**
     * A picture that cannot be decoded still shows its alternative text.
     *
     * The reader sees the frame and reads what the picture was of, instead of an empty box.
     */
    @Test
    fun aMissingPictureDrawsItsAlternativeText() {
        compose.setContent { Probe() }
        val chapter = Chapter(
            index = 0,
            title = "图片",
            blocks = listOf(
                ContentBlock.TextBlock(text = "上面的图说明了问题。", style = BlockStyle.BODY),
                ContentBlock.ImageBlock(source = "missing.png", alt = "图表：一张说明用的图片"),
            ),
        )
        val ts = typeset(chapter, pageHeight = 1500f)
        val pictureRow = ts.linesOn(0).map { it.render }.filterIsInstance<LineRender.Picture>().firstOrNull()
        assertTrue("the missing picture has no row", pictureRow != null)
        assertTrue("the missing picture has no alt layout", pictureRow!!.altLayout != null)
        assertTrue(
            "the alt layout is empty",
            (pictureRow.altLayout?.lineCount ?: 0) > 0 && pictureRow.altLayout!!.size.width > 0,
        )
        val bitmap = render(ts, emptyList(), null)
        val paper = palette.background.toArgb()
        val pictureLine = ts.linesOn(0).first { it.render is LineRender.Picture }
        val top = ts.topsOn(0)[ts.linesOn(0).indexOf(pictureLine)]
        var textPixels = 0
        for (x in 0 until 1200) {
            for (y in (top + pictureLine.line.height * 0.35f).toInt() until (top + pictureLine.line.height * 0.65f).toInt()) {
                if (bitmap.getPixel(x, y) != paper) textPixels++
            }
        }
        assertTrue("the alt text is not drawn inside the frame", textPixels > 50)
    }

    /**
     * A small picture without a declared size keeps its own size.
     *
     * A formula image made from a few dozen pixels used to be blown up to the whole text column
     * (and a whole page of it). It is drawn at its own pixels, never wider than the column; a
     * picture as wide as the column still fills it.
     */
    @Test
    fun aSmallPictureIsNotBlownUpToTheColumn() {
        compose.setContent { Probe() }
        val m = measurer ?: error("no measurer")
        val small = ImageBitmap(60, 80)
        val chapter = Chapter(
            index = 0,
            title = "公式",
            blocks = listOf(
                ContentBlock.TextBlock(text = "其中", style = BlockStyle.BODY),
                ContentBlock.ImageBlock(source = "u.png"),
                ContentBlock.ImageBlock(source = "declared.png", width = 24, height = 36),
            ),
        )
        val ts = ChapterTypesetter(m, config, palette, fontScale = 1f, density = 2f, images = mapOf("u.png" to small, "declared.png" to small))
            .typeset(chapter, widthPx = 1200f, pageHeightPx = 1500f)
        val rows = ts.lines.filter { it.render is LineRender.Picture }
        assertEquals(2, rows.size)
        // 60 px at density 2 -> 120 px, not the 1200 px column.
        assertEquals(120f, rows[0].width, 0.5f)
        assertEquals(160f, rows[0].line.height, 0.5f)
        // Declared 24x36 CSS px -> 24 * 2 * (160/96) = 80 px wide.
        assertEquals(80f, rows[1].width, 0.5f)
        assertTrue("a declared picture is enlarged to the column", rows[1].width < 1200f)
    }
}
