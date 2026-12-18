package io.leafbook.core.common.io

import java.io.InputStream
import java.security.MessageDigest

/** Streaming hashing and path helpers. Nothing here loads a whole file into memory twice. */
object Hashing {
    private const val SHA_256 = "SHA-256"

    fun sha256(data: ByteArray): String = hex(MessageDigest.getInstance(SHA_256).digest(data))

    /** SHA-256 of everything [input] yields; the stream is not closed. */
    fun sha256(input: InputStream): String {
        val digest = MessageDigest.getInstance(SHA_256)
        val buffer = ByteArray(64 * 1024)
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            digest.update(buffer, 0, read)
        }
        return hex(digest.digest())
    }

    fun hex(bytes: ByteArray): String {
        val out = StringBuilder(bytes.size * 2)
        for (b in bytes) {
            val v = b.toInt() and 0xFF
            out.append(Character.forDigit(v ushr 4, 16)).append(Character.forDigit(v and 0x0F, 16))
        }
        return out.toString()
    }
}

object PathUtils {
    fun extensionOf(name: String): String = name.substringAfterLast('.', "").lowercase()

    fun baseNameOf(name: String): String {
        val file = name.substringAfterLast('/')
        return if (file.contains('.')) file.substringBeforeLast('.') else file
    }
}
