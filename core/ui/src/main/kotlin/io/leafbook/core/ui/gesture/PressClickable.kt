package io.leafbook.core.ui.gesture

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * A click that answers the finger, with a hold the application measures itself.
 *
 * The platform's own clickable asks the device how long a hold is, and a screen whose touch
 * layer is faulty answers wrongly: the hold never arrives, every press is heard as a click, and
 * the hold a control offers is one the reader can never make. This one measures the hold the
 * way the reader measures it — by the clock of the application — so a finger that rests is a
 * hold on every screen.
 *
 * The meaning is given to the screen reader as well, so the control is still announced as what
 * it is and can still be operated without a finger.
 *
 * @param onLongClick what a hold does. When it is absent, a hold does nothing, and the click
 *   waits for the finger to come up.
 * @param onPressStart what the touch itself does, before it is known whether it will be a click
 *   or a hold. It is the moment to start work that the click will need - loading the book the
 *   finger is resting on, for instance - so that the work is done by the time the finger lifts.
 */
@Composable
fun Modifier.pressClickable(
    enabled: Boolean = true,
    role: Role? = null,
    onLongClick: (() -> Unit)? = null,
    onPressStart: (() -> Unit)? = null,
    onClick: () -> Unit,
): Modifier {
    val currentClick by rememberUpdatedState(onClick)
    val currentLongClick by rememberUpdatedState(onLongClick)
    val currentPressStart by rememberUpdatedState(onPressStart)
    return this
        .semantics {
            if (role != null) { this.role = role }
            if (!enabled) { disabled() }
            onClick {
                currentClick()
                true
            }
        }
        .pointerInput(enabled) {
            if (!enabled) return@pointerInput
            detectPressGestures(
                holdTolerancePx = 24.dp.toPx(),
                doubleTapSlopPx = 48.dp.toPx(),
                onTap = { currentClick() },
                onHold = { currentLongClick?.invoke() },
                onPressStart = { currentPressStart?.invoke() },
            )
        }
}

/**
 * A press that, once the finger has rested, becomes a drag the reader steers.
 *
 * Some things are chosen by sliding the finger onto them: a ring of actions around a book that
 * was held, for instance. The platform's long press cannot do that - it ends the gesture the
 * moment the finger has rested, and says nothing about where the finger goes afterwards. This
 * one measures the hold the way the application measures it, opens the menu while the finger
 * is still down, and then follows the finger to the place it is released in.
 *
 * The places are given in the coordinates of the node the finger is on, so that the caller can
 * place them in the screen.
 *
 * @param onPressStart what the touch itself does, before it is known whether it will be a tap
 *   or a hold.
 * @param onTap the finger came up without resting.
 * @param onHold the finger rested, at the place it rested.
 * @param onDrag the finger has moved, after the hold.
 * @param onRelease the finger came up, at the place it came up.
 */
@Composable
fun Modifier.pressHoldDragClickable(
    enabled: Boolean = true,
    role: Role? = null,
    holdTolerance: Dp = 24.dp,
    /** What the screen reader calls this thing; without it the control has no name. */
    contentDescription: String? = null,
    onPressStart: () -> Unit = {},
    onTap: () -> Unit,
    onHold: (Offset) -> Unit,
    onDrag: (Offset) -> Unit = {},
    onRelease: (Offset) -> Unit = {},
): Modifier {
    val currentTap by rememberUpdatedState(onTap)
    val currentHold by rememberUpdatedState(onHold)
    val currentDrag by rememberUpdatedState(onDrag)
    val currentRelease by rememberUpdatedState(onRelease)
    val currentPressStart by rememberUpdatedState(onPressStart)
    return this
        .semantics {
            if (role != null) { this.role = role }
            if (!enabled) { disabled() }
            if (contentDescription != null) { this.contentDescription = contentDescription }
            onClick {
                currentTap()
                true
            }
        }
        .pointerInput(enabled) {
            if (!enabled) return@pointerInput
            detectHoldDragGestures(
                holdTolerancePx = holdTolerance.toPx(),
                onPressStart = { currentPressStart() },
                onTap = { currentTap() },
                onHold = { currentHold(it) },
                onDrag = { currentDrag(it) },
                onRelease = { currentRelease(it) },
            )
        }
}
