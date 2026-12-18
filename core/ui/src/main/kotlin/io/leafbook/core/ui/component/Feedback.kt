package io.leafbook.core.ui.component

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.leafbook.core.ui.theme.Leaf
import io.leafbook.core.ui.theme.Radii
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** A message waiting to be shown. */
data class LeafSnackbar(val id: Int, val message: String)

/**
 * The little slip of paper that carries a message.
 *
 * Messages replace one another rather than queueing up: the newest one is the one that matters,
 * and it is the one that is on screen.
 */
class LeafSnackbarHostState {
    private val _current = MutableStateFlow<LeafSnackbar?>(null)
    val current: StateFlow<LeafSnackbar?> = _current.asStateFlow()
    private var counter = 0

    fun showSnackbar(message: String) {
        _current.value = LeafSnackbar(++counter, message)
    }

    fun dismiss(id: Int) {
        if (_current.value?.id == id) _current.value = null
    }
}

/** Shows the current message, and takes it away again after a while. */
@Composable
fun LeafSnackbarHost(
    state: LeafSnackbarHostState,
    modifier: Modifier = Modifier,
) {
    val current by state.current.collectAsStateWithLifecycle()
    // The last message is kept after it is dismissed, so that it has something to slide away with.
    val lastShown = remember { mutableStateOf<LeafSnackbar?>(null) }
    LaunchedEffect(current) {
        current?.let { lastShown.value = it }
    }
    LaunchedEffect(current?.id) {
        val message = current ?: return@LaunchedEffect
        delay(2800)
        state.dismiss(message.id)
    }
    androidx.compose.animation.AnimatedVisibility(
        visible = current != null,
        enter = slideInVertically { it } + fadeIn(),
        exit = slideOutVertically { it } + fadeOut(),
        modifier = modifier,
    ) {
        val message = current ?: lastShown.value
        if (message != null) {
            Box(
                Modifier
                    .padding(horizontal = 20.dp, vertical = 14.dp)
                    .clip(RoundedCornerShape(Radii.pill))
                    .background(Leaf.colors.ink)
                    .pressable { state.dismiss(message.id) }
                    .padding(horizontal = 18.dp, vertical = 11.dp),
                contentAlignment = Alignment.Center,
            ) {
                LeafText(text = message.message, style = Leaf.type.bodySmall, color = Leaf.colors.paper)
            }
        }
    }
}

/** A line of progress. */
@Composable
fun LeafProgressBar(
    progress: Float,
    modifier: Modifier = Modifier,
    color: Color = Leaf.colors.river,
    trackColor: Color = Leaf.colors.rule,
    height: Dp = 4.dp,
) {
    Canvas(modifier.size(width = Dp.Unspecified, height = height)) {
        val radius = size.height / 2f
        drawLine(
            color = trackColor,
            start = androidx.compose.ui.geometry.Offset(radius, radius),
            end = androidx.compose.ui.geometry.Offset(size.width - radius, radius),
            strokeWidth = size.height,
            cap = StrokeCap.Round,
        )
        val filled = (size.width * progress.coerceIn(0f, 1f)).coerceAtLeast(size.height)
        drawLine(
            color = color,
            start = androidx.compose.ui.geometry.Offset(radius, radius),
            end = androidx.compose.ui.geometry.Offset(filled, radius),
            strokeWidth = size.height,
            cap = StrokeCap.Round,
        )
    }
}

/** A circle of progress. */
@Composable
fun LeafProgressRing(
    progress: Float,
    modifier: Modifier = Modifier,
    size: Dp = 14.dp,
    strokeWidth: Dp = 2.dp,
    color: Color = Leaf.colors.river,
    trackColor: Color = Leaf.colors.rule,
) {
    Canvas(modifier.size(size)) {
        val stroke = Stroke(width = strokeWidth.toPx(), cap = StrokeCap.Round)
        drawArc(
            color = trackColor,
            startAngle = 0f,
            sweepAngle = 360f,
            useCenter = false,
            style = stroke,
        )
        drawArc(
            color = color,
            startAngle = -90f,
            sweepAngle = 360f * progress.coerceIn(0f, 1f),
            useCenter = false,
            style = stroke,
        )
    }
}

/** The mark of something that is still happening. */
@Composable
fun LeafSpinner(
    modifier: Modifier = Modifier,
    size: Dp = 18.dp,
    strokeWidth: Dp = 2.dp,
    color: Color = Leaf.colors.river,
) {
    val transition = rememberInfiniteTransition(label = "spinner")
    val angle by transition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(tween(900, easing = LinearEasing)),
        label = "spinnerAngle",
    )
    Canvas(modifier.size(size)) {
        drawArc(
            color = color,
            startAngle = angle,
            sweepAngle = 96f,
            useCenter = false,
            style = Stroke(width = strokeWidth.toPx(), cap = StrokeCap.Round),
        )
    }
}
