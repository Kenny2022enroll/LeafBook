package io.leafbook.core.parser.html

import io.leafbook.core.model.BlockStyle
import io.leafbook.core.model.ContentBlock
import io.leafbook.core.model.InlineStyle
import io.leafbook.core.model.TextAlignment
import io.leafbook.core.model.TextSpan
import io.leafbook.core.parser.build.BlockBuilder
import io.leafbook.core.parser.build.BuiltBlocks
import io.leafbook.core.parser.build.ParagraphBuffer
import io.leafbook.core.parser.util.ResourcePaths
import io.leafbook.core.parser.xml.XmlElement
import io.leafbook.core.parser.xml.XmlNode
import io.leafbook.core.parser.xml.XmlText
import io.leafbook.core.parser.xml.documentElement

/**
 * Turns one XHTML content document into [ContentBlock]s.
 *
 * The converter walks the document once and keeps three pieces of mutable state: the block
 * context (quote, list, font scale, …), the inline styles in effect, and the paragraph being
 * assembled. Block elements flush the paragraph; text nodes extend it. That single rule handles
 * both strict markup (`<p>` inside `<div>`) and sloppy markup (bare text in a `<div>`, block
 * elements nested in a `<p>`), which real e-books contain plenty of.
 *
 * Authors' CSS is consulted for intent only (alignment, indents, emphasis, relative size); the
 * reader owns the actual typography. Footnotes that a link refers to are kept out of the text and
 * attached to that link instead, so the reader can show them in a popup.
 */
class HtmlToBlocks(
    /** Maps an href as written in the document to a resource key; null when it cannot be resolved. */
    private val resolveHref: (href: String) -> String?,
    /** Cascaded declarations from stylesheets for an element; `style="…"` attributes are merged on top. */
    private val styleOf: (XmlElement) -> Map<String, String>,
) {
    private val out = BlockBuilder()
    private var paragraph: ParagraphBuffer? = null
    private var paragraphScale = 1f
    private var frame = Frame()
    private var inline: Set<InlineStyle> = emptySet()
    private var link: String? = null

    /** `id`s that a link of this document points at; a hidden or note-typed element among them becomes a popup note. */
    private var referencedIds: Set<String> = emptySet()

    /** `id`s that a link calls a note (`epub:type="noteref"`, `role="doc-noteref"`), or that belong to an `<aside>`. */
    private var noteIds: Set<String> = emptySet()

    /** Block-level context inherited by everything below the current element. */
    private data class Frame(
        val style: BlockStyle = BlockStyle.BODY,
        val align: TextAlignment? = null,
        /** `null` follows the reader setting; only running body text ever inherits a `null`. */
        val indent: Boolean? = null,
        val keepWithNext: Boolean = false,
        val forced: Set<InlineStyle> = emptySet(),
        val scale: Float = 1f,
        val lang: String? = null,
        val list: ListState? = null,
        /** The author's line breaks are kept (`white-space: pre-wrap`); other whitespace still collapses. */
        val preserveBreaks: Boolean = false,
    )

    private class ListState(val ordered: Boolean, var next: Int, val type: Char, val depth: Int) {
        /** Marker waiting for the first paragraph of the current item; held here so nested paragraphs see it. */
        var pendingMarker: String? = null

        fun takeMarker(): String {
            if (!ordered) return "${HtmlToBlocks.BULLETS[depth % HtmlToBlocks.BULLETS.size]} "
            val label = when (type) {
                'a' -> HtmlToBlocks.toLetters(next)
                'A' -> HtmlToBlocks.toLetters(next).uppercase()
                'i' -> HtmlToBlocks.toRoman(next)
                'I' -> HtmlToBlocks.toRoman(next).uppercase()
                else -> next.toString()
            }
            next++
            return "$label. "
        }
    }

    fun convert(root: XmlElement): BuiltBlocks {
        val body = root.descendants("body").firstOrNull() ?: root.documentElement() ?: root
        val links = body.descendants("a").toList()
        // Where a link leads inside this document, as an `id`.
        val target: (XmlElement) -> String? = { link ->
            link.attrAny("href", "xlink:href")?.takeIf { it.startsWith("#") }?.let(ResourcePaths::fragmentOf)
        }
        referencedIds = links.mapNotNull(target).toSet()
        noteIds = buildSet {
            links.filter(::isNoteReference).mapNotNull(target).forEach(::add)
            body.descendants("aside").mapNotNull { it.attr("id") }.filterTo(this) { it in referencedIds }
        }
        // Font sizes are relative to <body>, whatever the body itself asked for.
        frame = Frame(lang = body.attrAny("xml:lang", "lang"))
        for (child in body.children) processNode(child)
        flush()
        return attachNotes(out.build())
    }

    /** Puts the text of a footnote on every link that refers to it, for the reader's popup. */
    private fun attachNotes(built: BuiltBlocks): BuiltBlocks {
        if (built.notes.isEmpty()) return built
        val blocks = built.blocks.map { block ->
            val textBlock = block as? ContentBlock.TextBlock ?: return@map block
            if (textBlock.spans.none { it.link != null }) return@map block
            var changed = false
            val spans = textBlock.spans.map { span ->
                val id = span.link?.let(ResourcePaths::fragmentOf)
                val note = id?.let(built.notes::get)
                if (note == null) span else span.copy(note = note).also { changed = true }
            }
            if (changed) textBlock.copy(spans = spans) else textBlock
        }
        return BuiltBlocks(blocks, built.anchors, built.notes)
    }

    private fun processNode(node: XmlNode) {
        when (node) {
            is XmlText -> appendText(node.text)
            is XmlElement -> processElement(node)
        }
    }

    private fun processElement(element: XmlElement) {
        val name = element.name
        if (name in SKIPPED_ELEMENTS) return
        val css = computedStyle(element)
        val tokens = classTokens(element)
        if (css.isHidden || tokens.any { it in HIDDEN_TOKENS }) {
            collectNotesOf(element)
            return
        }
        val id = element.attr("id")
        // A footnote marked as one (`epub:type="footnote"`) is read from the link that refers to it,
        // not in the flow of the chapter; one nothing refers to stays where the author put it.
        if (id != null && id in referencedIds && isFootnote(element)) {
            out.addNote(id, noteText(element))
            return
        }
        // A note the reference calls a note can be set in the flow of the chapter: a remark beside
        // the paragraph it belongs to, or an <aside> that carries no type. It stays where the
        // author put it, and its text is kept for the popup all the same - without it the
        // reference would only jump the page to the note and nothing would open.
        if (id != null && id in noteIds) out.addNote(id, noteText(element))
        if (name == "nav" && element.attr("epub:type")?.contains("toc") == true) return
        out.anchor(id)

        when (name) {
            "br" -> paragraph?.appendLineBreak()
            "hr" -> {
                flush()
                out.addDivider()
            }
            "img", "image" -> addImage(element)
            "svg" -> {
                flush()
                element.descendants("image").forEach { image -> addSvgImage(element, image) }
                // A vector drawing may carry its words in <text>/<tspan>; without an SVG renderer
                // those words would otherwise vanish silently. A line per text run reads as a
                // caption, and the picture's <title>/<desc> go in as well.
                val fallback = svgFallbackText(element)
                if (fallback.isNotEmpty()) {
                    out.addText(
                        fallback,
                        spans = listOf(TextSpan(0, fallback.length, setOf(InlineStyle.SMALL))),
                        style = BlockStyle.CAPTION,
                        align = TextAlignment.CENTER,
                        indent = false,
                    )
                }
            }
            // Ruby annotations are folded into the line: 漢字<rt>かんじ</rt> → 漢字（かんじ）.
            "rt" -> appendLiteral("（${element.text()}）", InlineStyle.SMALL)
            "rp" -> Unit
            "math" -> {
                // alttext is the author's own reading of the formula and beats anything we could
                // derive from the markup; without it, linearise the structure so fractions and
                // scripts still carry their meaning instead of disappearing.
                val alt = element.attr("alttext")?.trim()
                val text = alt?.takeIf { it.isNotEmpty() }?.let(::collapse) ?: mathText(element)
                if (text.isNotEmpty()) appendLiteral(text, null)
            }
            "pre" -> addPreformatted(element)
            "table" -> addTable(element)
            "ul", "ol" -> runList(element)
            "li" -> runListItem(element, css)
            "blockquote" -> runParagraphContainer(element, css, BlockStyle.QUOTE)
            "figcaption", "caption" -> runParagraphContainer(element, css, BlockStyle.CAPTION)
            "dt", "summary" -> runParagraphContainer(element, css, BlockStyle.BODY, forced = setOf(InlineStyle.BOLD))
            "dd" -> runParagraphContainer(element, css, BlockStyle.BODY)
            "h1", "h2", "h3", "h4", "h5", "h6" ->
                runParagraphContainer(element, css, headingStyle(name), keepWithNext = true)
            "center" -> runParagraphContainer(element, css, frame.style, forcedAlign = TextAlignment.CENTER)
            "address" -> runParagraphContainer(element, css, BlockStyle.BODY, forced = setOf(InlineStyle.ITALIC))
            "p", "div", "section", "article", "main", "aside", "header", "footer", "figure", "details",
            "dialog", "fieldset", "hgroup", "dl", "nav", "noscript", "td", "th", "tr", "tbody", "thead", "tfoot",
            -> runParagraphContainer(element, css, frame.style)
            else -> {
                // An inline tag that the author made block-like (by CSS or by a structural class
                // name) is a paragraph of its own; otherwise it only contributes inline styling.
                val hintedStyle = if (frame.style == BlockStyle.BODY) styleFromTokens(tokens) else null
                if (css.isDisplayBlock || hintedStyle != null) {
                    runParagraphContainer(element, css, hintedStyle ?: frame.style, forced = tagStyles(name))
                } else {
                    runInline(element, css, tokens)
                }
            }
        }
    }

    // ---- block-level elements -------------------------------------------------------------------------------

    /** Any element whose children may mix text and nested blocks: `<p>`, `<div>`, headings, `<li>`… */
    private fun runParagraphContainer(
        element: XmlElement,
        css: ComputedStyle,
        baseStyle: BlockStyle,
        keepWithNext: Boolean = false,
        forced: Set<InlineStyle> = emptySet(),
        forcedAlign: TextAlignment? = null,
    ) {
        flush()
        val outer = frame
        frame = tune(element, css, baseStyle, keepWithNext, forced, forcedAlign)
        for (child in element.children) processNode(child)
        flush()
        frame = outer
    }

    /** Builds the context for a paragraph container from the surrounding context, CSS and class names. */
    private fun tune(
        element: XmlElement,
        css: ComputedStyle,
        baseStyle: BlockStyle,
        keepWithNext: Boolean,
        forced: Set<InlineStyle>,
        forcedAlign: TextAlignment?,
    ): Frame {
        val tokens = classTokens(element)
        var style = if (baseStyle == BlockStyle.BODY) styleFromTokens(tokens) ?: baseStyle else baseStyle

        // Only running body text follows the reader's indent setting; everything else opts out.
        var indent = if (style == BlockStyle.BODY) frame.indent else false
        val keep = keepWithNext || style in EMPHASISED_STYLES
        css.textIndentEm?.let { indent = it > 0.25f }
        if (tokens.any { it in NO_INDENT_TOKENS }) indent = false
        if (style == BlockStyle.BODY && indent == null && tokens.any { it in INDENT_TOKENS }) indent = true

        // Body text the author pushed inward on both sides is quoted matter.
        val leftMargin = css.marginLeftEm ?: 0f
        val rightMargin = css.marginRightEm ?: 0f
        if (style == BlockStyle.BODY && leftMargin >= 1.5f && rightMargin >= 1f) {
            style = BlockStyle.QUOTE
            indent = false
        }

        val align = css.textAlign ?: forcedAlign ?: when {
            tokens.any { it in CENTER_TOKENS } -> TextAlignment.CENTER
            tokens.any { it in RIGHT_TOKENS } -> TextAlignment.END
            style != BlockStyle.BODY -> frame.align
            else -> null
        }

        val emphasis = HashSet(forced)
        css.fontWeight?.let { if (it >= 600) emphasis += InlineStyle.BOLD }
        if (css.isItalic == true) emphasis += InlineStyle.ITALIC
        if (css.isMonospace) emphasis += InlineStyle.MONOSPACE
        if (tokens.any { it in BOLD_TOKENS }) emphasis += InlineStyle.BOLD
        if (tokens.any { it in ITALIC_TOKENS }) emphasis += InlineStyle.ITALIC

        return frame.copy(
            style = style,
            align = align,
            indent = indent,
            keepWithNext = keep,
            forced = frame.forced + emphasis,
            scale = frame.scale * (css.fontSizeRatio ?: 1f),
            lang = element.attrAny("xml:lang", "lang") ?: frame.lang,
            preserveBreaks = css.preservesLineBreaks,
        )
    }

    private fun runList(element: XmlElement) {
        flush()
        val outer = frame
        frame = frame.copy(
            list = ListState(
                ordered = element.name == "ol",
                next = element.attr("start")?.trim()?.toIntOrNull() ?: 1,
                type = element.attr("type")?.trim()?.firstOrNull() ?: '1',
                depth = (outer.list?.depth ?: -1) + 1,
            ),
        )
        for (child in element.children) processNode(child)
        flush()
        frame = outer
    }

    private fun runListItem(element: XmlElement, css: ComputedStyle) {
        flush()
        element.attr("value")?.trim()?.toIntOrNull()?.let { frame.list?.next = it }
        val outer = frame
        frame.list?.let { it.pendingMarker = it.takeMarker() }
        runParagraphContainer(element, css, BlockStyle.LIST_ITEM)
        frame = outer
    }

    private fun addPreformatted(element: XmlElement) {
        flush()
        val text = element.rawText().trim('\n', '\r', ' ', '\t', '\u00A0')
        if (text.isBlank()) return
        out.addText(
            text,
            spans = listOf(TextSpan(0, text.length, setOf(InlineStyle.MONOSPACE))),
            style = BlockStyle.CODE,
            align = TextAlignment.START,
            indent = false,
        )
    }

    private fun addTable(element: XmlElement) {
        flush()
        val rows = element.descendants("tr")
            .map { row -> row.elements().filter { it.name == "td" || it.name == "th" } }
            .filter { it.isNotEmpty() }
            .toList()
        // A one-column table is a layout device, not data: its cells are read as ordinary text.
        if (rows.all { it.size == 1 }) {
            for (cell in rows.flatten()) {
                for (child in cell.children) processNode(child)
                flush()
            }
            return
        }
        for (cells in rows) {
            val parts = cells.map(::cellText).filter { it.isNotEmpty() }
            if (parts.isEmpty()) continue
            val text = parts.joinToString(TABLE_CELL_SEPARATOR)
            val spans = if (cells.any { it.name == "th" }) listOf(TextSpan(0, text.length, setOf(InlineStyle.BOLD))) else emptyList()
            out.addText(text, spans, BlockStyle.LIST_ITEM, TextAlignment.START, indent = false)
        }
    }

    private fun cellText(cell: XmlElement): String {
        val blocks = cell.elements().filter { it.name == "p" || it.name == "div" || it.name in HEADING_TAGS }
        return if (blocks.isEmpty()) cell.text() else blocks.joinToString(" ") { it.text() }.trim()
    }

    // ---- inline-level elements --------------------------------------------------------------------------------

    /** Inline formatting a tag carries by itself, independent of CSS. */
    private fun tagStyles(name: String): Set<InlineStyle> = when (name) {
        "b", "strong" -> setOf(InlineStyle.BOLD)
        "i", "em", "cite", "var", "dfn" -> setOf(InlineStyle.ITALIC)
        "u", "ins" -> setOf(InlineStyle.UNDERLINE)
        "s", "strike", "del" -> setOf(InlineStyle.STRIKE)
        "sup" -> setOf(InlineStyle.SUPERSCRIPT)
        "sub" -> setOf(InlineStyle.SUBSCRIPT)
        "code", "kbd", "samp", "tt" -> setOf(InlineStyle.MONOSPACE)
        "small" -> setOf(InlineStyle.SMALL)
        else -> emptySet()
    }

    private fun runInline(element: XmlElement, css: ComputedStyle, tokens: Set<String>) {
        val name = element.name
        val outerInline = inline
        val outerLink = link
        val added = HashSet(tagStyles(name))
        if (name == "font" && element.attr("size") in setOf("1", "2")) added += InlineStyle.SMALL
        if (name == "a") {
            element.attrAny("href", "xlink:href")?.trim()?.takeIf { it.isNotEmpty() }?.let { href ->
                link = resolveHref(href)
            }
        }
        css.fontWeight?.let { if (it >= 600) added += InlineStyle.BOLD }
        if (css.isItalic == true) added += InlineStyle.ITALIC
        if (css.isStrikeThrough) added += InlineStyle.STRIKE
        if (css.isUnderlined) added += InlineStyle.UNDERLINE
        if (css.isMonospace) added += InlineStyle.MONOSPACE
        css.fontSizeRatio?.let { if (it <= NOTE_SCALE) added += InlineStyle.SMALL }
        if (tokens.any { it in BOLD_TOKENS }) added += InlineStyle.BOLD
        if (tokens.any { it in ITALIC_TOKENS }) added += InlineStyle.ITALIC

        inline = inline + added
        for (child in element.children) processNode(child)
        inline = outerInline
        link = outerLink
    }

    // ---- text -------------------------------------------------------------------------------------------------

    private fun appendText(raw: String) {
        if (raw.isEmpty()) return
        val styles = inline + frame.forced
        if (!frame.preserveBreaks) {
            ensureParagraph().append(collapse(raw), styles, link)
            return
        }
        var first = true
        for (segment in raw.split('\n')) {
            if (!first) ensureParagraph().appendLineBreak()
            ensureParagraph().append(collapse(segment), styles, link)
            first = false
        }
    }

    private fun appendLiteral(text: String, style: InlineStyle?) {
        ensureParagraph().append(text, if (style == null) emptySet() else setOf(style), null)
    }

    private fun ensureParagraph(): ParagraphBuffer {
        paragraph?.let { return it }
        val created = ParagraphBuffer(frame.style, frame.align, frame.indent, frame.keepWithNext, frame.lang)
        paragraphScale = frame.scale
        val list = frame.list
        val marker = list?.pendingMarker
        if (marker != null) {
            created.append(marker, emptySet(), null)
            list.pendingMarker = null
        }
        paragraph = created
        return created
    }

    private fun flush() {
        val buffer = paragraph ?: return
        paragraph = null
        val block = buffer.toBlock() ?: return
        if (looksLikeSceneBreak(block.text)) {
            out.addDivider()
            return
        }
        val finished = finish(block)
        out.addText(finished.text, finished.spans, finished.style, finished.align, finished.indent, finished.keepWithNext, finished.lang)
    }

    /** Applies size-based promotion: enlarged paragraphs are headings, shrunk ones are notes. */
    private fun finish(block: ContentBlock.TextBlock): ContentBlock.TextBlock {
        var result = block
        // The heading level the font size suggests; null for body text size.
        val sized = when {
            paragraphScale >= LARGE_HEADING_SCALE -> BlockStyle.HEADING1
            paragraphScale >= SMALL_HEADING_SCALE -> BlockStyle.HEADING2
            else -> null
        }
        if (result.style == BlockStyle.BODY) {
            result = when {
                sized != null -> result.copy(style = sized, keepWithNext = true, indent = false)
                paragraphScale <= NOTE_SCALE -> result.copy(style = BlockStyle.NOTE)
                else -> result
            }
        } else if (sized != null && result.style in HEADING_STYLES && sized < result.style) {
            // A heading the author enlarged outranks the level its tag or class name suggests.
            result = result.copy(style = sized)
        }
        // A "heading" that goes on for paragraphs is emphasised body text.
        val limit = if (result.style == BlockStyle.HEADING1) HEADING_LENGTH_LIMIT else SECTION_HEADING_LENGTH_LIMIT
        if (result.style in HEADING_STYLES && result.length > limit) {
            result = result.copy(
                style = BlockStyle.BODY,
                keepWithNext = false,
                spans = result.spans + TextSpan(0, result.length, setOf(InlineStyle.BOLD)),
            )
        }
        return result
    }

    private fun addImage(element: XmlElement) {
        val src = element.attrAny("src", "xlink:href", "href")?.trim().orEmpty()
        if (src.isEmpty()) return
        if (ResourcePaths.isAbsoluteUrl(src) && !src.startsWith("data:", ignoreCase = true)) return
        val resolved = resolveHref(src) ?: return
        val alt = element.attr("alt")?.trim()?.takeIf { it.isNotEmpty() }
        val css = computedStyle(element)
        val width = pixelLength(element.attr("width")) ?: css.imageWidthPx
        val height = pixelLength(element.attr("height")) ?: css.imageHeightPx
        // Tracking pixels and tiny icons carry no content; skipping them must not split a paragraph.
        if (width != null && height != null && width <= TINY_IMAGE_PX && height <= TINY_IMAGE_PX) return
        flush()
        out.addImage(resolved, alt, width, height)
    }

    /**
     * Adds the picture of an SVG drawing: the `<image>` inside it, or the drawing's own
     * `width`/`height`/`viewBox` as the size the image is shown at — a formula drawn as
     * `<svg width="24" height="40"><image .../></svg>` carries the size on the wrapper.
     */
    private fun addSvgImage(svg: XmlElement, image: XmlElement) {
        val src = image.attrAny("src", "xlink:href", "href")?.trim().orEmpty()
        if (src.isEmpty()) return
        if (ResourcePaths.isAbsoluteUrl(src) && !src.startsWith("data:", ignoreCase = true)) return
        val resolved = resolveHref(src) ?: return
        val alt = image.attr("alt")?.trim()?.takeIf { it.isNotEmpty() }
        val size = svgSize(svg)
        val width = pixelLength(image.attr("width")) ?: size?.first
        val height = pixelLength(image.attr("height")) ?: size?.second
        flush()
        out.addImage(resolved, alt, width, height)
    }

    /** The declared size of an SVG drawing, from `width`/`height` or the `viewBox` ratio. */
    private fun svgSize(svg: XmlElement): Pair<Int, Int>? {
        val attrWidth = pixelLength(svg.attr("width"))?.takeIf { it > 0 }
        val attrHeight = pixelLength(svg.attr("height"))?.takeIf { it > 0 }
        val viewBox = svg.attr("viewbox")?.trim()?.split(Regex("[\\s,]+"))?.mapNotNull { it.toFloatOrNull() }
        val boxWidth = viewBox?.getOrNull(2)?.takeIf { it > 0f }?.toInt()
        val boxHeight = viewBox?.getOrNull(3)?.takeIf { it > 0f }?.toInt()
        return when {
            attrWidth != null && attrHeight != null -> attrWidth to attrHeight
            attrWidth != null && boxWidth != null && boxHeight != null -> attrWidth to (attrWidth * boxHeight / boxWidth)
            attrHeight != null && boxWidth != null && boxHeight != null -> (attrHeight * boxWidth / boxHeight) to attrHeight
            boxWidth != null && boxHeight != null -> boxWidth to boxHeight
            else -> null
        }
    }

    /**
     * The readable text of an SVG drawing: its `<title>`, its `<desc>`, and every `<text>` run in
     * drawing order, `<tspan>` breaks joined with a space. Hidden or empty runs are left out.
     */
    private fun svgFallbackText(svg: XmlElement): String {
        val lines = ArrayList<String>()
        fun add(text: String?) {
            val clean = text?.trim().orEmpty()
            if (clean.isNotEmpty() && lines.lastOrNull() != clean) lines += clean
        }
        svg.elements("title").forEach { add(it.text()) }
        svg.elements("desc").forEach { add(it.text()) }
        for (text in svg.descendants("text")) {
            if (isSvgHidden(text)) continue
            val run = text.children.mapNotNull { child ->
                when (child) {
                    is XmlText -> child.text
                    is XmlElement -> when (child.name) {
                        "tspan" -> child.text()
                        else -> null
                    }
                }
            }.joinToString(" ")
            add(run)
        }
        return lines.joinToString("\n")
    }

    /** An SVG group or text run that the drawing hides, or a definition that is never drawn. */
    private fun isSvgHidden(element: XmlElement): Boolean {
        if (element.attr("display")?.trim()?.lowercase() == "none") return true
        if (element.attr("visibility")?.trim()?.lowercase() == "hidden") return true
        return element.hasClassAny("hidden", "hide", "invisible")
    }

    /**
     * A MathML formula written out as text, for a reader that has no formula typesetter.
     *
     * The structure is kept in plain characters: fractions become `a/b`, scripts `x^2` and `x_i`,
     * roots `√(...)`, and a row reads left to right. Presentation only (`mstyle`, `mpadded`, and the
     * skipping tags) contributes nothing; its content is read through.
     */
    private fun mathText(node: XmlNode): String {
        val raw = when (node) {
            is XmlText -> node.text
            is XmlElement -> when (node.name) {
                "mi", "mn", "mo", "mtext", "ms" -> node.text()
                "mrow", "mstyle", "mpadded", "menclose", "mphantom", "semantics", "math" ->
                    mathRow(node)
                "mfrac" -> {
                    val parts = node.elements()
                    val numerator = parts.getOrNull(0)?.let(::mathText).orEmpty()
                    val denominator = parts.getOrNull(1)?.let(::mathText).orEmpty()
                    if (numerator.isEmpty() && denominator.isEmpty()) "" else "($numerator)/($denominator)"
                }
                "msup" -> {
                    val parts = node.elements()
                    val base = parts.getOrNull(0)?.let(::mathText).orEmpty()
                    val sup = parts.getOrNull(1)?.let(::mathText).orEmpty()
                    if (sup.isEmpty()) base else "$base^$sup"
                }
                "msub" -> {
                    val parts = node.elements()
                    val base = parts.getOrNull(0)?.let(::mathText).orEmpty()
                    val sub = parts.getOrNull(1)?.let(::mathText).orEmpty()
                    if (sub.isEmpty()) base else "${base}_$sub"
                }
                "msubsup" -> {
                    val parts = node.elements()
                    val base = parts.getOrNull(0)?.let(::mathText).orEmpty()
                    val sub = parts.getOrNull(1)?.let(::mathText).orEmpty()
                    val sup = parts.getOrNull(2)?.let(::mathText).orEmpty()
                    buildString {
                        append(base)
                        if (sub.isNotEmpty()) append("_$sub")
                        if (sup.isNotEmpty()) append("^$sup")
                    }
                }
                "msqrt" -> {
                    val inner = mathRow(node)
                    if (inner.isBlank()) "" else "√($inner)"
                }
                "mroot" -> {
                    val parts = node.elements()
                    val inner = parts.getOrNull(0)?.let(::mathText).orEmpty()
                    val index = parts.getOrNull(1)?.let(::mathText).orEmpty()
                    if (inner.isBlank()) "" else "$index√($inner)"
                }
                "mover" -> {
                    val parts = node.elements()
                    val base = parts.getOrNull(0)?.let(::mathText).orEmpty()
                    val over = parts.getOrNull(1)?.let(::mathText).orEmpty()
                    if (over.isEmpty()) base else "$base\u0305" // combining overline for bars
                }
                "munder" -> {
                    val parts = node.elements()
                    val base = parts.getOrNull(0)?.let(::mathText).orEmpty()
                    val under = parts.getOrNull(1)?.let(::mathText).orEmpty()
                    if (under.isEmpty()) base else "${base}_$under"
                }
                "munderover" -> {
                    val parts = node.elements()
                    val base = parts.getOrNull(0)?.let(::mathText).orEmpty()
                    val under = parts.getOrNull(1)?.let(::mathText).orEmpty()
                    val over = parts.getOrNull(2)?.let(::mathText).orEmpty()
                    buildString {
                        append(base)
                        if (under.isNotEmpty()) append("_$under")
                        if (over.isNotEmpty()) append("^$over")
                    }
                }
                "mfenced" -> {
                    val open = node.attr("open") ?: "("
                    val close = node.attr("close") ?: ")"
                    val inner = node.elements().joinToString(", ") { mathText(it) }
                    "$open$inner$close"
                }
                "mtable", "mtr" -> node.elements().filter { it.name == "mtr" || it.name == "mtd" }
                    .joinToString(" ; ") { row ->
                        if (row.name == "mtr") row.elements().joinToString(" & ") { mathText(it) }
                        else mathText(row)
                    }
                "mtd" -> mathRow(node)
                else -> mathRow(node)
            }
        }
        return raw.trim()
    }

    /** A MathML row: its element and stray text children, read left to right with single spaces. */
    private fun mathRow(element: XmlElement): String = element.children
        .mapNotNull { child ->
            val piece = mathText(child).trim()
            piece.takeIf { it.isNotEmpty() }
        }
        .joinToString(" ")

    /** Stylesheet declarations of an element with its `style` attribute applied on top. */
    private fun computedStyle(element: XmlElement): ComputedStyle {
        val declared = styleOf(element)
        val inline = element.attr("style")
        if (inline.isNullOrBlank()) return ComputedStyle(declared)
        return ComputedStyle(if (declared.isEmpty()) CssStylesheet.parseInline(inline) else declared + CssStylesheet.parseInline(inline))
    }

    /**
     * Nothing hidden is laid out, but EPUB 2 books keep their footnotes in hidden boxes that links
     * in the text point at, so anything a link refers to is kept as the text of that link's popup.
     */
    private fun collectNotesOf(element: XmlElement) {
        val id = element.attr("id")
        if (id != null && id in referencedIds && out.addNote(id, noteText(element))) return
        element.elements().forEach(::collectNotesOf)
    }

    /** Text of a footnote, one line per paragraph, since that is how a popup shows it. */
    private fun noteText(element: XmlElement): String {
        val paragraphs = element.elements().filter { it.name == "p" || it.name == "li" || it.name == "div" || it.name in HEADING_TAGS }
        return if (paragraphs.isEmpty()) element.text() else paragraphs.joinToString("\n", transform = ::noteText).trim()
    }

    private fun isFootnote(element: XmlElement): Boolean =
        element.attr("epub:type")?.split(' ', '\t')?.any { it.lowercase() in FOOTNOTE_TYPES } == true

    /** Whether a link leads to a note rather than to a place in the book. */
    private fun isNoteReference(link: XmlElement): Boolean =
        link.attr("epub:type")?.split(' ', '\t')?.any { it.equals("noteref", ignoreCase = true) } == true ||
            link.attr("role")?.split(' ', '\t')?.any { it.equals("doc-noteref", ignoreCase = true) } == true

    private fun looksLikeSceneBreak(text: String): Boolean {
        val compact = text.filterNot { it.isWhitespace() || it == '\u3000' }
        return compact.length in 3..MAX_SCENE_BREAK_LENGTH && compact.all { it in SCENE_BREAK_CHARS }
    }

    private fun collapse(text: String): String {
        val compacted = text.replace(WHITESPACE_RUN, " ")
        return if (compacted.any { it == ZERO_WIDTH_SPACE || it == BYTE_ORDER_MARK }) {
            compacted.filterNot { it == ZERO_WIDTH_SPACE || it == BYTE_ORDER_MARK }
        } else {
            compacted
        }
    }

    private fun pixelLength(value: String?): Int? = value?.trim()?.takeWhile { it.isDigit() }?.toIntOrNull()?.takeIf { it > 0 }

    // ---- class-name heuristics -------------------------------------------------------------------------------
    // Class names are the only structural hint most books give. They are read as a set of words
    // ("chapter-title", "chapTitle" → {chapter, title}) and matched conservatively.

    private fun classTokens(element: XmlElement): Set<String> {
        val classes = element.attr("class") ?: return emptySet()
        val tokens = HashSet<String>(4)
        for (raw in classes.split(' ', '\t', '\n')) {
            for (part in raw.split('-', '_', '.', '/')) {
                if (part.isNotEmpty()) tokens += splitCamelCase(part)
            }
        }
        return tokens
    }

    private fun splitCamelCase(word: String): List<String> {
        val parts = ArrayList<String>(2)
        val current = StringBuilder()
        for (c in word) {
            if (c.isDigit()) continue
            if (current.isNotEmpty() && c.isUpperCase() && !current.last().isUpperCase()) {
                parts += current.toString().lowercase()
                current.setLength(0)
            }
            current.append(c)
        }
        if (current.isNotEmpty()) parts += current.toString().lowercase()
        return parts
    }

    private fun styleFromTokens(tokens: Set<String>): BlockStyle? {
        if ("epigraph" in tokens || "quote" in tokens || "quotation" in tokens || "blockquote" in tokens) return BlockStyle.QUOTE
        if ("poem" in tokens || "verse" in tokens || "stanza" in tokens || "poetry" in tokens) return BlockStyle.POEM
        if ("footnote" in tokens || "endnote" in tokens || "notes" in tokens) return BlockStyle.NOTE
        if ("subtitle" in tokens) return BlockStyle.SUBTITLE
        if ("caption" in tokens) return BlockStyle.CAPTION

        val titleish = tokens.any { it in TITLEISH_TOKENS }
        if (titleish) {
            if ("book" in tokens || "doc" in tokens) return BlockStyle.TITLE
            return when {
                "chapter" in tokens || "chaptitle" in tokens || "h1" in tokens -> BlockStyle.HEADING1
                "section" in tokens || "h2" in tokens -> BlockStyle.HEADING2
                else -> BlockStyle.HEADING3
            }
        }
        if ("chapter" in tokens && ("number" in tokens || "num" in tokens)) return BlockStyle.HEADING1
        return null
    }

    private fun headingStyle(tag: String): BlockStyle = when (tag) {
        "h1" -> BlockStyle.HEADING1
        "h2" -> BlockStyle.HEADING2
        else -> BlockStyle.HEADING3
    }

    private companion object {
        const val LARGE_HEADING_SCALE = 1.45f
        const val SMALL_HEADING_SCALE = 1.2f
        const val NOTE_SCALE = 0.85f
        const val HEADING_LENGTH_LIMIT = 120
        const val SECTION_HEADING_LENGTH_LIMIT = 160
        const val TINY_IMAGE_PX = 24
        const val MAX_SCENE_BREAK_LENGTH = 24
        const val ZERO_WIDTH_SPACE = '\u200B'
        const val BYTE_ORDER_MARK = '\uFEFF'
        const val TABLE_CELL_SEPARATOR = " | "

        val BULLETS = listOf("•", "◦", "▪")
        val ROMAN_NUMERALS = listOf(
            1000 to "M", 900 to "CM", 500 to "D", 400 to "CD", 100 to "C", 90 to "XC",
            50 to "L", 40 to "XL", 10 to "X", 9 to "IX", 5 to "V", 4 to "IV", 1 to "I",
        )

        fun toLetters(value: Int): String {
            var n = value
            val out = StringBuilder()
            while (n > 0) {
                n--
                out.insert(0, 'a' + n % 26)
                n /= 26
            }
            return out.toString()
        }

        fun toRoman(value: Int): String {
            var n = value
            val out = StringBuilder()
            for ((number, symbol) in ROMAN_NUMERALS) {
                while (n >= number) {
                    out.append(symbol)
                    n -= number
                }
            }
            return out.toString()
        }

        val SCENE_BREAK_CHARS = "*-–—·•●○◆◇■□★☆✦✧✱※#~=˜^".toSet()
        val WHITESPACE_RUN = Regex("[\\s\\u00A0\\u3000\\u2002-\\u200A\\u202F\\u205F]+")

        val HEADING_TAGS = setOf("h1", "h2", "h3", "h4", "h5", "h6")
        val HEADING_STYLES = setOf(BlockStyle.HEADING1, BlockStyle.HEADING2, BlockStyle.HEADING3)
        val EMPHASISED_STYLES = setOf(BlockStyle.HEADING1, BlockStyle.HEADING2, BlockStyle.HEADING3, BlockStyle.TITLE, BlockStyle.SUBTITLE)

        val SKIPPED_ELEMENTS = setOf(
            "script", "style", "head", "title", "meta", "link", "base", "iframe", "object", "embed", "applet",
            "param", "video", "audio", "source", "track", "canvas", "map", "area", "input", "button", "select",
            "option", "optgroup", "datalist", "textarea", "template", "annotation", "annotation-xml", "desc",
            "defs", "metadata", "mstyle",
        )

        val TITLEISH_TOKENS = setOf("title", "heading", "head", "chaptitle", "titel", "titolo", "titre")
        val NO_INDENT_TOKENS = setOf("noindent", "nonindent", "nonindented", "hanging", "outdent", "indentnone")
        val INDENT_TOKENS = setOf("indent", "indentfirst", "firstindent", "textindent", "in1", "in2")
        val CENTER_TOKENS = setOf("center", "centered", "centre", "textcenter", "aligncenter")
        val RIGHT_TOKENS = setOf("textright", "alignright", "right")
        val BOLD_TOKENS = setOf("bold", "strong", "heavy", "black", "boldtext")
        val ITALIC_TOKENS = setOf("italic", "italics", "ital", "emphasis", "oblique")
        val HIDDEN_TOKENS = setOf("hidden", "hide", "invisible", "displaynone", "noprint", "offpage", "offscreen")

        /** `epub:type` values that mark the body of a footnote rather than a passage of the book. */
        val FOOTNOTE_TYPES = setOf("footnote", "endnote", "rearnote", "note")
    }
}
