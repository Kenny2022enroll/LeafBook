package io.leafbook.core.data

import io.leafbook.core.common.coroutines.AppDispatchers
import io.leafbook.core.common.coroutines.DefaultAppDispatchers
import io.leafbook.core.common.io.Hashing
import io.leafbook.core.common.io.PathUtils
import io.leafbook.core.common.log.AppLog
import io.leafbook.core.common.time.AppClock
import io.leafbook.core.common.time.SystemAppClock
import io.leafbook.core.database.dao.BookDao
import io.leafbook.core.database.mapper.toDomain
import io.leafbook.core.database.mapper.toEntity
import io.leafbook.core.model.Book
import io.leafbook.core.model.BookFormat
import io.leafbook.core.parser.BookDocument
import io.leafbook.core.parser.BookDocumentFactory
import io.leafbook.core.parser.ParseException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.FileSystemException
import java.security.MessageDigest
import kotlin.coroutines.coroutineContext

/** Opens a stored copy of a book for reading. The app uses [BookDocumentFactory]; tests swap in fixtures. */
fun interface DocumentOpener {
    @Throws(ParseException::class)
    fun open(file: File, originalName: String): BookDocument

    companion object {
        val Default = DocumentOpener { file, originalName -> BookDocumentFactory.open(file, fileName = originalName) }
    }
}

/** Why an import did not end with a book on the shelf. The interface picks the wording. */
sealed interface ImportProblem {
    /** The file could not be read at all: it was removed, or another app refused to hand it over. */
    data class Unreadable(val reason: String?) : ImportProblem

    /** Larger than [BookImporter.MAX_BOOK_BYTES]. */
    data object TooLarge : ImportProblem

    data object StorageFull : ImportProblem

    data object StorageUnavailable : ImportProblem

    /** Bytes that are not an e-book of any kind. */
    data object NotAnEbook : ImportProblem

    /** A format this build cannot read yet. */
    data class Unsupported(val format: BookFormat) : ImportProblem

    /** A book of a supported type that could not be opened: a cut-short download, a bad conversion. */
    data class Damaged(val reason: String?) : ImportProblem

    /** A supported book that does not fit in the memory of this device. */
    data object TooLargeForDevice : ImportProblem

    data class Failed(val reason: String?) : ImportProblem
}

/** Short explanation of why an import failed, for the person who picked the file. */
fun ImportProblem.describe(): String = when (this) {
    is ImportProblem.Unreadable -> "文件无法读取" + (reason?.let { "：$it" }.orEmpty())
    ImportProblem.TooLarge -> "文件超过 ${BookImporter.MAX_BOOK_BYTES / 1024 / 1024} MB"
    ImportProblem.StorageFull -> "存储空间不足"
    ImportProblem.StorageUnavailable -> "无法访问应用存储"
    ImportProblem.NotAnEbook -> "不是支持的电子书（可导入 EPUB、TXT、FB2、Markdown、HTML、Word、CBZ）"
    is ImportProblem.Unsupported -> "暂不支持 ${format.name} 格式"
    is ImportProblem.Damaged -> "文件无法解析" + (reason?.let { "：$it" }.orEmpty())
    ImportProblem.TooLargeForDevice -> "文件太大，设备内存不足"
    is ImportProblem.Failed -> reason ?: "导入失败"
}

sealed interface ImportResult {
    data class Imported(val book: Book) : ImportResult

    /** The very same file is on the shelf already; nothing was added. */
    data class Duplicate(val book: Book) : ImportResult

    data class Failed(val problem: ImportProblem, val fileName: String) : ImportResult

    val isSuccess: Boolean get() = this is Imported || this is Duplicate
}

/** One step of a batch import: how far it has got and how many files ended each way. */
data class ImportBatchProgress(
    val total: Int,
    val done: Int,
    val imported: Int = 0,
    val duplicates: Int = 0,
    val latest: ImportResult? = null,
    /** Every failure, so the summary can name a reason even when the failed file was not last. */
    val failures: List<ImportResult.Failed> = emptyList(),
) {
    val isComplete: Boolean get() = done >= total

    /** How many files did not become a book on the shelf. */
    val failed: Int get() = done - imported - duplicates

    internal fun plus(result: ImportResult): ImportBatchProgress = copy(
        done = done + 1,
        imported = imported + if (result is ImportResult.Imported) 1 else 0,
        duplicates = duplicates + if (result is ImportResult.Duplicate) 1 else 0,
        latest = result,
        failures = if (result is ImportResult.Failed) failures + result else failures,
    )
}

/**
 * Brings a file onto the shelf.
 *
 * The file is copied into the app's own storage while it is hashed, so that a book stays readable
 * when the app that provided it is gone, and a file that is on the shelf already is recognised and
 * not stored twice. Only then is it opened for its metadata; the text itself is read when the
 * book is opened.
 */
class BookImporter(
    private val storage: BookStorage,
    private val bookDao: BookDao,
    private val opener: DocumentOpener = DocumentOpener.Default,
    private val clock: AppClock = SystemAppClock,
    private val dispatchers: AppDispatchers = DefaultAppDispatchers,
) {
    suspend fun import(source: ImportSource): ImportResult = withContext(dispatchers.io) { importOnIo(source) }

    /** Imports [sources] one after another, reporting after each. One failure never stops the rest. */
    fun importAll(sources: Collection<ImportSource>): Flow<ImportBatchProgress> = flow {
        var progress = ImportBatchProgress(total = sources.size, done = 0)
        emit(progress)
        for (source in sources) {
            progress = progress.plus(import(source))
            emit(progress)
        }
    }

    private suspend fun importOnIo(source: ImportSource): ImportResult {
        val name = source.name
        val temp = try {
            storage.newTempFile(suffixOf(name))
        } catch (e: IOException) {
            return ImportResult.Failed(ImportProblem.StorageUnavailable, name)
        }

        // Everything this import created, so that a failure leaves no half of a book behind.
        var stored: File? = null
        var coverOf: String? = null
        fun fail(problem: ImportProblem): ImportResult {
            stored?.delete()
            coverOf?.let(storage::deleteCover)
            return ImportResult.Failed(problem, name)
        }

        try {
            val hash = copyAndHash(source, temp) ?: return fail(ImportProblem.TooLarge)
            val size = temp.length()

            bookDao.getByHash(hash)?.toDomain()?.let { existing ->
                // A restore can bring back the shelf without the books: put the file back where the entry expects it.
                if (existing.filePath.isNotEmpty() && !File(existing.filePath).isFile) {
                    storage.place(temp, File(existing.filePath))
                }
                if (existing.isArchived) bookDao.setArchived(listOf(existing.id), false)
                return ImportResult.Duplicate(existing.copy(isArchived = false))
            }

            val format = BookDocumentFactory.detect(temp, BookFormat.fromFileName(name))
                ?: return fail(ImportProblem.NotAnEbook)
            if (!BookDocumentFactory.isSupported(format)) return fail(ImportProblem.Unsupported(format))

            val file = try {
                storage.publish(temp, hash, storedSuffix(name, format))
            } catch (e: IOException) {
                return fail(if (isOutOfSpace(e)) ImportProblem.StorageFull else ImportProblem.StorageUnavailable)
            }
            stored = file

            val document = try {
                opener.open(file, name)
            } catch (e: ParseException) {
                return fail(ImportProblem.Damaged(e.message))
            }

            document.use { opened ->
                val metadata = opened.metadata
                coverOf = hash
                val book = Book(
                    id = 0,
                    filePath = file.absolutePath,
                    title = metadata.title.ifBlank { PathUtils.baseNameOf(name) },
                    author = metadata.author,
                    format = format,
                    sizeBytes = size,
                    hash = hash,
                    coverPath = metadata.cover?.let { storage.writeCover(hash, it) },
                    language = metadata.language,
                    publisher = metadata.publisher,
                    description = metadata.description,
                    publishDate = metadata.publishDate,
                    isbn = metadata.isbn,
                    subjects = metadata.subjects,
                    seriesName = metadata.seriesName,
                    seriesIndex = metadata.seriesIndex,
                    chapterCount = opened.chapterCount,
                    totalChars = countChars(opened),
                    addedAt = clock.now(),
                )
                return ImportResult.Imported(book.copy(id = bookDao.insert(book.toEntity())))
            }
        } catch (e: CancellationException) {
            stored?.delete()
            coverOf?.let(storage::deleteCover)
            throw e
        } catch (e: IOException) {
            AppLog.w(TAG, "Import of $name could not be read", e)
            return fail(if (isOutOfSpace(e)) ImportProblem.StorageFull else ImportProblem.Unreadable(e.message))
        } catch (e: OutOfMemoryError) {
            AppLog.w(TAG, "Import of $name ran out of memory", null)
            return fail(ImportProblem.TooLargeForDevice)
        } catch (e: Exception) {
            AppLog.w(TAG, "Import of $name failed", e)
            return fail(ImportProblem.Failed(e.message))
        } finally {
            // Renamed away by a successful import; removed here in every other case.
            temp.delete()
        }
    }

    /**
     * The exact number of characters when it can be had without keeping the user waiting;
     * otherwise `0`, which tells the progress bar to work from chapter sizes instead.
     */
    private suspend fun countChars(document: BookDocument): Long = try {
        withTimeoutOrNull(COUNT_BUDGET_MILLIS) {
            var total = 0L
            for (index in 0 until document.chapterCount) total += document.loadChapter(index).charCount.toLong()
            total
        } ?: 0L
    } catch (e: ParseException) {
        0L
    }

    /** Copies [source] into [target] and returns the SHA-256 of what was copied, or null when the book is too large. */
    private suspend fun copyAndHash(source: ImportSource, target: File): String? {
        val digest = MessageDigest.getInstance("SHA-256")
        source.open().use { input ->
            FileOutputStream(target).use { output ->
                val buffer = ByteArray(COPY_BUFFER_BYTES)
                var total = 0L
                while (true) {
                    coroutineContext.ensureActive()
                    val read = input.read(buffer)
                    if (read < 0) break
                    total += read
                    if (total > MAX_BOOK_BYTES) return null
                    digest.update(buffer, 0, read)
                    output.write(buffer, 0, read)
                }
            }
        }
        return Hashing.hex(digest.digest())
    }

    private fun isOutOfSpace(failure: IOException): Boolean {
        var cause: Throwable? = failure
        while (cause != null) {
            val reason = (cause as? FileSystemException)?.reason ?: cause.message
            if (reason != null && (reason.contains("No space left", ignoreCase = true) || reason.contains("ENOSPC", ignoreCase = true))) {
                return true
            }
            cause = cause.cause
        }
        return false
    }

    companion object {
        /** Upper bound for one book. Text formats are held in memory as a whole, so this is deliberately finite. */
        const val MAX_BOOK_BYTES: Long = 512L * 1024 * 1024

        /** Wall-clock time the exact character count may take before the import gives up on it. */
        const val COUNT_BUDGET_MILLIS = 4_000L

        private const val COPY_BUFFER_BYTES = 256 * 1024
        private const val TAG = "BookImporter"
        private val PLAIN_SUFFIX = Regex("^[A-Za-z0-9]{1,8}$")

        /** The suffix of [name] when it is plain enough to keep, including the dot; otherwise empty. */
        internal fun suffixOf(name: String): String {
            val file = name.substringAfterLast('/')
            // ".hidden" and "README" have no suffix of their own.
            if (file.substringBeforeLast('.', "").isEmpty()) return ""
            val suffix = PathUtils.extensionOf(file)
            return if (PLAIN_SUFFIX.matches(suffix)) ".$suffix" else ""
        }

        /** Files keep the suffix they came with when it matches their format, and get the format's own otherwise. */
        internal fun storedSuffix(name: String, format: BookFormat): String {
            val original = PathUtils.extensionOf(name)
            return if (original in format.extensions) ".$original" else ".${format.extensions.first()}"
        }
    }
}
