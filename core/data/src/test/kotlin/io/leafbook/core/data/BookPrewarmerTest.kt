package io.leafbook.core.data

import io.leafbook.core.model.BookFormat
import io.leafbook.core.model.BookMetadata
import io.leafbook.core.model.Chapter
import io.leafbook.core.model.ContentBlock
import io.leafbook.core.model.TocEntry
import io.leafbook.core.parser.BookDocument
import io.leafbook.core.parser.LinkTarget
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import java.io.InputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * The books that have been parsed already.
 *
 * A book that is parsed in the background is not parsed again when it is opened: the reader is
 * let into a book that is already there. A book that is pushed out of the cache is closed, so
 * that a book nobody reads does not keep its file open.
 */
class BookPrewarmerTest {

    /** A book that says whether it was closed. */
    private class FakeDocument : BookDocument {
        var closed = false

        override val metadata = BookMetadata(title = "书", format = BookFormat.TXT, chapterCount = 1)
        override val toc = listOf(TocEntry("第一章", 0))
        override val chapterCount = 1
        override val chapterTitles = listOf("第一章")

        override suspend fun loadChapter(index: Int): Chapter =
            Chapter(index, "第一章", listOf(ContentBlock.TextBlock("正文")))

        override fun openImage(source: String): InputStream? = null

        override fun resolveTarget(link: String): LinkTarget? = null

        override fun chapterSize(index: Int): Long = 100L

        override fun close() {
            closed = true
        }
    }

    /** A cache whose books are prepared the moment they are asked for. */
    private fun prewarmer(capacity: Int = 2) = BookPrewarmer(
        capacity = capacity,
        scope = CoroutineScope(UnconfinedTestDispatcher() + SupervisorJob()),
    )

    @Test
    fun aBookThatWasPreparedIsNotPreparedAgain() = runTest {
        val prewarmer = prewarmer()
        val prepared = FakeDocument()
        prewarmer.prewarm(1L) { prepared }

        var preparedAgain = false
        val taken = prewarmer.take(1L) { FakeDocument().also { preparedAgain = true } }

        assertSame(prepared, taken)
        assertFalse(preparedAgain, "the book was parsed a second time")
    }

    @Test
    fun aBookThatWasNeverPreparedIsParsedWhenItIsTaken() = runTest {
        val prewarmer = prewarmer()
        val document = FakeDocument()

        val taken = prewarmer.take(7L) { document }

        assertSame(document, taken)
    }

    @Test
    fun preparingTheSameBookTwiceParsesItOnce() = runTest {
        val prewarmer = prewarmer()
        var parses = 0
        prewarmer.prewarm(3L) { parses++; FakeDocument() }
        prewarmer.prewarm(3L) { parses++; FakeDocument() }

        prewarmer.take(3L) { parses++; FakeDocument() }

        assertEquals(1, parses)
    }

    @Test
    fun aBookThatIsPushedOutOfTheCacheIsClosed() = runTest {
        val prewarmer = prewarmer(capacity = 1)
        val first = FakeDocument()
        prewarmer.prewarm(1L) { first }
        prewarmer.prewarm(2L) { FakeDocument() }

        assertTrue(first.closed, "the book that was pushed out is still open")
    }

    @Test
    fun aBookThatCannotBeOpenedIsNotKept() = runTest {
        val prewarmer = prewarmer()
        prewarmer.prewarm(4L) { throw IllegalStateException("broken") }

        val document = FakeDocument()
        val taken = prewarmer.take(4L) { document }

        assertSame(document, taken, "a book that could not be parsed was handed out")
    }
}
