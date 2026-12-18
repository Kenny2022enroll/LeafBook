package io.leafbook.core.ui.component

import androidx.activity.compose.BackHandler
import androidx.compose.animation.fadeIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import io.leafbook.core.ui.theme.Leaf
import io.leafbook.core.ui.theme.LeafMotion
import io.leafbook.core.ui.theme.Radii
import io.leafbook.core.ui.theme.Spacing
import io.leafbook.core.ui.theme.Widths
import kotlin.math.roundToInt

/**
 * A leaf of paper resting on the desk.
 *
 * A card in LeafBook is not a floating rectangle with a drop shadow; it is a sheet of paper laid
 * on a desk. The shadow is warm and shallow, and the edge is a hairline rather than a boundary.
 */
@Composable
fun LeafPanel(
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(Radii.lg),
    container: Color = Leaf.colors.leaf,
    elevated: Boolean = true,
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = Leaf.colors
    Column(
        modifier
            .then(
                if (elevated) {
                    Modifier.shadow(
                        elevation = 6.dp,
                        shape = shape,
                        clip = false,
                        ambientColor = colors.shadow,
                        spotColor = colors.shadow,
                    )
                } else {
                    Modifier
                }
            )
            .clip(shape)
            .background(container),
        content = content,
    )
}

/** A hairline: one physical pixel, whatever the density of the screen. */
@Composable
fun LeafDivider(
    modifier: Modifier = Modifier,
    color: Color = Leaf.colors.rule,
) {
    Box(
        modifier.drawBehind {
            drawLine(
                color = color,
                start = Offset(0f, 0f),
                end = Offset(size.width, 0f),
                strokeWidth = 1f,
            )
        },
    )
}

/**
 * The sheet: a page that comes up over the book.
 *
 * It has a handle, because a sheet that can only be dismissed by tapping the dimness around it
 * is a sheet that gets stuck. Dragging the handle down closes it.
 */
@Composable
fun LeafSheet(
    visible: Boolean,
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = Leaf.colors
    var drag by remember { mutableFloatStateOf(0f) }
    BackHandler(enabled = visible) { onDismissRequest() }

    Box(modifier.fillMaxSize()) {
        AnimatedVisibility(
            visible = visible,
            enter = fadeIn(LeafMotion.standard()),
            exit = fadeOut(LeafMotion.standard()),
        ) {
            Box(
                Modifier
                    .fillMaxSize()
                    .background(colors.scrim)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = { onDismissRequest() },
                    ),
            )
        }
        AnimatedVisibility(
            visible = visible,
            enter = slideInVertically(animationSpec = LeafMotion.spring(damping = 0.9f, stiffness = 320f)) { it },
            exit = slideOutVertically(animationSpec = LeafMotion.spring(damping = 0.95f, stiffness = 380f)) { it },
            modifier = Modifier.align(Alignment.BottomCenter),
        ) {
            BoxWithConstraints(Modifier.fillMaxWidth(), contentAlignment = Alignment.BottomCenter) {
                val shape = RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp)
                Column(
                    Modifier
                        // A sheet stretched across a wide screen is a wall, not a sheet.
                        .widthIn(max = Widths.sheet)
                        .fillMaxWidth()
                        .heightIn(max = maxHeight * 0.92f)
                        .offset { IntOffset(0, drag.roundToInt()) }
                        .shadow(
                            elevation = 20.dp,
                            shape = shape,
                            clip = false,
                            ambientColor = colors.shadow,
                            spotColor = colors.shadow,
                        )
                        .clip(shape)
                        .background(colors.leaf)
                        .navigationBarsPadding(),
                ) {
                    Box(
                        Modifier
                            .align(Alignment.CenterHorizontally)
                            .padding(top = 10.dp)
                            .size(width = 38.dp, height = 4.dp)
                            .clip(CircleShape)
                            .background(colors.rule)
                            .pointerInput(visible) {
                                if (!visible) return@pointerInput
                                detectVerticalDragGestures(
                                    onDragEnd = {
                                        if (drag > 140f) onDismissRequest()
                                        drag = 0f
                                    },
                                    onVerticalDrag = { change, amount ->
                                        if (amount > 0f) {
                                            change.consume()
                                            drag = (drag + amount).coerceAtLeast(0f)
                                        }
                                    },
                                )
                            },
                    )
                    content()
                }
            }
        }
    }
}

/**
 * A dialog: a small card that arrives in the middle of the page.
 *
 * It grows a little as it comes, so it reads as something being placed in front of the reader
 * rather than as a rectangle that was always there.
 */
@Composable
fun LeafDialog(
    visible: Boolean,
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    title: String? = null,
    text: (@Composable () -> Unit)? = null,
    confirmLabel: String? = null,
    onConfirm: (() -> Unit)? = null,
    dismissLabel: String? = null,
    onDismiss: (() -> Unit)? = null,
    confirmStyle: LeafButtonStyle = LeafButtonStyle.Filled,
    extra: (@Composable () -> Unit)? = null,
) {
    val colors = Leaf.colors
    BackHandler(enabled = visible) { onDismissRequest() }
    Box(modifier.fillMaxSize()) {
        AnimatedVisibility(
            visible = visible,
            enter = fadeIn(LeafMotion.standard()),
            exit = fadeOut(LeafMotion.standard()),
        ) {
            Box(
                Modifier
                    .fillMaxSize()
                    .background(colors.scrim)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = { onDismissRequest() },
                    ),
            )
        }
        AnimatedVisibility(
            visible = visible,
            enter = scaleIn(initialScale = 0.94f, animationSpec = LeafMotion.spring(damping = 0.78f, stiffness = 420f)) +
                fadeIn(LeafMotion.standard()),
            exit = scaleOut(targetScale = 0.97f, animationSpec = LeafMotion.standard()) + fadeOut(LeafMotion.standard()),
            modifier = Modifier.align(Alignment.Center),
        ) {
            val shape = RoundedCornerShape(Radii.xl)
            Column(
                Modifier
                    .padding(horizontal = 28.dp)
                    .widthIn(max = 340.dp)
                    .shadow(
                        elevation = 24.dp,
                        shape = shape,
                        clip = false,
                        ambientColor = colors.shadow,
                        spotColor = colors.shadow,
                    )
                    .clip(shape)
                    .background(colors.leaf)
                    // The card swallows touches so that they do not reach the dimness behind it.
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = {},
                    )
                    .padding(22.dp),
            ) {
                if (title != null) {
                    LeafText(text = title, style = Leaf.type.title, color = colors.ink)
                    Spacer(Modifier.height(Spacing.m))
                }
                if (text != null) {
                    text()
                    Spacer(Modifier.height(Spacing.l))
                }
                if (extra != null) {
                    extra()
                    Spacer(Modifier.height(Spacing.l))
                }
                Row(horizontalArrangement = androidx.compose.foundation.layout.Arrangement.End) {
                    if (dismissLabel != null) {
                        LeafTextButton(text = dismissLabel, onClick = onDismiss ?: onDismissRequest)
                        Spacer(Modifier.width(Spacing.s))
                    }
                    if (confirmLabel != null && onConfirm != null) {
                        LeafButton(text = confirmLabel, onClick = onConfirm, style = confirmStyle)
                    }
                }
            }
        }
    }
}
