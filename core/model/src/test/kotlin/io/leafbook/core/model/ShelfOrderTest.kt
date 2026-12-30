package io.leafbook.core.model

import java.text.Collator
import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

class ShelfOrderTest {
    private val root: Collator = Collator.getInstance(Locale.ROOT)

    private fun entry(id: Long, title: String, author: String = "", lastReadAt: Long = 0, addedAt: Long = id, percent: Float? = null) = ShelfEntry(
        Book(id = id, filePath = "/books/$id", title = title, author = author, format = BookFormat.EPUB, addedAt = addedAt, lastReadAt = lastReadAt),
        percent?.let { ReadingProgress(id, 0, 0, it, 1) },
    )

    private fun titles(entries: List<ShelfEntry>, field: BookSortField, ascending: Boolean = true) =
        ShelfOrder.sort(entries, BookSort(field, ascending), root).map { it.book.title }

    @Test
    fun titlesSortWithoutArticlesAndQuotationMarks() {
        val entries = listOf(entry(1, "The Martian"), entry(2, "apple"), entry(3, "Banana"), entry(4, "《三体》"), entry(5, "A Tale"))

        assertEquals(listOf("apple", "Banana", "The Martian", "A Tale", "《三体》"), titles(entries, BookSortField.TITLE))
        assertEquals(listOf("《三体》", "A Tale", "The Martian", "Banana", "apple"), titles(entries, BookSortField.TITLE, ascending = false))
    }

    @Test
    fun chineseTitlesAreComparedWithTheChineseCollation() {
        val chinese = Collator.getInstance(Locale.CHINA)
        val entries = listOf(entry(1, "上海"), entry(2, "长安"), entry(3, "北京"), entry(4, "广州"))

        val sorted = ShelfOrder.sort(entries, BookSort(BookSortField.TITLE, ascending = true), chinese)

        // Whether the platform orders Chinese by pinyin is the platform's business; what matters
        // here is that the collator handed in is the one the order was built from.
        val expected = entries.sortedWith { a, b -> chinese.compare(a.book.title, b.book.title) }.map { it.book.title }
        assertEquals(expected, sorted.map { it.book.title })
        assertNotNull(ShelfOrder.defaultCollator(Locale.SIMPLIFIED_CHINESE))
    }

    @Test
    fun mostRecentlyReadFirstPutsUnopenedBooksLast() {
        val entries = listOf(entry(1, "丙", lastReadAt = 100), entry(2, "甲", lastReadAt = 300), entry(3, "乙", lastReadAt = 0, addedAt = 900))

        assertEquals(listOf("甲", "丙", "乙"), titles(entries, BookSortField.LAST_READ, ascending = false))
        assertEquals(listOf("丙", "甲", "乙"), titles(entries, BookSortField.LAST_READ, ascending = true))
    }

    @Test
    fun addedOrderBreaksTiesOnTheTitle() {
        val entries = listOf(entry(1, "b", addedAt = 50), entry(2, "a", addedAt = 50), entry(3, "c", addedAt = 10))

        assertEquals(listOf("c", "a", "b"), titles(entries, BookSortField.ADDED))
        assertEquals(listOf("a", "b", "c"), titles(entries, BookSortField.ADDED, ascending = false))
    }

    @Test
    fun booksWithoutAnAuthorGoLastWhicheverWayTheNamesRun() {
        val entries = listOf(entry(1, "无姓"), entry(2, "乙书", author = "Bob"), entry(3, "甲书", author = "Alice"))

        assertEquals(listOf("甲书", "乙书", "无姓"), titles(entries, BookSortField.AUTHOR))
        assertEquals(listOf("乙书", "甲书", "无姓"), titles(entries, BookSortField.AUTHOR, ascending = false))
    }

    @Test
    fun progressStartsWithTheMostReadBook() {
        val entries = listOf(entry(1, "甲", percent = 0.2f), entry(2, "乙"), entry(3, "丙", percent = 0.9f))

        assertEquals(listOf("丙", "甲", "乙"), titles(entries, BookSortField.PROGRESS, ascending = false))
    }

    @Test
    fun sortingIsStableAndLeavesTheInputAlone() {
        val entries = listOf(entry(2, "same", lastReadAt = 5), entry(1, "same", lastReadAt = 5))
        val sorted = ShelfOrder.sort(entries, BookSort(BookSortField.LAST_READ, false), root)

        // Two books that tie on everything the sort looks at keep the order they came in.
        assertEquals(listOf(2L, 1L), sorted.map { it.book.id })
        assertEquals(listOf(2L, 1L), entries.map { it.book.id })
        assertEquals(sorted.map { it.book.id }, ShelfOrder.sort(sorted, BookSort(BookSortField.LAST_READ, false), root).map { it.book.id })
    }

    @Test
    fun theOrderTheReaderMadeByHandWinsOverAnySorting() {
        val entries = listOf(entry(1, "甲"), entry(2, "乙"), entry(3, "丙"))

        val arranged = ShelfOrder.applyManual(entries, listOf(3L, 1L, 2L))

        assertEquals(listOf("丙", "甲", "乙"), arranged.map { it.book.title })
    }

    @Test
    fun booksThatWereNotPutDownByHandKeepTheirPlaces() {
        val entries = listOf(entry(1, "甲"), entry(2, "乙"), entry(3, "丙"))

        val arranged = ShelfOrder.applyManual(entries, listOf(3L))

        assertEquals(listOf("丙", "甲", "乙"), arranged.map { it.book.title })
    }

    @Test
    fun aBookIsPutDownWhereTheFingerLetItGo() {
        val shelf = listOf(1L, 2L, 3L, 4L)

        // The first book is carried and put down between the third and the fourth.
        assertEquals(listOf(2L, 3L, 1L, 4L), ShelfOrder.placeBook(shelf, shelf, 1L, 2))
        // Put down at the end of the shelf.
        assertEquals(listOf(2L, 3L, 4L, 1L), ShelfOrder.placeBook(shelf, shelf, 1L, 3))
        // Put down at the front of the shelf.
        assertEquals(listOf(4L, 1L, 2L, 3L), ShelfOrder.placeBook(shelf, shelf, 4L, 0))
    }

    @Test
    fun theBooksThatAreNotOnShowKeepTheirPlaces() {
        val shelf = listOf(1L, 2L, 3L, 4L)

        // The shelf shows only the second and the fourth book, and the first is put down
        // before the fourth.
        assertEquals(listOf(2L, 3L, 1L, 4L), ShelfOrder.placeBook(shelf, listOf(2L, 4L), 1L, 1))
    }

    @Test
    fun shelvesFilterByGroupAndUngroupedMeansNoGroupAtAll() {
        val entries = listOf(entry(1, "甲"), entry(2, "乙"), entry(3, "丙"))
        val membership = listOf(1L to 10L, 2L to 10L, 2L to 11L)

        assertEquals(listOf("甲", "乙", "丙"), ShelfOrder.filter(entries, ShelfGroups.ALL, membership).map { it.book.title })
        assertEquals(listOf("甲", "乙"), ShelfOrder.filter(entries, 10L, membership).map { it.book.title })
        assertEquals(listOf("乙"), ShelfOrder.filter(entries, 11L, membership).map { it.book.title })
        assertEquals(listOf("丙"), ShelfOrder.filter(entries, ShelfGroups.UNGROUPED, membership).map { it.book.title })
        assertEquals(emptyList(), ShelfOrder.filter(entries, 99L, membership))
    }
}
