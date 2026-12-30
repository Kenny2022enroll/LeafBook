package io.leafbook.core.sync

import kotlinx.serialization.Serializable
import java.io.File
import java.io.InputStream
import java.security.MessageDigest

/**
 * The ways another reader may call the same book.
 *
 * KOReader's progress sync knows a book either by the name of its file or by a checksum of parts
 * of it, and every device has to agree on which of the two is used - otherwise they never match.
 * Writing both of LeafBook's answers into the progress document means a bridge to that protocol
 * does not have to guess which one the other side is using.
 */
@Serializable
data class ReaderDocumentIds(
    /** MD5 of the name of the file as this device stores it. */
    val fileName: String? = null,
    /** MD5 of the name the book is given to the reader: "Title - Author.ext". */
    val displayFileName: String? = null,
    /** MD5 of the parts of the file KOReader samples when it identifies a book by its content. */
    val partialMd5: String? = null,
)

/**
 * The two identities a reader may use for a book.
 *
 * The sampled checksum is the one that matters: it is the same on every device that holds the
 * same file, whatever the file is called there.
 */
object DocumentIds {
    /** How many bytes are read at each sampled place. */
    const val SAMPLE_SIZE = 1024

    /**
     * The places that are sampled, in the order they are sampled.
     *
     * The first is the beginning of the file; the rest grow fourfold. This is the list
     * `util.partialMD5` walks in KOReader's `frontend/util.lua`, where the offsets are
     * `1024 << (2 * i)` for `i` from -1 to 10 - the shift count is masked to five bits and the
     * result is cut to thirty-two, so the first one lands on zero.
     */
    private val OFFSETS = intArrayOf(
        0, 1024, 4096, 16384, 65536, 262_144,
        1_048_576, 4_194_304, 16_777_216, 67_108_864, 268_435_456, 1_073_741_824,
    )

    /** MD5 of a name, the way a reader that identifies a book by its file name does. */
    fun fileNameMd5(name: String): String = md5(name.toByteArray(Charsets.UTF_8))

    /**
     * MD5 of the sampled parts of [file], the way a reader that identifies a book by its content
     * does. Null when the file cannot be read.
     */
    fun partialMd5(file: File): String? {
        if (!file.isFile) return null
        return try {
            val digest = MessageDigest.getInstance("MD5")
            file.inputStream().use { input ->
                var position = 0L
                for (offset in OFFSETS) {
                    if (!skipExactly(input, offset.toLong() - position)) break
                    position = offset.toLong()
                    val sample = ByteArray(SAMPLE_SIZE)
                    var read = 0
                    while (read < SAMPLE_SIZE) {
                        val count = input.read(sample, read, SAMPLE_SIZE - read)
                        if (count <= 0) break
                        read += count
                    }
                    // Nothing left to read: the file is shorter than this place.
                    if (read <= 0) break
                    digest.update(sample, 0, read)
                }
            }
            digest.digest().joinToString("") { "%02x".format(it) }
        } catch (e: Exception) {
            null
        }
    }

    /** The identities of the book stored in [file], as far as they can be told. */
    fun of(file: File?, displayFileName: String?): ReaderDocumentIds = ReaderDocumentIds(
        fileName = file?.name?.takeIf { it.isNotBlank() }?.let { fileNameMd5(it) },
        displayFileName = displayFileName?.takeIf { it.isNotBlank() }?.let { fileNameMd5(it) },
        partialMd5 = file?.let { partialMd5(it) },
    )

    /** Moves the read head [count] bytes forward, or says that it could not. */
    private fun skipExactly(input: InputStream, count: Long): Boolean {
        var left = count
        while (left > 0) {
            val skipped = input.skip(left)
            if (skipped > 0) {
                left -= skipped
            } else {
                // A stream that will not skip is read instead, one byte at a time.
                if (input.read() < 0) return false
                left--
            }
        }
        return true
    }

    private fun md5(bytes: ByteArray): String =
        MessageDigest.getInstance("MD5").digest(bytes).joinToString("") { "%02x".format(it) }
}
