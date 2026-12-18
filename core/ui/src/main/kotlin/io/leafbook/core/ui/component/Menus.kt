package io.leafbook.core.ui.component

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import io.leafbook.core.ui.theme.Leaf
import io.leafbook.core.ui.theme.Radii
import io.leafbook.core.ui.theme.Spacing

/**
 * A menu that drops out of a button.
 *
 * It is a popup rather than a layer of the screen, so it can extend past the edge of its parent
 * and still be dismissed by tapping anywhere else.
 */
@Composable
fun LeafMenuAnchor(
    expanded: Boolean,
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    anchor: @Composable () -> Unit,
    menu: @Composable ColumnScope.() -> Unit,
) {
    var position by remember { mutableStateOf(Offset.Zero) }
    var size by remember { mutableStateOf(IntSize.Zero) }
    Box(
        modifier.onGloballyPositioned {
            position = it.positionInWindow()
            size = it.size
        },
    ) {
        anchor()
        if (expanded) {
            val shape = RoundedCornerShape(Radii.md)
            Popup(
                onDismissRequest = onDismissRequest,
                properties = PopupProperties(
                    focusable = true,
                    dismissOnBackPress = true,
                    dismissOnClickOutside = true,
                ),
                alignment = Alignment.TopStart,
                offset = IntOffset(position.x.toInt(), position.y.toInt() + size.height),
            ) {
                Column(
                    Modifier
                        .widthIn(min = 180.dp, max = 280.dp)
                        .shadow(
                            elevation = 16.dp,
                            shape = shape,
                            clip = false,
                            ambientColor = Leaf.colors.shadow,
                            spotColor = Leaf.colors.shadow,
                        )
                        .clip(shape)
                        .background(Leaf.colors.leaf)
                        .padding(vertical = 6.dp),
                    content = menu,
                )
            }
        }
    }
}

/** One line of a menu. */
@Composable
fun LeafMenuItem(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    leading: ImageVector? = null,
    trailing: (@Composable () -> Unit)? = null,
    selected: Boolean = false,
    destructive: Boolean = false,
) {
    val colors = Leaf.colors
    val ink = when {
        destructive -> colors.ember
        selected -> colors.river
        else -> colors.ink
    }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 44.dp)
            .pressable { onClick() }
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (leading != null) {
            LeafIcon(leading, contentDescription = null, tint = if (selected) colors.river else colors.inkFaint, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(Spacing.m))
        }
        LeafText(
            text = text,
            style = Leaf.type.body,
            color = ink,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (trailing != null) {
            Spacer(Modifier.width(Spacing.s))
            trailing()
        }
    }
}
