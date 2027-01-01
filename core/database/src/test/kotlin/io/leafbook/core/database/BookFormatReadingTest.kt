package io.leafbook.core.database

import io.leafbook.core.database.entity.BookEntity
import io.leafbook.core.database.mapper.toDomain
import io.leafbook.core.model.BookFormat
import org.junit.Test
import kotlin.test.assertEquals

/**
 * How a book remembers what format it is.
 *
 * The name is written down by the build that stored the book, and a release build shortens
 * those names: a book can come back with a name this build has never heard of. The file the
 * book lives in is named after the format it holds, so a book with an unfamiliar name is
 * read as what its own file says it is.
 */
class BookFormatReadingTest {
    @Test
    fun aNameThisBuildKnowsIsTheFormat() {
        val book = entity(format = "EPUB", filePath = "/data/io.leafbook.app/files/books/abc.epub")

        assertEquals(BookFormat.EPUB, book.toDomain().format)
    }

    @Test
    fun aNameThisBuildDoesNotKnowIsReadFromTheFileItself() {
        // What a release build writes when it shortens the names.
        val book = entity(format = "g", filePath = "/data/io.leafbook.app/files/books/abc.epub")

        assertEquals(BookFormat.EPUB, book.toDomain().format)
    }

    @Test
    fun aBookWhoseFileSaysNothingIsPlainText() {
        val book = entity(format = "g", filePath = "/data/io.leafbook.app/files/books/abc")

        assertEquals(BookFormat.TXT, book.toDomain().format)
    }

    private fun entity(format: String, filePath: String) = BookEntity(
        id = 1,
        filePath = filePath,
        title = "书",
        author = "某人",
        format = format,
        sizeBytes = 10,
        hash = "abc",
        coverPath = null,
        language = null,
        publisher = null,
        description = null,
        publishDate = null,
        isbn = null,
        subjectsJson = "[]",
        seriesName = null,
        seriesIndex = null,
        chapterCount = 1,
        totalChars = 10,
        addedAt = 0,
        lastReadAt = 0,
        isArchived = false,
        archivedAt = 0,
    )
}
