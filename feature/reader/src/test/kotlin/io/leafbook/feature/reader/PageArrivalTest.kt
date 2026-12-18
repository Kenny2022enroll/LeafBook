package io.leafbook.feature.reader

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The page has to arrive the way the reader moved.
 *
 * Turning the page inside a chapter is a turn. Stepping into the next chapter goes back to its
 * first page, and that is still a step forward. A jump to a place is not a turn at all.
 */
class PageArrivalTest {
    @Test
    fun turningThePageInsideAChapterKeepsItsDirection() {
        assertTrue(pageDirection(initialChapter = 3, initialPage = 4, targetChapter = 3, targetPage = 5))
        assertFalse(pageDirection(initialChapter = 3, initialPage = 5, targetChapter = 3, targetPage = 4))
    }

    @Test
    fun steppingIntoTheNextChapterIsForwardEvenThoughThePageGoesBackToOne() {
        assertTrue(pageDirection(initialChapter = 3, initialPage = 7, targetChapter = 4, targetPage = 0))
    }

    @Test
    fun steppingBackIntoThePreviousChapterIsBackwardEvenThoughThePageGoesUp() {
        assertFalse(pageDirection(initialChapter = 3, initialPage = 0, targetChapter = 2, targetPage = 7))
    }

    @Test
    fun aJumpTheReaderAskedForIsNotATurn() {
        assertTrue(isJump(ReaderMove.JUMP, 3, 4, 3, 5))
        assertTrue(isJump(ReaderMove.JUMP, 3, 4, 9, 40))
    }

    @Test
    fun aTurnOfOnePageIsATurn() {
        assertFalse(isJump(ReaderMove.PAGE, 3, 4, 3, 5))
        assertFalse(isJump(ReaderMove.PAGE, 3, 5, 3, 4))
    }

    @Test
    fun aJumpOfManyPagesIsNotATurn() {
        assertTrue(isJump(ReaderMove.PAGE, 3, 4, 3, 40))
        assertTrue(isJump(ReaderMove.PAGE, 3, 40, 3, 4))
    }

    @Test
    fun aStepIntoAChapterIsStillATurn() {
        assertFalse(isJump(ReaderMove.CHAPTER, 3, 7, 4, 0))
        assertFalse(isJump(ReaderMove.CHAPTER, 3, 0, 2, 7))
    }
}
