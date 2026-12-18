package io.leafbook.feature.reader.text

import android.graphics.Typeface
import androidx.compose.ui.text.font.FontFamily
import io.leafbook.core.model.FontIds
import java.io.File

/**
 * Turns the font chosen in the settings into something Compose can draw with.
 *
 * The built-in fonts are the system's own, which keeps the app small and means a book always
 * opens with a font that can draw it. Imported font files are loaded once and kept.
 */
object ReaderFonts {
    private val fileFamilies = HashMap<String, FontFamily?>()

    fun resolve(fontId: String): FontFamily = when (fontId) {
        FontIds.SANS -> FontFamily.SansSerif
        FontIds.MONO -> FontFamily.Monospace
        FontIds.SERIF -> FontFamily.Serif
        else -> {
            val id = FontIds.fileFontId(fontId) ?: return FontFamily.Serif
            fileFamilies.getOrPut(id) { loadFamily(id) } ?: FontFamily.Serif
        }
    }

    /** A file font that could not be loaded is remembered as null, so it is not opened again. */
    private fun loadFamily(id: String): FontFamily? = try {
        val file = File(id)
        if (!file.isFile) {
            null
        } else {
            FontFamily(Typeface.createFromFile(file))
        }
    } catch (e: Exception) {
        null
    }
}
