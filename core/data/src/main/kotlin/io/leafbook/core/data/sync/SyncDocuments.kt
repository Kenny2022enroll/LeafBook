package io.leafbook.core.data.sync

import io.leafbook.core.model.Bookmark
import io.leafbook.core.model.Highlight
import io.leafbook.core.model.ReaderConfig
import io.leafbook.core.model.BookSort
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

/** The part of the app settings that is worth carrying between devices. */
@Serializable
data class SyncedSettings(
    val readerConfig: ReaderConfig = ReaderConfig(),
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
