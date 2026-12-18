package io.leafbook.core.ui.component

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import io.leafbook.core.ui.theme.Leaf
import io.leafbook.core.ui.theme.LeafMotion

/**
 * The switch.
 *
 * A switch is a thumb sliding on a track, and that is all it is: no ripple, no colour flooding
 * across the screen. The thumb travels on a spring, so it arrives with a little weight instead of
 * snapping into place.
 */
@Composable
fun LeafSwitch(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val colors = Leaf.colors
    val interaction = remember { MutableInteractionSource() }
    val track by animateColorAsState(
        targetValue = if (checked) colors.river else colors.leafHigh,
        animationSpec = LeafMotion.standard(),
        label = "switchTrack",
    )
    val outline by animateColorAsState(
        targetValue = if (checked) Color.Transparent else colors.rule,
        animationSpec = LeafMotion.standard(),
        label = "switchOutline",
    )
    val travel by animateDpAsState(
        targetValue = if (checked) 23.dp else 3.dp,
        animationSpec = LeafMotion.spring(damping = 0.62f, stiffness = 640f),
        label = "switchTravel",
    )
    Box(
        modifier = modifier
            .size(width = 46.dp, height = 26.dp)
            .clip(CircleShape)
            .background(track)
            .border(1.dp, outline, CircleShape)
            .toggleable(
                value = checked,
                enabled = enabled,
                role = Role.Switch,
                interactionSource = interaction,
                indication = null,
                onValueChange = { if (enabled) onCheckedChange(it) },
            ),
    ) {
        Box(
            Modifier
                .align(Alignment.CenterStart)
                .padding(start = travel)
                .size(20.dp)
                .clip(CircleShape)
                .background(if (checked) colors.riverInk else colors.inkMuted),
        )
    }
}
