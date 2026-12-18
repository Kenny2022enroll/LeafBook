package io.leafbook.core.parser.html

import io.leafbook.core.model.BookFormat
import io.leafbook.core.model.BookMetadata
import io.leafbook.core.model.Chapter
import io.leafbook.core.model.TocEntry
import io.leafbook.core.parser.CURRENT_CHAPTER
import io.leafbook.core.parser.InMemoryDocument
import io.leafbook.core.parser.LinkTarget
import io.leafbook.core.parser.ParseException
import io.leafbook.core.parser.encoding.CharsetDetector
import io.leafbook.core.parser.util.ResourcePaths
import io.leafbook.core.parser.xml.LenientXmlParser

/**
 * Reads a standalone HTML/XHTML file as one reflowable chapter.
 *
 * Web pages saved by a browser are the common case: unlike plain text, their headings, lists and
 * emphasis survive the trip. The same converter EPUB uses parses the markup, so the two formats
 * look alike on the page.
 */
object HtmlDocumentParser {
    fun parse(bytes: ByteArray, fileName: String): InMemoryDocument {
        val text = CharsetDetector.decode(bytes)
        val root = try {
            LenientXmlParser.parse(text, htmlRules = true)
        } catch (e: Exception) {
            throw ParseException("This HTML file could not be read", e)
        }
        val title = root.descendants("title").firstOrNull()?.text()?.trim()?.takeIf { it.isNotBlank() }
            ?: fileName.substringBeforeLast('.').ifBlank { "未命名文档" }
        val built = try {
            HtmlToBlocks(resolveHref = { it }, styleOf = { emptyMap() }).convert(root)
        } catch (e: Exception) {
            throw ParseException("This HTML file could not be read", e)
        }
        val chapter = Chapter(index = 0, title = title, blocks = built.blocks, anchors = built.anchors)
        return InMemoryDocument(
            metadata = BookMetadata(
                title = title,
                format = BookFormat.HTML,
                chapterCount = 1,
                chapterSizes = listOf(chapter.charCount.toLong()),
            ),
            chapters = listOf(chapter),
            toc = listOf(TocEntry(title = title, chapterIndex = 0)),
            linkResolver = { link ->
                when {
                    link.startsWith("#") -> LinkTarget.Internal(CURRENT_CHAPTER, ResourcePaths.fragmentOf(link))
                    ResourcePaths.isAbsoluteUrl(link) -> LinkTarget.External(link)
                    else -> null
                }
            },
        )
    }
}
