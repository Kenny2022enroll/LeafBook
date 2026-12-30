package io.leafbook.core.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BookMeasureTest {
    @Test
    fun sizesStandInForCharactersWhileTheTotalIsUnknown() {
        val measure = BookMeasure(listOf(1000L, 3000L))

        assertTrue(measure.isEstimated)
        assertEquals(4000.0, measure.totalChars)
        assertEquals(0.25f, measure.fraction(1, 0))
        assertEquals(0.625f, measure.fraction(1, 1500))
        assertEquals(1010.0, measure.position(1, 10))
    }

    @Test
    fun aKnownTotalIsSharedOutBySize() {
        val measure = BookMeasure(listOf(1000L, 3000L), totalChars = 2000)

        assertEquals(2000.0, measure.totalChars)
        assertEquals(500.0, measure.charsBefore(1))
        assertEquals(0.25f, measure.fraction(1, 0))
        assertEquals(1f, measure.fraction(1, 1500))
    }

    @Test
    fun learningAChapterKeepsTheTotalAndSharpensTheRest() {
        val measure = BookMeasure(listOf(1000L, 3000L), totalChars = 4000)

        // The first chapter turns out to be twice as long as its size suggested.
        measure.learn(0, 2000)

        assertTrue(measure.isEstimated, "the second chapter is still an estimate")
        assertEquals(2000, measure.charsIn(0))
        assertEquals(4000.0, measure.totalChars)
        assertEquals(2000.0, measure.charsBefore(1))
        assertEquals(0.5f, measure.fraction(1, 0))
    }

    @Test
    fun learningHappensOnceAndIgnoresWhatIsNotATitle() {
        val measure = BookMeasure(listOf(1000L))
        measure.learn(0, 800)
        measure.learn(0, 100)

        assertEquals(800, measure.charsIn(0))
        measure.learn(7, 10)
        measure.learn(-1, 10)
        assertEquals(800.0, measure.totalChars)

        assertNull(BookMeasure(listOf(10L)).charsIn(0))
    }

    @Test
    fun anExactChapterClampsOffsetsToItsOwnLength() {
        val measure = BookMeasure(listOf(1000L, 1000L))
        measure.learn(0, 500)

        // The book is now believed to be 500 + 1000 characters long, so its first chapter is a third of it.
        assertEquals(500.0, measure.position(0, 9_999))
        assertEquals(1f / 3f, measure.fraction(0, 9_999), 0.0001f)
        assertEquals(0f, measure.fraction(0, -20))
    }

    @Test
    fun theChapterOfAShareIsFoundAndEmptyChaptersSkipped() {
        val measure = BookMeasure(listOf(1000L, 0L, 1000L, 1000L))

        assertEquals(0, measure.chapterAt(0f))
        assertEquals(0, measure.chapterAt(0.3f))
        assertEquals(2, measure.chapterAt(0.5f))
        assertEquals(3, measure.chapterAt(0.99f))
        assertEquals(3, measure.chapterAt(1f))
        assertEquals(1f / 3f, measure.fraction(2, 0), 0.0001f)
    }

    @Test
    fun aBookWithNothingInItDoesNotDivideByZero() {
        val empty = BookMeasure(emptyList())
        assertEquals(0.0, empty.totalChars)
        assertEquals(0f, empty.fraction(0, 0))
        assertEquals(0, empty.chapterAt(0.5f))

        val blank = BookMeasure(listOf(0L, 0L))
        assertEquals(0f, blank.fraction(1, 100))
        blank.learn(1, 300)
        assertEquals(1f, blank.fraction(1, 300))
    }

    @Test
    fun aTotalWithoutSizesIsSpreadEvenly() {
        val measure = BookMeasure(listOf(0L, 0L), totalChars = 100)

        assertEquals(0.5f, measure.fraction(1, 0))
    }

    @Test
    fun aBookWithoutCharactersIsMeasuredInPages() {
        // A comic: every chapter is one picture, so its share is its place in the page list.
        val measure = BookMeasure(listOf(80_000L, 90_000L, 70_000L), pageMeasured = true)

        assertEquals(1f / 3f, measure.fraction(0, 0), 0.0001f)
        assertEquals(2f / 3f, measure.fraction(1, 0), 0.0001f)
        assertEquals(1f, measure.fraction(2, 0), 0.0001f)
        assertEquals(0, measure.chapterAt(0f))
        assertEquals(1, measure.chapterAt(0.5f))
        assertEquals(2, measure.chapterAt(1f))
    }
}
