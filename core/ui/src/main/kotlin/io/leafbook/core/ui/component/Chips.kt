package io.leafbook.core.ui.component

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.leafbook.core.ui.theme.Leaf
import io.leafbook.core.ui.theme.LeafMotion
import io.leafbook.core.ui.theme.Radii

/**
 * A choice, small and round.
 *
 * A chosen chip is filled with the quiet accent and outlined with the strong one, so that the
 * selection can be seen at a glance and still be read as writing rather than as a coloured blob.
 */
@Composable
fun LeafChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    leading: ImageVector? = null,
    enabled: Boolean = true,
) {
    val colors = Leaf.colors
    val fill by animateColorAsState(
        targetValue = if (selected) colors.riverSoft else Color.Transparent,
        animationSpec = LeafMotion.standard(),
        label = "chipFill",
    )
    val outline by animateColorAsState(
        targetValue = if (selected) colors.river else colors.rule,
        animationSpec = LeafMotion.standard(),
        label = "chipOutline",
    )
    val ink by animateColorAsState(
        targetValue = if (selected) colors.riverInkSoft else colors.inkMuted,
        animationSpec = LeafMotion.standard(),
        label = "chipInk",
    )
    val shape = RoundedCornerShape(Radii.pill)
    Box(
        modifier = modifier
            .heightIn(min = 36.dp)
            .clip(shape)
            .background(fill)
            .border(1.dp, outline, shape)
            .pressable(enabled = enabled) { onClick() }
            .padding(horizontal = 14.dp, vertical = 7.dp),
        contentAlignment = Alignment.Center,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (leading != null) {
                LeafIcon(leading, contentDescription = null, tint = ink, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
            }
            LeafText(
                text = label,
                style = Leaf.type.bodySmall,
                color = if (enabled) ink else colors.inkFaint,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
