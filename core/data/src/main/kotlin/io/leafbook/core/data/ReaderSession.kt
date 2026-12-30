package io.leafbook.core.data

import io.leafbook.core.common.log.AppLog
import io.leafbook.core.common.time.AppClock
import io.leafbook.core.model.Book
import io.leafbook.core.model.BookMeasure
import io.leafbook.core.model.Chapter
import io.leafbook.core.model.ReadingProgress
import io.leafbook.core.model.TextLocation
import io.leafbook.core.parser.BookDocument
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.Closeable
import java.time.ZoneId

/** What an open book writes back while it is read. The reader repository implements it on top of the database. */
interface ReadingSink {
    suspend fun saveProgress(progress: ReadingProgress)

    suspend fun addReadingTime(bookId: Long, dayEpoch: Long, millis: Long, chars: Long)
}

/**
 * One open book: its document, where the user is in it, and the reading it produces.
 *
 * Positions are a chapter index and a character offset (see `ChapterTextIndex`), never page
 * numbers, so they stay valid when the font, the screen or the orientation changes.
 *
 * Writes are held back and made in one go a moment after the last change, or at once when the
 * reader leaves the screen ([flush]). Turning a page never waits for the database.
 */
class ReaderSession internal constructor(
    val book: Book,
    val document: BookDocument,
    /** Character positions across the book; grows more exact as chapters are loaded. */
    val measure: BookMeasure,
    /** Where the reader should open: the saved position, or the beginning. */
    val startLocation: TextLocation,
    private val sink: ReadingSink,
    private val clock: AppClock,
    private val zone: ZoneId,
    /** Runs the delayed writes. Owned by the session and cancelled by [close]. */
    private val writes: CoroutineScope,
) : Closeable {
    private class Pending(
        val location: TextLocation,
        val moved: Boolean,
        val finished: Boolean,
        val millis: Long,
        val chars: Long,
        val time: Long,
    )

    private val lock = Any()
    private var location: TextLocation = startLocation
    private var finished = false
    private var frontier = 0.0
    private var pendingMillis = 0L
    private var pendingChars = 0L
    private var locationDirty = false
    private var locationTimer: Job? = null
    private var timeTimer: Job? = null
    private var released = false

    init {
        frontier = measure.position(startLocation.chapterIndex, startLocation.charOffset)
    }

    /** Where the user is now. */
    val currentLocation: TextLocation get() = synchronized(lock) { location }

    /** Reads a chapter and teaches the measure its real length. */
    suspend fun loadChapter(index: Int): Chapter {
        val chapter = document.loadChapter(index)
        measure.learn(index, chapter.charCount)
        return chapter
    }

    /** Decodes a chapter that is likely to be wanted next, so that crossing into it is instant. */
    fun prefetch(index: Int) {
        if (index !in 0 until document.chapterCount) return
        synchronized(lock) { if (released) return }
        writes.launch {
            try {
                loadChapter(index)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Reported when the reader asks for the chapter itself.
            }
        }
    }

    /**
     * Records that the user is now at a position. [atEnd] marks the book as finished, which is
     * undone again by moving away from the last page.
     */
    fun moveTo(chapterIndex: Int, charOffset: Int, atEnd: Boolean = false) {
        synchronized(lock) {
            if (released) return
            advanceFrontier(measure.position(chapterIndex, charOffset))
            location = TextLocation(chapterIndex, charOffset)
            finished = atEnd
            locationDirty = true
            locationTimer?.cancel()
            locationTimer = writes.launch {
                delay(LOCATION_DELAY_MILLIS)
                persist()
            }
        }
    }

    /** Adds time the reader was on screen and the user was reading. */
    fun addReadingTime(millis: Long) {
        if (millis <= 0) return
        synchronized(lock) {
            if (released) return
            pendingMillis += millis.coerceAtMost(MAX_TIME_REPORT_MILLIS)
            if (timeTimer?.isActive != true) {
                timeTimer = writes.launch {
                    delay(TIME_DELAY_MILLIS)
                    persist()
                }
            }
        }
    }

    /** Writes everything that is pending now. Call it when the reader leaves the screen. */
    suspend fun flush() {
        val running = synchronized(lock) {
            if (released) return
            val timers = listOfNotNull(locationTimer, timeTimer)
            timers.forEach { it.cancel() }
            locationTimer = null
            timeTimer = null
            timers
        }
        // A timer that was already writing must finish or stop before the same data is written again.
        running.forEach { it.join() }
        persist()
    }

    /** The share of the book that lies before [chapterIndex]:[charOffset]. */
    fun fractionAt(chapterIndex: Int, charOffset: Int): Float = measure.fraction(chapterIndex, charOffset)

    /** Writes what is pending and releases the book. */
    suspend fun finish() {
        flush()
        close()
    }

    override fun close() {
        synchronized(lock) {
            if (released) return
            released = true
            locationTimer?.cancel()
            timeTimer?.cancel()
        }
        writes.cancel()
        runCatching { document.close() }
    }

    /**
     * Characters read so far. Only forward movement counts, and only in steps small enough to be
     * reading rather than navigation (a tap in the table of contents, a jump to a bookmark).
     */
    private fun advanceFrontier(position: Double) {
        val forward = position - frontier
        if (forward > 0 && forward <= MAX_READ_STEP_CHARS) pendingChars += forward.toLong()
        frontier = position
    }

    private suspend fun persist() {
        val pending = synchronized(lock) {
            if (released || (!locationDirty && pendingMillis == 0L)) return
            Pending(location, locationDirty, finished, pendingMillis, pendingChars, clock.now()).also {
                pendingMillis = 0
                pendingChars = 0
                locationDirty = false
            }
        }
        try {
            // Time on screen is written even when the page never turned, but a position that did
            // not change is not written again: that would mark the book for sync for nothing.
            if (pending.moved) {
                sink.saveProgress(
                    ReadingProgress(
                        bookId = book.id,
                        chapterIndex = pending.location.chapterIndex,
                        charOffset = pending.location.charOffset,
                        percent = measure.fraction(pending.location.chapterIndex, pending.location.charOffset),
                        updatedAt = pending.time,
                        isFinished = pending.finished,
                    ),
                )
            }
            if (pending.millis > 0 || pending.chars > 0) {
                sink.addReadingTime(book.id, StatsMath.dayOf(pending.time, zone), pending.millis, pending.chars)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // A few seconds of reading time is not worth disturbing anyone about.
            AppLog.w(TAG, "Reading progress of book ${book.id} could not be saved", e)
        }
    }

    internal companion object {
        /** How long after the last page turn the position is written. */
        const val LOCATION_DELAY_MILLIS = 2_000L

        /** Reading time is written at least this often while the book stays open. */
        const val TIME_DELAY_MILLIS = 30_000L

        /** More forward movement than this between two positions is navigation, not reading. */
        const val MAX_READ_STEP_CHARS = 5_000.0

        /** One report never claims more than this, whatever a stuck clock says. */
        const val MAX_TIME_REPORT_MILLIS = 6 * 60 * 60 * 1_000L

        private const val TAG = "ReaderSession"
    }
}
