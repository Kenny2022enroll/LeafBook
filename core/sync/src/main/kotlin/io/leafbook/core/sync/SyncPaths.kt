package io.leafbook.core.sync

/**
 * The names of the files in the sync folder.
 *
 * Both clients name the files the same way, so that a phone and a desktop that share one
 * WebDAV folder find each other's files without asking.
 */
object SyncPaths {
    /** The folder the sync data lives in, without the slashes around it. */
    fun folder(remoteDir: String): String = remoteDir.trim('/')

    /** The path of [name] inside [folder]. */
    fun path(folder: String, name: String): String = if (folder.isEmpty()) name else "$folder/$name"

    /** The file that holds where the reader stopped in the book with [hash]. */
    fun progressFile(hash: String): String = hash + ProgressDocument.SUFFIX

    /** The file that holds the marks made in the book with [hash]. */
    fun marksFile(hash: String): String = hash + AnnotationsDocument.SUFFIX

    /** The file that holds where the book with [hash] stands on the shelf. */
    fun shelfStateFile(hash: String): String = hash + ShelfStateDocument.SUFFIX

    /** The file that holds the reading settings. */
    const val SETTINGS_FILE: String = SettingsDocument.FILE_NAME

    /** The folder that holds the book files, inside [folder]. */
    fun booksFolder(folder: String): String =
        if (folder.isEmpty()) BookMetaDocument.BOOKS_DIR else "$folder/" + BookMetaDocument.BOOKS_DIR

    /** The name of the original file of the book with [hash]. */
    fun bookFile(hash: String, extension: String): String = hash + extension

    /** The name of the metadata file of the book with [hash]. */
    fun bookMetaFile(hash: String): String = hash + BookMetaDocument.SUFFIX

    /** The name of the cover of the book with [hash]. */
    fun coverFile(hash: String, extension: String): String = hash + ".cover" + extension
}
