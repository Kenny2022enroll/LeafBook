package io.leafbook.core.web

import io.leafbook.core.model.Bookmark
import io.leafbook.core.model.Highlight
import kotlinx.serialization.Serializable

/** The shelf, as the browser wants it. */
@Serializable
data class LibraryPayload(val source: String, val books: List<BookSummary> = emptyList())

/** One book on the shelf. */
@Serializable
data class BookSummary(
    val hash: String,
    val title: String,
    val author: String = "",
    val format: String = "",
    val sizeBytes: Long = 0,
    val chapterCount: Int = 0,
    val hasCover: Boolean = false,
    val progress: Float = 0f,
    val isFinished: Boolean = false,
)

/** A book that has been opened. */
@Serializable
data class BookPayload(
    val hash: String,
    val title: String,
    val author: String = "",
    val format: String = "",
    val chapterCount: Int = 0,
    val chapters: List<ChapterSummary> = emptyList(),
    val toc: List<TocEntryPayload> = emptyList(),
    val themes: List<ThemePayload> = emptyList(),
    /** How a position in this book is turned into a share of it. */
    val basis: ProgressBasis = ProgressBasis(),
)

/**
 * How far into a book a position is, counted the way the phone counts it.
 *
 * The browser and the phone must say the same thing about how far the reader has come: the
 * phone counts characters, so the browser counts characters too. The numbers here are what the
 * phone itself works from - the characters before every chapter and the characters in the whole
 * book - so that a position in the browser and a position on the phone mean one and the same.
 */
@Serializable
data class ProgressBasis(
    /** The characters before each chapter, so that a position can be counted from the start. */
    val charsBefore: List<Long> = emptyList(),
    /** The characters in the whole book. */
    val totalChars: Long = 0,
    /** Whether the book is counted in pages rather than in characters. */
    val countedInPages: Boolean = false,
)

/** One chapter, named. */
@Serializable
data class ChapterSummary(val index: Int, val title: String = "", val charCount: Int = 0)

/** One line of the table of contents. */
@Serializable
data class TocEntryPayload(val title: String, val chapterIndex: Int, val charOffset: Int = 0, val level: Int = 0)

/** One paper theme, in the colours of the app. */
@Serializable
data class ThemePayload(
    val id: String,
    val background: String,
    val text: String,
    val secondary: String,
    val isDark: Boolean = false,
)

/** One chapter, with its paragraphs. */
@Serializable
data class ChapterPayload(
    val index: Int,
    val title: String = "",
    val charCount: Int = 0,
    val blocks: List<BlockPayload> = emptyList(),
)

/** One paragraph, an image or a scene break. */
@Serializable
data class BlockPayload(
    val type: String,
    val text: String = "",
    /** Where this paragraph begins in the text of the chapter. */
    val offset: Int = 0,
    val style: String = "BODY",
    val spans: List<SpanPayload> = emptyList(),
    val src: String = "",
    val alt: String = "",
    val width: Int = 0,
    val height: Int = 0,
)

/** One piece of a paragraph: bold, italic, a link, a note. */
@Serializable
data class SpanPayload(
    val start: Int,
    val end: Int,
    val styles: List<String> = emptyList(),
    val link: String? = null,
    val note: String? = null,
)

/** Where the reader stopped. */
@Serializable
data class ProgressPayload(
    val chapterIndex: Int = 0,
    val charOffset: Int = 0,
    val percent: Float = 0f,
    val updatedAt: Long = 0,
    val isFinished: Boolean = false,
)

/** The position the browser reports. */
@Serializable
data class ProgressRequest(
    val chapterIndex: Int = 0,
    val charOffset: Int = 0,
    val percent: Float = 0f,
    val isFinished: Boolean = false,
)

/** The marks of a book. */
@Serializable
data class MarksPayload(
    val highlights: List<Highlight> = emptyList(),
    val bookmarks: List<Bookmark> = emptyList(),
    val updatedAt: Long = 0,
)

/** The marks the browser reports, with what it had last seen. */
@Serializable
data class MarksRequest(
    val highlights: List<Highlight> = emptyList(),
    val bookmarks: List<Bookmark> = emptyList(),
    /**
     * The ranges the browser had when it last looked, and when each was written, so the
     * phone can tell a mark the browser removed from one the browser never saw.
     */
    val baseRanges: Map<String, Long> = emptyMap(),
    /** The places the browser had when it last looked, and when each was made. */
    val basePlaces: Map<String, Long> = emptyMap(),
)

