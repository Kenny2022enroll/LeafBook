package io.leafbook.core.ui.component

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.leafbook.core.ui.theme.Leaf
import io.leafbook.core.ui.theme.LeafPaper
import io.leafbook.core.ui.theme.Spacing
import io.leafbook.core.ui.theme.Widths

/**
 * The bar at the top of a screen.
 *
 * The name of the screen is set in the serif, at the size of a book's title rather than a
 * toolbar's, because this bar is the first thing a reader sees and it should read as a heading
 * and not as a row of buttons with a label in it.
 */
@Composable
fun LeafTopBar(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    navigationIcon: (@Composable () -> Unit)? = null,
    actions: (@Composable RowScope.() -> Unit)? = null,
    compact: Boolean = false,
) {
    val colors = Leaf.colors
    Column(
        modifier
            .fillMaxWidth()
            .background(colors.paper)
            .statusBarsPadding(),
    ) {
        // The bar's paper runs the whole width of the screen, but its contents keep their
        // own width: on a wide screen a title and its buttons belong to each other.
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            Row(
                Modifier
                    .widthIn(max = Widths.content)
                    .fillMaxWidth()
                    .padding(horizontal = Spacing.s, vertical = Spacing.s),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (navigationIcon != null) {
                    navigationIcon()
                    Spacer(Modifier.width(Spacing.xs))
                }
                Column(Modifier.weight(1f)) {
                    LeafText(
                        text = title,
                        style = if (compact) Leaf.type.title else Leaf.type.display,
                        color = colors.ink,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (!subtitle.isNullOrBlank()) {
                        LeafText(
                            text = subtitle,
                            style = Leaf.type.labelSmall,
                            color = colors.inkFaint,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                if (actions != null) actions()
            }
        }
        LeafDivider()
    }
}

/**
 * The frame of a screen: the bar above, the furniture below, and the page in between.
 *
 * The content is given the padding it needs so that it never sits under a bar, and the bars
 * measure themselves as they are placed, so nothing has to be told twice how tall they are.
 */
@Composable
fun LeafScaffold(
    modifier: Modifier = Modifier,
    topBar: @Composable () -> Unit = {},
    bottomBar: @Composable () -> Unit = {},
    floatingActionButton: @Composable () -> Unit = {},
    snackbarHost: @Composable () -> Unit = {},
    containerColor: Color = Leaf.colors.paper,
    content: @Composable (PaddingValues) -> Unit,
) {
    val density = LocalDensity.current
    var topHeight by remember { mutableStateOf(0.dp) }
    var bottomHeight by remember { mutableStateOf(0.dp) }
    LeafPaper(modifier = modifier.fillMaxSize(), container = containerColor) {
        Box(Modifier.fillMaxSize()) {
            content(PaddingValues(top = topHeight, bottom = bottomHeight))
        }
        Box(
            Modifier
                .align(Alignment.TopCenter)
                .onSizeChanged { topHeight = with(density) { it.height.toDp() } },
        ) { topBar() }
        Box(
            Modifier
                .align(Alignment.BottomCenter)
                .onSizeChanged { bottomHeight = with(density) { it.height.toDp() } },
        ) { bottomBar() }
        Box(
            Modifier
                .align(Alignment.BottomEnd)
                .padding(Spacing.l),
        ) { floatingActionButton() }
        Box(Modifier.align(Alignment.BottomCenter)) { snackbarHost() }
    }
}
