package io.leafbook.core.data

import io.leafbook.core.common.coroutines.AppDispatchers
import io.leafbook.core.common.coroutines.DefaultAppDispatchers
import io.leafbook.core.common.io.PathUtils
import io.leafbook.core.common.time.AppClock
import io.leafbook.core.common.time.SystemAppClock
import io.leafbook.core.database.dao.BookDao
import io.leafbook.core.database.dao.ProgressDao
import io.leafbook.core.database.dao.ReadingLogDao
import io.leafbook.core.database.dao.SyncStateDao
import io.leafbook.core.database.mapper.toDomain
import io.leafbook.core.database.mapper.toEntity
import io.leafbook.core.files.BookStorage
import io.leafbook.core.model.Book
import io.leafbook.core.model.BookMeasure
import io.leafbook.core.model.ReadingProgress
import io.leafbook.core.model.TextLocation
import io.leafbook.core.parser.ParseException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import java.io.File
import java.time.ZoneId

sealed interface OpenBookResult {
    class Opened(val session: ReaderSession) : OpenBookResult

    data object NotFound : OpenBookResult

    /** The shelf entry is there, the file behind it is not. */
    data object FileMissing : OpenBookResult

    /** A supported book that could not be opened. */
    data class Unreadable(val reason: String?) : OpenBookResult

    /** A supported book that does not fit in the memory of this device. */
    data object TooLarge : OpenBookResult
}

/**
 * Opens books for reading and keeps where the user stopped in each of them.
 */
class ReaderRepository(
    private val bookDao: BookDao,
    private val progressDao: ProgressDao,
    private val readingLogDao: ReadingLogDao,
    private val syncStateDao: SyncStateDao,
    private val storage: BookStorage,
    private val opener: DocumentOpener = DocumentOpener.Default,
    private val clock: AppClock = SystemAppClock,
    private val dispatchers: AppDispatchers = DefaultAppDispatchers,
    private val zone: () -> ZoneId = { ZoneId.systemDefault() },
    /** The books that have been parsed already, kept open so that opening one again is quick. */
    private val prewarmer: BookPrewarmer = BookPrewarmer(),
) {
    fun observeProgress(bookId: Long): Flow<ReadingProgress?> = progressDao.observe(bookId).map { it?.toDomain() }

    suspend fun getProgress(bookId: Long): ReadingProgress? = progressDao.get(bookId)?.toDomain()

    /**
     * Opens a book with its saved position, if any. A finished book opens at its beginning again.
     * The caller owns the session and must [ReaderSession.finish] it.
     */
    suspend fun open(bookId: Long): OpenBookResult = coroutineScope {
        val book = bookDao.getById(bookId)?.toDomain() ?: return@coroutineScope OpenBookResult.NotFound
        val file = resolveFile(book) ?: return@coroutineScope OpenBookResult.FileMissing

        // Where the reader left off and the parsing of the book do not depend on one another:
        // both are asked for at once, so the database is not waited for after the file has been
        // read.
        val savedPosition = async { progressDao.get(bookId)?.toDomain() }

        val document = try {
            // A book that was already prepared - the reader rested a finger on its cover a
            // moment ago - is taken from the cache instead of being parsed a second time.
            withContext(dispatchers.io) {
                prewarmer.take(bookId) { opener.open(file, originalNameOf(book)) }
            }
        } catch (e: ParseException) {
            return@coroutineScope OpenBookResult.Unreadable(e.message)
        } catch (e: OutOfMemoryError) {
            return@coroutineScope OpenBookResult.TooLarge
        }

        try {
            val progress = savedPosition.await()
            val chapterCount = document.chapterCount
            val start = startLocation(progress, chapterCount)
            // The parsers know how big every chapter is; asking the file again for it would
            // open the archive once more for every chapter of the book.
            val sizes = document.metadata.chapterSizes.takeIf { it.size == chapterCount }
                ?: withContext(dispatchers.default) { List(chapterCount, document::chapterSize) }
            val measure = BookMeasure(sizes, book.totalChars, pageMeasured = !book.format.isReflowable)

            bookDao.touchLastRead(bookId, clock.now())
            val session = ReaderSession(
                book = book,
                document = document,
                measure = measure,
                startLocation = start,
                sink = Sink(),
                clock = clock,
                zone = zone(),
                writes = CoroutineScope(SupervisorJob() + dispatchers.io),
            )
            return@coroutineScope OpenBookResult.Opened(session)
        } catch (e: OutOfMemoryError) {
            runCatching { document.close() }
            return@coroutineScope OpenBookResult.TooLarge
        } catch (e: Exception) {
            runCatching { document.close() }
            throw e
        }
    }

    /**
     * Starts opening [bookId] in the background, so that opening it for real is quick.
     *
     * The book is parsed and the chapter the reader will start at is decoded, both off the
     * main thread. Nobody waits for this: it is a head start, not a promise. A book that is
     * already being prepared is left alone.
     */
    fun prewarm(bookId: Long) {
        prewarmer.prewarm(bookId) {
            val book = bookDao.getById(bookId)?.toDomain() ?: return@prewarm null
            val file = resolveFile(book) ?: return@prewarm null
            val document = opener.open(file, originalNameOf(book))
            // The chapter the reader will start at is decoded as well, so that the first page
            // is there when the cover opens. A chapter that cannot be read is reported when
            // the reader asks for it.
            val progress = progressDao.get(bookId)?.toDomain()
            val start = startLocation(progress, document.chapterCount)
            runCatching { document.loadChapter(start.chapterIndex) }
            document
        }
    }

    /** Where the reader should open the book: the place they left off, or the beginning. */
    private fun startLocation(progress: ReadingProgress?, chapterCount: Int): TextLocation = when {
        progress == null || progress.isFinished || chapterCount == 0 -> TextLocation(0, 0)
        else -> TextLocation(
            progress.chapterIndex.coerceIn(0, chapterCount - 1),
            progress.charOffset.coerceAtLeast(0),
        )
    }

    /** Forgets where the user stopped, so that the book opens at its beginning again. */
    suspend fun restart(bookId: Long) {
        progressDao.deleteForBooks(listOf(bookId))
        syncStateDao.mark(bookId, progress = true)
    }

    /**
     * Saves a position that came from somewhere else - the web reader on the same network.
     *
     * The position is written like one of the reader's own, so that the next sync carries it
     * to the other devices and the shelf shows the book where it was left.
     */
    suspend fun saveProgress(
        bookId: Long,
        chapterIndex: Int,
        charOffset: Int,
        percent: Float,
        isFinished: Boolean,
        /**
         * The moment the position was reported, when it comes from somewhere else.
         *
         * The moment it is written down is not the same thing: a write takes a moment, and a
         * position that is stamped later than the one that follows it cannot be told from an
         * older one. The position that came from the web reader keeps the moment it was
         * reported, so that the next one can be compared with it.
         */
        updatedAt: Long = clock.now(),
    ) {
        val now = updatedAt
        progressDao.upsert(
            ReadingProgress(
                bookId = bookId,
                chapterIndex = chapterIndex,
                charOffset = charOffset,
                percent = percent.coerceIn(0f, 1f),
                updatedAt = now,
                isFinished = isFinished,
            ).toEntity(),
        )
        bookDao.touchLastRead(bookId, now)
        syncStateDao.mark(bookId, progress = true)
    }

    /** Sets the position from a progress value (a share of the book) and marks the book finished. */
    suspend fun markFinished(bookId: Long) {
        val current = progressDao.get(bookId)?.toDomain() ?: ReadingProgress(bookId, 0, 0, 1f, clock.now())
        progressDao.upsert(current.copy(percent = 1f, updatedAt = clock.now(), isFinished = true).toEntity())
        syncStateDao.mark(bookId, progress = true)
    }

    private suspend fun resolveFile(book: Book): File? {
        book.filePath.takeIf { it.isNotEmpty() }?.let(::File)?.takeIf { it.isFile }?.let { return it }
        return storage.findBook(book.hash)
    }

    /**
     * The file name a parser should see: the stored copy is called after its hash, but a book
     * without a title of its own must still be named after the file the user picked – which is
     * the title it was given when it was imported.
     */
    private fun originalNameOf(book: Book): String {
        val suffix = PathUtils.extensionOf(book.filePath)
        return book.title + if (suffix.isEmpty()) "" else ".$suffix"
    }

    private inner class Sink : ReadingSink {
        override suspend fun saveProgress(progress: ReadingProgress) {
            progressDao.upsert(progress.toEntity())
            bookDao.touchLastRead(progress.bookId, progress.updatedAt)
            syncStateDao.mark(progress.bookId, progress = true)
        }

        override suspend fun addReadingTime(bookId: Long, dayEpoch: Long, millis: Long, chars: Long) {
            readingLogDao.accumulate(bookId, dayEpoch, millis, chars)
        }
    }
}
