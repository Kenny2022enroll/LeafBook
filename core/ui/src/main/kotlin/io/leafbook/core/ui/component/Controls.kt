package io.leafbook.core.ui.component

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.leafbook.core.ui.theme.Leaf
import io.leafbook.core.ui.theme.Radii
import io.leafbook.core.ui.theme.Spacing

/**
 * A running head.
 *
 * Section titles are set like the headings of a printed page: small, letterspaced, and quiet
 * enough that the content below them is what the eye lands on.
 */
@Composable
fun SectionHeader(
    title: String,
    modifier: Modifier = Modifier,
    action: (@Composable RowScope.() -> Unit)? = null,
) {
    Row(
        modifier = modifier.fillMaxWidth().padding(horizontal = Spacing.l),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LeafText(
            text = title,
            style = Leaf.type.label,
            color = Leaf.colors.inkFaint,
            modifier = Modifier.weight(1f),
        )
        action?.invoke(this)
    }
}

/**
 * A group of settings.
 *
 * The rows inside a group are separated by space rather than by rules: a printed page uses
 * white space to set things apart, and a card full of hairlines reads like a form.
 */
@Composable
fun SettingsSection(
    title: String? = null,
    modifier: Modifier = Modifier,
    action: (@Composable RowScope.() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(modifier.fillMaxWidth().padding(top = Spacing.l)) {
        if (title != null) {
            SectionHeader(title, action = action)
            Spacer(Modifier.height(Spacing.s))
        }
        LeafPanel(
            modifier = Modifier.fillMaxWidth().padding(horizontal = Spacing.l),
        ) {
            Column(
                Modifier.padding(vertical = Spacing.xs),
                verticalArrangement = Arrangement.spacedBy(Spacing.xs),
                content = content,
            )
        }
    }
}

/** A row that opens something else. */
@Composable
fun SettingsRow(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    icon: ImageVector? = null,
    trailing: (@Composable () -> Unit)? = null,
    onClick: (() -> Unit)? = null,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .then(if (onClick != null) Modifier.pressable { onClick() } else Modifier)
            .padding(horizontal = Spacing.l, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            LeafIcon(icon, contentDescription = null, tint = Leaf.colors.inkFaint, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(Spacing.m))
        }
        Column(Modifier.weight(1f)) {
            LeafText(text = title, style = Leaf.type.body, color = Leaf.colors.ink)
            if (!subtitle.isNullOrBlank()) {
                LeafText(
                    text = subtitle,
                    style = Leaf.type.bodySmall,
                    color = Leaf.colors.inkMuted,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (trailing != null) {
            Spacer(Modifier.width(Spacing.m))
            trailing()
        }
    }
}

/** A row with a switch. */
@Composable
fun SwitchRow(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    enabled: Boolean = true,
) {
    SettingsRow(
        title = title,
        subtitle = subtitle,
        modifier = modifier,
        onClick = { if (enabled) onCheckedChange(!checked) },
        trailing = {
            LeafSwitch(checked = checked, onCheckedChange = onCheckedChange, enabled = enabled)
        },
    )
}

/** A row that shows the current value and opens a picker. */
@Composable
fun ValueRow(
    title: String,
    value: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    onClick: () -> Unit,
) {
    SettingsRow(
        title = title,
        subtitle = subtitle,
        modifier = modifier,
        onClick = onClick,
        trailing = {
            LeafText(text = value, style = Leaf.type.bodySmall, color = Leaf.colors.inkMuted)
        },
    )
}

/** A slider with its name on the left and its value on the right. */
@Composable
fun SliderRow(
    title: String,
    value: Float,
    onValueChange: (Float) -> Unit,
    valueRange: ClosedFloatingPointRange<Float>,
    modifier: Modifier = Modifier,
    steps: Int = 0,
    valueText: String? = null,
    subtitle: String? = null,
    onValueChangeFinished: (() -> Unit)? = null,
) {
    Column(modifier.fillMaxWidth().padding(horizontal = Spacing.l, vertical = Spacing.s)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            LeafText(text = title, style = Leaf.type.body, color = Leaf.colors.ink, modifier = Modifier.weight(1f))
            LeafText(
                text = valueText ?: value.toString(),
                style = Leaf.type.bodySmall,
                color = Leaf.colors.inkMuted,
            )
        }
        if (!subtitle.isNullOrBlank()) {
            LeafText(
                text = subtitle,
                style = Leaf.type.labelSmall,
                color = Leaf.colors.inkFaint,
            )
        }
        Spacer(Modifier.height(Spacing.xs))
        LeafSlider(
            value = value,
            onValueChange = onValueChange,
            valueRange = valueRange,
            steps = steps,
            onValueChangeFinished = onValueChangeFinished,
        )
    }
}

/** One choice of a small set, shown as chips in a row. */
@Composable
fun <T> ChoiceChips(
    options: List<T>,
    selected: T,
    onSelect: (T) -> Unit,
    label: (T) -> String,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier.fillMaxWidth().padding(horizontal = Spacing.l),
        horizontalArrangement = Arrangement.spacedBy(Spacing.s),
    ) {
        options.forEach { option ->
            LeafChip(
                label = label(option),
                selected = option == selected,
                onClick = { onSelect(option) },
            )
        }
    }
}

/** A thin progress line, for the shelf and the shelves of a group. */
@Composable
fun ThinProgress(
    percent: Float,
    modifier: Modifier = Modifier,
    color: Color = Leaf.colors.river,
) {
    LeafProgressBar(progress = percent, modifier = modifier, color = color, height = 3.dp)
}

/** A number with its name under it, for the statistics screen. */
@Composable
fun StatTile(value: String, label: String, modifier: Modifier = Modifier) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        LeafText(text = value, style = Leaf.type.numeric, color = Leaf.colors.ink)
        Spacer(Modifier.height(2.dp))
        LeafText(text = label, style = Leaf.type.labelSmall, color = Leaf.colors.inkFaint)
    }
}

/** The screen a list shows when there is nothing in it yet. */
@Composable
fun EmptyState(
    title: String,
    body: String,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
) {
    Column(
        modifier.fillMaxWidth().padding(horizontal = Spacing.xl, vertical = Spacing.huge),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (icon != null) {
            Box(
                Modifier.size(72.dp).clip(CircleShape).background(Leaf.colors.leafHigh),
                contentAlignment = Alignment.Center,
            ) {
                LeafIcon(icon, contentDescription = null, tint = Leaf.colors.inkFaint, modifier = Modifier.size(30.dp))
            }
            Spacer(Modifier.height(Spacing.xl))
        }
        LeafText(text = title, style = Leaf.type.title, color = Leaf.colors.ink, textAlign = TextAlign.Center)
        Spacer(Modifier.height(Spacing.s))
        LeafText(
            text = body,
            style = Leaf.type.body,
            color = Leaf.colors.inkMuted,
            textAlign = TextAlign.Center,
        )
        if (actionLabel != null && onAction != null) {
            Spacer(Modifier.height(Spacing.xl))
            LeafButton(text = actionLabel, onClick = onAction, modifier = Modifier.heightIn(min = Spacing.touch))
        }
    }
}

/** A failure the user can do something about: the message and a way to try again. */
@Composable
fun ErrorState(message: String, onRetry: (() -> Unit)?, modifier: Modifier = Modifier) {
    Column(
        modifier.fillMaxWidth().padding(horizontal = Spacing.xl, vertical = Spacing.huge),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        LeafText(text = message, style = Leaf.type.body, color = Leaf.colors.ink, textAlign = TextAlign.Center)
        if (onRetry != null) {
            Spacer(Modifier.height(Spacing.l))
            LeafButton(
                text = "重试",
                onClick = onRetry,
                style = LeafButtonStyle.Outline,
                modifier = Modifier.heightIn(min = Spacing.touch),
            )
        }
    }
}

/** A small label, used for a book's format or a group. */
@Composable
fun Tag(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = Leaf.colors.riverSoft,
    inkColor: Color = Leaf.colors.riverInkSoft,
) {
    Box(
        modifier
            .clip(RoundedCornerShape(Radii.sm))
            .background(color)
            .padding(horizontal = 7.dp, vertical = 3.dp),
    ) {
        LeafText(text = text, style = Leaf.type.labelSmall, color = inkColor)
    }
}

/** An icon that does something, sized for a bar. */
@Composable
fun IconAction(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    LeafIconButton(
        icon = icon,
        contentDescription = contentDescription,
        onClick = onClick,
        modifier = modifier,
        enabled = enabled,
    )
}

/** A rule with a word in the middle of it. */
@Composable
fun LabelledDivider(label: String, modifier: Modifier = Modifier) {
    Row(
        modifier.fillMaxWidth().padding(horizontal = Spacing.l),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LeafDivider(Modifier.weight(1f))
        LeafText(
            text = label,
            style = Leaf.type.labelSmall,
            color = Leaf.colors.inkFaint,
            modifier = Modifier.padding(horizontal = Spacing.s),
        )
        LeafDivider(Modifier.weight(1f))
    }
}

/** Shows that something is loading without taking the whole screen. */
@Composable
fun LoadingRow(label: String, modifier: Modifier = Modifier) {
    Row(
        modifier.fillMaxWidth().padding(horizontal = Spacing.l, vertical = Spacing.l),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.m),
    ) {
        LeafSpinner(Modifier.size(18.dp), strokeWidth = 2.dp)
        LeafText(text = label, style = Leaf.type.bodySmall, color = Leaf.colors.inkMuted)
    }
}
