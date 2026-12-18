package io.leafbook.core.model

import kotlinx.serialization.Serializable

/**
 * Where the reader stopped.
 *
 * [charOffset] counts characters from the start of chapter [chapterIndex] (see
 * [io.leafbook.core.model.text.ChapterTextIndex]) and is therefore independent of font size,
 * screen size and orientation. [percent] is a cache of the derived value so the shelf can draw
 * progress bars without opening the book.
 */
@Serializable
data class ReadingProgress(
    val bookId: Long,
    val chapterIndex: Int,
    val charOffset: Int,
    val percent: Float,
    val updatedAt: Long,
    val isFinished: Boolean = false,
) {
    val isStarted: Boolean get() = chapterIndex > 0 || charOffset > 0 || percent > 0f
}

/** Reading time aggregated per book and local day ([dayEpoch] is an `LocalDate.toEpochDay()`). */
@Serializable
data class ReadingLog(
    val bookId: Long,
    val dayEpoch: Long,
    val durationMillis: Long = 0,
    val charsRead: Long = 0,
)

/** A reading session as shown in the statistics screens. */
data class DailyReading(
    val dayEpoch: Long,
    val durationMillis: Long,
    val charsRead: Long,
)
