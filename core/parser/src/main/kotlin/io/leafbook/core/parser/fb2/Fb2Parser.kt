package io.leafbook.core.parser.fb2

import io.leafbook.core.model.BlockStyle
import io.leafbook.core.model.BookFormat
import io.leafbook.core.model.BookMetadata
import io.leafbook.core.model.Chapter
import io.leafbook.core.model.ContentBlock
import io.leafbook.core.model.InlineStyle
import io.leafbook.core.model.TextAlignment
import io.leafbook.core.model.TocEntry
import io.leafbook.core.parser.CURRENT_CHAPTER
import io.leafbook.core.parser.InMemoryDocument
import io.leafbook.core.parser.LinkTarget
import io.leafbook.core.parser.ParseException
import io.leafbook.core.parser.build.BlockBuilder
import io.leafbook.core.parser.build.BuiltBlocks
import io.leafbook.core.parser.build.ParagraphBuffer
import io.leafbook.core.parser.build.concatBuilt
import io.leafbook.core.parser.encoding.CharsetDetector
import io.leafbook.core.parser.util.ChapterSplitter
import io.leafbook.core.parser.util.ImageSniffer
import io.leafbook.core.parser.util.ResourcePaths
import io.leafbook.core.parser.xml.LenientXmlParser
import io.leafbook.core.parser.xml.XmlElement
import io.leafbook.core.parser.xml.XmlNode
import io.leafbook.core.parser.xml.XmlText
import io.leafbook.core.parser.xml.documentElement
import java.util.Base64

/**
 * FictionBook 2.x, the standard format of Russian-language e-book libraries.
 *
 * Unlike EPUB this is one well-formed XML file with all images embedded as base64 `<binary>`
 * elements. Those are decoded and removed before the text is parsed, which keeps a book with
 * illustrations from being held in memory twice.
 */
object Fb2Parser {
    fun parse(bytes: ByteArray, fileName: String): InMemoryDocument {
        val raw = CharsetDetector.decode(bytes)
        val images = HashMap<String, ByteArray>()
        val text = extractBinaries(raw, images)
        val root = LenientXmlParser.parse(text).documentElement()
            ?: throw ParseException("This file is not a FictionBook document")
        if (root.name != "fictionbook" && root.descendants("title-info").none()) {
            throw ParseException("This file is not a FictionBook document")
        }

        val titleInfo = root.descendants("title-info").firstOrNull()
        val publishInfo = root.descendants("publish-info").firstOrNull()
        val language = titleInfo?.first("lang")?.text()?.lowercase()

        val chapters = ArrayList<Chapter>()
        val toc = ArrayList<TocEntry>()
        val anchorChapters = HashMap<String, Int>()
        val bodies = root.elements("body").ifEmpty { root.descendants("body").toList() }
        val mainBody = bodies.firstOrNull { it.attr("name").isNullOrBlank() } ?: bodies.firstOrNull()
            ?: throw ParseException("This FictionBook file has no text")

        val bookTitle = titleInfo?.first("book-title")?.text()?.takeIf { it.isNotBlank() }
            ?: fileName.substringBeforeLast('.').ifBlank { FALLBACK_TITLE }
        readBody(mainBody, depth = 0, chapters, toc, anchorChapters, fallbackTitle = bookTitle)
        // Footnotes and comments live in additional bodies; each becomes one chapter at the end.
        val notesTitle = if (language?.startsWith("zh") == true) NOTES_TITLE_CJK else NOTES_TITLE_LATIN
        for (notes in bodies.filter { it !== mainBody && it.attr("name")?.lowercase() in NOTES_BODY_NAMES }) {
            readBody(notes, depth = 1, chapters, toc, anchorChapters, forceSingle = true, fallbackTitle = notesTitle)
        }

        val split = ChapterSplitter.split(chapters)
        val metadata = BookMetadata(
            title = bookTitle,
            author = titleInfo?.elements("author").orEmpty().map(::authorName).filter { it.isNotBlank() }.distinct().joinToString(", "),
            language = language,
            publisher = publishInfo?.first("publisher")?.text()?.takeIf { it.isNotBlank() },
            description = titleInfo?.first("annotation")?.let(::annotationText),
            publishDate = publishInfo?.first("year")?.text()?.trim()?.takeIf { it.length in 3..10 },
            isbn = publishInfo?.first("isbn")?.text()?.trim()?.replace("-", "")?.takeIf { it.isNotEmpty() },
            subjects = (titleInfo?.elements("genre").orEmpty().map { it.text().trim() }.filter { it.isNotEmpty() } +
                titleInfo?.first("keywords")?.text()?.split(' ', ',', ';').orEmpty().map { it.trim() }.filter { it.isNotEmpty() })
                .map(Fb2Genres::label)
                .distinct(),
            seriesName = titleInfo?.first("sequence")?.attr("name")?.trim()?.takeIf { it.isNotEmpty() },
            seriesIndex = titleInfo?.first("sequence")?.attr("number")?.trim()?.toDoubleOrNull(),
            cover = titleInfo?.first("coverpage")?.descendants("image")?.firstOrNull()
                ?.attrAny("l:href", "xlink:href", "href")?.removePrefix("#")?.let { images[it] },
            format = BookFormat.FB2,
            chapterCount = split.chapters.size,
            chapterSizes = split.chapters.map { it.charCount.toLong() },
        )
        return InMemoryDocument(
            metadata = metadata,
            chapters = split.chapters,
            toc = split.remapToc(toc),
            imageResolver = { source -> images[source.removePrefix("#")] },
            linkResolver = { link -> resolveLink(link, anchorChapters) },
        )
    }

    private fun resolveLink(link: String, anchorChapters: Map<String, Int>): LinkTarget? {
        if (link.startsWith("#")) {
            val anchor = link.substring(1)
            if (anchor.isEmpty()) return null
            return LinkTarget.Internal(anchorChapters[anchor] ?: CURRENT_CHAPTER, anchor)
        }
        return if (link.startsWith("http://", ignoreCase = true) || link.startsWith("https://", ignoreCase = true)) {
            LinkTarget.External(link)
        } else {
            null
        }
    }

    // ---- structure ---------------------------------------------------------------------------------------------

    /** Adds one chapter per top-level section of [body]. With [forceSingle] everything becomes one chapter. */
    private fun readBody(
        body: XmlElement,
        depth: Int,
        chapters: MutableList<Chapter>,
        toc: MutableList<TocEntry>,
        anchorChapters: MutableMap<String, Int>,
        fallbackTitle: String,
        forceSingle: Boolean = false,
    ) {
        val sections = body.elements("section")
        if (sections.isEmpty() || forceSingle) {
            val built = Fb2Converter().convertBody(body, depth)
            addChapter(built, titleOf(body) ?: fallbackTitle, chapters, toc, anchorChapters)
            return
        }
        // A body-level title (the book title) belongs to the first chapter.
        val introduction = body.children.takeWhile { it !is XmlElement || it.name != "section" }
        var pending = Fb2Converter().convertBlocks(introduction, depth)
        for ((position, section) in sections.withIndex()) {
            val built = Fb2Converter().convertSection(section, depth)
            val title = titleOf(section) ?: ""
            // A short untitled section is a dedication or an epigraph page: keep it with its neighbour.
            val mergeForward = built.blocks.sumOf { if (it is ContentBlock.TextBlock) it.length else 0 } < MIN_SECTION_CHARS &&
                title.isBlank() && position < sections.lastIndex
            if (mergeForward) {
                pending = merge(pending, built)
                continue
            }
            val merged = merge(pending, built)
            pending = BuiltBlocks(emptyList(), emptyMap())
            addChapter(merged, title.ifBlank { fallbackTitle }, chapters, toc, anchorChapters)
        }
        if (pending.blocks.isNotEmpty()) addChapter(pending, fallbackTitle, chapters, toc, anchorChapters)
    }

    private fun merge(first: BuiltBlocks, second: BuiltBlocks): BuiltBlocks = concatBuilt(first, second)

    private fun addChapter(
        built: BuiltBlocks,
        title: String,
        chapters: MutableList<Chapter>,
        toc: MutableList<TocEntry>,
        anchorChapters: MutableMap<String, Int>,
    ) {
        val index = chapters.size
        chapters += Chapter(index, title, built.blocks, built.anchors)
        toc += TocEntry(title = title, chapterIndex = index)
        for (anchor in built.anchors.keys) anchorChapters.putIfAbsent(anchor, index)
    }

    private fun titleOf(element: XmlElement): String? = element.first("title")
        ?.elements("p")
        ?.firstOrNull { it.text().isNotBlank() }
        ?.text()

    private fun authorName(author: XmlElement): String {
        val name = listOf("first-name", "middle-name", "last-name")
            .mapNotNull { author.first(it)?.text()?.takeIf { part -> part.isNotBlank() } }
            .joinToString(" ")
        return name.ifBlank { author.first("nickname")?.text().orEmpty() }
    }

    private fun annotationText(annotation: XmlElement): String? {
        val text = annotation.descendants("p").map { it.text() }.filter { it.isNotBlank() }.joinToString("\n")
        return text.ifBlank { annotation.text() }.takeIf { it.isNotBlank() }?.take(MAX_ANNOTATION_LENGTH)
    }

    /** Decodes every `<binary>` image and returns the document text without them. */
    private fun extractBinaries(text: String, into: MutableMap<String, ByteArray>): String {
        if (!text.contains("<binary")) return text
        val out = StringBuilder(text.length)
        var copied = 0
        for (match in BINARY.findAll(text)) {
            out.append(text, copied, match.range.first)
            copied = match.range.last + 1
            val id = ID_ATTRIBUTE.find(match.groupValues[1])?.groupValues?.get(1) ?: continue
            val payload = match.groupValues[2]
            if (payload.length > MAX_BINARY_CHARS) continue
            val bytes = try {
                Base64.getDecoder().decode(payload.filterNot { it.isWhitespace() })
            } catch (e: IllegalArgumentException) {
                continue
            }
            if (bytes.size <= MAX_IMAGE_BYTES && ImageSniffer.isBitmap(bytes)) into[id] = bytes
        }
        out.append(text, copied, text.length)
        return out.toString()
    }

    // ---- text --------------------------------------------------------------------------------------------------

    /** Converts the children of one section into blocks. A new instance is used per chapter. */
    private class Fb2Converter {
        private val builder = BlockBuilder()
        private var paragraph: ParagraphBuffer? = null
        private var paragraphStyle = BlockStyle.BODY
        private var paragraphAlign: TextAlignment? = null
        private var paragraphKeep = false

        fun convertBody(body: XmlElement, depth: Int): BuiltBlocks {
            for (child in body.children) processNode(child, depth)
            flush()
            return builder.build()
        }

        fun convertSection(section: XmlElement, depth: Int): BuiltBlocks {
            builder.anchor(section.attr("id"))
            return convertBlocks(section.children, depth)
        }

        fun convertBlocks(nodes: List<XmlNode>, depth: Int): BuiltBlocks {
            for (node in nodes) processNode(node, depth)
            flush()
            return builder.build()
        }

        private fun processNode(node: XmlNode, depth: Int) {
            when (node) {
                is XmlText -> if (node.text.any { !it.isWhitespace() }) {
                    startParagraph(BlockStyle.BODY)
                    appendInline(node, emptySet(), null)
                }
                is XmlElement -> processElement(node, depth)
            }
        }

        private fun processElement(element: XmlElement, depth: Int) {
            builder.anchor(element.attr("id"))
            when (element.name) {
                "title" -> {
                    flush()
                    element.elements("p").filter { it.text().isNotBlank() }.forEachIndexed { index, paragraph ->
                        val style = when {
                            index > 0 -> BlockStyle.SUBTITLE
                            depth == 0 -> BlockStyle.HEADING1
                            else -> BlockStyle.HEADING2
                        }
                        builder.addText(paragraph.text(), style = style, align = TextAlignment.START, indent = false, keepWithNext = true)
                    }
                }
                "epigraph" -> {
                    flush()
                    for (child in element.children) {
                        val part = child as? XmlElement ?: continue
                        when (part.name) {
                            "p" -> builder.addText(part.text(), style = BlockStyle.QUOTE, indent = false)
                            "text-author" -> builder.addText(part.text(), style = BlockStyle.CAPTION, align = TextAlignment.END, indent = false)
                            "cite" -> part.elements("p").forEach { builder.addText(it.text(), style = BlockStyle.QUOTE, indent = false) }
                        }
                    }
                }
                "poem" -> {
                    flush()
                    for (child in element.children) {
                        val part = child as? XmlElement ?: continue
                        when (part.name) {
                            "title" -> part.elements("p").forEach { builder.addText(it.text(), style = BlockStyle.SUBTITLE, indent = false, keepWithNext = true) }
                            "subtitle" -> if (part.text().isNotBlank()) builder.addText(part.text(), style = BlockStyle.SUBTITLE, indent = false, keepWithNext = true)
                            "stanza" -> {
                                val verse = part.elements("v").joinToString("\n") { it.text() }.trim()
                                if (verse.isNotBlank()) builder.addText(verse, style = BlockStyle.POEM, indent = false)
                            }
                            "text-author" -> if (part.text().isNotBlank()) {
                                builder.addText(part.text(), style = BlockStyle.CAPTION, align = TextAlignment.END, indent = false)
                            }
                        }
                    }
                }
                "cite" -> {
                    flush()
                    element.elements("p").filter { it.text().isNotBlank() }.forEach { builder.addText(it.text(), style = BlockStyle.QUOTE, indent = false) }
                }
                "subtitle" -> standalone(BlockStyle.SUBTITLE, TextAlignment.START, keep = true) { element.text() }
                "text-author" -> standalone(BlockStyle.CAPTION, TextAlignment.END) { element.text() }
                "date" -> standalone(BlockStyle.CAPTION, TextAlignment.END) { element.text() }
                "table" -> addTable(element)
                "section" -> {
                    flush()
                    for (child in element.children) processNode(child, depth + 1)
                    flush()
                }
                "empty-line" -> flush()
                "p" -> {
                    startParagraph(BlockStyle.BODY)
                    for (child in element.children) appendInline(child, emptySet(), null)
                    flush()
                }
                "image" -> {
                    flush()
                    addImage(element)
                }
                "style", "strong", "emphasis", "a", "sub", "sup", "code", "strikethrough", "underline" -> {
                    // Inline markup placed directly in a section without a paragraph around it.
                    startParagraph(BlockStyle.BODY)
                    appendInline(element, emptySet(), null)
                }
                else -> for (child in element.children) processNode(child, depth)
            }
        }

        /** Emits a single-paragraph block if [text] yields anything. */
        private fun standalone(style: BlockStyle, align: TextAlignment, keep: Boolean = false, text: () -> String) {
            flush()
            val value = text().replace(WHITESPACE, " ").trim()
            if (value.isNotBlank()) builder.addText(value, style = style, align = align, indent = false, keepWithNext = keep)
        }

        private fun addTable(table: XmlElement) {
            flush()
            for (row in table.descendants("tr")) {
                val cells = row.elements().filter { it.name == "td" || it.name == "th" }.map { it.text() }.filter { it.isNotBlank() }
                if (cells.isNotEmpty()) builder.addText(cells.joinToString(" | "), style = BlockStyle.LIST_ITEM, align = TextAlignment.START, indent = false)
            }
        }

        private fun addImage(element: XmlElement) {
            val href = element.attrAny("l:href", "xlink:href", "href")?.trim().orEmpty()
            val source = href.removePrefix("#")
            if (source.isEmpty() || ResourcePaths.isAbsoluteUrl(source)) return
            builder.addImage("#$source", element.attr("alt")?.takeIf { it.isNotBlank() })
        }

        private fun startParagraph(style: BlockStyle) {
            paragraph?.let { return }
            paragraphStyle = style
            paragraphAlign = null
            paragraphKeep = false
            paragraph = ParagraphBuffer(style, null, null, false, null)
        }

        private fun flush() {
            val buffer = paragraph ?: return
            paragraph = null
            val block = buffer.toBlock() ?: return
            builder.addText(block.text, block.spans, style = paragraphStyle, align = paragraphAlign, indent = block.indent, keepWithNext = paragraphKeep)
        }

        private fun appendInline(node: XmlNode, styles: Set<InlineStyle>, link: String?) {
            when (node) {
                is XmlText -> paragraph?.append(collapse(node.text), styles, link)
                is XmlElement -> {
                    val name = node.name
                    if (name == "image") {
                        flush()
                        addImage(node)
                        return
                    }
                    val added = when (name) {
                        "emphasis" -> InlineStyle.ITALIC
                        "strong" -> InlineStyle.BOLD
                        "sub" -> InlineStyle.SUBSCRIPT
                        "sup" -> InlineStyle.SUPERSCRIPT
                        "code" -> InlineStyle.MONOSPACE
                        "strikethrough" -> InlineStyle.STRIKE
                        "underline" -> InlineStyle.UNDERLINE
                        "style" -> styleByName(node.attr("name"))
                        else -> null
                    }
                    val innerStyles = if (added == null) styles else styles + added
                    val innerLink = if (name == "a") node.attrAny("l:href", "xlink:href", "href") ?: link else link
                    for (child in node.children) appendInline(child, innerStyles, innerLink)
                }
            }
        }

        private fun collapse(text: String): String = text.replace(WHITESPACE, " ")

        private fun styleByName(name: String?): InlineStyle? {
            val value = name?.lowercase() ?: return null
            return when {
                value.contains("bold") || value.contains("strong") -> InlineStyle.BOLD
                value.contains("italic") || value.contains("emphasis") -> InlineStyle.ITALIC
                else -> null
            }
        }
    }

    /** Human-readable names for the genre codes of the FictionBook genre classification. */
    private object Fb2Genres {
        private val LABELS = mapOf(
            "sf_science_fiction" to "Science Fiction",
            "sf_fantasy" to "Fantasy",
            "sf_horror" to "Horror",
            "sf_humor" to "Humor",
            "sf_action" to "Action",
            "sf_epic" to "Epic",
            "sf_heroic" to "Heroic Fantasy",
            "sf_detective" to "Detective",
            "sf_mystic" to "Mystic",
            "sf_space" to "Space Opera",
            "sf_social" to "Social SF",
            "sf_cyberpunk" to "Cyberpunk",
            "sf_postapocalyptic" to "Post-apocalyptic",
            "detective" to "Detective",
            "detective_cozy" to "Cozy Mystery",
            "detective_crime" to "Crime",
            "detective_police" to "Police Procedural",
            "detective_spy" to "Espionage",
            "detective_hard" to "Hard-boiled",
            "action" to "Action",
            "prose" to "Prose",
            "prose_su_realistics" to "Realism",
            "prose_classic" to "Classics",
            "prose_history" to "Historical",
            "prose_contemporary" to "Contemporary",
            "proose_det_classic" to "Classics",
            "love" to "Romance",
            "love_detective" to "Romantic Mystery",
            "love_sf" to "Romantic SF",
            "love_contemporary" to "Contemporary Romance",
            "love_history" to "Historical Romance",
            "love_short" to "Short Romance",
            "love_erotica" to "Erotica",
            "adventure" to "Adventure",
            "adventure_sea" to "Sea Adventures",
            "adventure_travel" to "Travel",
            "adventure_western" to "Western",
            "children" to "Children",
            "children_fairyts" to "Fairy Tales",
            "children_poetry" to "Children's Poetry",
            "children_prose" to "Children's Stories",
            "children_tale" to "Tales",
            "poetry" to "Poetry",
            "poetry_antique" to "Ancient Poetry",
            "poetry_east" to "Eastern Poetry",
            "poetry_modern" to "Modern Poetry",
            "poetry_rus_classic" to "Russian Classics",
            "poetry_rus_modern" to "Modern Russian Poetry",
            "drama" to "Drama",
            "drama_antique" to "Ancient Drama",
            "drama_rus_classic" to "Russian Drama",
            "antique" to "Ancient",
            "antique_ant" to "Antiquity",
            "antique_european" to "European Antiquity",
            "antique_russian" to "Old Russian",
            "antique_east" to "Eastern",
            "antique_myths" to "Myths",
            "science" to "Science",
            "science_history" to "History",
            "science_psychology" to "Psychology",
            "science_culture" to "Culture",
            "science_religion" to "Religion",
            "science_philosophy" to "Philosophy",
            "science_politics" to "Politics",
            "science_social" to "Social Science",
            "science_economics" to "Economics",
            "science_jurisprudence" to "Law",
            "science_linguistic" to "Linguistics",
            "science_medicine" to "Medicine",
            "science_phys" to "Physics",
            "science_math" to "Mathematics",
            "science_tech" to "Technology",
            "science_computers" to "Computers",
            "science_programming" to "Programming",
            "science_biology" to "Biology",
            "science_chem" to "Chemistry",
            "science_astronomy" to "Astronomy",
            "science_geology" to "Geology",
            "science_geography" to "Geography",
            "science_ecology" to "Ecology",
            "science_pedagogy" to "Pedagogy",
            "science_philology" to "Philology",
            "science_libraryscience" to "Library Science",
            "science_critic" to "Criticism",
            "science_literature" to "Literary Studies",
            "science_publicism" to "Publicism",
            "nonfiction" to "Non-fiction",
            "nonfiction_biography" to "Biography",
            "nonfiction_memoirs" to "Memoirs",
            "nonfiction_essay" to "Essays",
            "nonfiction_publicism" to "Journalism",
            "nonfiction_science" to "Popular Science",
            "nonfiction_history" to "History",
            "nonfiction_military" to "Military",
            "nonfiction_travel_notes" to "Travel Notes",
            "reference" to "Reference",
            "reference_encyclopedia" to "Encyclopedia",
            "reference_dictionary" to "Dictionary",
            "reference_ref" to "Reference",
            "reference_guide" to "Guide",
            "home" to "Home",
            "home_cooking" to "Cooking",
            "home_pets" to "Pets",
            "home_crafts" to "Crafts",
            "home_garden" to "Gardening",
            "home_health" to "Health",
            "home_sex" to "Sex",
            "home_sport" to "Sports",
            "humor" to "Humor",
            "humor_anecdote" to "Anecdotes",
            "humor_prose" to "Humorous Prose",
            "humor_verse" to "Humorous Verse",
            "memoirs" to "Memoirs",
            "business" to "Business",
            "economics" to "Economics",
            "design" to "Design",
            "job_hunting" to "Job Hunting",
            "management" to "Management",
            "marketing" to "Marketing",
            "banking" to "Banking",
            "stock" to "Stock Market",
            "accounting" to "Accounting",
            "global_economy" to "Global Economy",
            "paper_work" to "Paperwork",
            "org_behavior" to "Organisational Behaviour",
            "personal_finance" to "Personal Finance",
            "real_estate" to "Real Estate",
            "small_business" to "Small Business",
            "trade" to "Trade",
            "industry" to "Industry",
        )

        fun label(code: String): String = LABELS[code.lowercase()] ?: code.replace('_', ' ')
    }

    private const val MIN_SECTION_CHARS = 200
    private const val MAX_ANNOTATION_LENGTH = 5000
    private const val MAX_IMAGE_BYTES = 24 * 1024 * 1024
    private const val MAX_BINARY_CHARS = 32 * 1024 * 1024
    private const val FALLBACK_TITLE = "Untitled"
    private const val NOTES_TITLE_CJK = "注释"
    private const val NOTES_TITLE_LATIN = "Notes"

    private val NOTES_BODY_NAMES = setOf("notes", "comments", "footnotes")
    private val WHITESPACE = Regex("\\s+")
    private val BINARY = Regex("<binary\\b([^>]*)>([^<]*)</binary>", RegexOption.IGNORE_CASE)
    private val ID_ATTRIBUTE = Regex("""\bid\s*=\s*["']([^"']+)["']""", RegexOption.IGNORE_CASE)
}
