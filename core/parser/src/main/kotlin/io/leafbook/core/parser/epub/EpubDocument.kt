package io.leafbook.core.parser.epub

import io.leafbook.core.common.coroutines.AppDispatchers
import io.leafbook.core.common.coroutines.DefaultAppDispatchers
import io.leafbook.core.model.BookFormat
import io.leafbook.core.model.BookMetadata
import io.leafbook.core.model.Chapter
import io.leafbook.core.model.ContentBlock
import io.leafbook.core.model.TocEntry
import io.leafbook.core.parser.BookDocument
import io.leafbook.core.parser.CURRENT_CHAPTER
import io.leafbook.core.parser.LinkTarget
import io.leafbook.core.parser.MAX_ENTRY_BYTES
import io.leafbook.core.parser.ParseException
import io.leafbook.core.parser.encoding.CharsetDetector
import io.leafbook.core.parser.html.CssStylesheet
import io.leafbook.core.parser.html.HtmlToBlocks
import io.leafbook.core.parser.readBounded
import io.leafbook.core.parser.util.ImageSniffer
import io.leafbook.core.parser.util.ResourcePaths
import io.leafbook.core.parser.xml.LenientXmlParser
import io.leafbook.core.parser.xml.XmlElement
import io.leafbook.core.parser.xml.collapseWhitespace
import io.leafbook.core.parser.xml.documentElement
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withContext
import java.io.ByteArrayInputStream
import java.io.File
import java.io.InputStream
import java.util.Base64
import java.util.zip.ZipEntry
import java.util.zip.ZipFile

/**
 * An EPUB 2/3 container.
 *
 * The zip stays open for random access. Only `container.xml`, the package document and, for the
 * cover and table of contents, a few extra files are read up front; chapter bodies are decoded on
 * demand and a few of them are kept in an LRU cache so paging back and forth across a chapter
 * boundary does not re-parse anything.
 */
class EpubDocument(
    file: File,
    private val dispatchers: AppDispatchers = DefaultAppDispatchers,
    /** Title for a book whose package document names none: by default the file's own name. */
    fallbackTitle: String = file.nameWithoutExtension,
) : BookDocument {
    private class ManifestItem(
        val id: String,
        val href: String,
        val mediaType: String,
        val properties: Set<String>,
        val fallback: String?,
    ) {
        val isHtml: Boolean
            get() = mediaType in HTML_MEDIA_TYPES ||
                ResourcePaths.fileNameOf(href).substringAfterLast('.', "").lowercase() in HTML_EXTENSIONS
        /** Bitmaps only: the reader cannot render SVG, so those follow their fallback like any other unreadable item. */
        val isImage: Boolean
            get() = mediaType.startsWith("image/") && mediaType != SVG_MEDIA_TYPE
    }

    private class SpineItem(val href: String, val mediaType: String)

    private class PackageInfo(
        val metadata: BookMetadata,
        val spine: List<SpineItem>,
        val toc: List<TocEntry>,
    )

    private val zip: ZipFile = try {
        ZipFile(file)
    } catch (e: Exception) {
        throw ParseException("Not a readable EPUB file", e)
    }

    /** Entries by lower-cased path, for books whose hrefs differ from the archive in case only. */
    private val entriesByLowerCase: Map<String, ZipEntry> by lazy {
        val index = HashMap<String, ZipEntry>()
        try {
            val enumeration = zip.entries()
            while (enumeration.hasMoreElements()) {
                val entry = enumeration.nextElement()
                if (!entry.isDirectory && entry.name.lowercase() !in index) index[entry.name.lowercase()] = entry
            }
        } catch (e: Exception) {
            // A damaged archive directory: lookups then work with exact names only.
        }
        index
    }

    private val spine: List<SpineItem>
    private val spineIndexByHref: Map<String, Int>
    private val stylesheetCache = HashMap<String, CssStylesheet>()
    private val chapterCache = object : LinkedHashMap<Int, Chapter>(CACHE_CAPACITY, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Int, Chapter>?): Boolean = size > CACHE_CAPACITY
    }
    private val cacheLock = Any()

    override val metadata: BookMetadata
    override val toc: List<TocEntry>
    override val chapterTitles: List<String>

    override val chapterCount: Int get() = spine.size

    init {
        // A half-opened book must not hold on to its file handle, and a damaged archive must
        // surface as the reader's "cannot open" case rather than as a zip library exception.
        val info = try {
            readPackageDocument(file.nameWithoutExtension)
        } catch (e: ParseException) {
            runCatching { zip.close() }
            throw e
        } catch (e: Exception) {
            runCatching { zip.close() }
            throw ParseException("This file could not be read as an EPUB", e)
        }
        metadata = info.metadata
        spine = info.spine
        toc = info.toc
        spineIndexByHref = spine.withIndex().associate { (index, item) -> ResourcePaths.normalize(item.href) to index }
        chapterTitles = chapterTitlesOf(spine, toc)
    }

    /**
     * The title of every chapter, in reading order.
     *
     * The table of contents is read once, not once per chapter: a book with a thousand chapters
     * and a thousand entries would otherwise be read a million times over, which is the
     * slowest part of opening a big book by far.
     *
     * The chapter's own name is the one the table of contents gives it, and the shallowest
     * entry wins: a chapter that is also a part of a part is named by the part it belongs to.
     */
    private fun chapterTitlesOf(spine: List<SpineItem>, toc: List<TocEntry>): List<String> {
        val byChapter = HashMap<Int, TocEntry>()
        for (entry in toc) {
            val known = byChapter[entry.chapterIndex]
            if (known == null || entry.level < known.level) byChapter[entry.chapterIndex] = entry
        }
        return List(spine.size) { index ->
            val fromToc = byChapter[index]?.title
            if (!fromToc.isNullOrBlank()) {
                fromToc
            } else {
                val name = ResourcePaths.fileNameOf(spine[index].href).substringBeforeLast('.')
                name.replace('_', ' ').trim()
            }
        }
    }

    /** Reads `META-INF/container.xml` and follows it to the package document. */
    private fun readPackageDocument(fallbackTitle: String): PackageInfo {
        val container = readEntry("META-INF/container.xml")?.let { LenientXmlParser.parse(decode(it)) }
        val packagePath = container?.descendants("rootfile")?.firstOrNull()
            ?.attr("full-path")?.trim()?.takeIf { it.isNotEmpty() }
            ?.let { ResourcePaths.normalize(ResourcePaths.percentDecode(it)) }
            // A converted book can ship an OPF without a container pointer. detect() already
            // accepts it as an EPUB, so the parser must find the package document the same way.
            ?: findPackageDocumentPath()
            ?: throw ParseException("This file is not an EPUB: META-INF/container.xml is missing")
        val directory = ResourcePaths.directoryOf(packagePath)
        val opf = readEntry(packagePath)?.let { LenientXmlParser.parse(decode(it)).documentElement() }
            ?: throw ParseException("The EPUB package document is missing or unreadable")
        return readPackage(opf, directory, fallbackTitle)
    }

    /** First OPF in the archive, used when the container document is absent or unusable. */
    private fun findPackageDocumentPath(): String? {
        val entries = zip.entries()
        while (entries.hasMoreElements()) {
            val name = entries.nextElement().name
            if (!name.contains("__MACOSX", ignoreCase = true) && name.endsWith(".opf", ignoreCase = true)) {
                return ResourcePaths.normalize(name)
            }
        }
        return null
    }

    // ---- package document --------------------------------------------------------------------------------------

    private fun readPackage(opf: XmlElement, directory: String, fallbackTitle: String): PackageInfo {
        val manifest = opf.descendants("manifest").firstOrNull()?.elements("item").orEmpty().mapNotNull { element ->
            val id = element.attr("id")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val href = element.attr("href")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            ManifestItem(
                id = id,
                href = ResourcePaths.resolve(directory, href),
                mediaType = element.attr("media-type")?.trim()?.lowercase().orEmpty(),
                properties = element.attr("properties")?.split(' ', '\t', '\n')?.filter { it.isNotBlank() }?.toSet() ?: emptySet(),
                fallback = element.attr("fallback")?.takeIf { it.isNotBlank() },
            )
        }
        val byId = manifest.associateBy { it.id }

        // Reading order. Spine items that are not documents (inline SVG, for instance) follow their
        // declared fallback chain to something readable; image items become single-image chapters.
        val readingOrder = ArrayList<SpineItem>()
        opf.descendants("spine").firstOrNull()?.elements("itemref")?.forEach { reference ->
            var item = byId[reference.attr("idref")] ?: return@forEach
            var hops = 0
            while (!item.isHtml && !item.isImage && item.fallback != null && hops++ < MAX_FALLBACK_HOPS) {
                item = byId[item.fallback] ?: break
            }
            if (item.isHtml || item.isImage) readingOrder += SpineItem(item.href, item.mediaType)
        }
        if (readingOrder.isEmpty()) throw ParseException("This EPUB has no readable content")

        val indexByPath = readingOrder.withIndex().associate { (index, item) -> ResourcePaths.normalize(item.href) to index }
        val toc = buildToc(opf, manifest, byId, readingOrder) { href ->
            val path = ResourcePaths.normalize(ResourcePaths.resolve(directory, ResourcePaths.stripFragment(href)))
            indexByPath[path]?.let { it to ResourcePaths.fragmentOf(href) }
        }
        val metadata = readMetadata(opf, directory, fallbackTitle, manifest, byId, readingOrder)
        return PackageInfo(metadata, readingOrder, toc)
    }

    private fun buildToc(
        opf: XmlElement,
        manifest: List<ManifestItem>,
        byId: Map<String, ManifestItem>,
        readingOrder: List<SpineItem>,
        locate: (String) -> Pair<Int, String?>?,
    ): List<TocEntry> {
        // The EPUB 3 navigation document is authoritative when present; the NCX is its EPUB 2 mirror
        // and is often stale in converted books.
        val navigation = manifest.firstOrNull { "nav" in it.properties }
        val fromNavigation = navigation?.href?.let { readEntry(it) }?.let { parseNavigationDocument(decode(it), locate) }.orEmpty()
        val ncxId = opf.descendants("spine").firstOrNull()?.attr("toc")
        val ncx = ncxId?.let { byId[it] } ?: manifest.firstOrNull { it.mediaType == NCX_MEDIA_TYPE || it.href.endsWith(".ncx", ignoreCase = true) }
        val entries = if (fromNavigation.isNotEmpty()) {
            fromNavigation
        } else {
            ncx?.href?.let { readEntry(it) }?.let { parseNcx(decode(it), locate) }.orEmpty()
        }
        // Without a usable table of contents the reader names each chapter from its first heading.
        return entries.ifEmpty { readingOrder.indices.map { TocEntry(title = "", chapterIndex = it) } }
    }

    private fun parseNcx(text: String, locate: (String) -> Pair<Int, String?>?): List<TocEntry> {
        val entries = ArrayList<TocEntry>()
        fun visit(navPoint: XmlElement, level: Int) {
            val label = navPoint.first("navlabel")?.descendants("text")?.firstOrNull()?.text().orEmpty()
            val source = navPoint.first("content")?.attr("src").orEmpty()
            locate(source)?.let { (chapter, fragment) ->
                if (label.isNotBlank()) entries += TocEntry(title = label, chapterIndex = chapter, level = level, anchor = fragment)
            }
            // Nested points follow the parent's own content, so the depth is the nesting depth.
            navPoint.elements("navpoint").forEach { visit(it, level + 1) }
        }
        LenientXmlParser.parse(text).descendants("navmap").firstOrNull()?.elements("navpoint")?.forEach { visit(it, 0) }
        return entries
    }

    private fun parseNavigationDocument(text: String, locate: (String) -> Pair<Int, String?>?): List<TocEntry> {
        val document = LenientXmlParser.parse(text, htmlRules = true)
        val nav = document.descendants("nav").firstOrNull { it.attr("epub:type")?.contains("toc") == true }
            ?: document.descendants("nav").firstOrNull()
            ?: return emptyList()
        val entries = ArrayList<TocEntry>()
        fun visit(list: XmlElement, level: Int) {
            for (item in list.elements("li")) {
                val labelSource = item.elements().firstOrNull { it.name == "a" || it.name == "span" }
                val label = labelSource?.text().orEmpty()
                val href = labelSource?.attrAny("href", "xlink:href")
                if (href != null && label.isNotBlank()) {
                    locate(href)?.let { (chapter, fragment) ->
                        entries += TocEntry(title = label, chapterIndex = chapter, level = level, anchor = fragment)
                    }
                }
                item.elements().filter { it.name == "ol" || it.name == "ul" }.forEach { visit(it, level + 1) }
            }
        }
        nav.elements().filter { it.name == "ol" || it.name == "ul" }.forEach { visit(it, 0) }
        return entries
    }

    private fun readMetadata(
        opf: XmlElement,
        directory: String,
        fallbackTitle: String,
        manifest: List<ManifestItem>,
        byId: Map<String, ManifestItem>,
        readingOrder: List<SpineItem>,
    ): BookMetadata {
        val metadataElement = opf.descendants("metadata").firstOrNull()
        fun values(tag: String): List<String> = metadataElement?.elements(tag)
            ?.map { it.text() }
            ?.filter { it.isNotBlank() }
            ?: emptyList()

        val creators = metadataElement?.elements("creator").orEmpty().filter { it.text().isNotBlank() }
        val primaryCreators = creators.filter { element ->
            val role = element.attrAny("opf:role", "role")
            role == null || role.equals("aut", ignoreCase = true)
        }.ifEmpty { creators }
        // `file-as` is the form a bookstore sorts by ("Liu, Cixin"); the element's text is the name readers know.
        val authors = primaryCreators
            .map { it.text() }
            .distinct()

        val series = readSeries(metadataElement)

        return BookMetadata(
            title = values("title").firstOrNull() ?: fallbackTitle,
            author = authors.joinToString(", "),
            language = values("language").firstOrNull(),
            publisher = values("publisher").firstOrNull(),
            description = values("description").firstOrNull()?.let(::plainText)?.take(MAX_DESCRIPTION_LENGTH),
            publishDate = values("date").firstOrNull()?.let(::normalizeDate),
            isbn = metadataElement?.elements("identifier").orEmpty().firstNotNullOfOrNull { element ->
                val text = element.text()
                val trusted = element.attrAny("opf:scheme", "scheme").equals("ISBN", ignoreCase = true) ||
                    text.contains("isbn", ignoreCase = true)
                isbnOf(text, trusted)
            },
            subjects = values("subject").map { it.trim() }.filter { it.isNotEmpty() }.distinct().take(MAX_SUBJECTS),
            seriesName = series?.first,
            seriesIndex = series?.second,
            cover = findCover(opf, directory, manifest, byId, readingOrder),
            format = BookFormat.EPUB,
            chapterCount = readingOrder.size,
            chapterSizes = readingOrder.map { item -> findEntry(item.href)?.size ?: 0L },
        )
    }

    /** `(name, position)`: calibre's two meta tags, or the EPUB 3.1 `belongs-to-collection` model. */
    private fun readSeries(metadataElement: XmlElement?): Pair<String, Double?>? {
        val metas = metadataElement?.elements("meta").orEmpty()
        metas.firstOrNull { it.attr("name") == "calibre:series" }?.attr("content")?.takeIf { it.isNotBlank() }?.let { name ->
            val position = metas.firstOrNull { it.attr("name") == "calibre:series_index" }?.attr("content")?.trim()?.toDoubleOrNull()
            return name to position
        }
        val collection = metas.firstOrNull { it.attr("property") == "belongs-to-collection" } ?: return null
        val name = collection.text().takeIf { it.isNotBlank() } ?: return null
        val id = collection.attr("id")
        val position = metas.firstOrNull { it.attr("refines") == "#$id" && it.attr("property") == "group-position" }
            ?.text()?.trim()?.toDoubleOrNull()
        return name to position
    }

    private fun findCover(
        opf: XmlElement,
        directory: String,
        manifest: List<ManifestItem>,
        byId: Map<String, ManifestItem>,
        readingOrder: List<SpineItem>,
    ): ByteArray? {
        val declaredCoverId = opf.descendants("metadata").firstOrNull()?.elements("meta")
            ?.firstOrNull { it.attr("name") == "cover" }?.attr("content")
        val images = buildList {
            declaredCoverId?.let { byId[it] }?.takeIf { it.isImage }?.let(::add)
            manifest.filter { "cover-image" in it.properties }.forEach(::add)
            manifest.firstOrNull { it.isImage && COVER_FILE_NAME.containsMatchIn(it.href.lowercase()) }?.let(::add)
        }
        images.firstNotNullOfOrNull { imageBytesOf(it.href) }?.let { return it }

        // Otherwise the cover is a bitmap inside an XHTML page: an EPUB 2 guide reference, or a file named like one.
        val pages = buildList {
            opf.descendants("reference").firstOrNull { it.attr("type")?.contains("cover") == true }
                ?.attr("href")?.let { add(ResourcePaths.resolve(directory, it)) }
            readingOrder.firstOrNull { COVER_PAGE_NAME.containsMatchIn(it.href.lowercase()) }?.let { add(it.href) }
        }
        return pages.firstNotNullOfOrNull(::firstImageSourceIn)?.let(::imageBytesOf)
    }

    /** Source of the first bitmap in an XHTML page, resolved to a container path. */
    private fun firstImageSourceIn(pageHref: String): String? {
        val text = readEntry(pageHref)?.let(::decode) ?: return null
        val document = LenientXmlParser.parse(text, htmlRules = true)
        val image = document.descendants().firstOrNull { it.name == "img" || it.name == "image" } ?: return null
        val source = image.attrAny("src", "xlink:href")?.takeIf { it.isNotBlank() } ?: return null
        return resolveHref(ResourcePaths.directoryOf(pageHref), source)
    }

    /** Returns the bytes only for formats the app can decode as a cover (never SVG). */
    private fun imageBytesOf(href: String): ByteArray? {
        val bytes = readEntry(href) ?: return null
        return if (bytes.size > MAX_IMAGE_BYTES || !ImageSniffer.isBitmap(bytes)) null else bytes
    }

    // ---- chapters ----------------------------------------------------------------------------------------------

    override suspend fun loadChapter(index: Int): Chapter {
        val item = spine.getOrNull(index) ?: throw ParseException("Chapter ${index + 1} does not exist")
        synchronized(cacheLock) { chapterCache[index]?.let { return it } }
        val chapter = withContext(dispatchers.io) {
            try {
                readChapter(index, item)
            } catch (e: ParseException) {
                throw e
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // A chapter this damaged must not take the whole book down with it.
                throw ParseException("Chapter ${index + 1} could not be read", e)
            }
        }
        synchronized(cacheLock) { chapterCache[index] = chapter }
        return chapter
    }

    private fun readChapter(index: Int, item: SpineItem): Chapter {
        val title = chapterTitles.getOrNull(index).orEmpty()
        if (item.mediaType.startsWith("image/")) {
            return Chapter(index, title, listOf(ContentBlock.ImageBlock(item.href)))
        }
        val bytes = readEntry(item.href) ?: return Chapter(index, title, emptyList())
        val document = try {
            LenientXmlParser.parse(decode(bytes), htmlRules = true)
        } catch (e: Exception) {
            throw ParseException("Chapter ${index + 1} could not be decoded", e)
        }
        val directory = ResourcePaths.directoryOf(item.href)
        val sheets = stylesheetsOf(document, directory)
        val converter = HtmlToBlocks(
            resolveHref = { href -> resolveHref(directory, href) },
            styleOf = { element -> cascade(sheets, element) },
        )
        val built = try {
            converter.convert(document)
        } catch (e: Exception) {
            throw ParseException("Chapter ${index + 1} could not be read", e)
        }
        return Chapter(index, title, built.blocks, built.anchors, item.href)
    }

    /** Linked and embedded sheets in document order, which is the order a browser applies them. */
    private fun stylesheetsOf(document: XmlElement, directory: String): List<CssStylesheet> {
        val sheets = ArrayList<CssStylesheet>(2)
        for (element in document.descendants()) {
            when (element.name) {
                "link" -> if (element.attr("rel")?.contains("stylesheet") == true) {
                    element.attr("href")?.let { href ->
                        val path = resolveHref(directory, href)?.takeIf { !ResourcePaths.isAbsoluteUrl(it) }?.substringBefore('#')
                        if (path != null) loadStylesheet(path)?.let(sheets::add)
                    }
                }
                "style" -> element.rawText().takeIf { it.isNotBlank() }?.let { sheets += CssStylesheet.parse(it) }
            }
        }
        return sheets
    }

    private fun loadStylesheet(path: String): CssStylesheet? {
        synchronized(stylesheetCache) { stylesheetCache[path]?.let { cached -> return if (cached.isEmpty) null else cached } }
        val sheet = readEntry(path)?.let { bytes ->
            try {
                CssStylesheet.parse(decode(bytes))
            } catch (e: Exception) {
                null
            }
        }
        synchronized(stylesheetCache) {
            // Misses are cached too, so a broken link is not re-read for every chapter.
            stylesheetCache[path] = sheet ?: CssStylesheet.EMPTY
        }
        return sheet
    }

    private fun cascade(sheets: List<CssStylesheet>, element: XmlElement): Map<String, String> {
        if (sheets.isEmpty()) return emptyMap()
        if (sheets.size == 1) return sheets[0].declarationsFor(element)
        val result = HashMap<String, String>()
        for (sheet in sheets) result.putAll(sheet.declarationsFor(element))
        return result
    }

    // ---- resources ---------------------------------------------------------------------------------------------

    /** Resource key of a document-relative href: a container path, `path#fragment`, `#fragment`, or a URL. */
    private fun resolveHref(directory: String, href: String): String? {
        if (ResourcePaths.isAbsoluteUrl(href)) return href
        val fragment = ResourcePaths.fragmentOf(href)
        if (href.startsWith("#")) return "#$fragment"
        val path = ResourcePaths.resolve(directory, ResourcePaths.stripFragment(href))
        if (path.isEmpty()) return null
        return if (fragment == null) path else "$path#$fragment"
    }

    override fun resolveTarget(link: String): LinkTarget? {
        if (link.isEmpty()) return null
        if (link.startsWith("#")) return LinkTarget.Internal(CURRENT_CHAPTER, link.substring(1))
        if (ResourcePaths.isAbsoluteUrl(link)) return LinkTarget.External(link.substringBefore('#'))
        val path = ResourcePaths.normalize(ResourcePaths.stripFragment(link))
        val index = spineIndexByHref[path] ?: return null
        return LinkTarget.Internal(index, ResourcePaths.fragmentOf(link))
    }

    override fun openImage(source: String): InputStream? {
        if (source.startsWith("data:", ignoreCase = true)) return decodeDataUri(source)
        // The image is read here rather than handed over as a stream on the archive: in a damaged
        // file that fails inside this call, where it becomes "no image", not halfway through a draw.
        return try {
            val entry = findEntry(source) ?: return null
            if (entry.size > MAX_IMAGE_BYTES) return null
            ByteArrayInputStream(zip.getInputStream(entry).use { readBounded(it, MAX_IMAGE_BYTES) })
        } catch (e: Exception) {
            null
        }
    }

    override fun chapterSize(index: Int): Long = spine.getOrNull(index)?.let { findEntry(it.href)?.size ?: 0L } ?: 0L

    /** Inline images are limited to bitmaps and to a sane size before anything is allocated. */
    private fun decodeDataUri(source: String): InputStream? {
        return try {
            val headerEnd = source.indexOf(',')
            if (headerEnd < 0 || !source.substring(0, headerEnd).contains(";base64", ignoreCase = true)) return null
            if (source.length > MAX_DATA_URI_LENGTH) return null
            val payload = source.substring(headerEnd + 1).filterNot { it.isWhitespace() }
            val bytes = Base64.getDecoder().decode(payload)
            if (ImageSniffer.isBitmap(bytes)) ByteArrayInputStream(bytes) else null
        } catch (e: IllegalArgumentException) {
            null
        }
    }

    private fun findEntry(path: String): ZipEntry? {
        if (path.isEmpty()) return null
        return zip.getEntry(path) ?: entriesByLowerCase[ResourcePaths.normalize(path).lowercase()]
    }

    private fun readEntry(path: String): ByteArray? {
        val entry = findEntry(path) ?: return null
        if (entry.isDirectory || entry.size > MAX_ENTRY_BYTES) return null
        return try {
            zip.getInputStream(entry).use(::readBounded)
        } catch (e: Exception) {
            null
        }
    }

    private fun decode(bytes: ByteArray): String = CharsetDetector.decode(bytes)

    override fun close() {
        zip.close()
    }

    private companion object {
        const val CACHE_CAPACITY = 8
        const val MAX_FALLBACK_HOPS = 8
        const val MAX_DESCRIPTION_LENGTH = 5000
        const val MAX_SUBJECTS = 32
        const val MAX_IMAGE_BYTES = 24 * 1024 * 1024
        const val MAX_DATA_URI_LENGTH = 32 * 1024 * 1024
        const val MIN_YEAR = 1000
        const val MAX_YEAR = 2200

        const val NCX_MEDIA_TYPE = "application/x-dtbncx+xml"
        const val SVG_MEDIA_TYPE = "image/svg+xml"

        val HTML_MEDIA_TYPES = setOf("application/xhtml+xml", "text/html", "application/xml", "text/xml")
        val HTML_EXTENSIONS = setOf("xhtml", "html", "htm")
        val COVER_FILE_NAME = Regex("""(^|/)(cover|titlepage|title-page|front)[^/]*\.(jpe?g|png|webp|gif)$""")
        val COVER_PAGE_NAME = Regex("""(^|/)(cover|titlepage|title-page|front)[^/]*\.x?html$""")
        val ISBN = Regex("""^(97[89][\dX]{10}|[\dX]{10})$""")
        val WHITESPACE = Regex("\\s+")

        fun plainText(markup: String): String {
            val text = if (markup.contains('<')) {
                LenientXmlParser.parse("<root>$markup</root>", htmlRules = true).documentElement()?.rawText().orEmpty()
            } else {
                markup
            }
            return text.replace(WHITESPACE, " ").trim()
        }

        /** `2019-05-01T00:00:00Z` → `2019-05-01`, `2019` → `2019`; dummy dates become null. */
        fun normalizeDate(raw: String): String? {
            val year = raw.take(4).toIntOrNull() ?: return null
            if (year !in MIN_YEAR..MAX_YEAR) return null
            val yearText = year.toString().padStart(4, '0')
            val month = if (raw.length >= 7) raw.substring(5, 7).toIntOrNull() else null
            if (month == null || month !in 1..12) return yearText
            val monthText = month.toString().padStart(2, '0')
            val day = if (raw.length >= 10) raw.substring(8, 10).toIntOrNull() else null
            if (day == null || day !in 1..31) return "$yearText-$monthText"
            return "$yearText-$monthText-${day.toString().padStart(2, '0')}"
        }

        fun isbnOf(value: String, trusted: Boolean): String? {
            val compact = value.removePrefix("urn:isbn:").replace("-", "").replace(" ", "").uppercase()
            return if (trusted || ISBN.matches(compact)) compact.takeIf { ISBN.matches(it) } else null
        }
    }
}
