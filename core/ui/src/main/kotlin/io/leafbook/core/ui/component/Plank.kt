package io.leafbook.core.ui.component

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.leafbook.core.ui.theme.Leaf

/** A colour a little darker than this one, for the underside of a plank. */
private fun Color.darken(factor: Float): Color =
    Color(red = red * factor, green = green * factor, blue = blue * factor, alpha = alpha)

/**
 * The plank the books stand on, drawn behind what it is given.
 *
 * The plank is the one thing on a shelf that is the same size everywhere: light along its front
 * edge, wood below, and a shadow thrown on the wall under it. It is drawn in the bottom [height]
 * of the area, with [shade] of wall beneath.
 */
@Composable
fun Modifier.shelfPlank(height: Dp = 9.dp, shade: Dp = 6.dp): Modifier {
    val colors = Leaf.colors
    val underside = colors.board.darken(0.84f)
    return drawBehind {
        val plankTop = size.height - height.toPx() - shade.toPx()
        val plankBottom = plankTop + height.toPx()
        // The wall, in the shadow the plank throws down onto it.
        drawRect(
            brush = Brush.verticalGradient(
                listOf(colors.shadow.copy(alpha = 0.30f), Color.Transparent),
                startY = plankBottom,
                endY = size.height,
            ),
            topLeft = Offset(0f, plankBottom),
            size = Size(size.width, shade.toPx()),
        )
        // The plank: light along its front edge, wood below.
        drawRect(
            brush = Brush.verticalGradient(
                0f to colors.boardEdge,
                0.4f to colors.board,
                1f to underside,
                startY = plankTop,
                endY = plankBottom,
            ),
            topLeft = Offset(0f, plankTop),
            size = Size(size.width, height.toPx()),
        )
    }
}
