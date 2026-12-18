package io.leafbook.core.model

import kotlinx.serialization.Serializable

/**
 * Supported container formats.
 *
 * [extensions] and [mimeTypes] are deliberately ordered from most to least specific so that
 * [fromFileName] / [fromMimeType] prefer a real match over a generic one (`application/zip`
 * could be either an EPUB or a CBZ; the importer disambiguates those by content sniffing).
 */
@Serializable
enum class BookFormat(
    val extensions: List<String>,
    val mimeTypes: List<String>,
    val isReflowable: Boolean,
) {
    EPUB(
        extensions = listOf("epub", "epub3"),
        mimeTypes = listOf("application/epub+zip"),
        isReflowable = true,
    ),
    TXT(
        extensions = listOf("txt"),
        mimeTypes = listOf("text/plain"),
        isReflowable = true,
    ),
    FB2(
        extensions = listOf("fb2"),
        mimeTypes = listOf("application/x-fictionbook", "text/xml", "application/xml"),
        isReflowable = true,
    ),
    MOBI(
        extensions = listOf("mobi", "azw", "azw3", "prc"),
        mimeTypes = listOf("application/x-mobipocket-ebook", "application/vnd.amazon.mobi8-ebook"),
        isReflowable = true,
    ),
    MARKDOWN(
        extensions = listOf("md", "markdown"),
        mimeTypes = listOf("text/markdown", "text/x-markdown"),
        isReflowable = true,
    ),
    HTML(
        extensions = listOf("html", "htm", "xhtml"),
        mimeTypes = listOf("text/html", "application/xhtml+xml"),
        isReflowable = true,
    ),
    DOCX(
        extensions = listOf("docx"),
        mimeTypes = listOf("application/vnd.openxmlformats-officedocument.wordprocessingml.document"),
        isReflowable = true,
    ),
    PDF(
        extensions = listOf("pdf"),
        mimeTypes = listOf("application/pdf"),
        isReflowable = false,
    ),
    CBZ(
        extensions = listOf("cbz"),
        mimeTypes = listOf("application/vnd.comicbook+zip"),
        isReflowable = false,
    ),
    ;

    companion object {
        fun fromFileName(fileName: String): BookFormat? {
            val name = fileName.substringAfterLast('/').lowercase()
            return entries.firstOrNull { format ->
                format.extensions.any { ext -> name.endsWith(".$ext") }
            }
        }

        fun fromMimeType(mimeType: String?): BookFormat? {
            if (mimeType.isNullOrBlank()) return null
            val mime = mimeType.substringBefore(';').trim().lowercase()
            return entries.firstOrNull { format -> mime in format.mimeTypes }
        }
    }
}
