package io.leafbook.core.sync

import java.io.File
import java.security.MessageDigest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNull

/**
 * The two identities a reader may use for a book.
 *
 * The sampled checksum is checked against the value KOReader's own algorithm gives for the same
 * file: the two have to agree, or the two apps never recognise each other's books.
 */
class DocumentIdsTest {
    @Test
    fun aFileIsKnownByTheMd5OfItsName() {
        assertEquals("03053ffc045564439ff7f2cabb3b58c5", DocumentIds.fileNameMd5("book.epub"))
    }

    @Test
    fun theSampledChecksumIsTheOneKoReaderComputes() {
        val file = write(ByteArray(65_536) { 'A'.code.toByte() })

        assertEquals("82a7348c2e03731109d0cf45a7325b88", DocumentIds.partialMd5(file))
    }

    @Test
    fun aFileShorterThanOneSampleIsReadWhole() {
        val bytes = ByteArray(500) { 'B'.code.toByte() }
        val file = write(bytes)

        assertEquals(md5(bytes), DocumentIds.partialMd5(file))
    }

    @Test
    fun twoFilesWithTheSameContentAreTheSameBook() {
        val first = write(ByteArray(8_000) { 'C'.code.toByte() })
        val second = write(ByteArray(8_000) { 'C'.code.toByte() })

        assertEquals(DocumentIds.partialMd5(first), DocumentIds.partialMd5(second))
    }

    @Test
    fun twoFilesWithDifferentContentAreDifferentBooks() {
        val first = write(ByteArray(8_000) { 'C'.code.toByte() })
        val second = write(ByteArray(8_000) { 'D'.code.toByte() })

        assertNotEquals(DocumentIds.partialMd5(first), DocumentIds.partialMd5(second))
    }

    @Test
    fun aFileThatCannotBeReadHasNoIdentity() {
        assertNull(DocumentIds.partialMd5(File("/nowhere/at/all.epub")))
    }

    @Test
    fun theNamesOfABookAreWrittenTogether() {
        val file = write(ByteArray(2_048) { 'E'.code.toByte() })

        val ids = DocumentIds.of(file, "三体 - 刘慈欣.epub")

        assertEquals(DocumentIds.fileNameMd5(file.name), ids.fileName)
        assertEquals(DocumentIds.fileNameMd5("三体 - 刘慈欣.epub"), ids.displayFileName)
        assertEquals(DocumentIds.partialMd5(file), ids.partialMd5)
    }

    private fun write(bytes: ByteArray): File {
        val file = File.createTempFile("leafbook", ".epub")
        file.deleteOnExit()
        file.writeBytes(bytes)
        return file
    }

    private fun md5(bytes: ByteArray): String =
        MessageDigest.getInstance("MD5").digest(bytes).joinToString("") { "%02x".format(it) }
}
