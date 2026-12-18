package io.leafbook.core.parser.html

import io.leafbook.core.model.TextAlignment
import io.leafbook.core.parser.xml.XmlElement
import kotlin.math.roundToInt

/**
 * Enough of CSS to recover what an author intended for *reflowable* text: alignment, first-line
 * indent, emphasis, relative font size and whether an element is hidden or monospaced.
 *
 * E-book stylesheets are written for a fixed page and are ignored for the most part, because the
 * reader re-lays the text out. What matters is intent that bare tag names do not express, such as
 * `<p class="chapter-title">` or `<div class="centered">`. The parser is therefore tolerant: it
 * never fails, and rules it cannot make sense of are dropped.
 */
class CssStylesheet private constructor(
    /** Rules sorted by specificity; equally specific rules keep source order. */
    rules: List<Rule>,
) {
    private class Compound(val tag: String?, val classes: Set<String>, val id: String?) {
        fun matches(element: XmlElement, classes: Set<String>): Boolean {
            if (tag != null && !tag.equals(element.name, ignoreCase = true)) return false
            if (!classes.containsAll(this.classes)) return false
            if (id != null && id != element.attr("id")) return false
            return true
        }
    }

    private class Selector(val chain: List<Compound>) {
        val last: Compound = chain.last()

        /** Packed `(ids, classes, tags)`; larger is more specific. */
        val specificity: Long =
            chain.count { it.id != null } * 1_000_000L + chain.sumOf { it.classes.size } * 1_000L + chain.count { it.tag != null }

        /** The last compound must match the element itself; the others any ancestors, in order. */
        fun matches(element: XmlElement, classes: Set<String>): Boolean {
            var node: XmlElement? = element
            for (index in chain.lastIndex downTo 0) {
                val current = node ?: return false
                if (!chain[index].matches(current, if (current === element) classes else lowerCaseClasses(current))) return false
                node = current.parent
            }
            return true
        }

        private fun lowerCaseClasses(element: XmlElement): Set<String> = element.classes().mapTo(HashSet()) { it.lowercase() }
    }

    private class Rule(val selectors: List<Selector>, val declarations: Map<String, String>)

    private class Candidate(val selector: Selector, val declarations: Map<String, String>)

    private val ruleCount = rules.size

    // Selectors whose last compound names a tag can only ever match elements with that tag.
    private val universal = ArrayList<Candidate>()
    private val byTag = HashMap<String, MutableList<Candidate>>()

    init {
        for (rule in rules) {
            for (selector in rule.selectors) {
                val candidate = Candidate(selector, rule.declarations)
                val tag = selector.last.tag
                if (tag == null) universal += candidate else byTag.getOrPut(tag) { ArrayList() } += candidate
            }
        }
        // Sorting here keeps every lookup allocation-free: the two candidate lists are merged
        // in specificity order on the fly, which preserves the cascade across both.
        val bySpecificity = compareBy<Candidate> { it.selector.specificity }
        universal.sortWith(bySpecificity)
        byTag.values.forEach { it.sortWith(bySpecificity) }
    }

    val isEmpty: Boolean get() = ruleCount == 0

    /** Cascaded declarations for [element]; later and more specific rules overwrite earlier ones. */
    fun declarationsFor(element: XmlElement): Map<String, String> {
        if (ruleCount == 0) return emptyMap()
        val classes = element.classes().mapTo(HashSet()) { it.lowercase() }
        val tagged: List<Candidate> = byTag[element.name] ?: emptyList()
        val result = HashMap<String, String>()
        var i = 0
        var j = 0
        while (i < universal.size || j < tagged.size) {
            val fromUniversal = j >= tagged.size ||
                (i < universal.size && universal[i].selector.specificity <= tagged[j].selector.specificity)
            val candidate = if (fromUniversal) universal[i++] else tagged[j++]
            if (!classes.containsAll(candidate.selector.last.classes)) continue
            if (candidate.selector.matches(element, classes)) result.putAll(candidate.declarations)
        }
        return result
    }

    companion object {
        /** Shared by callers that have no stylesheet at all. */
        val EMPTY = CssStylesheet(emptyList())

        /** Declarations of a `style="…"` attribute, which always win over stylesheet rules. */
        fun parseInline(style: String): Map<String, String> =
            if (style.isBlank()) emptyMap() else parseDeclarations(style)

        fun parse(css: String): CssStylesheet {
            val text = stripComments(css)
            val rules = parseRules(text)
            // Stable sort: among equally specific rules the later one keeps winning.
            val ordered = rules.sortedWith(compareBy<Rule> { it.selectors.first().specificity })
            return CssStylesheet(ordered)
        }

        private fun parseRules(text: String): List<Rule> {
            val rules = ArrayList<Rule>()
            var position = 0
            while (position < text.length) {
                position = skipWhitespace(text, position)
                if (position >= text.length) break
                when (text[position]) {
                    '}' -> position++ // closes an enclosing @media block
                    '@' -> position = skipAtRule(text, position, rules)
                    else -> {
                        val open = text.indexOf('{', position)
                        if (open < 0) break
                        val close = findClosingBrace(text, open + 1)
                        val bodyEnd = if (close < 0) text.length else close
                        val selectors = text.substring(position, open).split(',').mapNotNull(::parseSelector)
                        if (selectors.isNotEmpty()) {
                            val declarations = parseDeclarations(text.substring(open + 1, bodyEnd))
                            if (declarations.isNotEmpty()) rules += Rule(selectors, declarations)
                        }
                        if (close < 0) break
                        position = close + 1
                    }
                }
            }
            return rules
        }

        private fun stripComments(css: String): String {
            if (!css.contains("/*")) return css
            val out = StringBuilder(css.length)
            var i = 0
            while (i < css.length) {
                val start = css.indexOf("/*", i)
                if (start < 0) {
                    out.append(css, i, css.length)
                    break
                }
                out.append(css, i, start)
                val end = css.indexOf("*/", start + 2)
                i = if (end < 0) css.length else end + 2
            }
            return out.toString()
        }

        /** Skips `@import`/`@font-face`; the body of `@media`/`@supports` is parsed as ordinary rules. */
        private fun skipAtRule(text: String, from: Int, rules: MutableList<Rule>): Int {
            var i = from
            while (i < text.length && text[i] != '{' && text[i] != ';') i++
            if (i >= text.length || text[i] == ';') return i + 1
            val open = i
            val close = findClosingBrace(text, open + 1)
            val bodyEnd = if (close < 0) text.length else close
            val body = text.substring(open + 1, bodyEnd)
            if (body.contains('{')) rules += parseRules(body)
            return if (close < 0) text.length else close + 1
        }

        /** Index of the `}` that closes the block opened just before [from], ignoring nested blocks and strings. */
        private fun findClosingBrace(text: String, from: Int): Int {
            var depth = 1
            var quote: Char? = null
            var i = from
            while (i < text.length) {
                val c = text[i]
                if (quote != null) {
                    if (c == quote && text.getOrNull(i - 1) != '\\') quote = null
                } else {
                    when (c) {
                        '"', '\'' -> quote = c
                        '{' -> depth++
                        '}' -> {
                            depth--
                            if (depth == 0) return i
                        }
                    }
                }
                i++
            }
            return -1
        }

        private fun skipWhitespace(text: String, from: Int): Int {
            var i = from
            while (i < text.length && text[i].isWhitespace()) i++
            return i
        }

        /**
         * Parses one selector. Pseudo-classes are dropped (`li:first-child` behaves like `li`);
         * pseudo-elements (`p::first-line`) style generated content and make the selector unusable.
         */
        private fun parseSelector(raw: String): Selector? {
            val stripped = stripPseudoClasses(raw) ?: return null
            val compounds = stripped.split(WHITESPACE_OR_COMBINATOR).mapNotNull(::parseCompound)
            if (compounds.isEmpty()) return null
            return Selector(compounds)
        }

        private val WHITESPACE_OR_COMBINATOR = Regex("[\\s>+~]+")

        private fun stripPseudoClasses(selector: String): String? {
            val out = StringBuilder(selector.length)
            var depth = 0
            var i = 0
            val n = selector.length
            while (i < n) {
                val c = selector[i]
                when {
                    c == '[' || c == '(' -> {
                        depth++
                        out.append(c)
                        i++
                    }
                    c == ']' || c == ')' -> {
                        depth--
                        out.append(c)
                        i++
                    }
                    c == ':' && depth == 0 -> {
                        if (i + 1 < n && selector[i + 1] == ':') return null
                        i++
                        while (i < n && (selector[i].isLetterOrDigit() || selector[i] == '-' || selector[i] == '_')) i++
                        if (i < n && selector[i] == '(') {
                            var nested = 1
                            i++
                            while (i < n && nested > 0) {
                                if (selector[i] == '(') nested++
                                if (selector[i] == ')') nested--
                                i++
                            }
                        }
                        out.append(' ')
                    }
                    else -> {
                        out.append(c)
                        i++
                    }
                }
            }
            return out.toString()
        }

        private fun parseCompound(text: String): Compound? {
            var tag: String? = null
            val classes = HashSet<String>()
            var id: String? = null
            var i = 0
            val n = text.length
            while (i < n) {
                when (val c = text[i]) {
                    '.', '#' -> {
                        i++
                        val start = i
                        while (i < n && !isCompoundBoundary(text[i])) i++
                        if (i > start) {
                            val name = text.substring(start, i)
                            if (c == '.') classes += name.lowercase() else id = name
                        }
                    }
                    '[' -> i = (text.indexOf(']', i).takeIf { it >= 0 } ?: n) + 1
                    else -> {
                        val start = i
                        while (i < n && !isCompoundBoundary(text[i])) i++
                        val name = text.substring(start, i).lowercase()
                        if (name.isNotEmpty() && name != "*") tag = name
                    }
                }
            }
            if (tag == null && classes.isEmpty() && id == null) return null
            return Compound(tag, classes, id)
        }

        private fun isCompoundBoundary(c: Char): Boolean = c.isWhitespace() || c in ".#[>+~*"

        private fun parseDeclarations(text: String): Map<String, String> {
            val result = LinkedHashMap<String, String>()
            var start = 0
            var depth = 0
            var quote: Char? = null
            for (i in text.indices) {
                val c = text[i]
                if (quote != null) {
                    if (c == quote && text.getOrNull(i - 1) != '\\') quote = null
                    continue
                }
                when (c) {
                    '"', '\'' -> quote = c
                    '(' -> depth++
                    ')' -> depth--
                    ';' -> if (depth == 0) {
                        putDeclaration(result, text.substring(start, i))
                        start = i + 1
                    }
                }
            }
            putDeclaration(result, text.substring(start))
            return result
        }

        private fun putDeclaration(into: MutableMap<String, String>, raw: String) {
            val colon = raw.indexOf(':')
            if (colon <= 0) return
            val name = raw.substring(0, colon).trim().lowercase()
            var value = raw.substring(colon + 1).trim()
            if (value.endsWith("!important")) value = value.removeSuffix("!important").trim()
            if (name.isNotEmpty() && value.isNotEmpty()) into[name] = value
        }
    }
}

/** Typed view of the declarations that matter for reflow. */
class ComputedStyle(private val declarations: Map<String, String>) {
    val isHidden: Boolean
        get() = declarations["display"]?.contains("none") == true ||
            declarations["visibility"] in setOf("hidden", "collapse")

    val textAlign: TextAlignment?
        get() = when (declarations["text-align"]?.trim()?.lowercase()) {
            "center" -> TextAlignment.CENTER
            "right", "end" -> TextAlignment.END
            "left", "start" -> TextAlignment.START
            "justify" -> TextAlignment.JUSTIFY
            else -> null
        }

    /** First-line indent in em; negative for hanging indents. Null when not declared. */
    val textIndentEm: Float? get() = declarations["text-indent"]?.let(::lengthToEm)

    val fontWeight: Int? get() = declarations["font-weight"]?.let(::parseWeight)

    /** Null when not declared, otherwise whether the element is italic. */
    val isItalic: Boolean? get() = declarations["font-style"]?.let { it.contains("italic") || it.contains("oblique") }

    val isStrikeThrough: Boolean
        get() = declarations["text-decoration-line"]?.contains("line-through") == true ||
            declarations["text-decoration"]?.contains("line-through") == true

    val isUnderlined: Boolean
        get() = declarations["text-decoration-line"]?.contains("underline") == true ||
            declarations["text-decoration"]?.contains("underline") == true

    /** Font size relative to the parent, or null when inherited. */
    val fontSizeRatio: Float? get() = declarations["font-size"]?.let(::fontSizeToRatio)

    val isMonospace: Boolean
        get() = declarations["font-family"]?.let { it.contains("monospace") || it.contains("courier") } == true

    /** The author asked for a block box, also for tags that are inline by default. */
    val isDisplayBlock: Boolean
        get() = declarations["display"] in setOf("block", "flex", "grid", "table", "list-item", "table-cell", "table-row")

    val marginLeftEm: Float? get() = declarations["margin-left"]?.let(::lengthToEm)
    val marginRightEm: Float? get() = declarations["margin-right"]?.let(::lengthToEm)

    /**
     * The width the stylesheet gives an image, in CSS pixels; null when it gives none, or a
     * relative one (`width: 100%`, `em`), which the image keeps its own size for.
     */
    val imageWidthPx: Int? get() = declarations["width"]?.let(::absolutePx)
    val imageHeightPx: Int? get() = declarations["height"]?.let(::absolutePx)

    /** The author kept the line breaks of the source (`pre-wrap` is common in typeset e-books). */
    val preservesLineBreaks: Boolean
        get() = declarations["white-space"]?.trim()?.lowercase() in PRESERVING_WHITE_SPACE

    /**
     * A CSS length in CSS pixels: `px` as written, `pt` at 96/72, `in` at 96, `cm` at 96/2.54,
     * `mm` at 96/25.4, and `em`/`rem` against the 16px default type size — formula images are
     * often sized in `em` so that they match the line. A length the reader cannot resolve (`%`,
     * `vw`, `auto`, ...) is null.
     */
    private fun absolutePx(value: String): Int? {
        val v = value.trim().lowercase()
        if (v.isEmpty() || v.startsWith("calc") || v.startsWith("var")) return null
        val numberLength = v.indexOfFirst { !(it.isDigit() || it == '.' || it == '-' || it == '+') }
            .let { if (it < 0) v.length else it }
        val number = v.substring(0, numberLength).toFloatOrNull() ?: return null
        val px = when (v.substring(numberLength).trim()) {
            "px" -> number
            "pt" -> number * 96f / 72f
            "in" -> number * 96f
            "cm" -> number * 96f / 2.54f
            "mm" -> number * 96f / 25.4f
            "em", "rem" -> number * 16f
            else -> return null
        }
        return px.roundToInt().takeIf { it > 0 }
    }

    companion object {
        val EMPTY = ComputedStyle(emptyMap())

        private val IGNORED_VALUES = setOf("inherit", "initial", "unset", "normal", "auto", "")
        private val PRESERVING_WHITE_SPACE = setOf("pre", "pre-wrap", "pre-line", "break-spaces")

        fun lengthToEm(value: String): Float? {
            val v = value.trim().lowercase()
            if (v.isEmpty() || v.startsWith("calc") || v.startsWith("var")) return null
            val numberLength = v.indexOfFirst { !(it.isDigit() || it == '.' || it == '-' || it == '+') }
                .let { if (it < 0) v.length else it }
            val number = v.substring(0, numberLength).toFloatOrNull() ?: return null
            return when (v.substring(numberLength).trim()) {
                "", "em", "rem" -> number
                "ex" -> number * 0.5f
                "%" -> number / 100f
                "px" -> number / 16f
                "pt" -> number / 12f
                else -> null
            }
        }

        fun fontSizeToRatio(value: String): Float? {
            val v = value.trim().lowercase()
            if (v in IGNORED_VALUES) return null
            return when (v) {
                "xx-small" -> 0.6f
                "x-small" -> 0.75f
                "small" -> 0.89f
                "medium" -> 1f
                "large" -> 1.2f
                "x-large" -> 1.5f
                "xx-large" -> 2f
                "xxx-large" -> 3f
                "larger" -> 1.2f
                "smaller" -> 0.83f
                else -> lengthToEm(v)
            }
        }

        fun parseWeight(value: String): Int? = when (val v = value.trim().lowercase()) {
            "bold", "bolder" -> 700
            "lighter" -> 300
            else -> v.toIntOrNull()?.coerceIn(100, 900)
        }
    }
}
