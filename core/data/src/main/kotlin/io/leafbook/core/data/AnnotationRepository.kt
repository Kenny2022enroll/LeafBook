package io.leafbook.core.data

import io.leafbook.core.common.time.AppClock
import io.leafbook.core.common.time.SystemAppClock
import io.leafbook.core.database.dao.BookmarkDao
import io.leafbook.core.database.dao.HighlightDao
import io.leafbook.core.database.dao.SyncStateDao
import io.leafbook.core.database.mapper.toDomain
import io.leafbook.core.database.mapper.toEntity
import io.leafbook.core.model.Bookmark
import io.leafbook.core.model.Highlight
import io.leafbook.core.model.HighlightColor
import io.leafbook.core.model.HighlightStyle
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/** A highlight together with the book it was made in, for the list of all notes. */
data class BookHighlight(val bookId: Long, val bookTitle: String, val highlight: Highlight)

/** Highlights, notes and bookmarks. Positions are chapter index and character offset, as everywhere else. */
class AnnotationRepository(
    private val highlightDao: HighlightDao,
    private val bookmarkDao: BookmarkDao,
    private val syncStateDao: SyncStateDao,
    private val clock: AppClock = SystemAppClock,
) {
    fun observeHighlights(bookId: Long): Flow<List<Highlight>> =
        highlightDao.observeForBook(bookId).map { rows -> rows.map { it.toDomain() } }

    fun observeBookmarks(bookId: Long): Flow<List<Bookmark>> =
        bookmarkDao.observeForBook(bookId).map { rows -> rows.map { it.toDomain() } }

    /** Every highlight on the shelf, most recently changed first. */
    fun observeAllHighlights(): Flow<List<BookHighlight>> =
        highlightDao.observeAllWithBook().map { rows -> rows.map { BookHighlight(it.highlight.bookId, it.bookTitle, it.highlight.toDomain()) } }

    suspend fun getHighlights(bookId: Long): List<Highlight> = highlightDao.getForBook(bookId).map { it.toDomain() }

    suspend fun getBookmarks(bookId: Long): List<Bookmark> = bookmarkDao.getForBook(bookId).map { it.toDomain() }

    /**
     * Marks a range of text. Returns null for an empty range, which is what a slip of the
     * finger produces; the reader then shows nothing at all.
     */
    suspend fun addHighlight(
        bookId: Long,
        chapterIndex: Int,
        startChar: Int,
        endChar: Int,
        text: String,
        color: HighlightColor = HighlightColor.YELLOW,
        style: HighlightStyle = HighlightStyle.BACKGROUND,
    ): Highlight? {
        if (startChar < 0 || endChar <= startChar || endChar - startChar > MAX_HIGHLIGHT_CHARS) return null
        val now = clock.now()
        val highlight = Highlight(
            id = 0,
            bookId = bookId,
            chapterIndex = chapterIndex,
            startChar = startChar,
            endChar = endChar,
            text = text.take(MAX_HIGHLIGHT_CHARS),
            color = color,
            style = style,
            createdAt = now,
            updatedAt = now,
        )
        val id = highlightDao.insert(highlight.toEntity())
        syncStateDao.mark(bookId, annotations = true)
        return highlight.copy(id = id)
    }

    /** Changes colour, style or note of a highlight. Its position and text are what anchor it and are not editable. */
    suspend fun updateHighlight(highlight: Highlight) {
        val stored = highlightDao.getById(highlight.id) ?: return
        highlightDao.update(stored.copy(note = highlight.note, color = highlight.color.name, style = highlight.style.name, updatedAt = clock.now()))
        syncStateDao.mark(stored.bookId, annotations = true)
    }

    suspend fun deleteHighlights(bookId: Long, ids: Collection<Long>) {
        if (ids.isEmpty()) return
        highlightDao.deleteByIds(ids.toList())
        syncStateDao.mark(bookId, annotations = true)
    }

    suspend fun addBookmark(bookId: Long, chapterIndex: Int, charOffset: Int, chapterTitle: String, excerpt: String): Bookmark {
        val bookmark = Bookmark(
            id = 0,
            bookId = bookId,
            chapterIndex = chapterIndex,
            charOffset = charOffset,
            chapterTitle = chapterTitle.take(MAX_EXCERPT_CHARS),
            excerpt = excerpt.take(MAX_EXCERPT_CHARS),
            createdAt = clock.now(),
        )
        val id = bookmarkDao.insert(bookmark.toEntity())
        syncStateDao.mark(bookId, annotations = true)
        return bookmark.copy(id = id)
    }

    /**
     * Writes the marks of a book as they are after two sides have been put together.
     *
     * A mark that is still there keeps its row; one that is gone is removed; one that
     * changed is written over. A highlight keeps its row, so that whatever else points at
     * it still points at the right one.
     */
    suspend fun applyMarks(bookId: Long, highlights: List<Highlight>, bookmarks: List<Bookmark>) {
        val storedHighlights = highlightDao.getForBook(bookId)
        val storedBookmarks = bookmarkDao.getForBook(bookId)

        val byRange = storedHighlights.associateBy { rangeKey(it.chapterIndex, it.startChar, it.endChar) }
        val kept = HashSet<Long>()
        for (highlight in highlights) {
            val stored = byRange[rangeKey(highlight.chapterIndex, highlight.startChar, highlight.endChar)]
            if (stored == null) {
                highlightDao.insert(highlight.copy(id = 0, bookId = bookId).toEntity())
                continue
            }
            kept += stored.id
            val changed = stored.text != highlight.text ||
                stored.note != highlight.note ||
                stored.color != highlight.color.name ||
                stored.style != highlight.style.name
            if (changed) {
                highlightDao.update(
                    stored.copy(
                        text = highlight.text,
                        note = highlight.note,
                        color = highlight.color.name,
                        style = highlight.style.name,
                        updatedAt = highlight.updatedAt,
                    ),
                )
            }
        }
        highlightDao.deleteByIds(storedHighlights.filter { it.id !in kept }.map { it.id })

        val byPlace = storedBookmarks.associateBy { placeKey(it.chapterIndex, it.charOffset) }
        val keptPlaces = HashSet<Long>()
        for (bookmark in bookmarks) {
            val stored = byPlace[placeKey(bookmark.chapterIndex, bookmark.charOffset)]
            if (stored == null) {
                bookmarkDao.insert(bookmark.copy(id = 0, bookId = bookId).toEntity())
                continue
            }
            keptPlaces += stored.id
            val changed = stored.chapterTitle != bookmark.chapterTitle || stored.excerpt != bookmark.excerpt
            if (changed) {
                // A bookmark has no way of being written over in place, so the old row makes
                // way for the new one.
                bookmarkDao.deleteById(stored.id)
                bookmarkDao.insert(bookmark.copy(id = 0, bookId = bookId).toEntity())
            }
        }
        storedBookmarks.filter { it.id !in keptPlaces }.forEach { bookmarkDao.deleteById(it.id) }

        syncStateDao.mark(bookId, annotations = true)
    }

    /** What makes two highlights the same highlight: where they are. */
    private fun rangeKey(chapterIndex: Int, startChar: Int, endChar: Int): String =
        chapterIndex.toString() + ":" + startChar + ":" + endChar

    /** What makes two bookmarks the same bookmark: where they are. */
    private fun placeKey(chapterIndex: Int, charOffset: Int): Long =
        (chapterIndex.toLong() shl 32) or (charOffset.toLong() and 0xFFFFFFFFL)

    suspend fun deleteBookmark(bookmarkId: Long) {
        val existing = bookmarkDao.getById(bookmarkId) ?: return
        bookmarkDao.deleteById(bookmarkId)
        syncStateDao.mark(existing.bookId, annotations = true)
    }

    internal companion object {
        /** Longer ranges are a slip of the finger across the whole chapter, not something anyone means to keep. */
        const val MAX_HIGHLIGHT_CHARS = 10_000

        const val MAX_EXCERPT_CHARS = 200
    }
}
