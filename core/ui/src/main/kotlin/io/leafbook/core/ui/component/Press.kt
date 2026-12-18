package io.leafbook.core.ui.component

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import io.leafbook.core.ui.theme.LeafMotion

/**
 * The press.
 *
 * LeafBook does not use a ripple. A ripple is a drop of water spreading across a screen; a
 * printed page does not ripple. What a page does is sink under the finger and come back. So a
 * press here is a small, quick shrink with no colour change, and it settles without bouncing.
 */
@Composable
fun rememberPressScale(interaction: MutableInteractionSource): Float {
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.955f else 1f,
        animationSpec = LeafMotion.spring(damping = 0.72f, stiffness = 900f),
        label = "press",
    )
    return scale
}

/**
 * A click that answers the finger.
 *
 * The [interactionSource] is offered so that a component can also watch the press — to draw the
 * disc under an icon, say — without a second source to keep in step.
 */
@Composable
fun Modifier.pressable(
    enabled: Boolean = true,
    role: Role? = null,
    interactionSource: MutableInteractionSource = remember { MutableInteractionSource() },
    onClick: () -> Unit,
): Modifier {
    val scale = rememberPressScale(interactionSource)
    return this
        .graphicsLayer {
            scaleX = scale
            scaleY = scale
        }
        .clickable(
            interactionSource = interactionSource,
            indication = null,
            enabled = enabled,
            role = role,
            onClick = onClick,
        )
}
