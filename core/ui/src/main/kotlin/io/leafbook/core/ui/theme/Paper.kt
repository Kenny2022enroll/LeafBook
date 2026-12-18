package io.leafbook.core.ui.theme

import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.ImageShader
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import kotlin.random.Random

/**
 * The grain of the paper.
 *
 * A flat fill looks like a slide; a sheet of paper has a texture. The grain is a 64-pixel tile
 * of noise, drawn once and repeated by the shader, so the cost of the texture is one small
 * bitmap and one fill — the same as painting a colour. The tile is generated from a fixed seed,
 * so the paper looks the same every time the app starts.
 */
private const val TILE = 64

private fun grainTile(): ImageBitmap {
    val random = Random(20240117)
    val pixels = IntArray(TILE * TILE)
    for (index in pixels.indices) {
        // Most specks are dark, a few are light: the light ones read as fibres in the pulp.
        val light = random.nextInt(0, 100) < 16
        val alpha = random.nextInt(2, 22)
        val value = if (light) 255 else 0
        pixels[index] = (alpha shl 24) or (value shl 16) or (value shl 8) or value
    }
    val bitmap = Bitmap.createBitmap(TILE, TILE, Bitmap.Config.ARGB_8888)
    bitmap.setPixels(pixels, 0, TILE, 0, 0, TILE, TILE)
    return bitmap.asImageBitmap()
}

/** The paper texture, or null on a device that will not give us a bitmap. */
@Composable
fun rememberPaperGrain(): ShaderBrush? = remember {
    runCatching { ShaderBrush(ImageShader(grainTile(), TileMode.Repeated, TileMode.Repeated)) }.getOrNull()
}

/**
 * The desk the book lies on: the paper colour, with the grain of real paper over it.
 *
 * Screens that are not the reader itself use this; the reader paints its own paper, which is
 * the reader's to choose.
 */
@Composable
fun LeafPaper(
    modifier: Modifier = Modifier,
    container: Color = Leaf.colors.paper,
    content: @Composable BoxScope.() -> Unit,
) {
    val grain = rememberPaperGrain()
    // Light paper takes a stronger grain; on a dark sheet the same speckle would read as noise.
    val strength = if (Contrast.luminance(container) < 0.2f) 0.28f else 0.55f
    Box(
        modifier = modifier
            .background(container)
            .drawBehind {
                if (grain != null) drawRect(brush = grain, alpha = strength)
            },
        content = content,
    )
}
