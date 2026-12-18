package io.leafbook.core.model

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * The card of a book that has been read.
 *
 * It is the one thing in LeafBook that is meant to leave the device: a small written account of
 * what the reader read and kept, to be copied out or shared - and only when the reader says so.
 * Everything else in the app stays where it is.
 */
data class ReadingCard(
    val title: String,
    val author: String = "",
    /** Time spent with the book, in milliseconds. */
    val readingMillis: Long = 0,
    /** How many places the reader marked. */
    val highlightCount: Int = 0,
    /** The first words the reader kept, if any. */
    val quote: String = "",
    /** When the book was finished, in epoch milliseconds. */
    val finishedAt: Long = 0,
    /** How far the reader got, between 0 and 1. */
    val percent: Float = 0f,
) {
    val isFinished: Boolean get() = percent >= 0.999f

    /** The card as plain text, for the clipboard and for sharing. */
    fun asText(date: String, duration: String): String = buildString {
        append('《').append(title).append('》')
        if (author.isNotBlank()) append(' ').append(author)
        append('\n')
        append(if (isFinished) "读完于 " else "读到 ").append(date)
        append(" · 用了 ").append(duration)
        if (highlightCount > 0) append(" · 划了 ").append(highlightCount).append(" 处")
        if (quote.isNotBlank()) {
            append("\n\n「").append(quote.replace('\n', ' ').trim()).append("」")
        }
        append("\n\n—— 用叶舟读的")
    }
}

/**
 * How a reading card is put together.
 *
 * The rules live here, in plain Kotlin, so that they can be tested without a phone: the card is
 * a promise about what leaves the device, and a promise that is not tested is only a habit.
 */
object ReadingCards {
    /** The longest quote that goes on a card; a card is a card, not a copy of the chapter. */
    const val MAX_QUOTE = 140

    /**
     * The card of [book] as it is now.
     *
     * The quote is the first mark the reader made, because the first one is usually the one that
     * made them stop; the later ones are their own business.
     */
    fun build(
        book: Book,
        percent: Float,
        readingMillis: Long,
        highlights: List<Highlight>,
        finishedAt: Long,
    ): ReadingCard = ReadingCard(
        title = book.title.ifBlank { book.fileName },
        author = book.author,
        readingMillis = readingMillis,
        highlightCount = highlights.size,
        quote = highlights.firstOrNull { it.text.isNotBlank() }
            ?.text?.replace('\n', ' ')?.trim()?.take(MAX_QUOTE).orEmpty(),
        finishedAt = finishedAt,
        percent = percent,
    )

    /** "2026年12月12日". */
    fun dateLabel(millis: Long, zone: ZoneId = ZoneId.systemDefault()): String {
        if (millis <= 0) return "今天"
        return DATE_FORMAT.format(Instant.ofEpochMilli(millis).atZone(zone))
    }

    /** "6 小时 12 分钟"; the short "12 分钟" when the book was read in one sitting. */
    fun durationLabel(millis: Long): String {
        val totalMinutes = (millis / 60_000L).coerceAtLeast(0L)
        val hours = totalMinutes / 60
        val minutes = totalMinutes % 60
        return when {
            hours <= 0L -> "$minutes 分钟"
            minutes == 0L -> "$hours 小时"
            else -> "$hours 小时 $minutes 分钟"
        }
    }

    private val DATE_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy年M月d日")
}
