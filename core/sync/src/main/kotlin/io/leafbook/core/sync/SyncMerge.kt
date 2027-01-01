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
            val key = rangeKey(highlight)
            val existing = byRange[key]
            if (existing == null || highlight.updatedAt > existing.updatedAt) byRange[key] = highlight
        }
        return sortedHighlights(byRange.values.toList())
    }

    /**
     * Puts the highlights of two sides together, with the state they last agreed on.
     *
     * [base] is what both sides last saw, by range and with the moment each was written;
     * [local] is what this side has now and [remote] is what the other side has now. A range
     * only one side has was added there after they last agreed, and is kept. A range both sides
     * have is the newer one. A range one side dropped is gone, unless the other side wrote on
     * it after they last agreed, in which case that later word wins.
     */
    fun mergeHighlights(
        base: Map<String, Long>,
        local: List<Highlight>,
        remote: List<Highlight>,
    ): List<Highlight> {
        val mine = local.associateBy { rangeKey(it) }
        val theirs = remote.associateBy { rangeKey(it) }
        val byRange = LinkedHashMap<String, Highlight>()
        for (key in base.keys + mine.keys + theirs.keys) {
            val winner = when {
                mine[key] != null && theirs[key] != null ->
                    if (theirs[key]!!.updatedAt > mine[key]!!.updatedAt) theirs[key]!! else mine[key]!!
                mine[key] != null -> if (writtenAfter(mine[key]!!.updatedAt, base[key])) mine[key] else null
                theirs[key] != null -> if (writtenAfter(theirs[key]!!.updatedAt, base[key])) theirs[key] else null
                else -> null
            }
            if (winner != null) byRange[key] = winner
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
        val byPlace = LinkedHashMap<String, Bookmark>()
        for (bookmark in local + remote) {
            val key = placeKey(bookmark)
            val existing = byPlace[key]
            if (existing == null || bookmark.createdAt < existing.createdAt) byPlace[key] = bookmark
        }
        return sortedBookmarks(byPlace.values.toList())
    }

    /**
     * Puts the bookmarks of two sides together, with the state they last agreed on.
     *
     * [base] is what both sides last saw, by place and with the moment each was made;
     * [local] is what this side has now and [remote] is what the other side has now. A place
     * only one side has was added there after they last agreed, and is kept. A place both
     * sides have is the earlier one, because a place keeps the date of the first visit. A
     * place one side dropped is gone, unless the other side made it after they last agreed,
     * in which case that later word wins.
     */
    fun mergeBookmarks(
        base: Map<String, Long>,
        local: List<Bookmark>,
        remote: List<Bookmark>,
    ): List<Bookmark> {
        val mine = local.associateBy { placeKey(it) }
        val theirs = remote.associateBy { placeKey(it) }
        val byPlace = LinkedHashMap<String, Bookmark>()
        for (key in base.keys + mine.keys + theirs.keys) {
            val winner = when {
                mine[key] != null && theirs[key] != null ->
                    if (theirs[key]!!.createdAt < mine[key]!!.createdAt) theirs[key]!! else mine[key]!!
                mine[key] != null -> if (writtenAfter(mine[key]!!.createdAt, base[key])) mine[key] else null
                theirs[key] != null -> if (writtenAfter(theirs[key]!!.createdAt, base[key])) theirs[key] else null
                else -> null
            }
            if (winner != null) byPlace[key] = winner
        }
        return sortedBookmarks(byPlace.values.toList())
    }

    /**
     * Whether a mark was written after the two sides last looked at it.
     *
     * A mark that was not there when they looked was made afterwards, and stands. A mark that
     * was there and has not been touched since is one the other side dropped.
     */
    private fun writtenAfter(moment: Long, seen: Long?): Boolean =
        seen == null || moment > seen

    /** What makes two highlights the same highlight: where they are. */
    fun rangeKey(highlight: Highlight): String =
        highlight.chapterIndex.toString() + ":" + highlight.startChar + ":" + highlight.endChar

    /** What makes two bookmarks the same bookmark: where they are. */
    fun placeKey(bookmark: Bookmark): String =
        bookmark.chapterIndex.toString() + ":" + bookmark.charOffset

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
