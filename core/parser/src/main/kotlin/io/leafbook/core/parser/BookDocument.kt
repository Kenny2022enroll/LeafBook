package io.leafbook.core.parser

import io.leafbook.core.model.BookMetadata
import io.leafbook.core.model.Chapter
import io.leafbook.core.model.TocEntry
import java.io.Closeable
import java.io.InputStream

/** Raised when a file cannot be read as an e-book. The message is meant for the user. */
class ParseException(message: String, cause: Throwable? = null) : Exception(message, cause)

/** Where a link inside a book leads. */
sealed interface LinkTarget {
    /**
     * A place inside the same book; [anchor] is the fragment identifier, if the link had one.
     * [chapterIndex] is [CURRENT_CHAPTER] for a link that is only a fragment.
     */
    data class Internal(val chapterIndex: Int, val anchor: String?) : LinkTarget

    /** Anything outside the book, typically `http(s)`. The reader asks before opening these. */
    data class External(val url: String) : LinkTarget
}

/** Chapter index of a link that is only a fragment and therefore belongs to the chapter it is in. */
const val CURRENT_CHAPTER = -1

/**
 * A book opened for reading.
 *
 * Implementations are cheap to keep open and do their I/O lazily: metadata and the table of
 * contents are available at once, chapters are decoded on demand. All methods may be called from
 * any thread; [loadChapter] is safe to call concurrently.
 */
interface BookDocument : Closeable {
    val metadata: BookMetadata

    val toc: List<TocEntry>

    val chapterCount: Int

    /** Display title of every chapter in reading order, from the table of contents where possible. */
    val chapterTitles: List<String>

    suspend fun loadChapter(index: Int): Chapter

    /**
     * Opens an image referenced by an `ImageBlock` in this document. The caller owns the stream.
     * Returns null for missing resources.
     */
    fun openImage(source: String): InputStream?

    /** Resolves the `link` of a `TextSpan` as produced by this document. */
    fun resolveTarget(link: String): LinkTarget?

    /** Uncompressed size of a chapter's source, used to estimate progress before it is loaded. */
    fun chapterSize(index: Int): Long
}

/** Largest amount of decompressed data read from a single container entry. */
const val MAX_ENTRY_BYTES: Int = 48 * 1024 * 1024

/** Reads at most [MAX_ENTRY_BYTES] from [input]; anything beyond is treated as a malformed book. */
internal fun readBounded(input: InputStream, limit: Int = MAX_ENTRY_BYTES): ByteArray {
    val out = java.io.ByteArrayOutputStream(minOf(limit, 1 shl 16))
    val buffer = ByteArray(64 * 1024)
    while (true) {
        val read = input.read(buffer)
        if (read < 0) break
        if (out.size() + read > limit) throw ParseException("Entry exceeds $limit bytes")
        out.write(buffer, 0, read)
    }
    return out.toByteArray()
}
