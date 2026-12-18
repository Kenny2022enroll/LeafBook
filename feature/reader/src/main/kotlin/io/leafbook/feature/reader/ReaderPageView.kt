package io.leafbook.feature.reader

import android.graphics.BitmapFactory
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFontFamilyResolver
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.leafbook.core.model.Chapter
import io.leafbook.core.model.ContentBlock
import io.leafbook.core.model.PageTransition
import io.leafbook.core.model.ReaderConfig
import io.leafbook.core.model.SelectGesture
import io.leafbook.core.layout.AdaptiveTypography
import io.leafbook.core.layout.Measures
import io.leafbook.core.layout.withTypography
import io.leafbook.core.ui.gesture.HoldSignal
import io.leafbook.core.ui.gesture.detectDragAfterHold
import io.leafbook.core.ui.gesture.detectPressGestures
import io.leafbook.core.model.ReaderMode
import io.leafbook.core.ui.component.LeafButton
import io.leafbook.core.ui.platform.EinkRefresh
import io.leafbook.core.ui.platform.readsOnInk
import io.leafbook.core.ui.component.LeafButtonStyle
import io.leafbook.core.ui.component.LeafText
import io.leafbook.core.ui.text.Formats
import io.leafbook.core.ui.theme.Leaf
import io.leafbook.core.ui.theme.rememberPaperGrain
import io.leafbook.core.ui.theme.ReaderPalette
import io.leafbook.feature.reader.selection.SentenceSelection
import io.leafbook.feature.reader.text.ChapterTypesetter
import io.leafbook.feature.reader.text.TypesetChapter
import io.leafbook.feature.reader.text.HighlightPulse
import io.leafbook.feature.reader.text.drawTypesetChapter
import io.leafbook.feature.reader.text.drawTypesetPage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

/**
 * The reading surface: a chapter laid out for the screen, one page at a time or as one column.
 *
 * The chapter's text does not move when the page changes; only what is drawn does. Everything the
 * reader does here – tapping, turning, selecting – is expressed as a chapter character offset, so
 * a position survives rotation, a change of font and a restart.
 */
@Composable
fun ReaderPageView(
    state: ReaderUiState,
    chapter: Chapter,
    chapterText: String,
    /** The typography the page is set with: the reader's own, or the one the screen asks for. */
    typography: AdaptiveTypography,
    selection: IntRange?,
    onSelectionChange: (IntRange?) -> Unit,
    onLongPressOffset: (Int) -> Boolean,
    onTap: (offset: Int, zone: TapZone) -> Unit,
    onPageChanged: (chapterIndex: Int, offset: Int) -> Unit,
    onJumpHandled: () -> Unit,
    onNextChapter: () -> Unit,
    onPreviousChapter: () -> Unit,
    openImage: (String) -> ByteArray?,
    turnRequests: kotlinx.coroutines.flow.Flow<Boolean>,
    /** Where the voice is, when the book is being read aloud; the page follows it. */
    followOffset: Int?,
    /** Where a floating bar should sit: the rectangle of the selection, in screen pixels. */
    onSelectionAnchor: (Rect?) -> Unit = {},
    /** The mark that was pointed at, so that the page can show where it is. */
    pulseRange: IntRange? = null,
    /** Counts how often the same mark was pointed at, so that the fade starts over each time. */
    pulseToken: Int = 0,
    /** Called once the chapter has been laid out (or re-laid out) and there is a page to draw. */
    onContentReady: () -> Unit = {},
    /** Whether the book is in motion - it is opening or closing. The page does not turn then. */
    moving: () -> Boolean = { false },
    modifier: Modifier = Modifier,
) {
    val grain = rememberPaperGrain()
    // An ink panel is not a screen that fades from one picture to the next; it shows what it
    // was told to show and keeps the rest of the last picture.
    val eink = state.config.readsOnInk

    // A mark that is pointed at fades once, so that the eye finds it among the words.
    val pulseProgress = remember { mutableFloatStateOf(1f) }
    LaunchedEffect(pulseRange, pulseToken) {
        if (pulseRange != null) {
            pulseProgress.floatValue = 0f
            animate(0f, 1f, animationSpec = tween(700, easing = FastOutSlowInEasing)) { value, _ ->
                pulseProgress.floatValue = value
            }
        }
    }
    BoxWithConstraints(
        modifier
            .fillMaxSize()
            .background(state.palette.background)
            .drawBehind {
                // The grain of the paper, so that the page is a sheet and not a rectangle. A
                // panel is left plain: a grain there is a field of dots, not paper.
                if (grain != null && !state.palette.isDark && !eink) {
                    drawRect(brush = grain, alpha = 0.45f)
                }
                // The gutter: the shadow the page falls into at its own edges. On a panel a
                // gradient is dithered into bands, so the page keeps its edges plain.
                if (!eink) {
                    val gutter = 12.dp.toPx()
                    drawRect(
                        brush = Brush.horizontalGradient(
                            listOf(Color.Black.copy(alpha = 0.05f), Color.Transparent),
                            startX = 0f,
                            endX = gutter,
                        ),
                        size = Size(gutter, size.height),
                    )
                    drawRect(
                        brush = Brush.horizontalGradient(
                            listOf(Color.Transparent, Color.Black.copy(alpha = 0.05f)),
                            startX = size.width - gutter,
                            endX = size.width,
                        ),
                        topLeft = Offset(size.width - gutter, 0f),
                        size = Size(gutter, size.height),
                    )
                }
            },
    ) {
        val density = LocalDensity.current
        // The page is set with the typography in force: the reader's own numbers, or the ones
        // this screen and this book ask for.
        val config = state.config.withTypography(typography)
        val marginHorizontal = config.marginHorizontal.dp
        val marginTop = config.marginTop.dp
        val marginBottom = config.marginBottom.dp
        val margins = with(density) {
            MarginPx(
                left = marginHorizontal.toPx(),
                right = marginHorizontal.toPx(),
                top = marginTop.toPx(),
                bottom = marginBottom.toPx(),
            )
        }
        // A wide screen is not given longer lines of type; it is given wider margins. The
        // measure is counted in characters, so the line keeps its length whatever size the
        // reader chooses for the type.
        val column = Measures.textColumn(
            available = constraints.maxWidth.toFloat(),
            margin = margins.left,
            fontSizePx = config.fontSize * density.density,
        )
        val contentWidth = column.width
        val sideMargin = with(density) { column.sideMargin.toDp() }
        val footerHeight = with(density) { 24.dp.toPx() }
        val pageHeight = (constraints.maxHeight - margins.top - margins.bottom - footerHeight).coerceAtLeast(1f)

        val typeset = rememberTypeset(
            chapter = chapter,
            config = config,
            palette = state.palette,
            widthPx = contentWidth,
            heightPx = pageHeight,
            openImage = openImage,
        )
        // The first laid-out page is what an opening cover turns aside to reveal: the cover waits
        // for this signal (one frame after the page is in the tree) before it starts to turn.
        val latestReady = rememberUpdatedState(onContentReady)
        LaunchedEffect(typeset) {
            if (typeset != null) {
                withFrameNanos { }
                latestReady.value()
            }
        }

        val scrollMode = state.config.mode == ReaderMode.SCROLL
        if (typeset == null) {
            Box(Modifier.fillMaxSize())
            return@BoxWithConstraints
        }

        Column(
            Modifier
                .fillMaxSize()
                .padding(start = sideMargin, end = sideMargin, top = marginTop, bottom = marginBottom),
        ) {
            if (scrollMode) {
                ScrollChapter(
                    typeset = typeset,
                    state = state,
                    chapterText = chapterText,
                    selection = selection,
                    onSelectionChange = onSelectionChange,
                    onLongPressOffset = onLongPressOffset,
                    onTap = onTap,
                    onPageChanged = onPageChanged,
                    onJumpHandled = onJumpHandled,
                    onNextChapter = onNextChapter,
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    followOffset = followOffset,
                    onSelectionAnchor = onSelectionAnchor,
                    moving = moving,
                )
            } else {
                PagedChapter(
                    typeset = typeset,
                    state = state,
                    chapterText = chapterText,
                    selection = selection,
                    onSelectionChange = onSelectionChange,
                    onLongPressOffset = onLongPressOffset,
                    onTap = onTap,
                    onPageChanged = onPageChanged,
                    onJumpHandled = onJumpHandled,
                    onNextChapter = onNextChapter,
                    onPreviousChapter = onPreviousChapter,
                    turnRequests = turnRequests,
                    followOffset = followOffset,
                    onSelectionAnchor = onSelectionAnchor,
                    pulseRange = pulseRange,
                    pulseToken = pulseToken,
                    pulseProgress = { pulseProgress.floatValue },
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    moving = moving,
                )
            }
            PageFooter(state = state, modifier = Modifier.height(with(density) { 20.dp }).padding(top = 4.dp))
        }
    }
}

/** Reader margins in pixels, kept together so that the arithmetic reads once. */
private data class MarginPx(val left: Float, val right: Float, val top: Float, val bottom: Float)

/**
 * Where the reader is: the chapter, the page inside it, and how they came to it.
 *
 * The three travel together, because they are one move. A step into the next chapter goes back
 * to its first page, and a page number on its own cannot say that this was a step forward.
 */
private data class PageTarget(val chapterIndex: Int, val page: Int, val move: ReaderMove)

/**
 * Which way the page is going.
 *
 * The page number alone cannot say: stepping into the next chapter goes back to page one, and
 * that is a step forward. The chapter decides when the chapter changed; the page decides when
 * it did not.
 */
internal fun pageDirection(
    initialChapter: Int,
    initialPage: Int,
    targetChapter: Int,
    targetPage: Int,
): Boolean = when {
    targetChapter != initialChapter -> targetChapter > initialChapter
    else -> targetPage > initialPage
}

/**
 * Whether the page is simply arriving somewhere else, instead of being turned.
 *
 * A jump the reader asked for is never a turn. A jump of more than one page inside a chapter is
 * not one either: sliding it would pretend that the reader turned the pages in between. Stepping
 * into another chapter is a step, whatever the page numbers say - the page goes back to one, and
 * that is how a chapter begins.
 */
internal fun isJump(
    move: ReaderMove,
    initialChapter: Int,
    initialPage: Int,
    targetChapter: Int,
    targetPage: Int,
): Boolean = when {
    move == ReaderMove.JUMP -> true
    targetChapter != initialChapter -> false
    else -> kotlin.math.abs(targetPage - initialPage) > 1
}

/**
 * The chapter that is on the screen while another one is being measured.
 *
 * The chapter being measured is not on the screen yet: the reader keeps the page it has until the
 * new chapter is ready. A step into the next chapter is a turn of the page, and a turn needs the
 * page that is left and the page that comes to be there at the same time.
 */
internal fun <T> pageOnScreen(shown: T?, measured: T?, measuring: Boolean): T? =
    if (measuring) shown else measured

/**
 * Whether the reader is on their way into another chapter.
 *
 * The chapter on the screen and the chapter the reader is in are two different chapters while the
 * next one is still being measured: the reader has left one chapter and has not arrived in the
 * other yet. The page that is still on the screen keeps the words it has, and nothing that belongs
 * to the chapter that is coming may touch it - the offset that belongs to the coming chapter is
 * left alone, and a turn asked for in that moment is not answered yet.
 */
internal fun isSettling(screenChapter: Int, readerChapter: Int): Boolean =
    screenChapter != readerChapter

/**
 * The page to open at.
 *
 * [requested] is the offset the caller asked for, or null when the reader is only turning on.
 * [anchor] is where the reader was, for a chapter that has been laid out again.
 */
private fun landingPage(typeset: TypesetChapter, requested: Int?, anchor: Int): Int = when {
    typeset.pages.isEmpty() -> 0
    requested == Int.MAX_VALUE -> typeset.pages.lastIndex
    requested != null -> typeset.layout.pageFor(requested).coerceIn(0, typeset.pages.lastIndex)
    else -> typeset.layout.pageFor(anchor).coerceIn(0, typeset.pages.lastIndex)
}

@Composable
private fun PagedChapter(
    typeset: TypesetChapter,
    state: ReaderUiState,
    chapterText: String,
    selection: IntRange?,
    onSelectionChange: (IntRange?) -> Unit,
    onLongPressOffset: (Int) -> Boolean,
    onTap: (offset: Int, zone: TapZone) -> Unit,
    onPageChanged: (Int, Int) -> Unit,
    onJumpHandled: () -> Unit,
    onNextChapter: () -> Unit,
    onPreviousChapter: () -> Unit,
    turnRequests: kotlinx.coroutines.flow.Flow<Boolean>,
    followOffset: Int?,
    onSelectionAnchor: (Rect?) -> Unit,
    pulseRange: IntRange?,
    pulseToken: Int,
    pulseProgress: () -> Float,
    modifier: Modifier = Modifier,
    /** Whether the book is in motion; the page does not turn while it is. */
    moving: () -> Boolean = { false },
) {
    // The chapters that have been laid out. The page being turned away from is drawn from the
    // chapter it belongs to; without this the outgoing page would be a page of the chapter that
    // is coming, and a turn across a chapter boundary would flash the wrong words.
    val laidOut = remember { LinkedHashMap<Int, TypesetChapter>() }
    laidOut[typeset.chapter.index] = typeset
    // Three chapters is enough for one turn: the one on screen and the one being turned away
    // from. A whole shelf of laid-out chapters would cost memory the reader never sees.
    while (laidOut.size > 3) laidOut.remove(laidOut.keys.first())

    // Where the reader is: the chapter, the page inside it, and how they came to it. The chapter
    // and the page travel together, because they are one move: stepping into the next chapter
    // goes back to its first page, and that has to happen in one step and not in two.
    var target by remember(typeset.chapter.index) {
        mutableStateOf(
            PageTarget(
                chapterIndex = typeset.chapter.index,
                page = landingPage(typeset, state.jumpToOffset, state.jumpToOffset ?: 0),
                move = state.move,
            ),
        )
    }
    var anchor by remember(typeset.chapter.index) { mutableIntStateOf(state.jumpToOffset ?: 0) }

    // The chapter on the screen and the chapter the reader is in are two different chapters while
    // the next one is still being measured: the reader is on their way there. The page keeps the
    // words it has, and the step is only finished when the new chapter is there.
    val settling = rememberUpdatedState(isSettling(typeset.chapter.index, state.chapterIndex))

    // The chapter has been laid out again – a new font, a bigger margin, a picture that arrived
    // – so the text has moved and the page has to be found again, at the place the reader was.
    LaunchedEffect(typeset, state.jumpToOffset, state.chapterIndex) {
        // While the reader is on their way into the next chapter, the page on the screen belongs
        // to the chapter they have left: the offset that belongs to the chapter that is coming is
        // left alone until they have arrived.
        if (settling.value) return@LaunchedEffect
        val page = landingPage(typeset, state.jumpToOffset, anchor)
        val current = target
        if (current.chapterIndex != typeset.chapter.index || current.page != page) {
            target = PageTarget(
                chapterIndex = typeset.chapter.index,
                page = page,
                // The same chapter, laid out again: the words moved under the reader, which is
                // not a turn of the page.
                move = if (current.chapterIndex == typeset.chapter.index) ReaderMove.JUMP else state.move,
            )
        }
        if (state.jumpToOffset != null) onJumpHandled()
    }

    LaunchedEffect(target, typeset) {
        val pageInfo = typeset.pages.getOrNull(target.page) ?: return@LaunchedEffect
        anchor = pageInfo.startOffset
        onPageChanged(typeset.chapter.index, pageInfo.startOffset)
    }

    val turnPage: (Boolean) -> Unit = turn@{ forward ->
        // A turn asked for while the reader is on their way into the next chapter is not answered
        // yet: the page on the screen is the one that is being turned away from, and turning it
        // would take the reader back into the chapter they have left.
        if (settling.value) return@turn
        // The book is in motion: the page turns when it has settled.
        if (moving()) return@turn
        when {
            forward && target.page < typeset.pages.lastIndex ->
                target = target.copy(page = target.page + 1, move = ReaderMove.PAGE)
            forward -> onNextChapter()
            target.page > 0 -> target = target.copy(page = target.page - 1, move = ReaderMove.PAGE)
            else -> onPreviousChapter()
        }
    }

    // The volume keys and a tap on the edge of the page both arrive here as a request to
    // turn, so they turn the page the same way.
    LaunchedEffect(typeset, turnRequests) {
        turnRequests.collect { forward -> turnPage(forward) }
    }

    // While the book is read aloud, the page follows the sentence being spoken.
    LaunchedEffect(typeset, followOffset) {
        val offset = followOffset ?: return@LaunchedEffect
        val spoken = typeset.layout.pageFor(offset)
        if (spoken >= 0 && spoken != target.page) {
            target = target.copy(page = spoken, move = ReaderMove.JUMP)
        }
    }

    // Whether this is a panel that keeps the picture it had.
    val eink = state.config.readsOnInk

    // Where the page sits on the screen: a floating bar is placed on the words themselves,
    // so the place of the page has to be known.
    var pageOrigin by remember { mutableStateOf(Offset.Zero) }

    Box(modifier.onGloballyPositioned { pageOrigin = it.positionInRoot() }) {
        AnimatedContent(
            targetState = target,
            transitionSpec = {
                when {
                    // A panel shows both pictures of a movement, so on a panel nothing moves.
                    eink -> EnterTransition.None togetherWith ExitTransition.None
                    isJump(
                        targetState.move,
                        initialState.chapterIndex,
                        initialState.page,
                        targetState.chapterIndex,
                        targetState.page,
                    ) -> jumpAnimation()
                    else -> pageAnimation(
                        state.config.transition,
                        forward = pageDirection(
                            initialState.chapterIndex,
                            initialState.page,
                            targetState.chapterIndex,
                            targetState.page,
                        ),
                    )
                }
            },
            label = "page",
            modifier = Modifier.fillMaxSize(),
        ) { shown ->
            val palette = state.palette
            Canvas(Modifier.fillMaxSize()) {
                // The page being turned away from belongs to the chapter it came from, and so
                // do the marks and the selection that belonged to that chapter. The current
                // chapter's selection is counted in the current chapter's offsets: drawn on
                // another chapter's page it points at other words entirely, and the band
                // lands where there is nothing to read.
                val mine = shown.chapterIndex == state.chapterIndex
                val chapter = laidOut[shown.chapterIndex] ?: typeset
                drawTypesetPage(
                    typeset = chapter,
                    page = shown.page,
                    palette = palette,
                    highlights = if (mine) state.highlights else emptyList(),
                    selection = if (mine) selection else null,
                    // A panel can show one picture at a time; a fading band would only leave
                    // a ghost of itself behind.
                    pulse = if (!mine || eink) {
                        null
                    } else {
                        pulseRange?.let { HighlightPulse(it.first, it.last + 1, pulseProgress()) }
                    },
                    eink = eink,
                )
            }
        }

        GestureLayer(
            typeset = typeset,
            page = target.page,
            chapterText = chapterText,
            tapToTurn = state.config.tapToTurnPage,
            selectGesture = state.config.selectGesture,
            onLongPressOffset = onLongPressOffset,
            onTap = onTap,
            onSelectionChange = onSelectionChange,
            onTurnPage = turnPage,
            moving = moving,
        )
    }

    // The panel keeps the picture it had until it is told to change, so a page that has just
    // turned would leave the words of the page before standing next to the words of the page
    // now - and the band of a selection that was dragged away would stay where it was. Every
    // screen is asked to wipe itself: on an ordinary screen it costs nothing, and on a panel
    // it is the only way the old picture goes away.
    EinkRefresher(enabled = true, target.chapterIndex, target.page, selection, state.highlights.size)

    // The bar that appears over a selection belongs to the words it covers. Its place is measured
    // from the selection itself, so the two can never drift apart.
    LaunchedEffect(typeset, target, selection, pageOrigin) {
        val range = selection
        val bounds = range?.let { typeset.selectionBounds(target.page, it.first, it.last + 1) }
        if (range != null && bounds == null) {
            // The words are on another page now; a bar pointing at nothing only confuses.
            onSelectionChange(null)
        }
        onSelectionAnchor(
            bounds?.let {
                Rect(
                    left = it.left + pageOrigin.x,
                    top = it.top + pageOrigin.y,
                    right = it.right + pageOrigin.x,
                    bottom = it.bottom + pageOrigin.y,
                )
            },
        )
    }
}

@Composable
private fun ScrollChapter(
    typeset: TypesetChapter,
    state: ReaderUiState,
    chapterText: String,
    selection: IntRange?,
    onSelectionChange: (IntRange?) -> Unit,
    onLongPressOffset: (Int) -> Boolean,
    onTap: (offset: Int, zone: TapZone) -> Unit,
    onPageChanged: (Int, Int) -> Unit,
    onJumpHandled: () -> Unit,
    onNextChapter: () -> Unit,
    onSelectionAnchor: (Rect?) -> Unit,
    modifier: Modifier = Modifier,
    followOffset: Int? = null,
    /** Whether the book is in motion; the page does not turn while it is. */
    moving: () -> Boolean = { false },
) {
    val scroll = rememberScrollState()
    val density = LocalDensity.current
    // Whether this is a panel that keeps the picture it had.
    val eink = state.config.readsOnInk
    val view = LocalView.current
    val columnHeight = with(density) { typeset.layout.contentHeight.toDp() }

    // A new chapter starts at its top. A jump asked for by the table of contents or search wins.
    LaunchedEffect(typeset.chapter.index) {
        scroll.scrollTo(0)
    }
    LaunchedEffect(typeset, state.jumpToOffset, state.chapterIndex) {
        // While the reader is on their way into the next chapter, the page on the screen belongs
        // to the chapter they have left: the offset that belongs to the chapter that is coming is
        // left alone until they have arrived.
        if (isSettling(typeset.chapter.index, state.chapterIndex)) return@LaunchedEffect
        val requested = state.jumpToOffset ?: return@LaunchedEffect
        val y = if (requested == Int.MAX_VALUE) {
            typeset.layout.contentHeight.toInt()
        } else {
            val line = typeset.layout.lineAt(requested)
            if (line >= 0) typeset.layout.topOfLine(line).toInt() else 0
        }
        scroll.animateScrollTo(y.coerceAtLeast(0))
        onJumpHandled()
    }

    // Report where the reader is only once they stop scrolling.
    LaunchedEffect(typeset) {
        snapshotFlow { scroll.value }
            .distinctUntilChanged()
            .collect { y ->
                delay(350)
                val offset = typeset.layout.offsetAtY(y.toFloat())
                onPageChanged(typeset.chapter.index, offset)
                // The column has moved; the screen still shows where it was. Asking for the
                // whole window to be drawn again costs an ordinary screen nothing and is the
                // only way a panel lets go of the old picture.
                withFrameNanos { }
                EinkRefresh.requestFullRefresh(view)
            }
    }

    LaunchedEffect(typeset, followOffset) {
        val offset = followOffset ?: return@LaunchedEffect
        val line = typeset.layout.lineAt(offset)
        if (line >= 0) scroll.animateScrollTo(typeset.layout.topOfLine(line).toInt().coerceAtLeast(0))
    }

    // The scroll mode keeps its bar at the bottom of the screen: there is no single page for
    // it to sit on.
    LaunchedEffect(Unit) { onSelectionAnchor(null) }

    // The window is one screenful tall; the chapter inside it may be many screens.
    BoxWithConstraints(modifier) {
        val viewportHeight = with(density) { maxHeight.toPx() }
        Box(Modifier.fillMaxSize().verticalScroll(scroll)) {
            Column {
                // The gesture layer belongs to the text only. Covering the whole scrolling box made
                // the next-chapter button inherit a tap gesture and open the bars instead.
                Box(Modifier.fillMaxWidth().height(columnHeight)) {
                    // The canvas is one screenful tall and follows the scroll, so the chapter is
                    // drawn as a window that moves over it. A chapter drawn in one enormous layer
                    // would cost a whole frame per scroll, and a long one would not fit on the
                    // screen at all.
                    Canvas(
                        Modifier
                            .fillMaxWidth()
                            .height(with(density) { viewportHeight.toDp() })
                            .graphicsLayer { translationY = scroll.value.toFloat() },
                    ) {
                        drawTypesetChapter(
                            typeset = typeset,
                            palette = state.palette,
                            highlights = state.highlights,
                            selection = selection,
                            viewportTop = scroll.value.toFloat(),
                            viewportHeight = viewportHeight,
                            eink = eink,
                        )
                    }
                    GestureLayer(
                        typeset = typeset,
                        page = 0,
                        chapterText = chapterText,
                        tapToTurn = false,
                        selectGesture = state.config.selectGesture,
                        fullChapter = true,
                        onLongPressOffset = onLongPressOffset,
                        onTap = onTap,
                        onSelectionChange = onSelectionChange,
                        onTurnPage = {},
                        modifier = Modifier.fillMaxSize(),
                        moving = moving,
                    )
                }
                LeafButton(
                    text = if (state.hasNextChapter) "下一章" else "读完这本书",
                    onClick = onNextChapter,
                    modifier = Modifier.fillMaxWidth().padding(vertical = 16.dp),
                    style = LeafButtonStyle.Outline,
                )
            }
        }
    }
}

/**
 * Which part of the page a tap landed in.
 *
 * The edges of the page turn it forward; the middle is the page itself, where a tap brings the
 * bars back. Going back is a swipe, the way a page is turned back in a book.
 */
enum class TapZone { EDGE, MIDDLE }

/**
 * The part of a page of [width] that a tap at [x] landed in.
 *
 * The zones are measured on the text the reader is looking at, so the edges of the paper are
 * the place to touch to turn it - and the middle of the text is left for the words themselves.
 */
internal fun tapZone(x: Float, width: Float): TapZone {
    if (width <= 0f) return TapZone.MIDDLE
    val edge = width * EDGE_FRACTION
    return if (x < edge || x > width - edge) TapZone.EDGE else TapZone.MIDDLE
}

/** How much of each side of the page turns it when it is tapped. */
private const val EDGE_FRACTION = 0.25f

/**
 * Taps, swipes and long presses on the text.
 *
 * Three pointer handlers run side by side: taps turn the page from its edges or bring the bars
 * back from its middle, horizontal swipes turn a page from anywhere, and a long press starts a
 * sentence selection that a drag then extends. They never measure text; every position becomes a
 * chapter offset first.
 */
@Composable
private fun GestureLayer(
    typeset: TypesetChapter,
    page: Int,
    chapterText: String,
    tapToTurn: Boolean,
    selectGesture: SelectGesture,
    onLongPressOffset: (Int) -> Boolean,
    onTap: (offset: Int, zone: TapZone) -> Unit,
    onSelectionChange: (IntRange?) -> Unit,
    onTurnPage: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    fullChapter: Boolean = false,
    /**
     * Whether the book is in motion - it is opening or closing.
     *
     * A page that turns while the cover is still flying open is a page the reader never
     * asked for, so the touches are left alone until the book has settled.
     */
    moving: () -> Boolean = { false },
) {
    var anchorOffset by remember(typeset) { mutableIntStateOf(-1) }
    // A finger that is holding a sentence is not turning the page.
    val hold = remember { HoldSignal() }
    val offsetAt: (Offset) -> Int = { point ->
        if (fullChapter) {
            // Scroll mode: the whole chapter is one column, so find the line and use its start.
            typeset.layout.offsetAtY(point.y)
        } else {
            typeset.offsetAt(page, point)
        }
    }
    val latest = rememberUpdatedState(offsetAt)
    val latestLongPress = rememberUpdatedState(onLongPressOffset)
    val latestTap = rememberUpdatedState(onTap)
    val latestSelection = rememberUpdatedState(onSelectionChange)
    val latestTurn = rememberUpdatedState(onTurnPage)

    // A screen whose touch layer is faulty cannot report a hold: every press arrives as a
    // click, so a sentence cannot be marked by resting a finger on it. The reader is told
    // which way the screen behaves rather than guessing, and asks for the sentence in
    // another way when the screen cannot say.
    val holds = selectGesture == SelectGesture.LONG_PRESS || selectGesture == SelectGesture.BOTH
    val doubles = selectGesture == SelectGesture.DOUBLE_TAP || selectGesture == SelectGesture.BOTH

    // The sentence is marked the same way whether the finger rested on it or tapped it twice.
    val markSentence: (Offset) -> Unit = { point ->
        val offset = latest.value(point)
        if (latestLongPress.value(offset)) {
            anchorOffset = -1
        } else if (chapterText.isNotEmpty()) {
            anchorOffset = offset
            latestSelection.value(SentenceSelection.around(chapterText, offset))
        }
    }

    Box(
        modifier
            .fillMaxSize()
            .pointerInput(typeset, page, selectGesture, tapToTurn) {
                // The hold is measured by the application and not by the device, so a finger
                // that rests is a hold even on a screen whose touch layer reports every
                // press as a click.
                detectPressGestures(
                    // A finger resting on a page drifts, and a panel with a faulty touch
                    // layer reports the drift in a voice of its own, so a hold is given more
                    // room than a tap.
                    holdTolerancePx = 24.dp.toPx(),
                    doubleTapSlopPx = 48.dp.toPx(),
                    doubleTap = doubles,
                    onTap = { point ->
                        // The book is in motion: the touch belongs to the cover, not to the page.
                        if (moving()) return@detectPressGestures
                        // The edges of the page turn it; the middle is the page itself. When
                        // tapping to turn is turned off, a tap only ever reaches the middle.
                        val zone = if (tapToTurn) tapZone(point.x, size.width.toFloat()) else TapZone.MIDDLE
                        latestTap.value(latest.value(point), zone)
                    },
                    onHold = { point ->
                        // The book is in motion: the finger belongs to the cover.
                        if (moving()) return@detectPressGestures
                        if (holds) {
                            hold.begin()
                            markSentence(point)
                        }
                    },
                    onHoldEnd = { hold.end() },
                    onDoubleTap = { point -> if (doubles) markSentence(point) },
                )
            }
            .pointerInput(typeset, page) {
                if (fullChapter) return@pointerInput
                var dragged = 0f
                var turning = false
                // Measured in dp, not raw pixels: at 48 px a flick on a dense screen turned the
                // page by accident, and an accidental turn is the thing readers notice most.
                val threshold = 48.dp.toPx()
                detectHorizontalDragGestures(
                    onDragStart = {
                        // A finger that is holding a sentence is not turning the page, and
                        // neither is a finger that lands while the book is still in motion.
                        turning = !hold.active && !moving()
                        dragged = 0f
                    },
                    onHorizontalDrag = { change, amount ->
                        if (!turning || hold.active) return@detectHorizontalDragGestures
                        change.consume()
                        dragged += amount
                    },
                    onDragEnd = {
                        if (!turning || hold.active) return@detectHorizontalDragGestures
                        if (dragged < -threshold) latestTurn.value(true) else if (dragged > threshold) latestTurn.value(false)
                    },
                )
            }
            .pointerInput(typeset, page, selectGesture) {
                // The drag that grows a selection begins with a hold, so it is only here when
                // the screen is able to report one.
                if (!holds) return@pointerInput
                detectDragAfterHold(
                    holdTolerancePx = 24.dp.toPx(),
                    onDragStart = { point ->
                        hold.begin()
                        markSentence(point)
                    },
                    onDrag = { change ->
                        change.consume()
                        val offset = latest.value(change.position)
                        val from = minOf(anchorOffset, offset).coerceAtLeast(0)
                        val to = maxOf(anchorOffset, offset).coerceAtLeast(0)
                        if (anchorOffset >= 0 && to > from) latestSelection.value(from until to + 1)
                    },
                    onDragEnd = { hold.end() },
                )
            },
    )
}

/**
 * Wipes the panel when the page has changed.
 *
 * An ink panel does not fade from one picture to the next: it keeps every pixel that was not
 * told to change, so the words of the page before stay on the wall next to the words of the
 * page now, and the band of a selection that was dragged away stays where it was. Asking for
 * the whole window to be drawn again is what makes the panel let go of the old picture.
 *
 * The wait is there because a selection is dragged: the picture changes many times a second
 * while the finger moves, and the panel is asked to start over once the reader stops, not once
 * per pixel.
 */
@Composable
private fun EinkRefresher(enabled: Boolean, vararg keys: Any?) {
    val view = LocalView.current
    LaunchedEffect(enabled, *keys) {
        if (!enabled) return@LaunchedEffect
        delay(300)
        // The new picture has to be on the screen before the panel is asked to start over.
        withFrameNanos { }
        EinkRefresh.requestFullRefresh(view)
    }
}

@Composable
private fun PageFooter(state: ReaderUiState, modifier: Modifier = Modifier) {
    Row(
        modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LeafText(
            text = state.book?.title.orEmpty(),
            style = Leaf.type.labelSmall,
            color = state.palette.faintSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        LeafText(
            text = Formats.percent(state.progress),
            style = Leaf.type.labelSmall,
            color = state.palette.faintSecondary,
        )
    }
}

/** The page turn animation the reader chose; [forward] is the direction of reading. */
internal fun pageAnimation(kind: PageTransition, forward: Boolean): ContentTransform {
    val enter: EnterTransition
    val exit: ExitTransition
    val quick = tween<Float>(durationMillis = 180, easing = FastOutSlowInEasing)
    val page = tween<IntOffset>(durationMillis = 260, easing = FastOutSlowInEasing)
    val sheet = spring<IntOffset>(dampingRatio = 0.92f, stiffness = 420f)
    when (kind) {
        PageTransition.NONE -> return EnterTransition.None togetherWith ExitTransition.None
        PageTransition.FADE -> {
            enter = fadeIn(quick)
            exit = fadeOut(quick)
        }
        PageTransition.COVER -> {
            enter = slideInHorizontally(animationSpec = sheet) { width -> if (forward) width else -width }
            exit = ExitTransition.None
        }
        PageTransition.SHIFT -> {
            enter = slideInHorizontally(animationSpec = page) { width -> if (forward) width / 4 else -width / 4 } + fadeIn(quick)
            exit = slideOutHorizontally(animationSpec = page) { width -> if (forward) -width / 5 else width / 5 } + fadeOut(quick)
        }
        PageTransition.SLIDE -> {
            // A short directional move reads as a page turn; a full-width sweep feels like a carousel.
            enter = slideInHorizontally(animationSpec = page) { width -> if (forward) width / 7 else -width / 7 } + fadeIn(quick)
            exit = slideOutHorizontally(animationSpec = page) { width -> if (forward) -width / 10 else width / 10 } + fadeOut(quick)
        }
    }
    return enter togetherWith exit
}

/**
 * A jump to a place: the page changes, but it is not a turn of the paper, so it does not slide.
 *
 * The words simply arrive, the way they do when the reader asks for a chapter from the table of
 * contents or for a sentence from the search.
 */
internal fun jumpAnimation(): ContentTransform =
    fadeIn(tween(220, easing = FastOutSlowInEasing)) togetherWith
        fadeOut(tween(160, easing = FastOutSlowInEasing))

/**
 * Measures the chapter, decoding its pictures at the width they will be shown at.
 *
 * Measuring every paragraph of a chapter is the one heavy piece of work the reader does on the
 * way in, and doing it during composition delayed the first frames of the opening move. It now
 * runs on a background thread, and the page keeps the words it has while the next chapter is
 * measured: a blank sheet in between would tear the reader's own tree down, and the turn of the
 * page would be lost with it. A fresh measurer is built for each run because [TextMeasurer] is
 * not safe to share between threads.
 */
@Composable
private fun rememberTypeset(
    chapter: Chapter,
    config: ReaderConfig,
    palette: ReaderPalette,
    widthPx: Float,
    heightPx: Float,
    openImage: (String) -> ByteArray?,
): TypesetChapter? {
    val resolver = LocalFontFamilyResolver.current
    val layoutDirection = LocalLayoutDirection.current
    val density = LocalDensity.current
    val images = remember(chapter) { mutableStateMapOf<String, ImageBitmap?>() }
    val sources = remember(chapter) { chapter.blocks.filterIsInstance<ContentBlock.ImageBlock>().map { it.source }.distinct() }

    LaunchedEffect(chapter, widthPx.roundToInt()) {
        val decoded = withContext(Dispatchers.IO) {
            sources.associateWith { source -> decodePicture(openImage(source), widthPx.roundToInt()) }
        }
        decoded.forEach { (source, image) -> images[source] = image }
    }

    val imageMap = images.toMap()
    val width = widthPx.roundToInt()
    val height = heightPx.roundToInt()
    val fontScale = density.fontScale
    val densityValue = density.density
    // The chapter that is on the screen, and the chapter that is being measured.
    //
    // The chapter being measured is not on the screen yet: the reader keeps the page it has until
    // the new one is ready. A step into the next chapter is a turn of the page, and a turn needs
    // the page that is left and the page that comes to be there at the same time - a blank page
    // in between would tear the reader's own tree down, and the turn would be lost with it.
    var shown by remember { mutableStateOf<TypesetChapter?>(null) }
    var measured by remember(chapter, config, palette, width, height, imageMap, fontScale, densityValue) {
        mutableStateOf<TypesetChapter?>(null)
    }
    var measuring by remember(chapter, config, palette, width, height, imageMap, fontScale, densityValue) {
        mutableStateOf(true)
    }
    LaunchedEffect(chapter, config, palette, width, height, imageMap, fontScale, densityValue) {
        val result = if (chapter.blocks.isEmpty()) {
            null
        } else {
            withContext(Dispatchers.Default) {
                ChapterTypesetter(
                    measurer = TextMeasurer(resolver, density, layoutDirection, cacheSize = 4),
                    config = config,
                    palette = palette,
                    fontScale = fontScale,
                    density = densityValue,
                    images = imageMap,
                ).typeset(chapter, widthPx, heightPx)
            }
        }
        measured = result
        shown = result
        measuring = false
    }
    return pageOnScreen(shown, measured, measuring)
}

/** Decodes a picture no bigger than about twice its display width, so a full-page scan stays small. */
private fun decodePicture(bytes: ByteArray?, targetWidth: Int): ImageBitmap? {
    if (bytes == null || bytes.isEmpty()) return null
    return try {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= targetWidth && sample < 8) sample *= 2
        val options = BitmapFactory.Options().apply {
            inSampleSize = sample
            // ARGB_8888 keeps the alpha channel of transparent PNGs; RGB_565 turned them black on the paper colour.
            inPreferredConfig = android.graphics.Bitmap.Config.ARGB_8888
        }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)?.asImageBitmap()
    } catch (e: OutOfMemoryError) {
        null
    } catch (e: Exception) {
        null
    }
}
