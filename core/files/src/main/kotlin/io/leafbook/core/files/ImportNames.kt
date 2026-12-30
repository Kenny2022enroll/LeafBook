package io.leafbook.core.files

import io.leafbook.core.common.io.PathUtils
import io.leafbook.core.model.BookFormat

/**
 * How an imported file is named inside the app's own storage.
 *
 * The rules are shared so that the Android client and the desktop client store a book under the
 * same name: the suffix of the original file when it says something about the format, and the
 * format's own suffix when it does not.
 */
object ImportNames {
    private val PLAIN_SUFFIX = Regex("^[A-Za-z0-9]{1,8}$")

    /** The suffix of [name] when it is plain enough to keep, including the dot; otherwise empty. */
    fun suffixOf(name: String): String {
        val file = name.substringAfterLast('/')
        // ".hidden" and "README" have no suffix of their own.
        if (file.substringBeforeLast('.', "").isEmpty()) return ""
        val suffix = PathUtils.extensionOf(file)
        return if (PLAIN_SUFFIX.matches(suffix)) "." + suffix else ""
    }

    /** Files keep the suffix they came with when it matches their format, and get the format's own otherwise. */
    fun storedSuffix(name: String, format: BookFormat): String {
        val original = PathUtils.extensionOf(name)
        return if (original in format.extensions) "." + original else "." + format.extensions.first()
    }
}
