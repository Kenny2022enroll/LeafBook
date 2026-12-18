package io.leafbook.feature.reader

import io.leafbook.core.model.Bookmark
import io.leafbook.core.model.Highlight

/** The marks and bookmarks of one chapter, each in reading order. */
data class ChapterNotes(
    val chapterIndex: Int,
    val highlights: List<Highlight>,
    val bookmarks: List<Bookmark>,
)

/**
 * The notes of a book, arranged the way the reader meets them: by chapter, from the first to
 * the last, and inside a chapter from the first word to the last.
 *
 * The database hands them over in no particular order, and a list that jumps between chapters
 * is not a way back into a book.
 */
object NotesOrder {
    fun byChapter(highlights: List<Highlight>, bookmarks: List<Bookmark>): List<ChapterNotes> {
        val chapters = (highlights.map { it.chapterIndex } + bookmarks.map { it.chapterIndex }).distinct().sorted()
        return chapters.map { index ->
            ChapterNotes(
                chapterIndex = index,
                highlights = highlights.filter { it.chapterIndex == index }.sortedBy { it.startChar },
                bookmarks = bookmarks.filter { it.chapterIndex == index }.sortedBy { it.charOffset },
            )
        }
    }
}
