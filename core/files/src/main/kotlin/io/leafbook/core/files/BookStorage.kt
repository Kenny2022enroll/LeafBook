package io.leafbook.core.files

import io.leafbook.core.model.Book
import io.leafbook.core.parser.util.ImageSniffer
import java.io.File
import java.io.IOException

/**
 * Where books, covers and imported fonts live:
 *
 * ```
 * files/
 *   books/<sha256><extension>   the imported file, named by its content
 *   covers/<sha256><extension>  the cover, taken out of the book
 *   fonts/<id>                  fonts the user imported
 *   tmp/                        imports in progress
 * ```
 *
 * Files are named by content hash, so the same book is stored once however often it is imported,
 * and a shelf entry keeps working when its title is edited.
 */
class BookStorage(rootDir: File) {
    private val booksDir = File(rootDir, "books")
    private val coversDir = File(rootDir, "covers")
    private val tempDir = File(rootDir, "tmp")
    val fontsDir = File(rootDir, "fonts")

    /** Creates the folders. Returns false when the storage cannot be written to. */
    fun prepare(): Boolean = listOf(booksDir, coversDir, fontsDir, tempDir).all { it.isDirectory || it.mkdirs() }

    /** [extension] starts with a dot, or is empty. */
    fun bookFile(hash: String, extension: String): File = File(booksDir, hash + extension)

    fun coverFile(hash: String, extension: String): File = File(coversDir, hash + extension)

    /** A new empty file for an import in progress. [extension] keeps the original suffix so that format detection sees it. */
    @Throws(IOException::class)
    fun newTempFile(extension: String): File {
        if (!tempDir.isDirectory && !tempDir.mkdirs()) throw IOException("Book storage is not available")
        val file = File(tempDir, java.lang.Long.toHexString(System.nanoTime()) + extension)
        if (!file.createNewFile()) throw IOException("Book storage is not available")
        return file
    }

    /** Moves a finished import to [target], replacing what is there; falls back to copying when renaming is refused. */
    @Throws(IOException::class)
    fun place(tempFile: File, target: File) {
        target.parentFile?.mkdirs()
        if (target.exists() && !target.delete()) throw IOException("The previous copy could not be replaced")
        if (!tempFile.renameTo(target)) {
            tempFile.copyTo(target, overwrite = true)
            tempFile.delete()
        }
    }

    /** Stores a finished import as the book with [hash] and returns it. */
    @Throws(IOException::class)
    fun publish(tempFile: File, hash: String, extension: String): File {
        val target = bookFile(hash, extension)
        place(tempFile, target)
        return target
    }

    /** Writes the cover if it is an image the shelf can decode; returns its path, or null. */
    fun writeCover(hash: String, cover: ByteArray): String? {
        val extension = coverExtensionOf(cover) ?: return null
        return try {
            val file = coverFile(hash, extension)
            file.writeBytes(cover)
            file.absolutePath
        } catch (e: IOException) {
            deleteCover(hash)
            null
        }
    }

    /** The stored file of the book with [hash], whatever its suffix. */
    fun findBook(hash: String): File? =
        if (hash.isEmpty()) null else booksDir.listFiles()?.firstOrNull { it.isFile && hashOf(it.name) == hash }

    /** The cover stored for [hash], whatever its image format. */
    fun findCover(hash: String): File? =
        COVER_EXTENSIONS.firstNotNullOfOrNull { extension -> coverFile(hash, extension).takeIf { it.isFile && it.length() > 0 } }

    fun deleteCover(hash: String) {
        COVER_EXTENSIONS.forEach { coverFile(hash, it).delete() }
    }

    /** Removes the file and cover of [book]. Rows in the database are removed by the repository. */
    fun deleteBookFiles(book: Book) {
        book.coverPath?.takeIf { it.isNotEmpty() }?.let { runCatching { File(it).delete() } }
        if (book.hash.isNotEmpty()) {
            deleteCover(book.hash)
            booksDir.listFiles()
                ?.filter { hashOf(it.name) == book.hash }
                ?.forEach { it.delete() }
        } else if (book.filePath.isNotEmpty()) {
            runCatching { File(book.filePath).delete() }
        }
    }

    /** Deletes books and covers no shelf entry refers to any more. Returns the number of files removed. */
    fun sweep(keepHashes: Set<String>): Int {
        var removed = 0
        for (directory in listOf(booksDir, coversDir)) {
            directory.listFiles()?.forEach { file ->
                if (file.isFile && hashOf(file.name) !in keepHashes && file.delete()) removed++
            }
        }
        return removed
    }

    fun clearTemp() {
        tempDir.listFiles()?.forEach { it.delete() }
    }

    private fun hashOf(fileName: String): String = fileName.substringBefore('.')

    private fun coverExtensionOf(cover: ByteArray): String? = when (ImageSniffer.sniff(cover)) {
        ImageSniffer.Format.JPEG -> ".jpg"
        ImageSniffer.Format.PNG -> ".png"
        ImageSniffer.Format.GIF -> ".gif"
        ImageSniffer.Format.WEBP -> ".webp"
        null -> null
    }

    private companion object {
        val COVER_EXTENSIONS = listOf(".jpg", ".png", ".gif", ".webp")
    }
}
