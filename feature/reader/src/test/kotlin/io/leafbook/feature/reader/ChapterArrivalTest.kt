package io.leafbook.feature.reader

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The step into the next chapter is a turn of the page.
 *
 * The chapter on the screen and the chapter the reader is in are two different chapters while the
 * next one is still being measured: the reader has left one chapter and has not arrived in the
 * other yet. The page that is still on the screen keeps the words it has, and nothing that
 * belongs to the chapter that is coming may touch it.
 */
class ChapterArrivalTest {
    @Test
    fun thePageKeepsItsWordsWhileTheNextChapterIsBeingMeasured() {
        assertEquals(
            "chapter three",
            pageOnScreen(shown = "chapter three", measured = null, measuring = true),
        )
    }

    @Test
    fun theNewChapterTakesTheScreenOnceItHasBeenMeasured() {
        assertEquals(
            "chapter four",
            pageOnScreen(shown = "chapter three", measured = "chapter four", measuring = false),
        )
    }

    @Test
    fun aChapterWithNothingInItLeavesTheScreenBlank() {
        assertNull(pageOnScreen(shown = "chapter three", measured = null, measuring = false))
    }

    @Test
    fun theFirstChapterIsBlankUntilItHasBeenMeasured() {
        assertNull(pageOnScreen(shown = null, measured = null, measuring = true))
    }

    @Test
    fun theReaderIsSettlingWhileTheNextChapterIsStillBeingMeasured() {
        assertTrue(isSettling(screenChapter = 3, readerChapter = 4))
    }

    @Test
    fun theReaderIsNotSettlingOnceTheChapterOnScreenIsTheOneItIsIn() {
        assertFalse(isSettling(screenChapter = 4, readerChapter = 4))
    }

    @Test
    fun aStepIntoTheNextChapterArrivesAsATurnAndNotAsAJump() {
        // The page goes back to one while the chapter goes forward: the reader is turning the
        // page, and a turn is drawn.
        assertTrue(pageDirection(initialChapter = 3, initialPage = 7, targetChapter = 4, targetPage = 0))
        assertFalse(isJump(ReaderMove.CHAPTER, 3, 7, 4, 0))
    }
}
