package io.leafbook.core.parser.util

import java.io.ByteArrayOutputStream

/**
 * Path arithmetic for resources inside a container (zip entries, relative links).
 *
 * EPUB hrefs are URLs: they are percent-encoded and relative to the file that contains them,
 * while zip entry names are plain decoded paths. Everything is normalised to a clean,
 * "/"-separated, decoded path so that one string identifies one resource.
 */
object ResourcePaths {
    /** Resolves [href] against the folder [baseDir] and drops any `#fragment` or `?query`. */
    fun resolve(baseDir: String?, href: String): String {
        val target = stripFragment(href).trim()
        if (target.isEmpty()) return ""
        val decoded = percentDecode(target)
        val combined = when {
            decoded.startsWith("/") -> decoded.removePrefix("/")
            baseDir.isNullOrBlank() -> decoded
            else -> baseDir.trimEnd('/') + "/" + decoded
        }
        return normalize(combined.replace('\\', '/'))
    }

    fun stripFragment(href: String): String = href.substringBefore('#').substringBefore('?')

    /** The `#fragment` of [href] without the hash, or null. */
    fun fragmentOf(href: String): String? = href.substringAfter('#', "").takeIf { it.isNotEmpty() }

    fun directoryOf(path: String): String = path.substringBeforeLast('/', "")

    fun fileNameOf(path: String): String = path.substringAfterLast('/')

    /** True for `http:`, `https:` and other absolute URLs, which never refer to a bundled resource. */
    fun isAbsoluteUrl(href: String): Boolean = href.contains("://") || href.startsWith("data:", ignoreCase = true)

    /** Collapses `.` and `..` segments; leading `..` segments that escape the root are dropped. */
    fun normalize(path: String): String {
        val segments = ArrayDeque<String>()
        for (segment in path.split('/')) {
            when (segment) {
                "", "." -> Unit
                ".." -> segments.removeLastOrNull()
                else -> segments.addLast(segment)
            }
        }
        return segments.joinToString("/")
    }

    /** Percent-decodes as UTF-8. `+` is left alone: hrefs use `%20` for spaces, not form encoding. */
    fun percentDecode(text: String): String {
        if (!text.contains('%')) return text
        val bytes = ByteArrayOutputStream(text.length)
        var i = 0
        while (i < text.length) {
            val c = text[i]
            if (c == '%' && i + 2 < text.length) {
                val value = hexValue(text[i + 1], text[i + 2])
                if (value >= 0) {
                    bytes.write(value)
                    i += 3
                    continue
                }
            }
            val cp = text.codePointAt(i)
            if (cp < 0x80) {
                bytes.write(cp)
            } else {
                val encoded = String(Character.toChars(cp)).toByteArray(Charsets.UTF_8)
                bytes.write(encoded, 0, encoded.size)
            }
            i += Character.charCount(cp)
        }
        return bytes.toByteArray().toString(Charsets.UTF_8)
    }

    private fun hexValue(high: Char, low: Char): Int {
        val h = Character.digit(high, 16)
        val l = Character.digit(low, 16)
        return if (h < 0 || l < 0) -1 else (h shl 4) or l
    }
}
