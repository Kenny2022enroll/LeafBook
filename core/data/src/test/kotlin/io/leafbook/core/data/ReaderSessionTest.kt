package io.leafbook.core.data

import io.leafbook.core.common.time.AppClock
import io.leafbook.core.model.Book
import io.leafbook.core.model.BookFormat
import io.leafbook.core.model.BookMeasure
import io.leafbook.core.model.BookMetadata
import io.leafbook.core.model.Chapter
import io.leafbook.core.model.ContentBlock
import io.leafbook.core.model.ReadingProgress
import io.leafbook.core.model.TextLocation
import io.leafbook.core.model.TocEntry
import io.leafbook.core.parser.InMemoryDocument
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import java.time.ZoneOffset
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ReaderSessionTest {
    private val book = Book(id = 7, filePath = "/books/7.txt", title = "书", format = BookFormat.TXT, chapterCount = 3)

    private class RecordingSink : ReadingSink {
        val saved = mutableListOf<ReadingProgress>()
        val time = mutableListOf<Triple<Long, Long, Long>>()

        override suspend fun saveProgress(progress: ReadingProgress) {
            saved += progress
        }

        override suspend fun addReadingTime(bookId: Long, dayEpoch: Long, millis: Long, chars: Long) {
            time += Triple(bookId, millis, chars)
        }
    }

    private fun document(lengths: List<Int>) = InMemoryDocument(
        metadata = BookMetadata(title = "书", format = BookFormat.TXT, chapterCount = lengths.size),
        chapters = lengths.mapIndexed { index, length ->
            Chapter(index, "第${index + 1}章", listOf(ContentBlock.TextBlock(('a' + index).toString().repeat(length))))
        },
        toc = listOf(TocEntry("第1章", 0)),
    )

    /** A scope that runs on the test's virtual clock and that the session may cancel on its own. */
    private fun TestScope.writes() = CoroutineScope(StandardTestDispatcher(testScheduler) + Job())

    private fun TestScope.session(
        sink: RecordingSink,
        lengths: List<Int> = listOf(100, 200, 300),
        start: TextLocation = TextLocation(0, 0),
        clock: AppClock = AppClock { 1_000L },
    ): ReaderSession = ReaderSession(
        book = book,
        document = document(lengths),
        measure = BookMeasure(lengths.map { it.toLong() }),
        startLocation = start,
        sink = sink,
        clock = clock,
        zone = ZoneOffset.UTC,
        writes = writes(),
    )

    @Test
    fun turningPagesWritesThePositionOnceTheUserSettlesDown() = runTest {
        val sink = RecordingSink()
        val reader = session(sink)

        reader.moveTo(1, 40)
        runCurrent()
        assertTrue(sink.saved.isEmpty(), "nothing is written on the spot")

        advanceTimeBy(ReaderSession.LOCATION_DELAY_MILLIS + 100)
        runCurrent()

        val progress = sink.saved.single()
        assertEquals(1, progress.chapterIndex)
        assertEquals(40, progress.charOffset)
        // 100 + 40 characters of a 600-character book.
        assertEquals(140f / 600f, progress.percent, 0.0001f)
        assertEquals(1_000L, progress.updatedAt)
        assertFalse(progress.isFinished)
        reader.close()
    }

    @Test
    fun onlyTheMostRecentPositionIsKept() = runTest {
        val sink = RecordingSink()
        val reader = session(sink)

        reader.moveTo(0, 10)
        advanceTimeBy(500)
        reader.moveTo(2, 50)
        advanceTimeBy(ReaderSession.LOCATION_DELAY_MILLIS + 100)
        runCurrent()

        assertEquals(2, sink.saved.single().chapterIndex)
        assertEquals(50, sink.saved.single().charOffset)
        reader.close()
    }

    @Test
    fun readingForwardCountsCharactersAndNavigationDoesNot() = runTest {
        val sink = RecordingSink()
        val lengths = List(10) { 1_000 }
        val reader = session(sink, lengths)

        reader.moveTo(0, 20)
        reader.moveTo(0, 60)
        reader.moveTo(9, 0) // a jump through the table of contents: 8 940 characters at once
        reader.moveTo(9, 10)
        reader.flush()

        val (_, millis, chars) = sink.time.single()
        assertEquals(0L, millis)
        assertEquals(20L + 40L + 10L, chars)
        assertEquals(10, sink.saved.last().charOffset)
        reader.close()
    }

    @Test
    fun timeOnScreenIsTheReadingTime() = runTest {
        val sink = RecordingSink()
        val reader = session(sink, clock = AppClock { 1_700_000_000_000L })

        reader.addReadingTime(30_000)
        advanceTimeBy(ReaderSession.TIME_DELAY_MILLIS + 100)
        runCurrent()

        val (bookId, millis, _) = sink.time.single()
        assertEquals(7L, bookId)
        assertEquals(30_000L, millis)
        assertTrue(sink.saved.isEmpty(), "reading time alone does not rewrite a position that did not change")
        reader.close()
    }

    @Test
    fun oneReportNeverClaimsMoreThanSixHours() = runTest {
        val sink = RecordingSink()
        val reader = session(sink)

        reader.addReadingTime(Long.MAX_VALUE)
        reader.flush()

        assertEquals(ReaderSession.MAX_TIME_REPORT_MILLIS, sink.time.single().second)
        reader.close()
    }

    @Test
    fun finishingTheBookIsRemembered() = runTest {
        val sink = RecordingSink()
        val reader = session(sink)

        reader.moveTo(2, 300, atEnd = true)
        reader.flush()
        assertTrue(sink.saved.single().isFinished)

        reader.moveTo(2, 290)
        reader.flush()
        assertFalse(sink.saved.last().isFinished, "going back un-finishes it")
        reader.close()
    }

    @Test
    fun closingWritesNothingMore() = runTest {
        val sink = RecordingSink()
        val reader = session(sink)

        reader.moveTo(1, 10)
        reader.close()
        advanceTimeBy(ReaderSession.LOCATION_DELAY_MILLIS * 2)
        runCurrent()

        reader.moveTo(0, 0)
        reader.addReadingTime(1_000)
        advanceTimeBy(ReaderSession.TIME_DELAY_MILLIS * 2)
        runCurrent()

        assertTrue(sink.saved.isEmpty())
        assertTrue(sink.time.isEmpty())
    }

    @Test
    fun flushingTwiceDoesNotWriteTwice() = runTest {
        val sink = RecordingSink()
        val reader = session(sink)

        reader.moveTo(0, 5)
        reader.flush()
        reader.flush()

        assertEquals(1, sink.saved.size)
        assertEquals(1, sink.time.size)
        reader.close()
    }

    @Test
    fun chaptersTeachTheMeasureTheirRealLength() = runTest {
        val sink = RecordingSink()
        val reader = session(sink)
        val before = reader.measure.totalChars

        val chapter = reader.loadChapter(1)

        assertEquals(200, chapter.charCount)
        assertEquals(200, reader.measure.charsIn(1))
        assertEquals(before, reader.measure.totalChars, "a total measured from sizes is kept")
        reader.close()
    }

    @Test
    fun enteringTheBookAtTheSavedPositionStartsFromThere() = runTest {
        val sink = RecordingSink()
        val reader = session(sink, start = TextLocation(1, 50))

        assertEquals(TextLocation(1, 50), reader.currentLocation)
        assertEquals(150f / 600f, reader.fractionAt(1, 50), 0.0001f)
        reader.close()
    }
}
