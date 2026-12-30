package io.leafbook.core.web

/**
 * The names of the files the reader knows.
 *
 * The books are the files whose kind the parser can read; everything else in the folder - the
 * reading position, the marks, the covers - has a name of its own.
 */
object BookFiles {
    /** The kinds of file that can hold a book. */
    val EXTENSIONS: Set<String> = setOf("epub", "txt", "fb2", "md", "markdown", "html", "htm", "docx", "cbz", "zip")

    /** Whether the file with this name can be a book. */
    fun isBookFile(name: String): Boolean {
        if (name.startsWith(".")) return false
        return extensionOf(name) in EXTENSIONS
    }

    /** The kind of a file, in lower case. */
    fun extensionOf(name: String): String = name.substringAfterLast('.', "").lowercase()

    /** What kind of file this is, for the browser to read it right. */
    fun contentTypeOf(name: String): String = when (extensionOf(name)) {
        "epub" -> "application/epub+zip"
        "txt" -> "text/plain; charset=utf-8"
        "fb2" -> "application/x-fictionbook"
        "md", "markdown" -> "text/markdown; charset=utf-8"
        "html", "htm" -> "text/html; charset=utf-8"
        "docx" -> "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
        "cbz", "zip" -> "application/zip"
        "jpg", "jpeg" -> "image/jpeg"
        "png" -> "image/png"
        "gif" -> "image/gif"
        "webp" -> "image/webp"
        "svg" -> "image/svg+xml"
        else -> "application/octet-stream"
    }
}
