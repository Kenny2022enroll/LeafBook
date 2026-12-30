package io.leafbook.core.model

import java.text.Collator
import java.util.Locale

/** Ids of the two selections every shelf has besides the groups the user made. */
object ShelfGroups {
    /** Every book that is not archived. */
    const val ALL: Long = 0L

    /** The books that are in no group at all. */
    const val UNGROUPED: Long = -1L
}

/**
 * Order and membership of the bookshelf. Pure functions, so that the list on screen, a widget
 * and a test all agree on what comes first.
 */
object ShelfOrder {
    private val articles = Regex("^(?i)(the|a|an)\\s+")
    private val leadingMarks = Regex("^[\\s\"'“”‘’「『《〈【〔（(\\[]+")

    fun sort(entries: List<ShelfEntry>, sort: BookSort, collator: Collator = defaultCollator()): List<ShelfEntry> {
        if (entries.size < 2) return entries
        return entries.sortedWith(comparator(sort, collator))
    }

    /**
     * The shelf as the reader has arranged it by hand.
     *
     * The books in [manual] come first, in the order they were put down; the books that are not
     * in it keep the order they had. The reader's own arrangement wins over any sorting.
     */
    fun applyManual(entries: List<ShelfEntry>, manual: List<Long>): List<ShelfEntry> {
        if (manual.isEmpty() || entries.size < 2) return entries
        val rank = HashMap<Long, Int>(manual.size)
        manual.forEachIndexed { index, id -> rank.putIfAbsent(id, index) }
        // The sort is stable, so the books that were not put down by hand keep their places.
        return entries.sortedBy { rank[it.book.id] ?: Int.MAX_VALUE }
    }

    /**
     * Where a book goes when the reader puts it down.
     *
     * [full] is the whole shelf in the order it stands now, [visible] the part of it the reader
     * is looking at, and [dropIndex] the place in that part where the book is put down. The books
     * that are not on show keep the places they had.
     */
    fun placeBook(full: List<Long>, visible: List<Long>, bookId: Long, dropIndex: Int): List<Long> {
        val rest = full.filter { it != bookId }
        val shown = visible.filter { it != bookId }
        if (shown.isEmpty()) return rest + bookId
        val index = dropIndex.coerceIn(0, shown.size)
        val anchor = shown.getOrNull(index)
        val at = anchor?.let { rest.indexOf(it) } ?: -1
        if (at >= 0) return rest.toMutableList().apply { add(at, bookId) }
        // Put down at the end of what the reader can see: right after the last book on show.
        val after = rest.indexOf(shown.last())
        return if (after >= 0) rest.toMutableList().apply { add(after + 1, bookId) } else rest + bookId
    }

    /**
     * The books of [entries] that belong to the shelf [groupId] stands for. [membership] pairs a
     * book id with a group id for every membership on the shelf.
     */
    fun filter(entries: List<ShelfEntry>, groupId: Long, membership: Collection<Pair<Long, Long>>): List<ShelfEntry> {
        if (groupId == ShelfGroups.ALL) return entries
        if (groupId == ShelfGroups.UNGROUPED) {
            val grouped = membership.mapTo(HashSet()) { it.first }
            return entries.filter { it.book.id !in grouped }
        }
        val members = membership.filter { it.second == groupId }.mapTo(HashSet()) { it.first }
        return entries.filter { it.book.id in members }
    }

    /**
     * Chinese titles in pinyin order for a Chinese interface, the device's own order for every
     * other language. (Pinyin collation sorts Latin titles alphabetically as well, so it is right
     * for a mixed shelf.)
     */
    fun defaultCollator(locale: Locale = Locale.getDefault()): Collator =
        Collator.getInstance(if (locale.language == "zh") Locale.CHINA else locale)

    fun comparator(sort: BookSort, collator: Collator = defaultCollator()): Comparator<ShelfEntry> {
        val sortTitles = HashMap<Long, String>()
        fun sortTitleOf(entry: ShelfEntry): String = sortTitles.getOrPut(entry.book.id) { sortTitle(entry.book.title) }

        val byTitle = Comparator<ShelfEntry> { a, b -> collator.compare(sortTitleOf(a), sortTitleOf(b)) }
        val byAuthor = Comparator<ShelfEntry> { a, b -> collator.compare(sortTitle(a.book.author), sortTitle(b.book.author)) }
        val descending = !sort.ascending
        fun newest(comparator: Comparator<ShelfEntry>): Comparator<ShelfEntry> = if (descending) comparator.reversed() else comparator

        val primary: Comparator<ShelfEntry> = when (sort.field) {
            // A book that was never opened counts as "longest ago", so it sits at the old end either way.
            BookSortField.LAST_READ ->
                if (descending) {
                    compareBy<ShelfEntry> { it.book.lastReadAt }.thenBy { it.book.addedAt }.reversed()
                } else {
                    compareBy<ShelfEntry> { it.book.lastReadAt == 0L }.thenBy { it.book.lastReadAt }.thenBy { it.book.addedAt }
                }
            BookSortField.ADDED -> newest(compareBy<ShelfEntry> { it.book.addedAt })
            BookSortField.TITLE -> newest(byTitle)
            // Books without an author go to the end whichever way the names run.
            BookSortField.AUTHOR -> compareBy<ShelfEntry> { it.book.author.isBlank() }.then(newest(byAuthor))
            BookSortField.PROGRESS -> newest(compareBy<ShelfEntry> { it.progress?.percent ?: 0f })
        }

        // Ties fall back on the title in reading order, whichever direction was asked for.
        val tieBreaker = if (sort.field == BookSortField.TITLE) compareBy<ShelfEntry> { it.book.id } else byTitle.thenBy { it.book.id }
        return primary.then(tieBreaker)
    }

    /** A title as it is sorted by: without leading punctuation and without a leading English article. */
    internal fun sortTitle(title: String): String = articles.replace(leadingMarks.replace(title, ""), "")
}
