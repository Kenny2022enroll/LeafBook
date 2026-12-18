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
