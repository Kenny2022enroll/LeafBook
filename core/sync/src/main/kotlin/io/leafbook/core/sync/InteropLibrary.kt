package io.leafbook.core.sync

/**
 * The parts of a book that other software needs in order to understand it.
 *
 * The book itself is not part of it: the file stays in the folder the sync already writes, and
 * these are the words around it.
 */
data class InteropBook(
    val hash: String,
    val title: String,
    val author: String,
    /** The suffix of the book file, with its dot: ".epub". */
    val fileExtension: String,
    val language: String? = null,
    val publisher: String? = null,
    val description: String? = null,
    val publishDate: String? = null,
    val isbn: String? = null,
    val subjects: List<String> = emptyList(),
    val seriesName: String? = null,
    val seriesIndex: Double? = null,
    /** The suffix of the cover file, with its dot: ".jpg". */
    val coverExtension: String? = null,
    val addedAt: Long = 0,
)

/**
 * The folder the compatibility artifacts live in.
 *
 * It sits beside the folder the sync already writes, so that the format other software knows
 * never touches the one this app depends on: the books, the hashes and the merge rules stay
 * exactly where they were.
 *
 * Three things are written there:
 * - one OPF file per book, the metadata other readers understand;
 * - one copy of the cover per book, next to its metadata;
 * - one `opds.xml`, the catalog any OPDS client can browse.
 */
object InteropLibrary {
    /** The name of the folder inside the sync folder. */
    const val FOLDER_NAME = "library"

    /** The name of the catalog inside it. */
    const val OPDS_NAME = "opds.xml"

    /** The name given to a book whose author is not known. */
    const val UNKNOWN_AUTHOR = "未知作者"

    /** How much of a title is kept in a file name. */
    private const val TITLE_LIMIT = 80

    /** How much of an author is kept in a file name. */
    private const val AUTHOR_LIMIT = 40

    /** The folder the artifacts live in. */
    fun folder(remoteDir: String): String = join(remoteDir.trim('/'), FOLDER_NAME)

    /** The catalog. */
    fun opdsPath(remoteDir: String): String = join(folder(remoteDir), OPDS_NAME)

    /** The metadata of one book. */
    fun opfPath(remoteDir: String, book: InteropBook, name: String = baseName(book)): String =
        join(folder(remoteDir), name + ".opf")

    /** The copy of the cover of one book, or null when the book has no cover. */
    fun coverPath(remoteDir: String, book: InteropBook, name: String = baseName(book)): String? {
        val extension = book.coverExtension?.takeIf { it.isNotBlank() } ?: return null
        return join(folder(remoteDir), name + extension)
    }

    /**
     * The name the book is known by in this folder: "Title - Author".
     *
     * The same name has to come out on every device, so it is built from the title and the
     * author alone - never from the order the books happen to be in.
     */
    fun baseName(book: InteropBook): String {
        val title = sanitize(book.title, TITLE_LIMIT).ifEmpty { book.hash.take(12) }
        val author = sanitize(book.author, AUTHOR_LIMIT).ifEmpty { UNKNOWN_AUTHOR }
        return "$title - $author"
    }

    /** The name the book would have as a file: "Title - Author.epub". */
    fun displayFileName(book: InteropBook, name: String = baseName(book)): String = name + book.fileExtension

    /**
     * The name each book is known by, none of them the same as another.
     *
     * Two books with the same title and the same author want the same file name. The second one
     * gets a few letters of its own hash, so that neither of them is lost behind the other.
     *
     * The order is the hash order, so every device comes to the same answer.
     */
    fun names(books: List<InteropBook>): Map<String, String> {
        val taken = mutableSetOf<String>()
        val names = mutableMapOf<String, String>()
        for (book in books.sortedBy { it.hash }) {
            val base = baseName(book)
            var name = base
            var attempt = 0
            while (!taken.add(name)) {
                attempt++
                name = if (attempt == 1) {
                    "$base (" + book.hash.take(6) + ")"
                } else {
                    "$base (" + book.hash.take(6) + "-" + attempt + ")"
                }
            }
            names[book.hash] = name
        }
        return names
    }

    /**
     * A name a server will accept.
     *
     * The characters a file name may not hold are replaced, the ends are trimmed, and the
     * length is kept short enough for a server that counts the whole path.
     */
    fun sanitize(text: String, limit: Int): String {
        val cleaned = buildString {
            var lastWasSpace = false
            for (character in text.trim()) {
                val replacement = if (character.isISOControl() || character in ILLEGAL) "_" else character
                if (replacement == ' ') {
                    if (lastWasSpace) continue
                    lastWasSpace = true
                } else {
                    lastWasSpace = false
                }
                append(replacement)
            }
        }.trim().trimEnd('.', ' ')
        return if (cleaned.length <= limit) cleaned else cleaned.take(limit).trimEnd('.', ' ', '_')
    }

    /**
     * The metadata of one book, in the shape other readers understand.
     *
     * The book file is one folder up, in the folder the sync writes it to, so it is named
     * relatively: the metadata stays true even when the server moves.
     */
    fun opf(book: InteropBook, coverFileName: String?): String {
        val builder = StringBuilder()
        builder.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n")
        builder.append("<package xmlns=\"http://www.idpf.org/2007/opf\" version=\"2.0\" unique-identifier=\"bookid\">\n")
        builder.append("  <metadata xmlns:dc=\"http://purl.org/dc/elements/1.1/\" xmlns:opf=\"http://www.idpf.org/2007/opf\">\n")
        builder.append("    <dc:title>").append(escape(book.title)).append("</dc:title>\n")
        if (book.author.isNotBlank()) {
            builder.append("    <dc:creator opf:role=\"aut\">").append(escape(book.author)).append("</dc:creator>\n")
        }
        book.language?.takeIf { it.isNotBlank() }?.let {
            builder.append("    <dc:language>").append(escape(it)).append("</dc:language>\n")
        }
        builder.append("    <dc:identifier id=\"bookid\">urn:leafbook:book:").append(escape(book.hash)).append("</dc:identifier>\n")
        book.isbn?.takeIf { it.isNotBlank() }?.let {
            builder.append("    <dc:identifier opf:scheme=\"ISBN\">").append(escape(it)).append("</dc:identifier>\n")
        }
        book.publisher?.takeIf { it.isNotBlank() }?.let {
            builder.append("    <dc:publisher>").append(escape(it)).append("</dc:publisher>\n")
        }
        book.publishDate?.takeIf { it.isNotBlank() }?.let {
            builder.append("    <dc:date>").append(escape(it)).append("</dc:date>\n")
        }
        book.description?.takeIf { it.isNotBlank() }?.let {
            builder.append("    <dc:description>").append(escape(it)).append("</dc:description>\n")
        }
        book.subjects.filter { it.isNotBlank() }.forEach {
            builder.append("    <dc:subject>").append(escape(it)).append("</dc:subject>\n")
        }
        book.seriesName?.takeIf { it.isNotBlank() }?.let {
            builder.append("    <meta name=\"calibre:series\" content=\"").append(escape(it)).append("\"/>\n")
            book.seriesIndex?.let { index ->
                builder.append("    <meta name=\"calibre:series_index\" content=\"").append(formatIndex(index)).append("\"/>\n")
            }
        }
        if (coverFileName != null) {
            builder.append("    <meta name=\"cover\" content=\"cover-image\"/>\n")
        }
        builder.append("  </metadata>\n")
        builder.append("  <manifest>\n")
        builder.append("    <item id=\"book\" href=\"")
            .append(escape("../" + BookMetaDocument.BOOKS_DIR + "/" + book.hash + book.fileExtension))
            .append("\" media-type=\"").append(mediaType(book.fileExtension)).append("\"/>\n")
        if (coverFileName != null) {
            builder.append("    <item id=\"cover-image\" href=\"").append(escape(coverFileName))
                .append("\" media-type=\"").append(mediaType(coverFileName)).append("\"/>\n")
        }
        builder.append("  </manifest>\n")
        builder.append("  <spine>\n")
        builder.append("    <itemref idref=\"book\"/>\n")
        builder.append("  </spine>\n")
        builder.append("</package>\n")
        return builder.toString()
    }

    /**
     * The catalog of the library, in the shape an OPDS client expects.
     *
     * The books are linked to where they already are - the folder the sync writes them to - so
     * the catalog never asks for a second copy of a book.
     */
    fun opds(books: List<InteropBook>, names: Map<String, String> = emptyMap()): String {
        val builder = StringBuilder()
        builder.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n")
        builder.append("<feed xmlns=\"http://www.w3.org/2005/Atom\" xmlns:opds=\"http://opds-spec.org/2010/catalog\" xmlns:dc=\"http://purl.org/dc/terms/\">\n")
        builder.append("  <id>urn:leafbook:library</id>\n")
        builder.append("  <title>LeafBook 书库</title>\n")
        builder.append("  <author><name>LeafBook</name></author>\n")
        builder.append("  <updated>").append(timestamp(books.maxOfOrNull { it.addedAt } ?: 0L)).append("</updated>\n")
        builder.append("  <link rel=\"self\" href=\"").append(OPDS_NAME)
            .append("\" type=\"application/atom+xml;profile=opds-catalog;kind=acquisition\"/>\n")
        builder.append("  <link rel=\"start\" href=\"../\" type=\"application/atom+xml;profile=opds-catalog\"/>\n")
        for (book in books.sortedBy { it.title }) {
            val name = names[book.hash] ?: baseName(book)
            val cover = book.coverExtension?.takeIf { it.isNotBlank() }
                ?.let { name + it }
            builder.append("  <entry>\n")
            builder.append("    <title>").append(escape(book.title)).append("</title>\n")
            builder.append("    <id>urn:leafbook:book:").append(escape(book.hash)).append("</id>\n")
            builder.append("    <updated>").append(timestamp(book.addedAt)).append("</updated>\n")
            if (book.author.isNotBlank()) {
                builder.append("    <author><name>").append(escape(book.author)).append("</name></author>\n")
                builder.append("    <category term=\"").append(escape(book.author))
                    .append("\" label=\"").append(escape(book.author)).append("\"/>\n")
            }
            book.description?.takeIf { it.isNotBlank() }?.let {
                builder.append("    <summary type=\"text\">").append(escape(it)).append("</summary>\n")
            }
            book.subjects.filter { it.isNotBlank() }.forEach {
                builder.append("    <category term=\"").append(escape(it)).append("\" label=\"").append(escape(it)).append("\"/>\n")
            }
            if (cover != null) {
                val type = mediaType(cover)
                builder.append("    <link rel=\"http://opds-spec.org/image\" href=\"").append(escape(cover))
                    .append("\" type=\"").append(type).append("\"/>\n")
                builder.append("    <link rel=\"http://opds-spec.org/image/thumbnail\" href=\"").append(escape(cover))
                    .append("\" type=\"").append(type).append("\"/>\n")
            }
            builder.append("    <link rel=\"http://opds-spec.org/acquisition\" href=\"")
                .append(escape("../" + BookMetaDocument.BOOKS_DIR + "/" + book.hash + book.fileExtension))
                .append("\" type=\"").append(mediaType(book.fileExtension)).append("\"/>\n")
            builder.append("  </entry>\n")
        }
        builder.append("</feed>\n")
        return builder.toString()
    }

    /**
     * What a file of this kind is called in the world.
     *
     * It takes the name of the file as well as the suffix of it: a cover is called
     * "三体 - 刘慈欣.jpg", and what is wanted is the "image/jpeg" behind it.
     */
    fun mediaType(name: String): String {
        val dot = name.lastIndexOf('.')
        val suffix = if (dot >= 0) name.substring(dot).lowercase() else "." + name.lowercase()
        return when (suffix) {
            ".epub" -> "application/epub+zip"
            ".pdf" -> "application/pdf"
            ".mobi", ".azw3", ".azw4", ".prc" -> "application/x-mobipocket-ebook"
            ".cbz", ".cbr", ".cb7" -> "application/vnd.comicbook+zip"
            ".fb2" -> "application/x-fictionbook+xml"
            ".zip" -> "application/zip"
            ".txt" -> "text/plain"
            ".md" -> "text/markdown"
            ".html", ".htm" -> "text/html"
            ".docx" -> "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
            ".jpg", ".jpeg" -> "image/jpeg"
            ".png" -> "image/png"
            ".webp" -> "image/webp"
            ".gif" -> "image/gif"
            else -> "application/octet-stream"
        }
    }

    /** The characters a file name may not hold. */
    private val ILLEGAL = charArrayOf('/', '\\', ':', '*', '?', '"', '<', '>', '|')

    private fun join(parent: String, name: String): String =
        if (parent.isEmpty()) name else "$parent/$name"

    private fun escape(text: String): String = buildString {
        for (character in text) {
            when (character) {
                '&' -> append("&amp;")
                '<' -> append("&lt;")
                '>' -> append("&gt;")
                '"' -> append("&quot;")
                '\'' -> append("&apos;")
                else -> append(character)
            }
        }
    }

    /** A series number without a trailing ".0". */
    private fun formatIndex(index: Double): String =
        if (index == index.toLong().toDouble()) index.toLong().toString() else index.toString()

    /** A moment in the form a catalog expects. */
    private fun timestamp(millis: Long): String =
        java.time.Instant.ofEpochMilli(millis).atZone(java.time.ZoneOffset.UTC)
            .format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss'Z'"))
}
