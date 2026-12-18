package io.leafbook.core.data

import android.content.ContentResolver
import android.net.Uri
import android.provider.OpenableColumns
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.io.InputStream

/** Where an import reads from. The stream is opened once and read to the end. */
interface ImportSource {
    /** File name as the user knows it: the title of last resort and the first hint for the format. May be blank. */
    val name: String

    /** Size in bytes when known, otherwise `-1`. */
    val size: Long

    @Throws(IOException::class)
    fun open(): InputStream
}

class FileImportSource(private val file: File) : ImportSource {
    override val name: String get() = file.name
    override val size: Long get() = file.length()
    override fun open(): InputStream = file.inputStream()
}

/**
 * A document picked in the system file picker: a `content://` address handed out by another app,
 * which may be a file manager, a download folder or a cloud drive. Name and size are looked up on
 * first use, because that costs a round trip to the other app.
 */
class UriImportSource(private val resolver: ContentResolver, private val uri: Uri) : ImportSource {
    override val name: String by lazy {
        if (uri.scheme == ContentResolver.SCHEME_FILE) {
            File(uri.path.orEmpty()).name
        } else {
            column(OpenableColumns.DISPLAY_NAME)?.substringAfterLast('/').orEmpty()
        }
    }

    override val size: Long by lazy {
        if (uri.scheme == ContentResolver.SCHEME_FILE) File(uri.path.orEmpty()).length() else column(OpenableColumns.SIZE)?.toLongOrNull() ?: -1L
    }

    override fun open(): InputStream =
        resolver.openInputStream(uri) ?: throw FileNotFoundException("The document is no longer available")

    private fun column(name: String): String? = try {
        resolver.query(uri, arrayOf(name), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst() && !cursor.isNull(0)) cursor.getString(0) else null
        }
    } catch (e: Exception) {
        // Providers differ in what they answer; a missing name or size is no reason to refuse the file.
        null
    }
}
