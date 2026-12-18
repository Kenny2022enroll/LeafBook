package io.leafbook.core.common.text

/** Character-class helpers shared by the parsers, the search index and the paginator. */
object CharUtils {
    /** Characters that take no room in a line and are stripped from paragraph text. */
    fun isZeroWidth(c: Char): Boolean = when (c) {
        '\u200B', '\u200C', '\u200D', '\u2060', '\uFEFF', '\u00AD', '\u180E' -> true
        else -> false
    }

    /** Han characters, including extensions and compatibility forms. */
    fun isIdeograph(codePoint: Int): Boolean =
        codePoint in 0x3400..0x4DBF ||
            codePoint in 0x4E00..0x9FFF ||
            codePoint in 0xF900..0xFAFF ||
            codePoint in 0x20000..0x3FFFF

    /** Scripts written without spaces between words: Han, kana, Hangul and fullwidth forms. */
    fun isCjk(codePoint: Int): Boolean =
        codePoint in 0x2E80..0x9FFF ||
            codePoint in 0xAC00..0xD7AF ||
            codePoint in 0xF900..0xFAFF ||
            codePoint in 0xFF00..0xFFEF ||
            codePoint in 0x20000..0x3FFFF

    /** Marks that must not start a line, such as a Chinese full stop or closing quote. */
    fun isCjkClosingPunctuation(c: Char): Boolean = c in "，。、；：？！）】》」』〕〉”’·"

    /** Marks that must not end a line, such as an opening quote or bracket. */
    fun isCjkOpeningPunctuation(c: Char): Boolean = c in "（【《「『〔〈“‘"

    /** Whether the first strong (letter or digit) character of [text] belongs to a CJK script. */
    fun startsWithCjk(text: String): Boolean {
        var i = 0
        while (i < text.length) {
            val codePoint = text.codePointAt(i)
            if (Character.isLetterOrDigit(codePoint)) return isCjk(codePoint)
            i += Character.charCount(codePoint)
        }
        return false
    }
}
