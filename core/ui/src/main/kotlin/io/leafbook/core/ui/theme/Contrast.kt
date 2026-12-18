package io.leafbook.core.ui.theme

import androidx.compose.ui.graphics.Color
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/**
 * Contrast, measured the way WCAG measures it.
 *
 * The palette in this package is checked by a unit test, and the wallpaper accent is fitted with
 * the same arithmetic so that a colour picked from someone's home screen is still readable.
 */
object Contrast {

    /** The relative luminance of a colour, between 0 and 1. */
    fun luminance(color: Color): Float {
        fun channel(value: Float): Float {
            val c = value / 255f
            return if (c <= 0.03928f) c / 12.92f else ((c + 0.055f) / 1.055f).pow(2.4f)
        }
        return 0.2126f * channel(color.red * 255f) +
            0.7152f * channel(color.green * 255f) +
            0.0722f * channel(color.blue * 255f)
    }

    /** The contrast ratio between two colours, from 1 (identical) to 21 (black on white). */
    fun ratio(first: Color, second: Color): Float {
        val a = luminance(first)
        val b = luminance(second)
        val lighter = max(a, b)
        val darker = min(a, b)
        return (lighter + 0.05f) / (darker + 0.05f)
    }

    /**
     * Nudges [colour] until it stands out from [against] by at least [target].
     *
     * The colour is moved along its own lightness, never across hue, so a wallpaper's colour
     * keeps its character; only its depth is decided by this function.
     */
    fun fit(colour: Color, against: Color, target: Float, darker: Boolean): Color {
        if (ratio(colour, against) >= target) return colour
        val hsl = toHsl(colour)
        var lightness = hsl[2]
        repeat(64) {
            lightness = (lightness + if (darker) -0.02f else 0.02f).coerceIn(0f, 1f)
            val candidate = fromHsl(hsl[0], hsl[1], lightness)
            if (ratio(candidate, against) >= target) return candidate
        }
        return if (darker) Color.Black else Color.White
    }

    /** Hue, saturation and lightness of a colour, in the usual 0..1 form. */
    internal fun toHsl(colour: Color): FloatArray {
        val r = colour.red
        val g = colour.green
        val b = colour.blue
        val highest = maxOf(r, g, b)
        val lowest = minOf(r, g, b)
        val lightness = (highest + lowest) / 2f
        if (highest == lowest) return floatArrayOf(0f, 0f, lightness)
        val delta = highest - lowest
        val saturation = if (lightness > 0.5f) delta / (2f - highest - lowest) else delta / (highest + lowest)
        val hue = when (highest) {
            r -> ((g - b) / delta + if (g < b) 6f else 0f) / 6f
            g -> ((b - r) / delta + 2f) / 6f
            else -> ((r - g) / delta + 4f) / 6f
        }
        return floatArrayOf(hue, saturation, lightness)
    }

    /** The colour with the given hue, saturation and lightness. */
    internal fun fromHsl(hue: Float, saturation: Float, lightness: Float): Color {
        if (saturation <= 0f) return Color(lightness, lightness, lightness)
        val q = if (lightness < 0.5f) lightness * (1f + saturation) else lightness + saturation - lightness * saturation
        val p = 2f * lightness - q
        fun channel(t: Float): Float {
            var value = t
            if (value < 0f) value += 1f
            if (value > 1f) value -= 1f
            return when {
                value < 1f / 6f -> p + (q - p) * 6f * value
                value < 1f / 2f -> q
                value < 2f / 3f -> p + (q - p) * (2f / 3f - value) * 6f
                else -> p
            }
        }
        return Color(channel(hue + 1f / 3f), channel(hue), channel(hue - 1f / 3f))
    }
}
