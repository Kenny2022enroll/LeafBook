package io.leafbook.core.ui.component

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import io.leafbook.core.model.Book
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Where each cover sat on the screen when it was last tapped or last shown on the shelf.
 *
 * The shelf records a cover's bounds and the book it is; the app-level book move uses them to
 * grow the cover out of that place when a book opens, and to fold it back into that place when
 * the reader closes.
 */
object BookOpenOrigin {
    private val bounds = HashMap<Long, Rect>()
    private val books = HashMap<Long, Book>()

    @Synchronized
    fun record(book: Book, rect: Rect) {
        bounds[book.id] = rect
        books[book.id] = book
    }

    @Synchronized
    fun of(bookId: Long): Rect? = bounds[bookId]

    @Synchronized
    fun bookOf(bookId: Long): Book? = books[bookId]
}

/**
 * The book move: opening carries the cover out of its place on the shelf, growing into the whole
 * screen, and turns it open like a curled page while it is still growing; closing folds it shut
 * and shrinks it back onto the shelf in the same motion.
 *
 * The scale and the turn are one move, not two moves in a row: the book comes toward the reader
 * and opens while it comes. That is only possible because the page is already under the cover
 * when the move starts - the reader is mounted at once, at the cover's own place on the shelf,
 * and it parses while the cover is still on its way. The cover and the page are given the same
 * transform ([bookOpenGrowth]), so the page is exactly where the cover is at every moment.
 *
 * The move lives above the whole app, over the navigation host, so the shelf is still on screen
 * behind the growing cover, and the reader - the page underneath - is already there before the
 * cover turns.
 *
 * [grow] and [turn] are read only inside draw and layer lambdas by the overlay, so an animation
 * frame never recomposes the app or the page being read.
 */
class BookOpenController {
    enum class Phase { IDLE, OPENING, CLOSING }

    var phase by mutableStateOf(Phase.IDLE)
        private set

    /** The book whose cover is being moved, or null when nothing is moving. */
    var book by mutableStateOf<Book?>(null)
        private set

    /** Where the cover sat on the shelf when it was tapped. */
    var from by mutableStateOf<Rect?>(null)
        private set

    /** 0 = cover at its shelf place, 1 = cover filling the screen. */
    val grow = Animatable(1f)

    /** 0 = cover shut, 1 = cover turned fully open. */
    val turn = Animatable(0f)

    private var contentReady: CompletableDeferred<Unit>? = null
    private var moving: Job? = null

    /** The scope the move runs in, so that a move can be ended from wherever it is touched. */
    private var moveScope: CoroutineScope? = null

    /** How the reader leaves when the book is closed, and whether it has left already. */
    private var leaveReader: (() -> Unit)? = null
    private var left = false

    /** The book the reader has open through a move, so its closing can fold the same cover back. */
    private var movedBookId: Long? = null

    /**
     * Whether the page has been folded away by a closing move.
     *
     * It stays folded after the move is over: the page must not come back for a moment after
     * the cover has shut over it.
     */
    private var pageGone = false

    /** Whether this book can be moved: it was opened from the shelf, so its cover's place is known. */
    fun canMove(bookId: Long): Boolean = BookOpenOrigin.of(bookId) != null && BookOpenOrigin.bookOf(bookId) != null

    /**
     * Opens [bookId] on [scope]: the reader is mounted at once, under the cover, at the cover's
     * own place on the shelf, and the cover grows out of that place and turns open at the same
     * time - the book comes toward the reader and opens while it comes.
     *
     * The page is under the cover from the very first frame, so the cover may start turning as
     * soon as it is big enough to be seen turning; it waits for the reader's first page
     * ([markContentReady], with a cap so a slow book still opens) before it uncovers it.
     *
     * Does nothing when the book's shelf place is unknown.
     */
    fun open(bookId: Long, scope: CoroutineScope, navigate: () -> Unit) {
        if (phase == Phase.OPENING && movedBookId == bookId) return
        val rect = BookOpenOrigin.of(bookId) ?: return
        val target = BookOpenOrigin.bookOf(bookId) ?: return
        moving?.cancel()
        book = target
        from = rect
        movedBookId = bookId
        contentReady = CompletableDeferred()
        pageGone = false
        // The phase is set before the move starts: the navigation reads it to decide how long
        // it has to hold the screen underneath.
        phase = Phase.OPENING
        moveScope = scope
        // Started at once, not on the next frame: the cover is back on the shelf before the
        // frame that first draws the move, or that frame shows it where the last move left it.
        moving = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            grow.snapTo(0f)
            turn.snapTo(0f)
            // 1. The reader is mounted at once, under the cover, where the cover is: the page
            //    is there from the first frame and it parses while the cover is on its way.
            navigate()
            // 2. The cover grows out of the shelf and turns open at the same time: one move,
            //    not one move after the other.
            coroutineScope {
                launch {
                    grow.animateTo(1f, tween(BookOpenTiming.GROW_MILLIS, easing = FastOutSlowInEasing))
                }
                launch {
                    // The cover may only turn once there is a page under it to uncover.
                    withTimeoutOrNull(BookOpenTiming.READY_TIMEOUT_MILLIS) { contentReady?.await() }
                    turn.animateTo(
                        1f,
                        tween(
                            durationMillis = BookOpenTiming.TURN_MILLIS,
                            delayMillis = BookOpenTiming.TURN_DELAY_MILLIS,
                            easing = FastOutSlowInEasing,
                        ),
                    )
                }
            }
            finish()
        }
    }

    /** The reader's first page is laid out and drawn: the cover may turn open. */
    fun markContentReady() {
        contentReady?.complete(Unit)
    }

    /**
     * A reader has been mounted.
     *
     * A page that an earlier move folded away is brought back: a book that is opened without a
     * move - from the statistics screen, or handed in by another app - has no cover to fold
     * over it, and its page is simply there.
     */
    fun onReaderMounted() {
        if (phase == Phase.IDLE) pageGone = false
    }

    /**
     * Closes the reader on [scope]: the cover folds shut over the fading page and the page
     * shrinks back to the cover's place on the shelf at the same time - the book closes and goes
     * back to the shelf in one move.
     *
     * [pop] returns to the shelf while the reader is still on screen: the shelf is behind the
     * page for the whole move, so the swap is never seen. A reader that was not opened through
     * a move is simply popped.
     */
    fun close(bookId: Long, scope: CoroutineScope, pop: () -> Unit) {
        if (movedBookId != bookId) {
            pop()
            return
        }
        val target = book ?: BookOpenOrigin.bookOf(bookId)
        val rect = from ?: BookOpenOrigin.of(bookId)
        if (target == null || rect == null) {
            pop()
            return
        }
        // A second back press while the book is already closing would start the move again.
        if (phase == Phase.CLOSING) return
        moving?.cancel()
        book = target
        from = rect
        // The phase is set before the move starts: the navigation reads it to decide how long
        // it has to hold the reader on screen.
        phase = Phase.CLOSING
        pageGone = true
        moveScope = scope
        leaveReader = pop
        left = false
        moving = scope.launch {
            try {
                // 1. Back to the shelf while the reader is still on screen: the shelf is behind
                //    the page for the whole move, so the swap is never seen.
                leaveReader?.invoke()
                left = true
                // 2. The cover folds shut over the page and the page shrinks back to the shelf at
                //    the same time: one move, not one move after the other.
                coroutineScope {
                    launch {
                        turn.animateTo(0f, tween(BookOpenTiming.CLOSE_TURN_MILLIS, easing = FastOutSlowInEasing))
                    }
                    launch {
                        grow.animateTo(0f, tween(BookOpenTiming.CLOSE_GROW_MILLIS, easing = FastOutSlowInEasing))
                    }
                }
            } finally {
                if (phase == Phase.CLOSING) {
                    finish()
                    movedBookId = null
                }
            }
        }
    }

    /**
     * Ends the move at once, wherever it is.
     *
     * A reader who touches the screen while the book is opening or closing wants the book,
     * not the movement: the cover goes where it belongs at once and the page is left alone.
     * The move can be ended at any moment - half grown, half turned - and it ends in the
     * state it was heading for.
     *
     * The move is ended in the scope the move itself runs in, so that the cover is put where it
     * belongs by the same thread that has been moving it.
     */
    fun skip() {
        val scope = moveScope ?: return
        when (phase) {
            Phase.OPENING -> {
                moving = scope.launch {
                    // Cancelled from inside the job that takes over: the move lets go of the
                    // cover before the job asks for it, and the cover lands where it was going.
                    moving?.cancel()
                    turn.snapTo(1f)
                    grow.snapTo(1f)
                    finish()
                }
            }
            Phase.CLOSING -> {
                // The reader leaves for the shelf even when the move is cut short: the
                // shelf has to be there under the cover that is going back to it.
                if (!left) {
                    left = true
                    leaveReader?.invoke()
                }
                moving = scope.launch {
                    moving?.cancel()
                    turn.snapTo(0f)
                    grow.snapTo(0f)
                    finish()
                    movedBookId = null
                }
            }
            Phase.IDLE -> Unit
        }
    }

    /** Abandons a move in progress (the reader was left another way). */
    fun cancel() {
        moving?.cancel()
        finish()
        movedBookId = null
        pageGone = false
    }

    /**
     * The opacity of the reading page. While the cover turns open the page is already there to be
     * revealed; while the cover folds shut the page fades out, so it is gone by the time the
     * cover reaches the shelf — the page is never simply covered.
     *
     * A page that has been folded away stays folded: the cover has shut over it, and it must
     * not come back when the move is over.
     */
    fun contentAlpha(): Float {
        if (!pageGone) return 1f
        return FastOutSlowInEasing.transform(((turn.value - 0.12f) / 0.88f).coerceIn(0f, 1f))
    }

    private fun finish() {
        phase = Phase.IDLE
        contentReady = null
        book = null
        from = null
        leaveReader = null
    }
}

/**
 * The cover of a real book being opened and closed over the current screen.
 *
 * [grow] runs 0 (cover at [from], its shelf rectangle) to 1 (cover filling the screen); [turn]
 * runs 0 (cover shut) to 1 (cover turned open and curled away). Both are read lazily so the
 * move never recomposes the page underneath.
 *
 * The turn is drawn as a fan of narrow strips of a recorded copy of the cover: the sheet is
 * hinged at the left edge (the spine) and its turn angle grows from the spine to the free edge,
 * so the paper visibly bends — the middle of the sheet dips back as the outer edge leads. Strips
 * past edge-on show the paper back of the cover, folded over the front. The shading follows the
 * angle of each strip, and the cover casts a shadow onto the page from its free edge.
 */
@Composable
fun BookOpenTransition(
    from: Rect,
    grow: () -> Float,
    turn: () -> Float,
    modifier: Modifier = Modifier,
    /** The colour of the back of the cover (the paper inside), shown as it folds over. */
    backColour: Color = Color(0xFFF4EFE4),
    /**
     * What the cover is drawn from - its picture, most of the time.
     *
     * The cover is recorded once and drawn from the recording, so it has to be recorded again
     * whenever this changes: a picture that arrives late, for instance.
     */
    contentKey: Any? = null,
    cover: @Composable () -> Unit,
) {
    val density = androidx.compose.ui.platform.LocalDensity.current.density
    val layer = rememberGraphicsLayer()
    val recording = remember { CoverRecording() }
    Box(
        modifier
            .fillMaxSize()
            .drawBehind {
                // The shadow the raised cover throws on the page, cast from its free edge.
                val u = turn().coerceIn(0f, 1f)
                if (u <= 0.001f) return@drawBehind
                val g = grow().clamp01()
                val rect = grownRect(from, size, g)
                val fan = fanOf(rect.width, u)
                val strength = (fan.shadowStrength).coerceIn(0f, 1f)
                if (strength <= 0.002f) return@drawBehind
                val edge = rect.left + fan.projectedWidth
                val spread = (rect.width * 0.10f * (1f - u.clamp01())).coerceAtLeast(1f) + rect.width * 0.04f
                drawRect(
                    brush = Brush.horizontalGradient(
                        listOf(Color.Black.copy(alpha = strength), Color.Transparent),
                        startX = edge,
                        endX = edge + spread,
                    ),
                    topLeft = Offset(edge, rect.top),
                    size = Size(spread, rect.height),
                )
            },
    ) {
        Box(Modifier.fillMaxSize()) {
            // The cover is laid out at the rect it has grown to, so everything drawn in it in
            // dips - the rounded corner, the spine, the label - stays the size it is on the
            // shelf. The page under it is carried to the same rect (it is rounded to whole
            // pixels, so the two cannot disagree by a fraction of one).
            Box(
                Modifier
                    .layout { measurable, constraints ->
                        val g = grow().clamp01()
                        val rect = grownRect(from, Size(constraints.maxWidth.toFloat(), constraints.maxHeight.toFloat()), g)
                        val w = rect.width.roundToInt().coerceIn(1, constraints.maxWidth)
                        val h = rect.height.roundToInt().coerceIn(1, constraints.maxHeight)
                        val x = rect.left.roundToInt()
                        val y = rect.top.roundToInt()
                        val placeable = measurable.measure(
                            androidx.compose.ui.unit.Constraints.fixed(w, h),
                        )
                        layout(constraints.maxWidth, constraints.maxHeight) { placeable.placeRelative(x, y) }
                    }
                    // Read here and not in composition, so a frame of the turn re-lays out the
                    // cover and never recomposes it.
                    .graphicsLayer { alpha = visibleAlpha(turn()) }
                    .drawWithContent {
                        val u = turn().coerceIn(0f, 1f)
                        if (u <= 0.001f) {
                            // Still shut: the cover is drawn as it is.
                            drawContent()
                            return@drawWithContent
                        }
                        // The cover is drawn here in its own coordinates - its top left corner
                        // is the origin and its own width and height are the sheet - so the
                        // recorded copy is the sheet wherever on the screen the cover has got
                        // to. It is recorded again only when the cover changes: a picture that
                        // arrives late, or a cover that is still growing.
                        if (!recording.matches(contentKey, size)) {
                            layer.record { this@drawWithContent.drawContent() }
                            recording.remember(contentKey, size)
                        }
                        drawCurledSheet(
                            layer = layer,
                            width = size.width,
                            height = size.height,
                            turn = u,
                            backColour = backColour,
                            density = density,
                        )
                    },
            ) {
                cover()
            }
        }
    }
}

/**
 * What has been recorded into the cover's layer, and whether it is still the truth.
 *
 * The cover is drawn into a layer once and every strip of the turning sheet is drawn from
 * that recording. The recording is only made again when the cover itself changes - a picture
 * that arrives late, or a cover that is drawn at another size.
 */
private class CoverRecording {
    private var key: Any? = null
    private var size: Size = Size.Zero
    private var recorded = false

    /** Whether the recording still stands for this cover at this size. */
    fun matches(contentKey: Any?, size: Size): Boolean =
        recorded && this.key === contentKey && this.size == size

    /** Notes that this cover at this size has been recorded. */
    fun remember(contentKey: Any?, size: Size) {
        key = contentKey
        this.size = size
        recorded = true
    }
}

private fun Float.clamp01(): Float = this.coerceIn(0f, 1f)

private fun easing(value: Float): Float = FastOutSlowInEasing.transform(value.coerceIn(0f, 1f))

/**
 * The cover's rectangle on the screen for growth [g] (0 = at its shelf place, 1 = full screen).
 *
 * The rectangle is on whole pixels. The cover is placed by it and the page under it is scaled
 * to it; on whole pixels the two land on the same edges, and not a fraction of a pixel apart.
 */
private fun grownRect(from: Rect, screen: Size, g: Float): Rect = Rect(
    left = lerp(from.left, 0f, g).roundToInt().toFloat(),
    top = lerp(from.top, 0f, g).roundToInt().toFloat(),
    right = lerp(from.right, screen.width, g).roundToInt().toFloat(),
    bottom = lerp(from.bottom, screen.height, g).roundToInt().toFloat(),
)

/**
 * The place a layer of the screen takes when the book comes out of the shelf.
 *
 * The cover and the page under it are given the same transform, so the page is exactly where the
 * cover is at every point of the move: the cover turns open over the page it uncovers, and the
 * page grows with the cover.
 */
internal data class Growth(
    val scaleX: Float,
    val scaleY: Float,
    val translationX: Float,
    val translationY: Float,
)

/**
 * The transform that carries a layer of [screen] from the cover's shelf place to the whole screen.
 *
 * At [grow] 0 the layer sits exactly on the cover's rectangle on the shelf; at 1 it fills the
 * screen.
 */
internal fun growthAt(from: Rect, screen: Size, grow: Float): Growth {
    val g = grow.clamp01()
    return Growth(
        scaleX = lerp(from.width / screen.width, 1f, g),
        scaleY = lerp(from.height / screen.height, 1f, g),
        translationX = lerp(from.center.x - screen.width / 2f, 0f, g),
        translationY = lerp(from.center.y - screen.height / 2f, 0f, g),
    )
}

/**
 * Carries this layer from the cover's place on the shelf to the whole screen.
 *
 * The page under the cover is given the same transform as the cover, so the two always agree:
 * the page is where the cover is, at every moment of the move.
 */
fun GraphicsLayerScope.bookOpenGrowth(from: Rect, grow: Float) {
    val g = growthAt(from, size, grow)
    scaleX = g.scaleX
    scaleY = g.scaleY
    translationX = g.translationX
    translationY = g.translationY
}

/** The angle the sheet has turned at [s] (0 = spine, 1 = free edge), in degrees, for [turn] 0..1. */
internal fun sheetAngle(turn: Float, s: Float): Float {
    val base = turn * MAX_ANGLE
    // The curl is strongest in the middle of the turn and gone at both ends. The spine side of
    // the sheet lags the outer edge: the outer edge leads the turn and the paper bends behind it,
    // which is what makes the sheet read as a curling page instead of a board.
    val curl = CURL_DEGREES * sin(Math.PI * turn).toFloat()
    val lag = (1f - s).pow(2)
    return (base - curl * lag).coerceAtLeast(0f)
}

/** The projection of the whole sheet: the summed projected width of its strips. */
internal class Fan(
    /** The projected width on the page, spine to free edge. */
    val projectedWidth: Float,
    val shadowStrength: Float,
)

internal fun fanOf(width: Float, turn: Float): Fan {
    var projected = 0f
    val strips = STRIPS
    for (i in 0 until strips) {
        val s = (i + 0.5f) / strips
        val rad = Math.toRadians(sheetAngle(turn, s).toDouble())
        val c = cos(rad).toFloat()
        projected += width / strips * c
    }
    val mid = sheetAngle(turn, 0.5f)
    val strength = (sin(Math.toRadians(mid.toDouble())).toFloat() * 0.40f * visibleAlpha(turn)).coerceIn(0f, 1f)
    return Fan(projectedWidth = projected.coerceAtLeast(0f), shadowStrength = strength)
}

/** How opaque the cover is at this point of the turn: it fades away once it has folded past. */
internal fun visibleAlpha(turn: Float): Float {
    val u = turn.coerceIn(0f, 1f)
    return if (u <= FADE_START) 1f else ((1f - u) / (1f - FADE_START)).coerceIn(0f, 1f)
}

/**
 * Draws the cover as a fan of strips, bent across its width and hinged at the left edge.
 *
 * The strips are in the cover's own coordinates: the recorded copy is the cover at the rect it
 * has grown to, with its corner at the origin.
 */
private fun DrawScope.drawCurledSheet(
    layer: GraphicsLayer,
    width: Float,
    height: Float,
    turn: Float,
    backColour: Color,
    density: Float,
) {
    if (density <= 0f) return
    val strips = STRIPS
    val stripWidth = width / strips

    // For each strip: the angle the sheet has turned there, the horizontal projection of its
    // width, and the shading that goes with the angle. The projection shrinks smoothly from the
    // spine (which lags) to the free edge (which leads) — the bend — and turns negative once a
    // strip passes edge-on, which folds the rest of the sheet back over the front.
    val angles = FloatArray(strips)
    val faceWidths = FloatArray(strips)
    for (i in 0 until strips) {
        val s = (i + 0.5f) / strips
        val angle = sheetAngle(turn, s)
        angles[i] = angle
        val c = cos(Math.toRadians(angle.toDouble())).toFloat()
        faceWidths[i] = if (angle < EDGE_ANGLE) c else -c
    }

    var x = 0f
    for (i in 0 until strips) {
        val angle = angles[i]
        val face = faceWidths[i]
        val projected = stripWidth * face
        val left = if (projected >= 0f) x else x + projected
        // Each strip runs a hair past its right edge, under the next one: two strips that
        // abut exactly leave a seam a fraction of a pixel wide, and the page shows through it.
        val right = left + abs(projected) + 1f
        x += projected
        if (right - left < 0.01f) continue

        val rad = Math.toRadians(angle.toDouble())
        val sinA = sin(rad).toFloat()
        val c = cos(rad).toFloat()
        val dark = (sinA * sinA * 0.42f).coerceIn(0f, 0.42f)
        val light = (sinA * c * 0.55f).coerceIn(0f, 0.25f)

        clipRect(left = left, top = 0f, right = right, bottom = height) {
            if (angle < EDGE_ANGLE) {
                // Front of the cover: the strip of the recorded layer squeezed to its projected
                // width and slid to where its left edge lands on the page.
                val stripLeft = i * stripWidth
                val cSafe = c.coerceAtLeast(0.0001f)
                translate(left = left - stripLeft * cSafe, top = 0f) {
                    scale(scaleX = cSafe, scaleY = 1f, pivot = Offset.Zero) {
                        drawLayer(layer)
                    }
                }
                if (dark > 0.002f) drawRect(Color.Black.copy(alpha = dark), Offset(left, 0f), Size(right - left, height))
                if (light > 0.002f) drawRect(Color.White.copy(alpha = light), Offset(left, 0f), Size(right - left, height))
            } else {
                // Past edge-on: the paper back of the cover, folded over the front.
                drawRect(backColour, Offset(left, 0f), Size(right - left, height))
                if (dark > 0.002f) drawRect(Color.Black.copy(alpha = dark * 0.6f), Offset(left, 0f), Size(right - left, height))
            }
        }
    }

    // A soft seam at the spine where the sheet meets the binding.
    val seamAlpha = (sin(Math.toRadians(sheetAngle(turn, 0f).toDouble())).toFloat() * 0.35f).coerceIn(0f, 0.35f) * visibleAlpha(turn)
    if (seamAlpha > 0.002f) {
        val seam = (width * 0.012f).coerceAtLeast(1f)
        drawRect(
            brush = Brush.horizontalGradient(
                listOf(Color.Black.copy(alpha = seamAlpha), Color.Transparent),
                startX = 0f,
                endX = seam,
            ),
            topLeft = Offset.Zero,
            size = Size(seam, height),
        )
    }
}

/**
 * The overlay that draws [controller]'s cover above the whole app while a book is opening or
 * closing.
 *
 * A touch on it ends the move: the cover goes where it belongs at once. The touch is taken
 * here so that it does not reach the page underneath - a reader who touches the screen while
 * the book is still opening wants the book, not the next page.
 */
@Composable
fun BookOpenOverlay(controller: BookOpenController) {
    val target = controller.book
    val rect = controller.from
    if (controller.phase == BookOpenController.Phase.IDLE || target == null || rect == null) return
    val densityObj = androidx.compose.ui.platform.LocalDensity.current
    // The cover's picture is the key of the recording: a picture that arrives late is drawn
    // into the layer again.
    val picture = rememberCoverBitmap(target.coverPath)
    Box(
        Modifier
            .fillMaxSize()
            .pointerInput(controller) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    down.consume()
                    controller.skip()
                }
            },
    ) {
        BookOpenTransition(
            from = rect,
            grow = { controller.grow.value },
            turn = { controller.turn.value },
            contentKey = picture,
        ) {
            BookCover(
                title = target.title,
                author = target.author,
                coverPath = target.coverPath,
                modifier = Modifier.fillMaxSize(),
                cornerRadius = 5.dp,
                spine = true,
                pages = true,
                label = true,
                // The shelf's own label height, so the cover in motion is the one on the shelf.
            labelHeight = (with(densityObj) { rect.height.toDp() } * 0.26f).coerceIn(22.dp, 40.dp),
            )
        }
    }
}

/**
 * The hinge angle at full open: a little past the page's edge, as a cover is folded back.
 */
private const val MAX_ANGLE = 100f

/** The angle at which a strip of the sheet turns edge-on and shows its back. */
private const val EDGE_ANGLE = 90f

/** How far the strip near the spine lags the free edge at the height of the turn, in degrees. */
private const val CURL_DEGREES = 42f

/** How many strips the curled sheet is drawn in. */
private const val STRIPS = 28

/** The turn after which the folded-away cover fades out. */
private const val FADE_START = 0.86f

/**
 * The timings of the move, shared by [BookOpenController] so that each phase starts exactly when
 * the one before it has finished.
 */
object BookOpenTiming {
    /**
     * The cover growing from its shelf place to fill the screen.
     *
     * It is still growing when it starts to turn, so the book opens while it comes.
     */
    const val GROW_MILLIS = 480

    /** The cover turning open (and, in reverse, folding shut). */
    const val TURN_MILLIS = 420

    /**
     * How long the cover waits before it starts turning.
     *
     * A cover that turns while it is still the size of a thumbnail cannot be seen turning, so
     * the turn waits until the cover has grown enough to read as a page turning.
     */
    const val TURN_DELAY_MILLIS = 140

    /** How long the open waits for the reader's first page before turning anyway. */
    const val READY_TIMEOUT_MILLIS = 900L

    /**
     * Closing: the fold shut and the shrink back to the shelf, at the same time.
     *
     * The two are the same length on purpose: the cover is shut and back on the shelf in one
     * motion, and the page is gone by the time the cover reaches the shelf.
     */
    const val CLOSE_TURN_MILLIS = 380
    const val CLOSE_GROW_MILLIS = 380

    /**
     * How long the screen underneath a moving one stays on screen while opening.
     */
    const val HOLD_MILLIS = 480

    /**
     * How long the exiting reader stays on screen while closing, matching the fold duration
     * so the shelf is immediately interactive once the cover lands.
     */
    const val CLOSE_HOLD_MILLIS = 380
}
