package io.leafbook.core.model

import kotlinx.serialization.Serializable

/** Identifiers of fonts that need no file. Imported fonts use [FILE_PREFIX] plus their id. */
object FontIds {
    const val SERIF = "system:serif"
    const val SANS = "system:sans"
    const val MONO = "system:mono"

    const val FILE_PREFIX = "file:"

    val builtIns: List<String> = listOf(SERIF, SANS, MONO)

    fun file(fontId: String): String = FILE_PREFIX + fontId

    fun isFileFont(id: String): Boolean = id.startsWith(FILE_PREFIX)

    fun fileFontId(id: String): String? = id.takeIf(::isFileFont)?.removePrefix(FILE_PREFIX)
}

/** An imported font file. Fonts are grouped into families by [familyName]; [weight]/[italic] select the face. */
@Serializable
data class FontInfo(
    val id: String,
    val displayName: String,
    val familyName: String = displayName,
    val filePath: String,
    val weight: Int = 400,
    val isItalic: Boolean = false,
    val isBuiltIn: Boolean = false,
)

@Serializable
enum class ReaderMode {
    PAGINATED,
    SCROLL,
}

@Serializable
enum class PageTransition {
    SLIDE,
    /** New page is revealed in place while the old one slides away, like a stack of sheets. */
    SHIFT,
    /** The incoming page covers the current one. */
    COVER,
    FADE,
    NONE,
}

/**
 * Reader typography and behaviour.
 *
 * Stored as JSON and shared through sync, so every field needs a default: older payloads simply
 * omit newer fields. Sizes are in dp and are deliberately *not* scaled by the system font size,
 * which keeps pagination predictable.
 */
@Serializable
data class ReaderConfig(
    val mode: ReaderMode = ReaderMode.PAGINATED,
    val fontId: String = FontIds.SERIF,
    val fontSize: Float = 18f,
    val lineHeight: Float = 1.65f,
    /** Extra tracking in em. */
    val letterSpacing: Float = 0.03f,
    /** Gap between paragraphs in em. */
    val paragraphSpacing: Float = 0.8f,
    /** First-line indent in em. */
    val firstLineIndent: Float = 2f,
    val bold: Boolean = false,
    val alignment: TextAlignment = TextAlignment.JUSTIFY,
    val marginHorizontal: Float = 20f,
    val marginTop: Float = 24f,
    val marginBottom: Float = 20f,
    val themeId: String = ReaderThemes.PAPER,
    val transition: PageTransition = PageTransition.SLIDE,
    val volumeKeyPaging: Boolean = true,
    val tapToTurnPage: Boolean = true,
    /**
     * How a sentence is picked out of the page.
     *
     * The usual way is to press and hold. A screen whose touch layer is faulty cannot report
     * a hold — every press arrives as a click — and there the sentence has to be asked for
     * with two taps instead.
     */
    val selectGesture: SelectGesture = SelectGesture.LONG_PRESS,
    /**
     * Whether the typography adapts to the screen and to the book.
     *
     * When it is on, the size of the type, the line spacing, the gap between paragraphs, the
     * first line indent and the margins are worked out from the width of the screen and from
     * the script of the book, and the reader only says how big the type should be. Turning it
     * off hands the numbers back to the reader; their own numbers are never thrown away.
     */
    val autoTypography: Boolean = true,
    val keepScreenOn: Boolean = true,
    val showStatusBar: Boolean = false,
    /** When true the reader dims the screen itself instead of touching the system brightness. */
    val useBrightnessFilter: Boolean = true,
    /** Screen filter opacity, `0f` (no dimming) .. `0.9f`. */
    val brightnessFilter: Float = 0f,
    /**
     * Whether the screen is an ink panel.
     *
     * `null` asks the device what it is; `true` and `false` say so. A panel that does not
     * name itself can still be told, which is the whole point of keeping this here.
     */
    val einkMode: Boolean? = null,
    /**
     * When these settings were last changed, in epoch milliseconds; the settings store maintains
     * it so that sync can tell which device's typography is newer.
     */
    val savedAt: Long = 0,
) {
    companion object {
        const val MIN_FONT_SIZE = 10f
        const val MAX_FONT_SIZE = 40f
        const val MIN_LINE_HEIGHT = 1.0f
        const val MAX_LINE_HEIGHT = 3.0f
        const val MAX_BRIGHTNESS_FILTER = 0.9f
    }
}
