package io.leafbook.core.ui.component

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import io.leafbook.core.ui.theme.Leaf
import kotlin.math.roundToInt

/**
 * The slider.
 *
 * A line, a filled part and a thumb that is a small piece of paper resting on the line. The
 * thumb grows a little while it is held, which is the only way a finger can tell that the value
 * is being changed rather than merely being set.
 */
@Composable
fun LeafSlider(
    value: Float,
    onValueChange: (Float) -> Unit,
    valueRange: ClosedFloatingPointRange<Float>,
    modifier: Modifier = Modifier,
    steps: Int = 0,
    enabled: Boolean = true,
    onValueChangeFinished: (() -> Unit)? = null,
) {
    val colors = Leaf.colors
    val thumbSize = 22.dp
    val trackHeight = 4.dp
    val density = LocalDensity.current
    val thumbPx = with(density) { thumbSize.toPx() }
    val trackPx = with(density) { trackHeight.toPx() }
    var widthPx by remember { mutableFloatStateOf(0f) }
    var dragging by remember { mutableStateOf(false) }

    val span = (valueRange.endInclusive - valueRange.start).takeIf { it > 0f } ?: 1f
    val fraction = ((value - valueRange.start) / span).coerceIn(0f, 1f)

    val update: (Float) -> Unit = { x ->
        val usable = widthPx - thumbPx * 2f
        if (usable > 0f) {
            val raw = valueRange.start + ((x - thumbPx) / usable).coerceIn(0f, 1f) * span
            onValueChange(
                if (steps > 0) {
                    val step = span / (steps + 1)
                    val index = kotlin.math.round((raw - valueRange.start) / step).coerceIn(0f, steps.toFloat())
                    valueRange.start + index * step
                } else {
                    raw
                }
            )
        }
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(thumbSize)
            .onSizeChanged { widthPx = it.width.toFloat() }
            .semantics {
                progressBarRangeInfo = ProgressBarRangeInfo(value, valueRange, steps)
                if (enabled) {
                    setProgress { target ->
                        onValueChange(target.coerceIn(valueRange.start, valueRange.endInclusive))
                        true
                    }
                }
            }
            .pointerInput(enabled, valueRange, steps, widthPx) {
                if (!enabled) return@pointerInput
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    dragging = true
                    update(down.position.x)
                    do {
                        val event = awaitPointerEvent()
                        event.changes.forEach { change -> if (change.pressed) update(change.position.x) }
                    } while (event.changes.any { it.pressed })
                    dragging = false
                    onValueChangeFinished?.invoke()
                }
            },
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val centre = size.height / 2f
            val left = thumbPx
            val right = size.width - thumbPx
            drawLine(
                color = colors.rule,
                start = Offset(left, centre),
                end = Offset(right, centre),
                strokeWidth = trackPx,
                cap = StrokeCap.Round,
            )
            drawLine(
                color = colors.river,
                start = Offset(left, centre),
                end = Offset(left + (right - left) * fraction, centre),
                strokeWidth = trackPx,
                cap = StrokeCap.Round,
            )
            if (steps in 2..12) {
                val count = steps + 1
                for (index in 0..count) {
                    val x = left + (right - left) * (index.toFloat() / count)
                    drawCircle(
                        color = colors.inkFaint.copy(alpha = 0.55f),
                        radius = with(density) { 1.5.dp.toPx() },
                        center = Offset(x, centre),
                    )
                }
            }
        }
        val centreX = thumbPx + (widthPx - thumbPx * 2f) * fraction
        Box(
            Modifier
                .offset { IntOffset((centreX - thumbPx).roundToInt(), 0) }
                .size(thumbSize)
                .graphicsLayer {
                    val scale = if (dragging) 1.12f else 1f
                    scaleX = scale
                    scaleY = scale
                }
                .shadow(3.dp, CircleShape, ambientColor = colors.shadow, spotColor = colors.shadow)
                .clip(CircleShape)
                .background(colors.leaf)
                .border(2.dp, colors.river, CircleShape),
        )
    }
}
