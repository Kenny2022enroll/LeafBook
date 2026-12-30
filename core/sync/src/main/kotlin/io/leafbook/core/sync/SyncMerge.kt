package io.leafbook.core.sync

import io.leafbook.core.model.Bookmark
import io.leafbook.core.model.Highlight
import io.leafbook.core.model.ReadingProgress
import io.leafbook.core.model.ShelfState

/**
 * How the marks of two devices are put together.
 *
 * The rules are here, and not in the repository of either client, because they are the same
 * rules on both: a highlight is the same highlight wherever it was made, and a bookmark is
 * earlier or later but never both.
 */
object SyncMerge {
    /**
     * Whether two sets of highlights say the same thing.
     *
     * The ids are not part of the saying: a mark that came from the other device has no id
     * here yet, and comparing ids would make every sync believe it had something to write,
     * and write it again.
     */
    fun sameHighlights(first: List<Highlight>, second: List<Highlight>): Boolean =
        first.size == second.size && first.zip(second).all { (a, b) ->
            a.chapterIndex == b.chapterIndex &&
                a.startChar == b.startChar &&
                a.endChar == b.endChar &&
                a.text == b.text &&
                a.note == b.note &&
                a.color == b.color &&
                a.style == b.style &&
                a.createdAt == b.createdAt &&
                a.updatedAt == b.updatedAt
        }

    /** Whether two sets of bookmarks say the same thing. */
    fun sameBookmarks(first: List<Bookmark>, second: List<Bookmark>): Boolean =
        first.size == second.size && first.zip(second).all { (a, b) ->
            a.chapterIndex == b.chapterIndex &&
                a.charOffset == b.charOffset &&
                a.chapterTitle == b.chapterTitle &&
                a.excerpt == b.excerpt &&
                a.createdAt == b.createdAt
        }

    /** The highlights in reading order. */
    fun sortedHighlights(highlights: List<Highlight>): List<Highlight> =
        highlights.sortedWith(compareBy({ it.chapterIndex }, { it.startChar }))

    /** The bookmarks in reading order. */
    fun sortedBookmarks(bookmarks: List<Bookmark>): List<Bookmark> =
        bookmarks.sortedWith(compareBy({ it.chapterIndex }, { it.charOffset }))

    /**
     * Union of both sides' highlights, where the newer copy of a range wins.
     *
     * Two devices that highlighted the same sentence are one highlight; the note written on
     * one of them travels with it.
     */
    fun mergeHighlights(local: List<Highlight>, remote: List<Highlight>): List<Highlight> {
        if (remote.isEmpty()) return sortedHighlights(local)
        val byRange = LinkedHashMap<String, Highlight>()
        for (highlight in local + remote) {
            val key = highlight.chapterIndex.toString() + ":" + highlight.startChar + ":" + highlight.endChar
            val existing = byRange[key]
            if (existing == null || highlight.updatedAt > existing.updatedAt) byRange[key] = highlight
        }
        return sortedHighlights(byRange.values.toList())
    }

    /**
     * Union of both sides' bookmarks, where the earlier copy of a place wins.
     *
     * A bookmark says "I was here"; two devices that were here agree, and the one that was
     * here first is the one that keeps the date.
     */
    fun mergeBookmarks(local: List<Bookmark>, remote: List<Bookmark>): List<Bookmark> {
        if (remote.isEmpty()) return sortedBookmarks(local)
        val byPlace = LinkedHashMap<Long, Bookmark>()
        for (bookmark in local + remote) {
            val key = (bookmark.chapterIndex.toLong() shl 32) or (bookmark.charOffset.toLong() and 0xFFFFFFFFL)
            val existing = byPlace[key]
            if (existing == null || bookmark.createdAt < existing.createdAt) byPlace[key] = bookmark
        }
        return sortedBookmarks(byPlace.values.toList())
    }

    /**
     * Where the book stands on the shelf, when two devices say different things.
     *
     * The newer of the two wins: the archive is a thing about the book, and the moment it
     * changed is the moment that decides.
     */
    fun mergeShelfState(local: ShelfState?, remote: ShelfStateDocument): ShelfState {
        val remoteState = ShelfState(archived = remote.archived, updatedAt = remote.updatedAt)
        if (local == null) return remoteState
        return if (remote.updatedAt > local.updatedAt) remoteState else local
    }

    /** Whether the position on the server is newer than the one this device has. */
    fun remoteIsNewer(local: ReadingProgress?, remote: ProgressDocument): Boolean =
        local == null || remote.updatedAt > local.updatedAt

    /**
     * The position to keep: the newer of the two.
     *
     * [bookId] is the book the position belongs to; the documents on the server do not carry it.
     */
    fun mergeProgress(bookId: Long, local: ReadingProgress?, remote: ProgressDocument): ReadingProgress {
        if (local != null && local.updatedAt >= remote.updatedAt) return local
        return ReadingProgress(
            bookId = bookId,
            chapterIndex = remote.chapterIndex,
            charOffset = remote.charOffset,
            percent = remote.percent,
            updatedAt = remote.updatedAt,
            isFinished = remote.isFinished,
        )
    }
}
