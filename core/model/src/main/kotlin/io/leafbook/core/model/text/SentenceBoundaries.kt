package io.leafbook.core.model.text

/**
 * Finds sentence boundaries in a chapter's text.
 *
 * Used by two things that must agree: the selection a long press makes, and the pieces a
 * text-to-speech engine reads out. Both want a whole sentence, not a fragment that starts in the
 * middle of a clause.
 */
object SentenceBoundaries {
    /** A sentence longer than this is cut around the caret; no sentence should take a minute to read. */
    const val MAX_LENGTH = 600

    private const val ENDERS = "。！？!?…‥；;"
    private const val CLOSERS = "”’」』）)】》〉\"'"
    private const val OPENERS = "“「『（(【《〈\"'"

    /**
     * The sentence containing character [offset], as a half-open range. Both ends are clamped to
     * the text; empty text gives an empty range.
     */
    fun around(text: String, offset: Int): IntRange {
        if (text.isEmpty()) return 0 until 0
        // A caret just past the last character belongs to the sentence that ends there.
        val position = offset.coerceIn(0, text.length).let { if (it == text.length) text.length - 1 else it }
        var start = position
        var end = position

        var index = position - 1
        while (index >= 0) {
            val ch = text[index]
            if (ch == '\n' || isEnd(text, index)) {
                start = index + 1
                break
            }
            index--
        }
        if (index < 0) start = 0

        while (start < text.length && (text[start] in CLOSERS || text[start] == ' ' || text[start] == '\t')) start++

        index = maxOf(position, start)
        var seenEnd = false
        while (index < text.length) {
            val ch = text[index]
            if (ch == '\n') {
                end = index
                seenEnd = true
                break
            }
            if (isEnd(text, index)) {
                end = index + 1
                while (end < text.length && text[end] in CLOSERS) end++
                seenEnd = true
                break
            }
            index++
        }
        if (!seenEnd) end = text.length

        if (end - start > MAX_LENGTH) {
            val half = MAX_LENGTH / 2
            start = (position - half).coerceAtLeast(start)
            end = (start + MAX_LENGTH).coerceAtMost(text.length)
        }
        while (start > 0 && text[start - 1] in OPENERS) start--

        return start until end
    }

    /**
     * The text split into sentences, in reading order. Whitespace-only pieces are left out, and
     * the pieces together cover every character that is not whitespace between them.
     */
    fun split(text: String): List<IntRange> {
        val result = ArrayList<IntRange>()
        var index = 0
        while (index < text.length) {
            while (index < text.length && text[index].isWhitespace()) index++
            if (index >= text.length) break
            val sentence = around(text, index)
            val end = sentence.last + 1
            if (end <= index) break
            if (text.substring(index, end).isNotBlank()) result += index until end
            index = end
        }
        return result
    }

    /**
     * Whether the character at [index] ends a sentence. A full stop only does when followed by
     * space or the end, so that `3.5`, `e.g.` and `www.example.com` stay whole.
     */
    private fun isEnd(text: String, index: Int): Boolean {
        val ch = text[index]
        if (ch in ENDERS) return true
        if (ch != '.') return false
        val next = text.getOrNull(index + 1) ?: return true
        return next.isWhitespace() || next in CLOSERS
    }
}
