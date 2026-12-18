package io.leafbook.core.parser

import io.leafbook.core.model.BookFormat
import io.leafbook.core.model.BlockStyle
import io.leafbook.core.model.BookMetadata
import io.leafbook.core.model.Chapter
import io.leafbook.core.model.ContentBlock
import io.leafbook.core.model.TocEntry
import io.leafbook.core.parser.encoding.CharsetDetector
import io.leafbook.core.parser.xml.LenientXmlParser
import io.leafbook.core.parser.xml.XmlElement
import io.leafbook.core.parser.xml.XmlNode
import io.leafbook.core.parser.xml.XmlText
import java.io.File
import java.util.zip.ZipFile

/**
 * Reads a Word `.docx` as a reflowable book.
 *
 * Only the text matters here: paragraphs, their heading levels and hard breaks. Layout tables,
 * comments and revision marks are deliberately left out, so a manuscript exported from Word
 * reads like a book instead of like a page layout.
 */
object DocxDocumentParser {
    fun parse(file: File, fileName: String): InMemoryDocument {
        val (documentXml, coreXml) = ZipFile(file).use { zip ->
            val document = zip.getEntry("word/document.xml")
                ?: throw ParseException("This DOCX has no document body")
            val bytes = zip.getInputStream(document).use(::readBounded)
            val core = zip.getEntry("docProps/core.xml")?.let { entry ->
                zip.getInputStream(entry).use(::readBounded)
            }
            CharsetDetector.decode(bytes) to core?.let(CharsetDetector::decode)
        }
        val root = try {
            LenientXmlParser.parse(documentXml)
        } catch (e: Exception) {
            throw ParseException("This DOCX could not be read", e)
        }
        val metadataXml = coreXml?.let { try { LenientXmlParser.parse(it) } catch (e: Exception) { null } }
        val title = metadataXml?.descendants("title")?.firstOrNull()?.text()?.trim()?.takeIf { it.isNotBlank() }
            ?: fileName.substringBeforeLast('.').ifBlank { "未命名文档" }
        val author = metadataXml?.descendants("creator")?.firstOrNull()?.text()?.trim().orEmpty()

        val paragraphs = root.descendants("p").mapNotNull { paragraph ->

            val text = textOf(paragraph)
            if (text.isBlank()) return@mapNotNull null
            val styleName = paragraph.descendants("pstyle").firstOrNull()?.attrAny("w:val", "val").orEmpty()
            val style = blockStyleOf(styleName)
            ContentBlock.TextBlock(
                text = text,
                style = style,
                keepWithNext = style == BlockStyle.HEADING1 || style == BlockStyle.HEADING2 || style == BlockStyle.TITLE,
            )
        }.toList()
        if (paragraphs.isEmpty()) throw ParseException("This DOCX has no readable text")

        val starts = mutableListOf(0)
        paragraphs.forEachIndexed { index, block ->
            val style = block.style
            if (index > 0 && (style == BlockStyle.TITLE || style == BlockStyle.HEADING1)) starts += index
        }
        val chapters = starts.mapIndexed { chapterIndex, start ->
            val end = starts.getOrNull(chapterIndex + 1) ?: paragraphs.size
            val blocks = paragraphs.subList(start, end)
            val heading = blocks.firstOrNull { block ->
                block.style == BlockStyle.TITLE || block.style == BlockStyle.HEADING1
            }
            val chapterTitle = heading?.text?.trim()?.takeIf { it.isNotBlank() }
                ?: if (chaptersEmptyTitle(chapterIndex, starts.size)) title else "第 ${chapterIndex + 1} 章"
            Chapter(index = chapterIndex, title = chapterTitle, blocks = blocks)
        }

        return InMemoryDocument(
            metadata = BookMetadata(
                title = title,
                author = author,
                format = BookFormat.DOCX,
                chapterCount = chapters.size,
                chapterSizes = chapters.map { it.charCount.toLong() },
            ),
            chapters = chapters,
            toc = chapters.map { TocEntry(title = it.title, chapterIndex = it.index) },
        )
    }

    private fun chaptersEmptyTitle(index: Int, count: Int): Boolean = count == 1 && index == 0

    private fun blockStyleOf(name: String): BlockStyle = when {
        name.equals("Title", ignoreCase = true) -> BlockStyle.TITLE
        name.contains("Heading1", ignoreCase = true) || name.equals("1", ignoreCase = true) -> BlockStyle.HEADING1
        name.contains("Heading2", ignoreCase = true) || name.equals("2", ignoreCase = true) -> BlockStyle.HEADING2
        name.contains("Heading3", ignoreCase = true) || name.equals("3", ignoreCase = true) -> BlockStyle.HEADING3
        name.contains("Quote", ignoreCase = true) -> BlockStyle.QUOTE
        else -> BlockStyle.BODY
    }

    /** Keeps text in document order while ignoring field codes and deleted text. */
    private fun textOf(element: XmlElement): String = buildString {
        fun visit(node: XmlNode) {
            when (node) {
                is XmlText -> append(node.text)
                is XmlElement -> when (node.name) {
                    "instrText", "delText", "delInstrText" -> Unit
                    "t" -> node.children.filterIsInstance<XmlText>().forEach { append(it.text) }
                    "tab" -> append('\t')
                    "br", "cr" -> append('\n')
                    else -> node.children.forEach(::visit)
                }
            }
        }
        element.children.forEach(::visit)
    }
}
