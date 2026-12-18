package io.leafbook.core.parser

import io.leafbook.core.common.coroutines.AppDispatchers
import io.leafbook.core.common.coroutines.DefaultAppDispatchers
import io.leafbook.core.model.BookFormat
import io.leafbook.core.parser.cbz.CbzDocument
import io.leafbook.core.parser.epub.EpubDocument
import io.leafbook.core.parser.fb2.Fb2Parser
import io.leafbook.core.parser.html.HtmlDocumentParser
import io.leafbook.core.parser.markdown.MarkdownParser
import io.leafbook.core.parser.txt.TxtParser
import java.io.File
import java.util.zip.ZipFile

/**
 * Opens book files. The format is detected from the file's content first and its name second,
 * because files downloaded from the web are routinely misnamed.
 */
object BookDocumentFactory {
    /** Formats this build can read. */
    val supportedFormats: Set<BookFormat> = setOf(
        BookFormat.EPUB,
        BookFormat.TXT,
        BookFormat.FB2,
        BookFormat.MARKDOWN,
        BookFormat.HTML,
        BookFormat.DOCX,
        BookFormat.CBZ,
    )

    fun isSupported(format: BookFormat): Boolean = format in supportedFormats

    /**
     * Returns the format a reader would be opened with, or null when the file is no book at all.
     * The result may be a format this build cannot read yet; see [isSupported].
     */
    fun detect(file: File, hint: BookFormat? = null): BookFormat? {
        val head = file.headBytes()
        val byName = hint ?: BookFormat.fromFileName(file.name)
        return when {
            head.startsWith(0x25, 0x50, 0x44, 0x46) -> BookFormat.PDF // %PDF
            head.startsWith(0x50, 0x4B, 0x03, 0x04) -> detectZip(file, byName)
            head.startsWithAsciiAt(PALM_DATABASE_NAME_OFFSET, "BOOKMOBI") -> BookFormat.MOBI
            looksLikeFictionBook(head) -> BookFormat.FB2
            looksLikeHtml(head) -> BookFormat.HTML
            byName == BookFormat.MARKDOWN -> BookFormat.MARKDOWN
            byName == BookFormat.HTML -> BookFormat.HTML
            byName == BookFormat.FB2 -> BookFormat.FB2 // allowed a UTF-16 encoding, which defeats the sniff
            byName == BookFormat.MOBI -> BookFormat.MOBI
            // Text saved by Windows tools as "Unicode": every other byte is zero, which defeats the sniff below.
            head.startsWith(0xFF, 0xFE) || head.startsWith(0xFE, 0xFF) -> BookFormat.TXT
            head.isMostlyText() -> BookFormat.TXT
            else -> null
        }
    }

    /**
     * Opens [file] for reading.
     *
     * [fileName] is the name the user knows the file by. It is the title of last resort and, when
     * [formatHint] is not given, decides the format of files whose content does not give it away.
     * Stored copies are renamed, so pass the original name for those.
     */
    fun open(
        file: File,
        formatHint: BookFormat? = null,
        dispatchers: AppDispatchers = DefaultAppDispatchers,
        fileName: String = file.name,
    ): BookDocument {
        val format = detect(file, formatHint ?: BookFormat.fromFileName(fileName))
            ?: throw ParseException("This file is not a supported e-book")
        if (!isSupported(format)) throw ParseException("This file format is not supported yet")
        return try {
            when (format) {
                BookFormat.EPUB -> EpubDocument(file, dispatchers, fileName.substringBeforeLast('.'))
                BookFormat.TXT -> TxtParser.parse(file.readBytes(), fileName)
                BookFormat.FB2 -> Fb2Parser.parse(readFictionBookBytes(file), fictionBookName(File(fileName)))
                BookFormat.MARKDOWN -> MarkdownParser.parse(file.readBytes(), fileName)
                BookFormat.HTML -> HtmlDocumentParser.parse(file.readBytes(), fileName)
                BookFormat.DOCX -> DocxDocumentParser.parse(file, fileName)
                BookFormat.CBZ -> CbzDocument(file, fileName.substringBeforeLast('.'))
                else -> throw ParseException("This file format is not supported yet")
            }
        } catch (e: ParseException) {
            throw e
        } catch (e: Exception) {
            throw ParseException("The file could not be read as ${format.name}", e)
        }
    }

    /** A zip is an EPUB when it has a package document, and a comic when it only holds pictures. */
    private fun detectZip(file: File, byName: BookFormat?): BookFormat? {
        val entries: List<String>
        val mimetype: String?
        try {
            ZipFile(file).use { zip ->
                entries = zip.entries().asSequence().filter { !it.isDirectory }.map { it.name }.toList()
                mimetype = zip.getEntry("mimetype")?.let { entry ->
                    zip.getInputStream(entry).use { String(readBounded(it, 256), Charsets.US_ASCII).trim() }
                }
            }
        } catch (e: Exception) {
            // A damaged archive still has a name. Let the format's own reader give a precise
            // explanation instead of claiming the file is not a book at all.
            return byName?.takeIf { it == BookFormat.EPUB || it == BookFormat.CBZ || it == BookFormat.FB2 || it == BookFormat.DOCX }
        }
        if (mimetype == "application/epub+zip") return BookFormat.EPUB
        if (entries.any { it.equals("META-INF/container.xml", ignoreCase = true) }) return BookFormat.EPUB
        if (entries.any { it.endsWith(".opf", ignoreCase = true) && !it.contains("__MACOSX") }) return BookFormat.EPUB
        if (entries.any { it.equals("word/document.xml", ignoreCase = true) }) return BookFormat.DOCX
        val pictures = entries.count { PICTURE_EXTENSION.containsMatchIn(it.lowercase()) }
        val fictionBooks = entries.filter { it.endsWith(".fb2", ignoreCase = true) }
        return when {
            entries.isNotEmpty() && pictures == entries.size -> BookFormat.CBZ
            fictionBooks.size == 1 -> BookFormat.FB2
            byName == BookFormat.CBZ && pictures > 0 -> BookFormat.CBZ
            byName == BookFormat.EPUB -> BookFormat.EPUB // let the parser explain what is wrong with it
            else -> null
        }
    }

    /** FictionBook files are often stored zipped (`.fb2.zip`); either form yields the XML bytes. */
    private fun readFictionBookBytes(file: File): ByteArray {
        if (!file.headBytes(4).startsWith(0x50, 0x4B, 0x03, 0x04)) return file.readBytes()
        return ZipFile(file).use { zip ->
            val entry = zip.entries().asSequence().filter { !it.isDirectory }.firstOrNull { it.name.endsWith(".fb2", ignoreCase = true) }
                ?: throw ParseException("The archive does not contain a FictionBook file")
            zip.getInputStream(entry).use { readBounded(it) }
        }
    }

    private fun fictionBookName(file: File): String = file.name.removeSuffix(".zip").removeSuffix(".ZIP")

    private fun looksLikeFictionBook(head: ByteArray): Boolean {
        val text = String(head, Charsets.ISO_8859_1).trimStart('\uFEFF', ' ', '\n', '\r', '\t')
        return text.startsWith("<FictionBook", ignoreCase = true) ||
            (text.startsWith("<?xml", ignoreCase = true) && text.contains("<fictionbook", ignoreCase = true))
    }

    /** A browser-saved page is HTML even when its extension says otherwise. */
    private fun looksLikeHtml(head: ByteArray): Boolean {
        val text = String(head, Charsets.ISO_8859_1).trimStart('\uFEFF', ' ', '\n', '\r', '\t')
        if (text.startsWith("<!DOCTYPE html", ignoreCase = true)) return true
        return text.startsWith("<html", ignoreCase = true) ||
            (text.startsWith("<?xml", ignoreCase = true) && text.contains("<html", ignoreCase = true))
    }

    private fun ByteArray.startsWith(vararg signature: Int): Boolean =
        size >= signature.size && signature.indices.all { (this[it].toInt() and 0xFF) == signature[it] }

    private fun ByteArray.startsWithAsciiAt(offset: Int, text: String): Boolean =
        size >= offset + text.length && text.indices.all { (this[offset + it].toInt() and 0xFF) == text[it].code }

    /** Plain text has no control bytes apart from tab, newline and carriage return. */
    private fun ByteArray.isMostlyText(): Boolean {
        if (isEmpty()) return false
        var control = 0
        for (byte in this) {
            val value = byte.toInt() and 0xFF
            if (value < 0x20 && value != '\t'.code && value != '\n'.code && value != '\r'.code) control++
        }
        return control <= size / 32
    }

    private fun File.headBytes(limit: Int = HEAD_BYTES): ByteArray {
        val wanted = limit.coerceAtMost(length().coerceAtMost(Int.MAX_VALUE.toLong()).toInt())
        val buffer = ByteArray(wanted)
        inputStream().use { input ->
            var read = 0
            while (read < wanted) {
                val count = input.read(buffer, read, wanted - read)
                if (count < 0) break
                read += count
            }
            return if (read == wanted) buffer else buffer.copyOf(read)
        }
    }

    private const val HEAD_BYTES = 4096
    private const val PALM_DATABASE_NAME_OFFSET = 60

    private val PICTURE_EXTENSION = Regex("\\.(jpe?g|png|webp|gif|avif)$")
}
