package io.leafbook.feature.reader

import io.leafbook.core.model.Bookmark
import io.leafbook.core.model.Highlight
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The notes list follows the book: chapters from the first to the last, and inside a chapter
 * from the first word to the last, whatever order the database handed them over in.
 */
class NotesOrderTest {
    private fun mark(chapter: Int, start: Int, id: Long = start.toLong()) =
        Highlight(id = id, bookId = 1, chapterIndex = chapter, startChar = start, endChar = start + 5, text = "…")

    private fun bookmark(chapter: Int, offset: Int, id: Long = offset.toLong()) =
        Bookmark(id = id, bookId = 1, chapterIndex = chapter, charOffset = offset)

    @Test
    fun chaptersComeInReadingOrderWithTheirMarksSorted() {
        val chapters = NotesOrder.byChapter(
            highlights = listOf(mark(5, 30, 1), mark(0, 90, 2), mark(5, 10, 3)),
            bookmarks = listOf(bookmark(2, 40, 4)),
        )

        assertEquals(listOf(0, 2, 5), chapters.map { it.chapterIndex })
        assertEquals(listOf(3L, 1L), chapters[2].highlights.map { it.id })
        assertEquals(listOf(4L), chapters[1].bookmarks.map { it.id })
        assertTrue(chapters[0].bookmarks.isEmpty())
    }

    @Test
    fun aChapterIsListedOnceHoweverManyKindsOfMarkItHas() {
        val chapters = NotesOrder.byChapter(highlights = listOf(mark(3, 1)), bookmarks = listOf(bookmark(3, 7)))

        assertEquals(1, chapters.size)
        assertEquals(1, chapters[0].highlights.size)
        assertEquals(1, chapters[0].bookmarks.size)
    }

    @Test
    fun aBookWithoutNotesHasNoChapters() {
        assertTrue(NotesOrder.byChapter(emptyList(), emptyList()).isEmpty())
    }
}
