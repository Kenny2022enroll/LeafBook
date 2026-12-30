package io.leafbook.core.files

import io.leafbook.core.model.Book
import io.leafbook.core.model.BookFormat
import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BookStorageTest {
    private val root: File = Files.createTempDirectory("leafbook-storage").toFile()
    private val storage = BookStorage(root).apply { prepare() }

    @AfterTest
    fun tearDown() {
        root.deleteRecursively()
    }

    @Test
    fun foldersAreCreatedOnce() {
        assertTrue(storage.prepare(), "preparing an existing storage succeeds")
        assertTrue(File(root, "books").isDirectory)
        assertTrue(File(root, "covers").isDirectory)
        assertTrue(File(root, "fonts").isDirectory)
        assertTrue(File(root, "tmp").isDirectory)
    }

    @Test
    fun anImportIsPublishedUnderItsHash() {
        val temp = storage.newTempFile(".epub")
        temp.writeBytes(byteArrayOf(1, 2, 3))

        val published = storage.publish(temp, "abc123", ".epub")

        assertEquals(File(root, "books/abc123.epub"), published)
        assertTrue(published.isFile)
        assertFalse(temp.exists(), "the temporary file is moved, not copied")
        assertEquals(byteArrayOf(1, 2, 3).toList(), published.readBytes().toList())
    }

    @Test
    fun publishingOverAnExistingCopyReplacesIt() {
        storage.bookFile("abc", ".txt").apply {
            parentFile?.mkdirs()
            writeText("old")
        }
        val temp = storage.newTempFile(".txt").apply { writeText("new") }

        storage.publish(temp, "abc", ".txt")

        assertEquals("new", storage.bookFile("abc", ".txt").readText())
    }

    @Test
    fun aBookIsFoundWhateverItsSuffix() {
        storage.bookFile("abc", ".fb2").apply {
            parentFile?.mkdirs()
            writeText("x")
        }

        assertNotNull(storage.findBook("abc"))
        assertNull(storage.findBook("missing"))
        assertNull(storage.findBook(""))
    }

    @Test
    fun onlyRealImagesBecomeCovers() {
        val png = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0, 0)
        val jpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(), 0, 0)

        val pngPath = storage.writeCover("book1", png)
        val jpegPath = storage.writeCover("book2", jpeg)
        val brokenPath = storage.writeCover("book3", "<svg/>".toByteArray())

        assertTrue(pngPath!!.endsWith("book1.png"))
        assertTrue(jpegPath!!.endsWith("book2.jpg"))
        assertNull(brokenPath, "an SVG cannot be shown on the shelf, so no cover is stored")
        assertEquals(File(pngPath).absolutePath, storage.findCover("book1")?.absolutePath)
        assertEquals(File(jpegPath).absolutePath, storage.findCover("book2")?.absolutePath)
        assertNull(storage.findCover("book3"))
    }

    @Test
    fun deletingABookRemovesItsFileAndCover() {
        val file = storage.publish(storage.newTempFile(".txt").apply { writeText("text") }, "hash1", ".txt")
        storage.writeCover("hash1", byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte()))

        storage.deleteBookFiles(book(hash = "hash1", path = file.absolutePath))

        assertFalse(file.exists())
        assertNull(storage.findCover("hash1"))
    }

    @Test
    fun sweepingRemovesOnlyWhatNoEntryRefersTo() {
        val kept = storage.publish(storage.newTempFile(".txt").apply { writeText("kept") }, "keep", ".txt")
        val orphan = storage.publish(storage.newTempFile(".txt").apply { writeText("orphan") }, "orphan", ".txt")
        storage.writeCover("keep", byteArrayOf(0x47, 0x49, 0x46, 0x38))
        storage.writeCover("orphan", byteArrayOf(0x47, 0x49, 0x46, 0x38))

        val removed = storage.sweep(setOf("keep"))

        assertEquals(2, removed)
        assertTrue(kept.isFile)
        assertNotNull(storage.findCover("keep"))
        assertFalse(orphan.exists())
        assertNull(storage.findCover("orphan"))
    }

    @Test
    fun interruptedImportsAreCleared() {
        storage.newTempFile(".epub").writeText("half a download")
        storage.newTempFile(".txt").writeText("another")

        storage.clearTemp()

        assertEquals(0, File(root, "tmp").listFiles()?.size)
    }

    private fun book(hash: String, path: String) = Book(id = 1, filePath = path, title = "t", format = BookFormat.TXT, hash = hash)
}
