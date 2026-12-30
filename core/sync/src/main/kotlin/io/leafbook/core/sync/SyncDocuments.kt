package io.leafbook.core.sync

import io.leafbook.core.model.Bookmark
import io.leafbook.core.model.BookSort
import io.leafbook.core.model.Highlight
import io.leafbook.core.model.ReaderConfig
import io.leafbook.core.model.TtsConfig
import kotlinx.serialization.Serializable

/**
 * What LeafBook writes into the sync folder.
 *
 * One file per book for progress, one per book for marks, and one for the reading settings. The
 * book itself is not uploaded: files are matched by content hash, so the same book imported on
 * two devices – from the same file – meets in the middle.
 *
 * Every document carries a version so that a future format change can be read side by side with
 * the old one instead of guessing.
 */
@Serializable
data class ProgressDocument(
    val version: Int = VERSION,
    val bookHash: String,
    val chapterIndex: Int,
    val charOffset: Int,
    val percent: Float,
    val updatedAt: Long,
    val isFinished: Boolean = false,
    /**
     * How other readers may call this book.
     *
     * They are written here so that a position can be recognised by another app later on, and
     * so that a device which knows only one of the two ways can still be understood.
     */
    val documentIds: ReaderDocumentIds? = null,
) {
    companion object {
        const val VERSION = 1
        const val SUFFIX = ".progress.json"
    }
}

@Serializable
data class AnnotationsDocument(
    val version: Int = VERSION,
    /** The moment the marks were last changed on any device, so the other side can tell which is newer. */
    val updatedAt: Long = 0,
    val bookHash: String,
    val highlights: List<Highlight> = emptyList(),
    val bookmarks: List<Bookmark> = emptyList(),
) {
    companion object {
        const val VERSION = 1
        const val SUFFIX = ".marks.json"
    }
}

/**
 * Where the book with [bookHash] stands on the shelf.
 *
 * The archive is shared: a book put away in the box on one device is put away on the other
 * one too. The moment it happened travels with it, so that two devices that changed it at
 * different times can settle on the newer one.
 */
@Serializable
data class ShelfStateDocument(
    val version: Int = VERSION,
    val bookHash: String,
    val archived: Boolean = false,
    val updatedAt: Long = 0,
) {
    companion object {
        const val VERSION = 1
        const val SUFFIX = ".shelf.json"
    }
}

/** The part of the app settings that is worth carrying between devices. */
@Serializable
data class SyncedSettings(
    val readerConfig: ReaderConfig = ReaderConfig(),
    val ttsConfig: TtsConfig = TtsConfig(),
    val gridColumns: Int = 3,
    val shelfAutoColumns: Boolean = true,
    val sort: BookSort = BookSort(),
    val dailyGoalMinutes: Int = 30,
)

@Serializable
data class SettingsDocument(
    val version: Int = VERSION,
    val savedAt: Long = 0,
    val settings: SyncedSettings = SyncedSettings(),
) {
    companion object {
        const val VERSION = 1
        const val FILE_NAME = "settings.json"
    }
}

/**
 * Metadata for a book original stored in `<remoteDir>/books/<hash>.<ext>`.
 *
 * Lets another device import the book with its exact title, author and cover without
 * re-uploading if the same SHA-256 hash already exists locally or remotely.
 */
@Serializable
data class BookMetaDocument(
    val version: Int = VERSION,
    val bookHash: String,
    val title: String,
    val author: String = "",
    val format: String,
    val fileExtension: String,
    val sizeBytes: Long = 0,
    val language: String? = null,
    val publisher: String? = null,
    val description: String? = null,
    val publishDate: String? = null,
    val isbn: String? = null,
    val subjectsJson: String = "[]",
    val seriesName: String? = null,
    val seriesIndex: Double? = null,
    val chapterCount: Int = 0,
    val totalChars: Long = 0,
    val addedAt: Long = 0,
    val coverExtension: String? = null,
) {
    companion object {
        const val VERSION = 1
        const val SUFFIX = ".meta.json"
        const val BOOKS_DIR = "books"
    }
}
