package io.leafbook.core.data

import io.leafbook.core.parser.BookDocument
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * The books that have been opened already, kept open so that opening one again costs nothing.
 *
 * Opening a book means parsing it, and parsing is by far the slowest part of opening one: the
 * file is read, unpacked and turned into text before a single word can be shown. When the
 * reader rests a finger on a cover the book starts to be parsed before the finger lifts, and by
 * the time the cover is tapped the book is often already there - the reader is let into it
 * instead of waiting for it.
 *
 * The cache holds a couple of books and no more. A book is not small (an EPUB keeps its archive
 * open until it is closed), and the reader only ever needs the one they are about to read.
 *
 * The cache is keyed by the book's id, which is also the id of the file behind it: the file of a
 * book never changes under it.
 *
 * A book that is taken out of the cache belongs to whoever took it: the reader closes it with
 * the session. A book that is pushed out of the cache before it is needed is closed as soon as
 * it is ready, so that a half-read book does not keep its file open forever.
 */
class BookPrewarmer(
    /** How many books are kept open at once. */
    private val capacity: Int = DEFAULT_CAPACITY,
    /** Where the background parsing runs; it lives as long as the app does. */
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
) {
    /** One book being prepared. */
    private class Entry(val deferred: CompletableDeferred<BookDocument?>)

    private val lock = Any()

    /** The books being prepared or already prepared, oldest first. */
    private val entries = LinkedHashMap<Long, Entry>()

    /**
     * Starts opening [bookId] in the background, so that opening it for real is quick.
     *
     * [opener] is called off the main thread and may do anything the opening of a book needs,
     * including reading the file and decoding the chapter the reader will start at.
     *
     * Doing this twice for the same book costs nothing: the second call is ignored while the
     * first one is on its way.
     */
    fun prewarm(bookId: Long, opener: suspend () -> BookDocument?) {
        val entry: Entry
        val dropped: Entry?
        synchronized(lock) {
            if (entries.containsKey(bookId)) return
            // The cache is small: the book that has been ready the longest is pushed out.
            dropped = if (entries.size >= capacity) {
                val oldest = entries.keys.first()
                entries.remove(oldest)
            } else {
                null
            }
            entry = Entry(CompletableDeferred())
            entries[bookId] = entry
        }
        dropped?.let(::discard)
        scope.launch {
            val document = try {
                opener()
            } catch (e: CancellationException) {
                entry.deferred.completeExceptionally(e)
                throw e
            } catch (e: Exception) {
                // A book that cannot be opened is opened again by whoever asks for it, and
                // that attempt gives the reader the real reason.
                null
            }
            entry.deferred.complete(document)
            if (document == null) {
                synchronized(lock) { if (entries[bookId] === entry) entries.remove(bookId) }
            }
        }
    }

    /**
     * The book [bookId], parsed and ready.
     *
     * A book that is still being prepared is waited for: parsing it twice would cost more
     * than waiting for the parse that is already running. A book that is not in the cache at
     * all is opened by [opener].
     */
    suspend fun take(bookId: Long, opener: suspend () -> BookDocument): BookDocument {
        val entry = synchronized(lock) { entries.remove(bookId) } ?: return opener()
        val document = try {
            entry.deferred.await()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // The background attempt failed; opening it here gives the reader the real reason.
            null
        }
        return document ?: opener()
    }

    /** How many books are held open at the moment. */
    val size: Int get() = synchronized(lock) { entries.size }

    /** A book nobody wants any more is closed as soon as it is ready. */
    private fun discard(entry: Entry) {
        scope.launch {
            val document = runCatching { entry.deferred.await() }.getOrNull() ?: return@launch
            runCatching { document.close() }
        }
    }

    private companion object {
        /** How many books are kept open at once. */
        const val DEFAULT_CAPACITY = 2
    }
}
