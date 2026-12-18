package io.leafbook.feature.reader

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import io.leafbook.core.ui.component.LeafButton
import io.leafbook.core.ui.component.LeafButtonStyle
import io.leafbook.core.ui.component.LeafChip
import io.leafbook.core.ui.component.LeafDialog
import io.leafbook.core.ui.component.LeafIconButton
import io.leafbook.core.ui.component.LeafPanel
import io.leafbook.core.ui.component.LeafSheet
import io.leafbook.core.ui.component.LeafSpinner
import io.leafbook.core.ui.component.LeafText
import io.leafbook.core.ui.component.LeafTextButton
import io.leafbook.core.ui.component.SheetBottomPadding
import io.leafbook.core.ui.component.SheetTitle
import io.leafbook.core.ui.theme.Leaf
import io.leafbook.core.ui.theme.Radii
import io.leafbook.core.ui.theme.Spacing

/**
 * The assistant, opened over the page with the passage the reader selected.
 *
 * The answer streams in, so the first words are readable while the rest is still being written.
 * If the settings ask for confirmation, a dialog names the server the text would go to before
 * anything leaves the device.
 */
@Composable
fun AiSheet(
    text: String,
    action: AiAction?,
    answer: String,
    loading: Boolean,
    error: String?,
    pendingConfirm: AiRequest?,
    confirmHost: String,
    onRun: (AiAction, String) -> Unit,
    onConfirm: () -> Unit,
    onCancelConfirm: () -> Unit,
    onCopy: (String) -> Unit,
    onStop: () -> Unit,
    onOpenSettings: (() -> Unit)?,
    onDismiss: () -> Unit,
) {
    val colors = Leaf.colors
    LeafSheet(visible = true, onDismissRequest = onDismiss) {
        SheetTitle("AI 助手") {
            if (loading) {
                LeafIconButton(Icons.Outlined.Stop, "停止", onStop)
            } else if (answer.isNotBlank()) {
                LeafIconButton(Icons.Outlined.ContentCopy, "复制", { onCopy(answer) })
            }
        }
        LeafPanel(
            modifier = Modifier.fillMaxWidth().padding(horizontal = Spacing.l),
            shape = RoundedCornerShape(Radii.md),
            container = colors.leafHigh,
            elevated = false,
        ) {
            LeafText(
                text = text,
                style = Leaf.type.bodySmall,
                color = colors.inkMuted,
                maxLines = 4,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                modifier = Modifier.padding(Spacing.m),
            )
        }
        Spacer(Modifier.height(Spacing.m))
        Row(
            Modifier.fillMaxWidth().padding(horizontal = Spacing.l),
            horizontalArrangement = Arrangement.spacedBy(Spacing.s),
        ) {
            LeafChip(label = "总结", selected = action == AiAction.SUMMARIZE, onClick = { onRun(AiAction.SUMMARIZE, "") })
            LeafChip(label = "讲解", selected = action == AiAction.EXPLAIN, onClick = { onRun(AiAction.EXPLAIN, "") })
            LeafChip(label = "译成中文", selected = action == AiAction.TRANSLATE, onClick = { onRun(AiAction.TRANSLATE, "Simplified Chinese") })
            LeafChip(label = "译成英文", selected = false, onClick = { onRun(AiAction.TRANSLATE, "English") })
        }
        Spacer(Modifier.height(Spacing.m))
        Box(
            Modifier
                .fillMaxWidth()
                .heightIn(min = 96.dp, max = 340.dp)
                .padding(horizontal = Spacing.l),
        ) {
            when {
                error != null -> Column {
                    LeafText(text = error, style = Leaf.type.body, color = colors.ember)
                    if (onOpenSettings != null && error.contains("设置")) {
                        Spacer(Modifier.height(Spacing.s))
                        LeafTextButton(text = "打开设置", onClick = onOpenSettings)
                    }
                }
                answer.isNotBlank() -> LeafText(
                    text = answer,
                    style = Leaf.type.excerpt,
                    color = colors.ink,
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                )
                loading -> Row(verticalAlignment = Alignment.CenterVertically) {
                    LeafSpinner(Modifier.size(18.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.size(Spacing.m))
                    LeafText(text = "正在想…", style = Leaf.type.body, color = colors.inkMuted)
                }
                else -> LeafText(
                    text = "选一段话，让助手总结、讲解或翻译。用哪个服务、发多少内容，都由你决定。",
                    style = Leaf.type.body,
                    color = colors.inkMuted,
                )
            }
        }
        if (loading && answer.isNotBlank()) {
            Row(
                Modifier.padding(horizontal = Spacing.l, vertical = Spacing.s),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                LeafSpinner(Modifier.size(14.dp), strokeWidth = 2.dp)
                Spacer(Modifier.size(Spacing.s))
                LeafText(text = "继续生成…", style = Leaf.type.labelSmall, color = colors.inkFaint)
            }
        }
        LeafText(
            text = "内容由你自己配置的 AI 服务生成，可能出错，请对照原文判断。",
            style = Leaf.type.labelSmall,
            color = colors.inkFaint,
            modifier = Modifier.padding(horizontal = Spacing.l, vertical = Spacing.s),
        )
        Spacer(Modifier.height(SheetBottomPadding))
    }

    LeafDialog(
        visible = pendingConfirm != null,
        onDismissRequest = onCancelConfirm,
        title = "发送选中的文字？",
        text = {
            LeafText(
                text = "这次请求会把选中的 ${pendingConfirm?.text?.length ?: 0} 个字发送到 ${confirmHost}。" +
                    "书里的其他内容不会被发送。可以在设置里关掉每次都确认。",
                style = Leaf.type.body,
                color = Leaf.colors.inkMuted,
            )
        },
        confirmLabel = "发送",
        onConfirm = onConfirm,
        dismissLabel = "取消",
        onDismiss = onCancelConfirm,
    )
}
