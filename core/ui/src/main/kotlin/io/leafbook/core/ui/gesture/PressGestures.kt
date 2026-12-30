package io.leafbook.core.ui.gesture

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.changedToDownIgnoreConsumed
import androidx.compose.ui.input.pointer.changedToUp
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.PointerInputScope
import kotlin.math.sqrt
import kotlinx.coroutines.withTimeoutOrNull

/**
 * What a finger did.
 */
enum class PressKind {
    /** Down and up again, quickly. */
    TAP,

    /** The finger rested on the page. */
    HOLD,

    /** Not a press at all: the finger walked off, or another handler took the gesture. */
    ABANDONED,
}

/**
 * The rule that tells a tap from a hold, kept away from the screen.
 *
 * The platform keeps the same rule in `ViewConfiguration`, and the device is asked how long a
 * hold is. A screen with a faulty touch layer answers wrongly — the hold never arrives, or
 * arrives as a click — and then the application cannot tell a finger resting on the page from
 * a finger brushing over it. So the rule is written here, and the hold is measured by the
 * application and not by the device.
 *
 * The rule is plain arithmetic, which is why it can be tested without a screen.
 */
object PressRule {
    /**
     * How long a finger must rest before the press counts as a hold.
     *
     * The platform asks the device for this number; 450 milliseconds is what a finger needs to
     * rest before it means "this sentence", and it is used here because the device cannot be
     * trusted to answer.
     */
    const val HOLD_MILLIS: Long = 450L

    /**
     * How long two taps may be apart and still be one gesture.
     *
     * The second tap of a pair has to arrive before the first one is given away as a single
     * tap, so this is also how long a single tap waits before it does its work.
     */
    const val DOUBLE_TAP_MILLIS: Long = 300L

    /**
     * Whether a press that lasted `heldMillis` was a hold.
     */
    fun kind(heldMillis: Long, thresholdMillis: Long = HOLD_MILLIS): PressKind =
        if (heldMillis >= thresholdMillis) PressKind.HOLD else PressKind.TAP

    /**
     * Whether two taps belong to the same gesture.
     *
     * Two taps are one gesture when they are close in time and close in place. A second tap far
     * away from the first is a second tap, and a second tap too late is a tap of its own.
     */
    fun isDoubleTap(
        firstAtMillis: Long,
        secondAtMillis: Long,
        distancePx: Float,
        slopPx: Float,
    ): Boolean {
        val apart = secondAtMillis - firstAtMillis
        return apart in 0..DOUBLE_TAP_MILLIS && distancePx <= slopPx
    }
}

/**
 * Whether a hold is in progress.
 *
 * A hold that grows a selection and a swipe that turns the page want the same finger, and the
 * page must not turn under the finger that is holding a sentence. Consuming the events would
 * be enough to stop it, but the order the handlers are given the events in is not ours to
 * decide, and a swipe that began before the hold would go on turning pages all the same. So
 * the hold is said out loud when it begins and when it ends, and the swipe listens.
 */
class HoldSignal {
    /** True while a finger is resting on the page. */
    var active: Boolean = false
        private set

    /** The finger has come to rest. */
    fun begin() {
        active = true
    }

    /** The finger has gone. */
    fun end() {
        active = false
    }
}

/**
 * Waits for a press and says what it was.
 *
 * The platform has its own way of telling a tap from a hold, and it asks the device how long a
 * hold is. On a screen whose touch layer is faulty that answer is wrong: the hold never
 * arrives, and the finger's rest is heard as a click — the page turns instead of the sentence
 * being marked. So the hold is measured here, from the clock of the application, and a finger
 * that rested is a hold even when the device says otherwise.
 *
 * A hold is recognised twice over. It is recognised while the finger is still down, when the
 * application has waited long enough — this is the ordinary way. And it is recognised when the
 * finger comes up, by the time it was down: a touch layer that delivers the whole press in
 * one breath still leaves the times of the events behind, and the time between them is the
 * time the finger rested.
 *
 * The waiting happens in the main pass, so that the events a hold produces can be taken away
 * from the handlers that would turn them into something else. That is what the platform does
 * when it holds a long press, and it is what keeps a hold from turning the page under the
 * finger that is still resting there. A handler that has to know whether a hold is in progress
 * — the swipe that turns the page — is told so through a [HoldSignal] rather than through the
 * order the events happen to arrive in.
 *
 * @param holdMillis how long the finger must rest.
 * @param tapSlopPx how far the finger may travel and still be a tap; the same distance the
 *   platform treats as the beginning of a drag.
 * @param holdTolerancePx how far the finger may travel and still be a hold. It is larger than
 *   the tap slop, because a finger resting on a page drifts, and a faulty panel reports the
 *   drift in a voice of its own.
 * @param doubleTapSlopPx how far apart two taps may be and still be one gesture.
 * @param doubleTap whether two taps in a row are a gesture of their own. When they are, a
 *   single tap waits for the second one before it acts, and so a tap is slow by the length of
 *   the wait.
 */
suspend fun PointerInputScope.detectPressGestures(
    holdMillis: Long = PressRule.HOLD_MILLIS,
    tapSlopPx: Float = viewConfiguration.touchSlop,
    holdTolerancePx: Float,
    doubleTapSlopPx: Float,
    doubleTap: Boolean = false,
    onTap: (Offset) -> Unit,
    onHold: (Offset) -> Unit,
    onHoldEnd: () -> Unit = {},
    onDoubleTap: (Offset) -> Unit = {},
    /**
     * The finger has landed. It is said as soon as the touch is known, before the press is
     * measured, so that work can be started while the finger is still down.
     */
    onPressStart: (Offset) -> Unit = {},
) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        down.consume()
        onPressStart(down.position)
        when (val first = awaitHoldOrUp(down, holdMillis, tapSlopPx, holdTolerancePx)) {
            is HoldOrUp.Hold -> {
                onHold(down.position)
                holdUntilUp(down.id)
                onHoldEnd()
            }

            is HoldOrUp.Up -> when (PressRule.kind(first.heldMillis, holdMillis)) {
                PressKind.HOLD -> {
                    // The finger rested, and the touch layer said so only when it let go.
                    onHold(down.position)
                    onHoldEnd()
                }

                PressKind.ABANDONED -> {}

                PressKind.TAP -> if (first.travelled) {
                    // The finger walked: the drag belongs to somebody else.
                } else if (!doubleTap) {
                    onTap(first.change.position)
                } else {
                    val second = awaitSecondDown(PressRule.DOUBLE_TAP_MILLIS)
                    if (second == null) {
                        onTap(first.change.position)
                    } else {
                        second.consume()
                        when (val again = awaitHoldOrUp(second, holdMillis, tapSlopPx, holdTolerancePx)) {
                            is HoldOrUp.Hold -> {
                                onHold(second.position)
                                holdUntilUp(second.id)
                                onHoldEnd()
                            }

                            is HoldOrUp.Up -> when (PressRule.kind(again.heldMillis, holdMillis)) {
                                PressKind.HOLD -> {
                                    onHold(second.position)
                                    onHoldEnd()
                                }
                                PressKind.ABANDONED -> onTap(first.change.position)
                                PressKind.TAP ->
                                    if (PressRule.isDoubleTap(
                                            firstAtMillis = first.change.uptimeMillis,
                                            secondAtMillis = again.change.uptimeMillis,
                                            distancePx = distance(first.change.position, again.change.position),
                                            slopPx = doubleTapSlopPx,
                                        )
                                    ) {
                                        onDoubleTap(again.change.position)
                                    } else {
                                        onTap(first.change.position)
                                    }
                            }

                            HoldOrUp.Abandoned -> onTap(first.change.position)
                        }
                    }
                }
            }

            HoldOrUp.Abandoned -> Unit
        }
    }
}

/**
 * A press that becomes a drag once the finger has rested.
 *
 * The hold is measured the way [detectPressGestures] measures it - by the clock of the
 * application and not by the device - so that a screen whose touch layer cannot report a hold
 * still offers one. What this adds is the finger's road after the hold: where it goes while
 * it is down, and where it stops when it comes up. A menu that is chosen by sliding the finger
 * onto it needs to know both, and the platform's own long press reports neither.
 *
 * The finger that rests is told about the hold at once, so that the menu can open while the
 * finger is still down; the place it is released in is told last, so that the menu can ask
 * what was chosen.
 *
 * @param holdMillis how long the finger must rest.
 * @param holdTolerancePx how far the finger may travel and still be a hold.
 * @param onPressStart the finger has landed.
 * @param onTap the finger came up before it had rested.
 * @param onHold the finger rested, at the place it rested.
 * @param onDrag the finger has moved, after the hold.
 * @param onRelease the finger came up, at the place it came up.
 */
suspend fun PointerInputScope.detectHoldDragGestures(
    holdMillis: Long = PressRule.HOLD_MILLIS,
    tapSlopPx: Float = viewConfiguration.touchSlop,
    holdTolerancePx: Float,
    onPressStart: (Offset) -> Unit = {},
    onTap: (Offset) -> Unit,
    onHold: (Offset) -> Unit,
    onDrag: (Offset) -> Unit = {},
    onRelease: (Offset) -> Unit = {},
) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        down.consume()
        onPressStart(down.position)
        when (val first = awaitHoldOrUp(down, holdMillis, tapSlopPx, holdTolerancePx)) {
            is HoldOrUp.Hold -> {
                onHold(down.position)
                followUntilUp(down.id, down.position, onDrag, onRelease)
            }

            is HoldOrUp.Up -> when (PressRule.kind(first.heldMillis, holdMillis)) {
                PressKind.HOLD -> {
                    // The finger rested, and the touch layer said so only when it let go.
                    onHold(down.position)
                    onRelease(first.change.position)
                }

                PressKind.ABANDONED -> {}

                PressKind.TAP -> if (!first.travelled) onTap(first.change.position)
            }

            HoldOrUp.Abandoned -> Unit
        }
    }
}

/**
 * Follows the finger until it comes up, saying where it goes and where it stops.
 *
 * The events are taken away as they come, so that the page under the finger does not scroll
 * away while the finger is choosing. The end is announced on every road out of it: a finger
 * that leaves the screen without an up event still ends the drag.
 */
private suspend fun AwaitPointerEventScope.followUntilUp(
    pointerId: androidx.compose.ui.input.pointer.PointerId,
    start: Offset,
    onDrag: (Offset) -> Unit,
    onRelease: (Offset) -> Unit,
) {
    var last = start
    try {
        while (true) {
            val event = awaitPointerEvent()
            val change = event.changes.firstOrNull { it.id == pointerId } ?: break
            last = change.position
            if (!change.pressed) break
            change.consume()
            onDrag(change.position)
        }
    } finally {
        onRelease(last)
    }
}

/**
 * Waits for a hold and then follows the finger.
 *
 * This is the gesture that extends a selection: the finger rests on the page, and then walks,
 * and the sentence it marked grows under it. The hold is measured the same way it is measured
 * for the press itself, because a screen that cannot report a hold cannot report it here
 * either.
 *
 * @param holdMillis how long the finger must rest.
 * @param holdTolerancePx how far the finger may travel and still be a hold.
 */
suspend fun PointerInputScope.detectDragAfterHold(
    holdMillis: Long = PressRule.HOLD_MILLIS,
    holdTolerancePx: Float,
    onDragStart: (Offset) -> Unit,
    onDrag: (PointerInputChange) -> Unit,
    onDragEnd: () -> Unit,
) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        // The finger has to rest on the page before the drag may begin, and the clock is
        // what says it rested: the wait running out means the finger stayed still, and the
        // finger leaving or walking away before then means it did not rest, and the drag
        // belongs to somebody else.
        val held = withTimeoutOrNull(holdMillis) {
            var travelled = 0f
            while (true) {
                val event = awaitPointerEvent()
                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                if (!change.pressed) break
                val walked = distance(change.position, down.position)
                if (walked > travelled) travelled = walked
                if (travelled > holdTolerancePx) break
            }
            false
        } ?: true
        if (!held) return@awaitEachGesture

        onDragStart(down.position)
        // The end of the drag is announced on every road out of it. A finger that leaves the
        // screen without an up event still ends the drag, and a drag that is not ended would
        // leave the hold behind it, and the page would never turn again.
        try {
            while (true) {
                val event = awaitPointerEvent()
                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                if (!change.pressed) break
                onDrag(change)
            }
        } finally {
            onDragEnd()
        }
    }
}

/**
 * What the press turned out to be.
 */
private sealed interface HoldOrUp {
    /** The finger rested long enough. */
    data object Hold : HoldOrUp

    /** The finger came up. */
    data class Up(
        val change: PointerInputChange,
        val heldMillis: Long,
        val travelled: Boolean,
    ) : HoldOrUp

    /** The gesture was not a press: the finger walked away, or the pointer was cancelled. */
    data object Abandoned : HoldOrUp
}

/**
 * Waits for the finger to rest, to come up, or to walk away.
 *
 * The wait ends in one of three ways, and the three are told apart without asking the device
 * anything: the clock running out is a hold, a finger that comes up is an up, and a finger
 * that travels further than the tolerance is neither.
 */
private suspend fun AwaitPointerEventScope.awaitHoldOrUp(
    down: PointerInputChange,
    holdMillis: Long,
    tapSlopPx: Float,
    holdTolerancePx: Float,
): HoldOrUp {
    val outcome = withTimeoutOrNull(holdMillis) {
        var result: HoldOrUp = HoldOrUp.Abandoned
        var travelled = 0f
        while (true) {
            val event = awaitPointerEvent()
            val change = event.changes.firstOrNull { it.id == down.id } ?: break
            if (!change.pressed) {
                if (change.changedToUp()) {
                    result = HoldOrUp.Up(
                        change = change,
                        heldMillis = change.uptimeMillis - down.uptimeMillis,
                        travelled = travelled > tapSlopPx,
                    )
                }
                break
            }
            val walked = distance(change.position, down.position)
            if (walked > travelled) travelled = walked
            if (travelled > holdTolerancePx) break
        }
        result
    }
    return outcome ?: HoldOrUp.Hold
}

/**
 * Waits for a second press to begin, for as long as the window lasts.
 */
private suspend fun AwaitPointerEventScope.awaitSecondDown(windowMillis: Long): PointerInputChange? =
    withTimeoutOrNull(windowMillis) {
        var second: PointerInputChange? = null
        while (second == null) {
            val event = awaitPointerEvent()
            second = event.changes.firstOrNull { it.changedToDownIgnoreConsumed() }
        }
        second
    }

/**
 * Keeps the rest of the gesture, so that the finger still resting on the page cannot turn it.
 *
 * The events are taken away as they come, which is what the platform does after a long press:
 * without it, the page would turn under the finger that is still holding the sentence.
 */
private suspend fun AwaitPointerEventScope.holdUntilUp(pointerId: androidx.compose.ui.input.pointer.PointerId) {
    while (true) {
        val event = awaitPointerEvent(PointerEventPass.Main)
        val change = event.changes.firstOrNull { it.id == pointerId } ?: return
        if (!change.pressed) return
        change.consume()
    }
}

/**
 * How far apart two points are.
 */
private fun distance(first: Offset, second: Offset): Float {
    val dx = second.x - first.x
    val dy = second.y - first.y
    return sqrt(dx * dx + dy * dy)
}
