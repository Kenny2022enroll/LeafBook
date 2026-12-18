package io.leafbook.core.parser.util

/** Identifies image formats from their leading bytes. SVG is deliberately not recognised: the reader cannot render it. */
object ImageSniffer {
    enum class Format(val mime: String) {
        JPEG("image/jpeg"),
        PNG("image/png"),
        GIF("image/gif"),
        WEBP("image/webp"),
    }

    fun sniff(bytes: ByteArray): Format? {
        fun startsWith(vararg signature: Int) =
            bytes.size >= signature.size && signature.indices.all { (bytes[it].toInt() and 0xFF) == signature[it] }
        fun hasTag(offset: Int, tag: String) =
            bytes.size >= offset + tag.length && tag.indices.all { (bytes[offset + it].toInt() and 0xFF) == tag[it].code }
        return when {
            startsWith(0xFF, 0xD8, 0xFF) -> Format.JPEG
            startsWith(0x89, 0x50, 0x4E, 0x47) -> Format.PNG
            startsWith(0x47, 0x49, 0x46) -> Format.GIF
            startsWith(0x52, 0x49, 0x46, 0x46) && hasTag(8, "WEBP") -> Format.WEBP
            else -> null
        }
    }

    fun isBitmap(bytes: ByteArray): Boolean = sniff(bytes) != null
}
