package io.leafbook.core.ui.component

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import io.leafbook.core.ui.theme.Leaf
import io.leafbook.core.ui.theme.Radii
import io.leafbook.core.ui.theme.Spacing

/** Asks before something that cannot be undone. The confirm button turns red for deletions. */
@Composable
fun ConfirmDialog(
    visible: Boolean,
    title: String,
    message: String,
    confirmLabel: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    dismissLabel: String = "取消",
    destructive: Boolean = false,
) {
    LeafDialog(
        visible = visible,
        onDismissRequest = onDismiss,
        title = title,
        text = {
            LeafText(text = message, style = Leaf.type.body, color = Leaf.colors.inkMuted)
        },
        confirmLabel = confirmLabel,
        onConfirm = {
            onDismiss()
            onConfirm()
        },
        dismissLabel = dismissLabel,
        confirmStyle = if (destructive) LeafButtonStyle.Danger else LeafButtonStyle.Filled,
    )
}

/** A dialog that asks for one line of text, such as a group name. */
@Composable
fun TextPromptDialog(
    visible: Boolean,
    title: String,
    initial: String,
    confirmLabel: String,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit,
    label: String,
    supporting: String? = null,
) {
    var value by remember(initial, visible) { mutableStateOf(initial) }
    LeafDialog(
        visible = visible,
        onDismissRequest = onDismiss,
        title = title,
        text = {
            Column {
                LeafTextField(
                    value = value,
                    onValueChange = { value = it.take(60) },
                    label = label,
                    singleLine = true,
                )
                if (supporting != null) {
                    Spacer(Modifier.height(Spacing.s))
                    LeafText(
                        text = supporting,
                        style = Leaf.type.bodySmall,
                        color = Leaf.colors.inkMuted,
                    )
                }
            }
        },
        confirmLabel = confirmLabel,
        onConfirm = {
            val trimmed = value.trim()
            if (trimmed.isNotEmpty()) {
                onDismiss()
                onConfirm(trimmed)
            }
        },
        dismissLabel = "取消",
    )
}

/** A sheet header with a title and, optionally, something on the right. */
@Composable
fun SheetTitle(title: String, modifier: Modifier = Modifier, trailing: (@Composable () -> Unit)? = null) {
    Row(
        modifier.fillMaxWidth().padding(horizontal = Spacing.l, vertical = Spacing.s),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LeafText(text = title, style = Leaf.type.title, color = Leaf.colors.ink, modifier = Modifier.weight(1f))
        trailing?.invoke()
    }
}

/** A full-width bar explaining a consequence, in a quiet colour. */
@Composable
fun NoticeBar(
    text: String,
    modifier: Modifier = Modifier,
    container: Color = Leaf.colors.riverSoft,
    inkColor: Color = Leaf.colors.riverInkSoft,
) {
    Column(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(Radii.sm))
            .background(container)
            .padding(horizontal = Spacing.m, vertical = Spacing.s),
    ) {
        LeafText(text = text, style = Leaf.type.bodySmall, color = inkColor)
    }
}

/** Padding used at the bottom of a sheet, so that content clears the gesture area. */
val SheetBottomPadding = 28.dp
