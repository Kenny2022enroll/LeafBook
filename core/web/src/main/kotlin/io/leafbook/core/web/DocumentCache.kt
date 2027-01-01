package io.leafbook.core.web

import io.leafbook.core.parser.BookDocument
import io.leafbook.core.parser.BookDocumentFactory
import io.leafbook.core.parser.ParseException
import java.io.File

/**
 * The books that are open right now.
 *
 * A book is opened once and kept open, because the pictures of a chapter are asked for one
 * after another and a book that had to be unpacked again for every picture would be slow.
 * Only a few books are kept; the oldest one is closed and its temporary file is removed.
 */
class DocumentCache(private val source: BookSource, private val maxBooks: Int = 3) {

    private class Entry(val file: File, val document: BookDocument, val temporary: Boolean)

    private val lock = Any()
    private val entries = LinkedHashMap<String, Entry>()

    /** The book with [hash], opened for reading. */
    suspend fun document(hash: String): BookDocument {
        synchronized(lock) { entries[hash] }?.let { return it.document }

        // The book is opened outside the lock: opening one reads a file, and a file may take
        // a moment. Two requests for the same book may open it twice; the second one is put
        // away again.
        val local = source.localFile(hash)
        val temporary = local == null
        val file = local ?: File.createTempFile("leafbook-", ".book").also { temp ->
            temp.deleteOnExit()
            temp.writeBytes(source.bookBytes(hash))
        }
        val document = open(file, hash)

        synchronized(lock) {
            val existing = entries[hash]
            if (existing != null) {
                runCatching { document.close() }
                if (temporary) file.delete()
                return existing.document
            }
            entries[hash] = Entry(file, document, temporary)

            while (entries.size > maxBooks) {
                val oldest = entries.entries.iterator().next()
                oldest.value.document.close()
                if (oldest.value.temporary) oldest.value.file.delete()
                entries.remove(oldest.key)
            }
        }
        return document
    }

    /**
     * Opens the book, turning any failure into an error the reader can be told about.
     *
     * A book that cannot be opened - not enough memory, a file that is not what it says -
     * must not reach the thread that asked: on Android an uncaught failure in any thread
     * takes the whole app down.
     */
    private suspend fun open(file: File, hash: String): BookDocument = try {
        BookDocumentFactory.open(file, fileName = source.fileName(hash))
    } catch (e: ParseException) {
        throw e
    } catch (e: Throwable) {
        throw ParseException("The book could not be opened", e)
    }

    /** The picture [source] of the book with [hash]. */
    suspend fun image(hash: String, source: String) = document(hash).openImage(source)

    /** The file the book with [hash] was opened from, when it is open. */
    fun file(hash: String): File? = synchronized(lock) { entries[hash]?.file }

    /** Closes every open book. */
    fun close() = synchronized(lock) {
        for (entry in entries.values) {
            runCatching { entry.document.close() }
            if (entry.temporary) entry.file.delete()
        }
        entries.clear()
    }
}