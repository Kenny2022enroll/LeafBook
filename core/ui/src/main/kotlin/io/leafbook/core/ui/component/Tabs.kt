package io.leafbook.core.ui.component

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import io.leafbook.core.ui.theme.Leaf
import io.leafbook.core.ui.theme.LeafMotion

/**
 * Tabs, set as a running head with an underline.
 *
 * The underline belongs to the tab that is chosen and fades in under it, so the eye can travel
 * along the row and find where it is.
 */
@Composable
fun LeafTabs(
    items: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = Leaf.colors
    Row(modifier.fillMaxWidth()) {
        items.forEachIndexed { index, label ->
            val selected = index == selectedIndex
            val ink by animateColorAsState(
                targetValue = if (selected) colors.ink else colors.inkFaint,
                animationSpec = LeafMotion.standard(),
                label = "tabInk",
            )
            val underline by animateFloatAsState(
                targetValue = if (selected) 1f else 0f,
                animationSpec = LeafMotion.standard(),
                label = "tabUnderline",
            )
            Column(
                // Each tab takes an equal share of the row, so the whole width of it can be pressed.
                Modifier.weight(1f).pressable { onSelect(index) },
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Box(contentAlignment = Alignment.BottomCenter) {
                    LeafText(
                        text = label,
                        style = Leaf.type.body,
                        color = ink,
                        modifier = Modifier.padding(bottom = 9.dp),
                    )
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .height(2.dp)
                            .graphicsLayer { alpha = underline }
                            .background(colors.river),
                    )
                }
            }
        }
    }
}
