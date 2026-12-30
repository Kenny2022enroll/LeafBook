package io.leafbook.core.database.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * A book on the shelf. Lists (subjects) are stored as JSON strings and expanded by the mapper so
 * that no type converter has to run inside generated DAO code.
 */
@Entity(
    tableName = "books",
    indices = [Index(value = ["hash"]), Index(value = ["lastReadAt"])],
)
data class BookEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val filePath: String,
    val title: String,
    val author: String,
    val format: String,
    val sizeBytes: Long,
    val hash: String,
    val coverPath: String?,
    val language: String?,
    val publisher: String?,
    val description: String?,
    val publishDate: String?,
    val isbn: String?,
    val subjectsJson: String,
    val seriesName: String?,
    val seriesIndex: Double?,
    val chapterCount: Int,
    val totalChars: Long,
    val addedAt: Long,
    val lastReadAt: Long,
    val isArchived: Boolean,
    /**
     * The moment the book was put away in the box, or taken out of it.
     *
     * Zero for a book that was never put away: there is no moment to speak of then.
     */
    @ColumnInfo(defaultValue = "0")
    val archivedAt: Long = 0,
)

@Entity(
    tableName = "progress",
    foreignKeys = [
        ForeignKey(
            entity = BookEntity::class,
            parentColumns = ["id"],
            childColumns = ["bookId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index(value = ["bookId"], unique = true)],
)
data class ProgressEntity(
    @PrimaryKey val bookId: Long,
    val chapterIndex: Int,
    val charOffset: Int,
    val percent: Float,
    val updatedAt: Long,
    val isFinished: Boolean,
)

@Entity(
    tableName = "highlights",
    foreignKeys = [
        ForeignKey(
            entity = BookEntity::class,
            parentColumns = ["id"],
            childColumns = ["bookId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index(value = ["bookId", "chapterIndex"])],
)
data class HighlightEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val bookId: Long,
    val chapterIndex: Int,
    val startChar: Int,
    val endChar: Int,
    val text: String,
    val note: String,
    val color: String,
    val style: String,
    val createdAt: Long,
    val updatedAt: Long,
)

@Entity(
    tableName = "bookmarks",
    foreignKeys = [
        ForeignKey(
            entity = BookEntity::class,
            parentColumns = ["id"],
            childColumns = ["bookId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index(value = ["bookId", "chapterIndex"])],
)
data class BookmarkEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val bookId: Long,
    val chapterIndex: Int,
    val charOffset: Int,
    val chapterTitle: String,
    val excerpt: String,
    val createdAt: Long,
)

@Entity(tableName = "groups")
data class GroupEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val sortOrder: Int,
    val createdAt: Long,
)

@Entity(
    tableName = "book_group_ref",
    primaryKeys = ["bookId", "groupId"],
    foreignKeys = [
        ForeignKey(
            entity = BookEntity::class,
            parentColumns = ["id"],
            childColumns = ["bookId"],
            onDelete = ForeignKey.CASCADE,
        ),
        ForeignKey(
            entity = GroupEntity::class,
            parentColumns = ["id"],
            childColumns = ["groupId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index(value = ["groupId"])],
)
data class BookGroupRef(
    val bookId: Long,
    val groupId: Long,
)

/** Reading time per book and day ([dayEpoch] is a local-date epoch day). */
@Entity(
    tableName = "reading_logs",
    primaryKeys = ["bookId", "dayEpoch"],
    foreignKeys = [
        ForeignKey(
            entity = BookEntity::class,
            parentColumns = ["id"],
            childColumns = ["bookId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index(value = ["dayEpoch"])],
)
data class ReadingLogEntity(
    val bookId: Long,
    val dayEpoch: Long,
    val durationMillis: Long,
    val charsRead: Long,
)

@Entity(tableName = "fonts")
data class FontEntity(
    @PrimaryKey val id: String,
    val displayName: String,
    val familyName: String,
    val filePath: String,
    val weight: Int,
    val isItalic: Boolean,
    val isBuiltIn: Boolean,
)

/** Per-book sync bookkeeping: which collections still have local changes to push. */
@Entity(
    tableName = "sync_state",
    foreignKeys = [
        ForeignKey(
            entity = BookEntity::class,
            parentColumns = ["id"],
            childColumns = ["bookId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
)
data class SyncStateEntity(
    @PrimaryKey val bookId: Long,
    val progressDirty: Boolean,
    val annotationsDirty: Boolean,
    val syncedAt: Long,
)
