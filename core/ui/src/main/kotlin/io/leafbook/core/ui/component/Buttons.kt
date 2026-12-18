package io.leafbook.core.ui.component

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.leafbook.core.ui.theme.Leaf
import io.leafbook.core.ui.theme.LeafMotion
import io.leafbook.core.ui.theme.Radii
import io.leafbook.core.ui.theme.Spacing

/** The weights a button can have. */
enum class LeafButtonStyle {
    /** The accent. One per screen, at most. */
    Filled,

    /** A quiet accent, for a second action that still matters. */
    Tonal,

    /** A hairline around an empty middle. */
    Outline,

    /** Nothing but the words. */
    Ghost,

    /** For the one action that cannot be undone. */
    Danger,
}

/**
 * The button.
 *
 * A button is a printed label with a body: slightly rounded, never a pill, never a shadow that
 * floats it off the page.
 */
@Composable
fun LeafButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    style: LeafButtonStyle = LeafButtonStyle.Filled,
    icon: ImageVector? = null,
    enabled: Boolean = true,
) {
    val colors = Leaf.colors
    val container = when (style) {
        LeafButtonStyle.Filled -> colors.river
        LeafButtonStyle.Tonal -> colors.riverSoft
        LeafButtonStyle.Outline -> Color.Transparent
        LeafButtonStyle.Ghost -> Color.Transparent
        LeafButtonStyle.Danger -> colors.ember
    }
    val content = when (style) {
        LeafButtonStyle.Filled -> colors.riverInk
        LeafButtonStyle.Tonal -> colors.riverInkSoft
        LeafButtonStyle.Outline -> colors.ink
        LeafButtonStyle.Ghost -> colors.inkMuted
        LeafButtonStyle.Danger -> colors.emberInk
    }
    val animatedContainer by animateColorAsState(
        targetValue = if (enabled) container else colors.leafHigh,
        animationSpec = LeafMotion.standard(),
        label = "buttonFill",
    )
    val animatedContent by animateColorAsState(
        targetValue = if (enabled) content else colors.inkFaint,
        animationSpec = LeafMotion.standard(),
        label = "buttonInk",
    )
    val shape = RoundedCornerShape(Radii.md)
    Box(
        modifier = modifier
            .heightIn(min = Spacing.touch)
            .clip(shape)
            .background(animatedContainer)
            .then(
                if (style == LeafButtonStyle.Outline) Modifier.border(1.dp, colors.rule, shape) else Modifier
            )
            .pressable(enabled = enabled) { onClick() }
            .padding(horizontal = 20.dp, vertical = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (icon != null) {
                LeafIcon(icon, contentDescription = null, tint = animatedContent, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(Spacing.s))
            }
            LeafText(
                text = text,
                style = Leaf.type.button,
                color = animatedContent,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/**
 * A button that is only its words.
 *
 * Used for the things a reader does often and thinks about rarely: cancel, close, "see all".
 */
@Composable
fun LeafTextButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    color: Color = Leaf.colors.river,
    enabled: Boolean = true,
) {
    val animated by animateColorAsState(
        targetValue = if (enabled) color else Leaf.colors.inkFaint,
        animationSpec = LeafMotion.standard(),
        label = "textButton",
    )
    Box(
        modifier = modifier
            .heightIn(min = Spacing.touch)
            .clip(RoundedCornerShape(Radii.sm))
            .pressable(enabled = enabled) { onClick() }
            .padding(horizontal = 10.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        LeafText(text = text, style = Leaf.type.button, color = animated)
    }
}

/**
 * A round button holding one icon.
 *
 * The disc behind the icon appears while the finger is down, so the touch has somewhere to land
 * without a ripple splashing across the page.
 */
@Composable
fun LeafIconButton(
    icon: ImageVector,
    contentDescription: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    tint: Color = Leaf.colors.ink,
    size: Dp = 22.dp,
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    Box(
        modifier = modifier
            .size(Spacing.touch)
            .clip(CircleShape)
            .background(if (pressed && enabled) Leaf.colors.ink.copy(alpha = 0.08f) else Color.Transparent)
            .pressable(enabled = enabled, interactionSource = interaction) { onClick() },
        contentAlignment = Alignment.Center,
    ) {
        LeafIcon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = if (enabled) tint else Leaf.colors.inkFaint,
            modifier = Modifier.size(size),
        )
    }
}
