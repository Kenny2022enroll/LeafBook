package io.leafbook.core.model

import kotlinx.serialization.Serializable

/**
 * A book on the shelf.
 *
 * [hash] is the content identity of the file and is what sync and de-duplication key on, so it
 * stays stable even when [filePath] changes (for example after a restore onto another device).
 * All timestamps are epoch milliseconds.
 */
@Serializable
data class Book(
    val id: Long,
    val filePath: String,
    val title: String,
    val author: String = "",
    val format: BookFormat,
    val sizeBytes: Long = 0,
    val hash: String = "",
    val coverPath: String? = null,
    val language: String? = null,
    val publisher: String? = null,
    val description: String? = null,
    val publishDate: String? = null,
    val isbn: String? = null,
    val subjects: List<String> = emptyList(),
    val seriesName: String? = null,
    val seriesIndex: Double? = null,
    val chapterCount: Int = 0,
    val totalChars: Long = 0,
    val addedAt: Long = 0,
    val lastReadAt: Long = 0,
    val isArchived: Boolean = false,
    /**
     * The moment the book was put away in the box, or taken out of it.
     *
     * The archive is a thing about the book that both devices share, so it has to say when
     * it happened: when two sides disagree, the newer moment is the one that is right.
     */
    val archivedAt: Long = 0,
) {
    val fileName: String get() = filePath.substringAfterLast('/')

    val hasCover: Boolean get() = coverPath != null
}

/**
 * Where a book stands on the shelf, and when that was last decided.
 *
 * The same thing on both sides of a sync: a book is either on the shelf or in the box at the
 * end of it, and the two devices agree on that by comparing moments.
 */
data class ShelfState(
    val archived: Boolean = false,
    val updatedAt: Long = 0,
)

/** A [Book] joined with the reader state the shelf needs; [progress] is null until first opened. */
data class ShelfEntry(
    val book: Book,
    val progress: ReadingProgress?,
)

/** A [Book] together with every highlight, bookmark and note the user made in it. */
data class BookAnnotations(
    val highlights: List<Highlight> = emptyList(),
    val bookmarks: List<Bookmark> = emptyList(),
)
