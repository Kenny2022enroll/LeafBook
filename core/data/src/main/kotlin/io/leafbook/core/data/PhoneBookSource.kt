package io.leafbook.core.data

import io.leafbook.core.common.io.PathUtils
import io.leafbook.core.files.BookStorage
import io.leafbook.core.model.Book
import io.leafbook.core.sync.AnnotationsDocument
import io.leafbook.core.sync.ProgressDocument
import io.leafbook.core.web.BookFiles
import io.leafbook.core.web.BookSource
import io.leafbook.core.web.WebBook
import java.io.File

/**
 * The phone's own shelf as a source of books for the web reader.
 *
 * Only the books that stand on the shelf are served; the ones put away in the box stay there.
 * The reading position and the marks are the app's own, so what a browser does is written into
 * the same database the app reads - and the next sync carries it to the other devices.
 */
class PhoneBookSource(
    private val books: BookRepository,
    private val reader: ReaderRepository,
    private val annotations: AnnotationRepository,
    private val storage: BookStorage,
) : BookSource {

    override val label: String = "手机上的书架"

    override suspend fun books(): List<WebBook> = books.getAll()
        .filterNot { it.isArchived }
        .map { book ->
            WebBook(
                hash = book.hash,
                title = book.title,
                author = book.author,
                format = book.format.name,
                sizeBytes = book.sizeBytes,
                fileName = originalNameOf(book),
                chapterCount = book.chapterCount,
                totalChars = book.totalChars,
                // A comic is counted in pages: its chapters are the pages.
                countedInPages = !book.format.isReflowable,
            )
        }

    override suspend fun bookBytes(hash: String): ByteArray = fileOf(hash)?.readBytes() ?: ByteArray(0)

    override suspend fun fileName(hash: String): String = bookOf(hash)?.let { originalNameOf(it) } ?: ""

    override suspend fun localFile(hash: String): File? = fileOf(hash)

    override suspend fun coverKind(hash: String): String? =
        coverFileOf(hash)?.let { BookFiles.contentTypeOf("cover" + it.extension) }

    override suspend fun cover(hash: String): Pair<ByteArray, String>? {
        val file = coverFileOf(hash) ?: return null
        return runCatching { file.readBytes() to BookFiles.contentTypeOf("cover" + file.extension) }.getOrNull()
    }

    override suspend fun readProgress(hash: String): ProgressDocument? {
        val book = bookOf(hash) ?: return null
        val progress = reader.getProgress(book.id) ?: return null
        return ProgressDocument(
            bookHash = hash,
            chapterIndex = progress.chapterIndex,
            charOffset = progress.charOffset,
            percent = progress.percent,
            updatedAt = progress.updatedAt,
            isFinished = progress.isFinished,
        )
    }

    override suspend fun writeProgress(hash: String, document: ProgressDocument) {
        val book = bookOf(hash) ?: return
        reader.saveProgress(
            bookId = book.id,
            chapterIndex = document.chapterIndex,
            charOffset = document.charOffset,
            percent = document.percent,
            isFinished = document.isFinished,
            // The moment the position was reported, not the moment it was written down.
            updatedAt = document.updatedAt,
        )
    }

    override suspend fun readMarks(hash: String): AnnotationsDocument? {
        val book = bookOf(hash) ?: return null
        val highlights = annotations.getHighlights(book.id)
        val bookmarks = annotations.getBookmarks(book.id)
        if (highlights.isEmpty() && bookmarks.isEmpty()) return null
        val updatedAt = maxOf(
            highlights.maxOfOrNull { it.updatedAt } ?: 0,
            bookmarks.maxOfOrNull { it.createdAt } ?: 0,
        )
        return AnnotationsDocument(
            updatedAt = updatedAt,
            bookHash = hash,
            highlights = highlights,
            bookmarks = bookmarks,
        )
    }

    override suspend fun writeMarks(hash: String, document: AnnotationsDocument) {
        val book = bookOf(hash) ?: return
        annotations.applyMarks(book.id, document.highlights, document.bookmarks)
    }

    private suspend fun bookOf(hash: String): Book? = if (hash.isEmpty()) null else books.getBookByHash(hash)

    /** The file the book is stored in: the one the app remembers, or the one in the library. */
    private suspend fun fileOf(hash: String): File? {
        val book = bookOf(hash) ?: return null
        book.filePath.takeIf { it.isNotEmpty() }?.let(::File)?.takeIf { it.isFile }?.let { return it }
        return storage.findBook(hash)
    }

    private suspend fun coverFileOf(hash: String): File? {
        val remembered = bookOf(hash)?.coverPath?.takeIf { it.isNotEmpty() }?.let(::File)?.takeIf { it.isFile }
        return remembered ?: storage.findCover(hash)
    }

    /**
     * The name a parser should see: the stored copy is called after its hash, but a book
     * without a title of its own must still be named after the file the user picked.
     */
    private fun originalNameOf(book: Book): String {
        val suffix = PathUtils.extensionOf(book.filePath)
        return book.title + if (suffix.isEmpty()) "" else ".$suffix"
    }
}