package io.leafbook.core.ui.component

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.leafbook.core.ui.theme.Leaf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * A book cover, or a designed stand-in when the file has none.
 *
 * A cover is a printed object, so it carries a hairline edge and a shadow of its own rather
 * than floating on the paper. Covers are decoded at the size they are shown at and kept in a
 * small cache, so a shelf of two hundred books does not hold two hundred full-size bitmaps.
 */
@Composable
fun BookCover(
    title: String,
    author: String,
    coverPath: String?,
    modifier: Modifier = Modifier,
    cornerRadius: Dp = 6.dp,
    showText: Boolean = true,
    /** Draw the fold of the book along its spine, the way a book on a shelf shows it. */
    spine: Boolean = false,
    /** Show the fore-edge of the pages on the right of the cover. */
    pages: Boolean = false,
    /** Write the title on a library label at the foot of a printed cover. */
    label: Boolean = false,
    /** How tall the library label is; a small book gets a small label. */
    labelHeight: Dp = 42.dp,
) {
    val shape = RoundedCornerShape(cornerRadius)
    Box(
        modifier
            .clip(shape)
            .background(placeholderBrush(title))
            .border(1.dp, Leaf.colors.rule.copy(alpha = 0.6f), shape),
    ) {
        val bitmap = rememberCoverBitmap(coverPath)
        if (bitmap != null) {
            Image(
                bitmap = bitmap,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
            if (label) CoverLabel(title = title, height = labelHeight)
        } else if (showText) {
            CoverInscription(title = title, author = author, modifier = Modifier.fillMaxSize())
        }
        if (spine) BookSpine()
        if (pages) BookPages()
    }
}

/**
 * The fold of the book along its spine.
 *
 * A narrow strip of the binding, a little darker than the cover, with the light catching its
 * edge. It is the smallest thing that turns a printed rectangle into a book.
 */
@Composable
private fun BookSpine() {
    Box(
        Modifier
            .fillMaxHeight()
            .width(5.dp)
            .background(Brush.horizontalGradient(listOf(Color.Black.copy(alpha = 0.26f), Color.Transparent))),
    ) {
        Box(Modifier.fillMaxHeight().width(1.dp).background(Color.White.copy(alpha = 0.14f)))
    }
}

/**
 * The fore-edge of the pages.
 *
 * A book seen from the front shows the block of paper down one side. It is a few millimetres
 * of cream, and it is the detail that tells the eye this is a book and not a picture of one.
 */
@Composable
private fun BoxScope.BookPages() {
    Box(
        Modifier
            .align(Alignment.CenterEnd)
            .fillMaxHeight()
            .width(3.dp)
            .background(
                Brush.horizontalGradient(
                    listOf(Color.Transparent, Color(0xFFF6F1E7).copy(alpha = 0.72f)),
                ),
            ),
    )
}

/**
 * The library label at the foot of a printed cover.
 *
 * A shelf needs names on it, and a cover is no place to read one: the label is the strip of
 * paper a library tapes on, and it carries the title in the same small hand as the shelf does.
 */
@Composable
private fun BoxScope.CoverLabel(title: String, height: Dp) {
    Box(
        Modifier
            .align(Alignment.BottomStart)
            .fillMaxWidth()
            .height(height)
            .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.62f)))),
    ) {
        androidx.compose.foundation.text.BasicText(
            text = title,
            style = androidx.compose.ui.text.TextStyle(
                color = Color.White.copy(alpha = 0.95f),
                fontSize = 12.sp,
                lineHeight = 16.sp,
                fontWeight = FontWeight.Medium,
            ),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .align(Alignment.BottomStart)
                .padding(start = 8.dp, end = 8.dp, bottom = 6.dp),
        )
    }
}

@Composable
private fun CoverInscription(title: String, author: String, modifier: Modifier = Modifier) {
    Box(modifier.padding(horizontal = 10.dp, vertical = 12.dp)) {
        androidx.compose.foundation.text.BasicText(
            text = title,
            style = androidx.compose.ui.text.TextStyle(
                color = Color.White.copy(alpha = 0.94f),
                fontFamily = FontFamily.Serif,
                fontWeight = FontWeight.Medium,
                fontSize = 15.sp,
                lineHeight = 21.sp,
            ),
            maxLines = 4,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.align(Alignment.TopStart),
        )
        if (author.isNotBlank()) {
            androidx.compose.foundation.text.BasicText(
                text = author,
                style = androidx.compose.ui.text.TextStyle(
                    color = Color.White.copy(alpha = 0.72f),
                    fontSize = 10.sp,
                    textAlign = TextAlign.Start,
                ),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.align(Alignment.BottomStart).padding(bottom = 6.dp),
            )
        }
    }
}

/**
 * The stand-in cover: a cloth-like gradient whose colours come from the title, so the same book
 * always looks the same. Two neighbouring hues keep it from looking like an accident.
 */
private fun placeholderBrush(title: String): Brush {
    val hash = title.fold(0x811C9DC5.toInt()) { acc, ch -> (acc xor ch.code) * 0x01000193 }
    val hue = ((hash ushr 8) % 360 + 360) % 360
    val top = hsl(hue.toFloat(), 0.34f, 0.34f)
    val bottom = hsl(((hue + 28) % 360).toFloat(), 0.38f, 0.22f)
    return Brush.verticalGradient(listOf(top, bottom))
}

private fun hsl(hue: Float, saturation: Float, lightness: Float): Color {
    val c = (1 - kotlin.math.abs(2 * lightness - 1)) * saturation
    val x = c * (1 - kotlin.math.abs((hue / 60f) % 2 - 1))
    val m = lightness - c / 2
    val (r, g, b) = when {
        hue < 60 -> Triple(c, x, 0f)
        hue < 120 -> Triple(x, c, 0f)
        hue < 180 -> Triple(0f, c, x)
        hue < 240 -> Triple(0f, x, c)
        hue < 300 -> Triple(x, 0f, c)
        else -> Triple(c, 0f, x)
    }
    return Color(r + m, g + m, b + m)
}

/** Decodes [path] off the main thread; returns null for a missing or unreadable image. */
@Composable
fun rememberCoverBitmap(path: String?): ImageBitmap? {
    if (path.isNullOrBlank()) return null
    val cached = CoverCache.get(path)
    if (cached != null) return cached
    val state by produceState<ImageBitmap?>(initialValue = null, key1 = path) {
        value = withContext(Dispatchers.IO) { CoverCache.load(path) }
    }
    return state
}

/**
 * A few covers' worth of pixels, shared by the shelf, the reader and the search results.
 *
 * The budget is counted in bytes rather than in covers: a shelf of small covers and a shelf of
 * large ones should both fit, and a fixed number of entries would either waste memory on the
 * first or throw away the second.
 */
internal object CoverCache {
    /** How much memory the covers may take at once. */
    private const val MAX_BYTES = 24 * 1024 * 1024
    private const val TARGET_PIXELS = 512

    private val cache = object : android.util.LruCache<String, ImageBitmap>(MAX_BYTES) {
        override fun sizeOf(key: String, value: ImageBitmap): Int = value.width * value.height * 4
    }

    fun get(path: String): ImageBitmap? = cache.get(path)

    fun load(path: String): ImageBitmap? {
        cache.get(path)?.let { return it }
        val file = File(path)
        if (!file.isFile) return null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        val sample = sampleSize(bounds.outWidth, bounds.outHeight)
        val options = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = android.graphics.Bitmap.Config.RGB_565
        }
        val bitmap = BitmapFactory.decodeFile(path, options) ?: return null
        val image = bitmap.asImageBitmap()
        cache.put(path, image)
        return image
    }

    /** The smallest power-of-two sample that brings both sides under the target. */
    internal fun sampleSize(width: Int, height: Int): Int {
        var sample = 1
        var w = width
        var h = height
        while (w / 2 >= TARGET_PIXELS && h / 2 >= TARGET_PIXELS) {
            w /= 2
            h /= 2
            sample *= 2
        }
        return sample
    }
}
