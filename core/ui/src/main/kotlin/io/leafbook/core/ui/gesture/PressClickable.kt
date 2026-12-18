package io.leafbook.core.ui.gesture

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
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
