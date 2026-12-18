package io.leafbook.core.parser.xml

/**
 * A small, forgiving XML/HTML parser that produces [XmlElement] trees.
 *
 * E-book markup is only nominally XML: EPUB content documents are usually hand-written HTML with
 * unclosed `<p>` and `<li>`, void tags without a slash, HTML named entities and stray `&`, while
 * package documents are proper XML. This parser accepts both. It never throws on malformed input;
 * the worst that happens is that a broken region is skipped.
 *
 * With [htmlRules] enabled it applies HTML's optional-tag rules (void elements, `<li>` closing a
 * previous `<li>`, block elements closing an open `<p>`, raw-text `<script>`/`<style>` content).
 * Without it, an end tag only closes an element that is actually open, exactly like XML.
 */
object LenientXmlParser {
    /** Name of the synthetic root element returned by [parse]. */
    const val DOCUMENT = "#document"

    fun parse(text: String, htmlRules: Boolean = false): XmlElement = Parser(text, htmlRules).parse()

    private val VOID_ELEMENTS = setOf(
        "area", "base", "br", "col", "embed", "hr", "img", "input", "link", "meta", "param", "source", "track", "wbr",
    )

    /** Content of these is raw text: no tags and no entity decoding inside. */
    private val RAW_TEXT_ELEMENTS = setOf("script", "style")

    /** Content of these may contain entities but never tags. */
    private val ESCAPABLE_TEXT_ELEMENTS = setOf("textarea", "title")

    /** A start tag that closes other open elements: which ones, and where to stop looking for them. */
    private class ImplicitEnd(val closes: Set<String>, val boundaries: Set<String>)

    private val LIST_BOUNDARY = setOf("ul", "ol", "menu", "dl", "dir", DOCUMENT)
    private val TABLE_BOUNDARY = setOf("table", DOCUMENT)
    private val SECTION_BOUNDARY = setOf(
        "body", "div", "section", "article", "aside", "nav", "header", "footer", "main", "blockquote",
        "li", "td", "th", "dd", "figure", "details", "dialog", "caption", DOCUMENT,
    )

    private val HEADING_TAGS = setOf("h1", "h2", "h3", "h4", "h5", "h6")

    private val IMPLICIT_END: Map<String, ImplicitEnd> = buildMap {
        put("li", ImplicitEnd(setOf("li"), LIST_BOUNDARY))
        put("dt", ImplicitEnd(setOf("dt", "dd"), setOf("dl", DOCUMENT)))
        put("dd", ImplicitEnd(setOf("dt", "dd"), setOf("dl", DOCUMENT)))
        put("td", ImplicitEnd(setOf("td", "th"), setOf("tr", "table", DOCUMENT)))
        put("th", ImplicitEnd(setOf("td", "th"), setOf("tr", "table", DOCUMENT)))
        put("tr", ImplicitEnd(setOf("tr"), TABLE_BOUNDARY))
        put("thead", ImplicitEnd(setOf("thead", "tbody", "tfoot", "tr"), TABLE_BOUNDARY))
        put("tbody", ImplicitEnd(setOf("thead", "tbody", "tfoot", "tr"), TABLE_BOUNDARY))
        put("tfoot", ImplicitEnd(setOf("thead", "tbody", "tfoot", "tr"), TABLE_BOUNDARY))
        put("option", ImplicitEnd(setOf("option"), setOf("select", "datalist", "optgroup", DOCUMENT)))
        put("optgroup", ImplicitEnd(setOf("option", "optgroup"), setOf("select", DOCUMENT)))
        put("rt", ImplicitEnd(setOf("rt", "rp"), setOf("ruby", DOCUMENT)))
        put("rp", ImplicitEnd(setOf("rt", "rp"), setOf("ruby", DOCUMENT)))
        put("caption", ImplicitEnd(setOf("caption"), TABLE_BOUNDARY))
        put("colgroup", ImplicitEnd(setOf("colgroup"), TABLE_BOUNDARY))
        for (heading in HEADING_TAGS) put(heading, ImplicitEnd(HEADING_TAGS, SECTION_BOUNDARY))
    }

    /** Start tags that implicitly end an open `<p>`. */
    private val CLOSES_OPEN_P = setOf(
        "address", "article", "aside", "blockquote", "center", "details", "dialog", "dir", "div", "dl",
        "fieldset", "figcaption", "figure", "footer", "form", "h1", "h2", "h3", "h4", "h5", "h6", "header",
        "hgroup", "hr", "main", "menu", "nav", "ol", "p", "pre", "section", "table", "ul",
    )

    /** Elements a `<p>` may legitimately contain, used when deciding whether a block tag closes it. */
    private val INLINE_CONTAINERS = setOf(
        "a", "abbr", "acronym", "b", "bdi", "bdo", "big", "button", "cite", "code", "data", "del", "dfn",
        "em", "font", "i", "ins", "kbd", "label", "mark", "meter", "output", "progress", "q", "rb", "rp",
        "rt", "rtc", "ruby", "s", "samp", "slot", "small", "span", "strike", "strong", "sub", "sup", "time",
        "tt", "u", "var", "wbr",
    )

    private class Parser(private val text: String, private val htmlRules: Boolean) {
        private val root = XmlElement(DOCUMENT, emptyMap())
        private var current: XmlElement = root
        private var position = 0

        fun parse(): XmlElement {
            val end = text.length
            while (position < end) {
                val lt = text.indexOf('<', position)
                if (lt < 0) {
                    appendText(text.substring(position))
                    break
                }
                if (lt > position) appendText(text.substring(position, lt))
                position = lt
                when (text.getOrNull(lt + 1)) {
                    '?' -> skipPast("?>", atLeast = 2)
                    '!' -> handleDeclaration()
                    '/' -> handleEndTag()
                    null -> {
                        appendText("<")
                        position = end
                    }
                    else -> if (text[lt + 1].isLetter()) {
                        handleStartTag()
                    } else {
                        // A lone '<' that does not start markup is ordinary text ("a < b").
                        appendText("<")
                        position = lt + 1
                    }
                }
            }
            return root
        }

        private fun skipPast(token: String, atLeast: Int) {
            val found = text.indexOf(token, position + atLeast)
            position = if (found < 0) text.length else found + token.length
        }

        /** Handles `<!-- -->`, `<![CDATA[ ]]>` and `<!DOCTYPE …>` (including an internal subset). */
        private fun handleDeclaration() {
            when {
                text.startsWith("<!--", position) -> skipPast("-->", atLeast = 4)
                text.startsWith("<![CDATA[", position) -> {
                    val start = position + 9
                    val end = text.indexOf("]]>", start)
                    if (end < 0) {
                        current.add(XmlText(text.substring(start), isCdata = true))
                        position = text.length
                    } else {
                        current.add(XmlText(text.substring(start, end), isCdata = true))
                        position = end + 3
                    }
                }
                else -> {
                    var depth = 0
                    var quote: Char? = null
                    var i = position + 2
                    while (i < text.length) {
                        val c = text[i]
                        if (quote != null) {
                            if (c == quote) quote = null
                        } else {
                            when (c) {
                                '"', '\'' -> quote = c
                                '[' -> depth++
                                ']' -> depth--
                                '>' -> if (depth <= 0) {
                                    position = i + 1
                                    return
                                }
                            }
                        }
                        i++
                    }
                    position = text.length
                }
            }
        }

        private fun handleEndTag() {
            val gt = text.indexOf('>', position + 2)
            if (gt < 0) {
                position = text.length
                return
            }
            val name = localNameOf(text.substring(position + 2, gt)) ?: run {
                position = gt + 1
                return
            }
            position = gt + 1
            if (htmlRules && name in VOID_ELEMENTS) {
                // `</br>` is a common typo for `<br>`; the other void tags carry no content.
                if (name == "br") current.add(XmlText("\n"))
                return
            }
            var node = current
            while (node !== root) {
                if (node.name == name) {
                    current = node.parent ?: root
                    return
                }
                node = node.parent ?: break
            }
            // Stray end tag with no matching start: ignore it.
        }

        private fun handleStartTag() {
            val end = text.length
            var i = position + 1
            val nameStart = i
            while (i < end) {
                val c = text[i]
                if (c.isWhitespace() || c == '>' || c == '/') break
                i++
            }
            val rawName = text.substring(nameStart, i)
            val attributesStart = i

            var quote: Char? = null
            var contentEnd = i
            var tagEnd = -1
            while (i < end) {
                val c = text[i]
                if (quote != null) {
                    if (c == quote) {
                        quote = null
                        contentEnd = i + 1
                    } else if (c == '<' && text.getOrNull(i + 1)?.let { next -> next.isLetter() || next == '/' } == true) {
                        // The quote was never closed. Give up on this tag here instead of swallowing
                        // the rest of the document looking for the closing quotation mark.
                        break
                    }
                } else {
                    when {
                        c == '"' || c == '\'' -> quote = c
                        c == '>' -> {
                            tagEnd = i
                            break
                        }
                        c == '<' -> break // malformed tag: resume as markup at this bracket
                        !c.isWhitespace() -> contentEnd = i + 1
                    }
                }
                i++
            }
            if (tagEnd < 0) {
                // Unterminated or broken tag: drop it and carry on.
                position = i
                return
            }
            position = tagEnd + 1

            val selfClosing = contentEnd > attributesStart && text[contentEnd - 1] == '/'
            val attributesText = text.substring(attributesStart, if (selfClosing) contentEnd - 1 else contentEnd)
            val name = localNameOf(rawName) ?: return

            if (htmlRules) applyImplicitEnd(name)

            val element = XmlElement(name, parseAttributes(attributesText), prefixOf(rawName))
            current.add(element)

            if (selfClosing || (htmlRules && name in VOID_ELEMENTS)) return

            current = element
            if (htmlRules) {
                when (name) {
                    // Both consume their own end tag, so the element must be left again here.
                    in RAW_TEXT_ELEMENTS -> {
                        swallowRawText(name, decode = false)
                        current = element.parent ?: root
                    }
                    in ESCAPABLE_TEXT_ELEMENTS -> {
                        swallowRawText(name, decode = true)
                        current = element.parent ?: root
                    }
                }
            }
        }

        /** Consumes the content of a raw-text element up to its end tag so no markup is parsed inside. */
        private fun swallowRawText(name: String, decode: Boolean) {
            val start = position
            val close = indexOfEndTag(name, start).let { if (it < 0) text.length else it }
            val content = text.substring(start, close)
            val gt = text.indexOf('>', close)
            position = if (gt < 0) text.length else gt + 1
            if (content.isNotEmpty()) {
                current.add(XmlText(if (decode) Entities.decode(content) else content, isCdata = !decode))
            }
        }

        private fun indexOfEndTag(name: String, from: Int): Int {
            var i = from
            while (true) {
                val candidate = text.indexOf("</", i)
                if (candidate < 0) return -1
                var j = candidate + 2
                while (j < text.length && text[j].isWhitespace()) j++
                if (text.regionMatches(j, name, 0, name.length, ignoreCase = true)) return candidate
                i = candidate + 2
            }
        }

        private fun applyImplicitEnd(name: String) {
            if (name in CLOSES_OPEN_P) closeOpenParagraph()
            val rule = IMPLICIT_END[name] ?: return
            var node = current
            while (node !== root) {
                if (node.name in rule.closes) {
                    current = node.parent ?: root
                    return
                }
                if (node.name in rule.boundaries) return
                node = node.parent ?: return
            }
        }

        /** A block-level start tag ends a `<p>` that is open above it, looking only through inline elements. */
        private fun closeOpenParagraph() {
            var node = current
            while (node !== root && node.name in INLINE_CONTAINERS) {
                node = node.parent ?: return
            }
            if (node !== root && node.name == "p") current = node.parent ?: root
        }

        private fun appendText(raw: String) {
            if (raw.isEmpty()) return
            val decoded = stripInvalidXmlChars(Entities.decode(raw))
            if (decoded.isNotEmpty()) current.add(XmlText(decoded))
        }
    }

    private fun parseAttributes(text: String): Map<String, String> {
        if (text.isEmpty()) return emptyMap()
        val result = LinkedHashMap<String, String>(4)
        var p = 0
        val end = text.length
        while (p < end) {
            while (p < end && text[p].isWhitespace()) p++
            if (p >= end) break
            val nameStart = p
            while (p < end && text[p] != '=' && !text[p].isWhitespace()) p++
            val name = text.substring(nameStart, p).lowercase()
            while (p < end && text[p].isWhitespace()) p++
            val value = if (p < end && text[p] == '=') {
                p++
                while (p < end && text[p].isWhitespace()) p++
                when (val quote = text.getOrNull(p)) {
                    '"', '\'' -> {
                        p++
                        val start = p
                        while (p < end && text[p] != quote) p++
                        val v = text.substring(start, p)
                        if (p < end) p++
                        v
                    }
                    else -> {
                        val start = p
                        while (p < end && !text[p].isWhitespace()) p++
                        text.substring(start, p)
                    }
                }
            } else {
                ""
            }
            if (name.isNotEmpty() && name != "/") result.putIfAbsent(name, Entities.decode(value))
        }
        return result
    }

    private fun localNameOf(rawName: String): String? {
        val trimmed = rawName.trim().trimEnd('?')
        if (trimmed.isEmpty()) return null
        return trimmed.substringAfterLast(':').lowercase()
    }

    private fun prefixOf(rawName: String): String? =
        rawName.indexOf(':').takeIf { it > 0 }?.let { rawName.substring(0, it).lowercase() }

    /** Removes control characters that XML forbids and that downstream storage cannot hold. */
    private fun stripInvalidXmlChars(text: String): String {
        var invalid = false
        for (c in text) {
            if (c.code < 0x20 && c != '\n' && c != '\r' && c != '\t') {
                invalid = true
                break
            }
        }
        if (!invalid) return text
        val out = StringBuilder(text.length)
        for (c in text) {
            if (c.code >= 0x20 || c == '\n' || c == '\r' || c == '\t') out.append(c)
        }
        return out.toString()
    }
}

/** The real document element below the synthetic root. */
fun XmlElement.documentElement(): XmlElement? = elements().firstOrNull()
