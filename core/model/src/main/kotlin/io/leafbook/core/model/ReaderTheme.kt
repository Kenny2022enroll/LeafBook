package io.leafbook.core.model

import kotlinx.serialization.Serializable

/**
 * A reading colour scheme.
 *
 * Colours are ARGB `Long`s so the scheme serializes trivially. [ReaderThemes] holds the built-ins;
 * user-defined themes are stored as extra instances with [isBuiltIn] = false.
 */
@Serializable
data class ReaderTheme(
    val id: String,
    val background: Long,
    val text: Long,
    /** Chapter headers, page numbers and other furniture. */
    val secondaryText: Long,
    val isDark: Boolean = false,
    val isBuiltIn: Boolean = true,
) {
    val needsLightStatusBar: Boolean get() = !isDark
}

object ReaderThemes {
    const val PAPER = "paper"
    const val SEPIA = "sepia"
    const val EYE_GREEN = "eye-green"
    const val NIGHT = "night"
    const val SOFT_BLUE = "soft-blue"

    val builtIns: List<ReaderTheme> = listOf(
        ReaderTheme(PAPER, background = 0xFFFFFFFF, text = 0xFF1C1B1A, secondaryText = 0xFF8E8B87),
        ReaderTheme(SEPIA, background = 0xFFF3E7D0, text = 0xFF463A2B, secondaryText = 0xFFA08E72),
        ReaderTheme(EYE_GREEN, background = 0xFFCDE3CB, text = 0xFF23331F, secondaryText = 0xFF6E8A6B),
        ReaderTheme(SOFT_BLUE, background = 0xFFDCE7F2, text = 0xFF23303D, secondaryText = 0xFF7C8E9E),
        ReaderTheme(NIGHT, background = 0xFF0B0B0D, text = 0xFFB9B9BD, secondaryText = 0xFF65656C, isDark = true),
    )

    fun byId(id: String): ReaderTheme? = builtIns.firstOrNull { it.id == id }
}
