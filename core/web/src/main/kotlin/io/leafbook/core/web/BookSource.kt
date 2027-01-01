package io.leafbook.core.web

import io.leafbook.core.sync.AnnotationsDocument
import io.leafbook.core.sync.ProgressDocument
import java.io.File

/**
 * A book as the web reader sees it.
 */
data class WebBook(
    val hash: String,
    val title: String,
    val author: String,
    val format: String,
    val sizeBytes: Long,
    val fileName: String,
    val chapterCount: Int = 0,
    /** The characters in the book, so that a position can be turned into a share of it. */
    val totalChars: Long = 0,
    /** Whether the book is counted in pages rather than in characters. */
    val countedInPages: Boolean = false,
)

/**
 * Where the books and the reading state come from.
 *
 * The phone is the only source there is: the server runs inside the app and hands out the
 * books on its own shelf, and takes the reading position and the marks back. This interface is
 * the seam between the reader and the store behind it, so that the reader does not care whether
 * the books are on this device or on the one down the hall.
 */
interface BookSource {
    /** What the source is, in words a reader can act on. */
    val label: String

    /** The books on the shelf. */
    suspend fun books(): List<WebBook>

    /** The bytes of the original file of the book with [hash]. */
    suspend fun bookBytes(hash: String): ByteArray

    /** The name the book with [hash] was imported under. */
    suspend fun fileName(hash: String): String

    /** The file on this device that holds the book, when there is one. */
    suspend fun localFile(hash: String): File? = null

    /** The kind of file the cover of [hash] is, without reading it. */
    suspend fun coverKind(hash: String): String? = null

    /** The cover of the book with [hash], with the kind of file it is. */
    suspend fun cover(hash: String): Pair<ByteArray, String>?

    /** Where the reader stopped in the book with [hash]. */
    suspend fun readProgress(hash: String): ProgressDocument?

    /** Writes where the reader stopped in the book with [hash]. */
    suspend fun writeProgress(hash: String, document: ProgressDocument)

    /** The marks in the book with [hash]. */
    suspend fun readMarks(hash: String): AnnotationsDocument?

    /** Writes the marks in the book with [hash]. */
    suspend fun writeMarks(hash: String, document: AnnotationsDocument)
}
