package io.leafbook.core.sync

import io.leafbook.core.model.Bookmark
import io.leafbook.core.model.Highlight
import io.leafbook.core.model.HighlightColor
import io.leafbook.core.model.ReadingProgress
import io.leafbook.core.model.ShelfState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The rules that put the marks of two devices together.
 *
 * They are the same rules on the phone and on the desktop, so they are tested once, here.
 */
class SyncMergeTest {
    private fun highlight(
        chapter: Int = 1,
        start: Int = 10,
        end: Int = 20,
        text: String = "一段话",
        note: String = "",
        updatedAt: Long = 100,
    ) = Highlight(
        id = 0,
        bookId = 0,
        chapterIndex = chapter,
        startChar = start,
        endChar = end,
        text = text,
        note = note,
        color = HighlightColor.YELLOW,
        createdAt = 50,
        updatedAt = updatedAt,
    )

    private fun bookmark(chapter: Int = 1, offset: Int = 30, createdAt: Long = 70) = Bookmark(
        id = 0,
        bookId = 0,
        chapterIndex = chapter,
        charOffset = offset,
        chapterTitle = "第一章",
        excerpt = "一段话",
        createdAt = createdAt,
    )

    @Test
    fun theSameSentenceOnTwoDevicesIsOneHighlight() {
        val local = listOf(highlight())
        val remote = listOf(highlight(updatedAt = 200))

        val merged = SyncMerge.mergeHighlights(local, remote)

        assertEquals(1, merged.size, "the same range is one highlight")
        assertEquals(200, merged.first().updatedAt, "the newer copy wins")
    }

    @Test
    fun aNoteWrittenOnOneDeviceTravelsToTheOther() {
        val local = listOf(highlight(note = "我的笔记", updatedAt = 300))
        val remote = listOf(highlight(note = "", updatedAt = 100))

        val merged = SyncMerge.mergeHighlights(local, remote)

        assertEquals("我的笔记", merged.first().note)
        assertEquals(300, merged.first().updatedAt)
    }

    @Test
    fun highlightsOfDifferentPlacesAreBothKept() {
        val local = listOf(highlight(start = 10, end = 20))
        val remote = listOf(highlight(start = 30, end = 40))

        val merged = SyncMerge.mergeHighlights(local, remote)

        assertEquals(2, merged.size)
        assertEquals(listOf(10, 30), merged.map { it.startChar }, "they are in reading order")
    }

    @Test
    fun aBookmarkKeepsTheDateOfTheFirstTimeItWasMade() {
        val local = listOf(bookmark(createdAt = 100))
        val remote = listOf(bookmark(createdAt = 50))

        val merged = SyncMerge.mergeBookmarks(local, remote)

        assertEquals(1, merged.size)
        assertEquals(50, merged.first().createdAt, "the earlier date wins")
    }

    @Test
    fun twoSetsOfMarksAreComparedByWhatTheySayAndNotByTheirIds() {
        val one = listOf(highlight()).map { it.copy(id = 1) }
        val other = listOf(highlight()).map { it.copy(id = 99, bookId = 7) }

        assertTrue(SyncMerge.sameHighlights(one, other), "the ids are not part of the saying")
        assertFalse(SyncMerge.sameHighlights(one, other.map { it.copy(note = "别的") }))
        assertTrue(SyncMerge.sameBookmarks(listOf(bookmark()), listOf(bookmark().copy(id = 4))))
    }

    @Test
    fun theNewerPositionIsTheOneThatIsKept() {
        val local = ReadingProgress(bookId = 1, chapterIndex = 2, charOffset = 100, percent = 0.4f, updatedAt = 500)
        val older = ProgressDocument(bookHash = "h", chapterIndex = 1, charOffset = 10, percent = 0.1f, updatedAt = 100)
        val newer = ProgressDocument(bookHash = "h", chapterIndex = 3, charOffset = 300, percent = 0.8f, updatedAt = 900)

        assertFalse(SyncMerge.remoteIsNewer(local, older))
        assertTrue(SyncMerge.remoteIsNewer(local, newer))
        assertEquals(3, SyncMerge.mergeProgress(1, local, newer).chapterIndex)
        assertEquals(2, SyncMerge.mergeProgress(1, local, older).chapterIndex, "the local position is kept")
        assertEquals(1, SyncMerge.mergeProgress(1, null, older).chapterIndex, "a device that never opened the book takes the position")
    }

    @Test
    fun theNamesOfTheFilesAreTheSameOnBothClients() {
        assertEquals("abc.progress.json", SyncPaths.progressFile("abc"))
        assertEquals("abc.marks.json", SyncPaths.marksFile("abc"))
        assertEquals("settings.json", SyncPaths.SETTINGS_FILE)
        assertEquals("leafbook/books", SyncPaths.booksFolder("leafbook"))
        assertEquals("books", SyncPaths.booksFolder(""))
        assertEquals("leafbook/abc.progress.json", SyncPaths.path("leafbook", "abc.progress.json"))
        assertEquals("abc.progress.json", SyncPaths.path("", "abc.progress.json"))
        assertEquals("abc.meta.json", SyncPaths.bookMetaFile("abc"))
        assertEquals("abc.epub", SyncPaths.bookFile("abc", ".epub"))
        assertEquals("abc.cover.jpg", SyncPaths.coverFile("abc", ".jpg"))
    }

    @Test
    fun theBookThatWasPutAwayLastIsTheOneThatIsPutAway() {
        val local = ShelfState(archived = false, updatedAt = 100)
        val remote = ShelfStateDocument(bookHash = "abc", archived = true, updatedAt = 200)

        val merged = SyncMerge.mergeShelfState(local, remote)

        assertTrue(merged.archived, "the newer moment wins")
        assertEquals(200, merged.updatedAt)
    }

    @Test
    fun aBookPutAwayHereStaysPutAwayWhenTheServerHasAnOlderWord() {
        val local = ShelfState(archived = true, updatedAt = 300)
        val remote = ShelfStateDocument(bookHash = "abc", archived = false, updatedAt = 200)

        val merged = SyncMerge.mergeShelfState(local, remote)

        assertTrue(merged.archived, "the newer moment wins")
        assertEquals(300, merged.updatedAt)
    }

    @Test
    fun aBookTheOtherDeviceHasNeverHeardOfIsTakenFromTheServer() {
        val merged = SyncMerge.mergeShelfState(null, ShelfStateDocument(bookHash = "abc", archived = true, updatedAt = 50))

        assertTrue(merged.archived, "the server has the only word about this book")
        assertEquals(50, merged.updatedAt)
    }

    @Test
    fun everyBookHasItsOwnFileForWhereItStands() {
        assertEquals("abc.shelf.json", SyncPaths.shelfStateFile("abc"))
    }
}
