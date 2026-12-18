package io.leafbook.core.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import io.leafbook.core.model.ReaderTheme

/** Which light the interface is painted for: the system's own, or one chosen for it. */
enum class ThemeMode {
    SYSTEM,
    LIGHT,
    DARK,
}

/**
 * The colours and the type of the interface.
 *
 * There is no Material theme here on purpose. The screens are painted with LeafBook's own
 * vocabulary — paper, leaf, ink, river — so that the app looks like a reading app and not like
 * a template that happens to contain one.
 */
val LocalLeafBookColors = staticCompositionLocalOf { LeafBookLightColors }
val LocalLeafBookType = staticCompositionLocalOf { LeafBookTypeScale }

/** The palette and the type scale, read the way a screen needs them. */
object Leaf {
    val colors: LeafBookColors
        @Composable @ReadOnlyComposable get() = LocalLeafBookColors.current

    val type: LeafBookType
        @Composable @ReadOnlyComposable get() = LocalLeafBookType.current
}

/**
 * Sets the interface's colours and type for the whole app.
 *
 * The accent follows the season. The paper and the ink stay the app's own through the whole
 * year, because they are what the reader looks at for hours at a time.
 */
@Composable
fun LeafBookTheme(
    themeMode: ThemeMode = ThemeMode.SYSTEM,
    season: Season = Seasons.today(),
    content: @Composable () -> Unit,
) {
    val dark = when (themeMode) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }
    val base = if (dark) LeafBookDarkColors else LeafBookLightColors
    val colors = remember(base, season, dark) { base.withSeason(season, dark) }

    CompositionLocalProvider(
        LocalLeafBookColors provides colors,
        LocalLeafBookType provides LeafBookTypeScale,
        content = content,
    )
}

/**
 * Replaces the accent with the one of [season], fitted so that it stays readable.
 *
 * The shelf's plank takes a little of the season too: it is wood in every season, but wood
 * under a different light.
 */
internal fun LeafBookColors.withSeason(season: Season, dark: Boolean): LeafBookColors {
    val accent = Seasons.accent(season, dark)
    // At night, the writing on the accent takes a little of the season as well.
    val onAccent = if (dark) blend(paper, accent, 0.20f) else Color.White
    val river = Contrast.fit(accent, onAccent, 4.5f, darker = !dark)
    val riverSoft = blend(paper, river, if (dark) 0.24f else 0.20f)
    return copy(
        river = river,
        riverInk = onAccent,
        riverSoft = riverSoft,
        riverInkSoft = Contrast.fit(river, riverSoft, 4.5f, darker = !dark),
        board = blend(board, river, if (dark) 0.30f else 0.22f),
        boardEdge = blend(boardEdge, river, if (dark) 0.22f else 0.14f),
    )
}

/** Mixes [over] into [under] by [amount]; the result is opaque. */
internal fun blend(under: Color, over: Color, amount: Float): Color = Color(
    red = under.red + (over.red - under.red) * amount,
    green = under.green + (over.green - under.green) * amount,
    blue = under.blue + (over.blue - under.blue) * amount,
    alpha = 1f,
)

/** The colours of a reading theme, ready for drawing. */
@androidx.compose.runtime.Immutable
data class ReaderPalette(
    val background: Color,
    val text: Color,
    val secondaryText: Color,
    val isDark: Boolean,
    /**
     * The colour of links and of anything else that is not body text.
     *
     * It is fitted to the paper of this theme, so that a link on a night page is a light teal and
     * a link on a day page is a deep one - both readable, both clearly not the text itself.
     */
    val accent: Color = if (isDark) Color(0xFF7FC9B9) else Color(0xFF2F6F68),
) {
    /** A translucent version of the secondary colour, for rules and page numbers. */
    val faintSecondary: Color get() = secondaryText.copy(alpha = 0.55f)

    /** The accent as a band behind text: the colour of a live selection. */
    val accentSoft: Color get() = accent.copy(alpha = 0.26f)

    /**
     * The same band as one flat shade.
     *
     * An ink panel has no transparency: a translucent band is dithered into a field of dots,
     * which is slow to draw and noisy to read. Flattened against the paper, the panel has one
     * shade to show, and it shows it cleanly.
     */
    val accentSoftFlat: Color get() = blend(background, accent, 0.26f)

    /**
     * A mark's colour as one flat shade on this paper, for a panel that cannot blend.
     */
    fun flatMark(colour: Color, alpha: Float): Color = blend(background, colour, alpha)
}

fun ReaderTheme.toPalette(): ReaderPalette {
    val background = Color(background)
    val base = if (isDark) Color(0xFF7FC9B9) else Color(0xFF2F6F68)
    return ReaderPalette(
        background = background,
        text = Color(text),
        secondaryText = Color(secondaryText),
        isDark = isDark,
        accent = Contrast.fit(base, background, 4.5f, darker = !isDark),
    )
}
