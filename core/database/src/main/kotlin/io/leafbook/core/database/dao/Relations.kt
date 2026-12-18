package io.leafbook.core.database.dao

import androidx.room.ColumnInfo
import androidx.room.Embedded
import androidx.room.Relation
import io.leafbook.core.database.entity.BookEntity
import io.leafbook.core.database.entity.HighlightEntity
import io.leafbook.core.database.entity.ProgressEntity

/** A book row with its (optional) reading progress, produced by a `@Transaction` + `@Relation` query. */
data class BookWithProgress(
    @Embedded val book: BookEntity,
    @Relation(parentColumn = "id", entityColumn = "bookId") val progress: ProgressEntity?,
)

/** A highlight together with the title of the book it belongs to, for the global notes list. */
data class HighlightWithBook(
    @Embedded val highlight: HighlightEntity,
    @ColumnInfo(name = "bookTitle") val bookTitle: String,
)
