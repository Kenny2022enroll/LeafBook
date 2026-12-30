package io.leafbook.core.database.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import io.leafbook.core.database.entity.BookEntity
import io.leafbook.core.database.entity.BookmarkEntity
import io.leafbook.core.database.entity.BookGroupRef
import io.leafbook.core.database.entity.FontEntity
import io.leafbook.core.database.entity.GroupEntity
import io.leafbook.core.database.entity.HighlightEntity
import io.leafbook.core.database.entity.ProgressEntity
import io.leafbook.core.database.entity.ReadingLogEntity
import io.leafbook.core.database.entity.SyncStateEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface BookDao {
    @Transaction
    @Query("SELECT * FROM books ORDER BY lastReadAt DESC, addedAt DESC")
    fun observeAll(): Flow<List<BookWithProgress>>

    @Transaction
    @Query("SELECT * FROM books WHERE id = :id")
    fun observeById(id: Long): Flow<BookWithProgress?>

    @Transaction
    @Query("SELECT * FROM books WHERE id = :id")
    suspend fun getWithProgressById(id: Long): BookWithProgress?

    @Query("SELECT * FROM books WHERE id = :id")
    suspend fun getById(id: Long): BookEntity?

    @Query("SELECT * FROM books WHERE hash = :hash LIMIT 1")
    suspend fun getByHash(hash: String): BookEntity?

    @Query("SELECT * FROM books")
    suspend fun getAll(): List<BookEntity>

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(book: BookEntity): Long

    @Update
    suspend fun update(book: BookEntity)

    @Query("UPDATE books SET lastReadAt = :time WHERE id = :id")
    suspend fun touchLastRead(id: Long, time: Long)

    @Query("UPDATE books SET isArchived = :archived, archivedAt = :archivedAt WHERE id IN (:ids)")
    suspend fun setArchived(ids: List<Long>, archived: Boolean, archivedAt: Long)

    @Query("DELETE FROM books WHERE id IN (:ids)")
    suspend fun deleteByIds(ids: List<Long>)

    @Query("SELECT COUNT(*) FROM books")
    fun observeCount(): Flow<Int>
}

@Dao
interface ProgressDao {
    @Query("SELECT * FROM progress WHERE bookId = :bookId")
    fun observe(bookId: Long): Flow<ProgressEntity?>

    @Query("SELECT * FROM progress WHERE bookId = :bookId")
    suspend fun get(bookId: Long): ProgressEntity?

    @Query("SELECT * FROM progress")
    suspend fun getAll(): List<ProgressEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(progress: ProgressEntity)

    @Query("DELETE FROM progress WHERE bookId IN (:bookIds)")
    suspend fun deleteForBooks(bookIds: List<Long>)
}

@Dao
interface HighlightDao {
    @Query("SELECT * FROM highlights WHERE bookId = :bookId ORDER BY chapterIndex, startChar")
    fun observeForBook(bookId: Long): Flow<List<HighlightEntity>>

    @Query("SELECT * FROM highlights WHERE bookId = :bookId ORDER BY chapterIndex, startChar")
    suspend fun getForBook(bookId: Long): List<HighlightEntity>

    @Query("SELECT * FROM highlights WHERE id = :id")
    suspend fun getById(id: Long): HighlightEntity?

    @Query("SELECT * FROM highlights")
    suspend fun getAll(): List<HighlightEntity>

    @Query(
        "SELECT highlights.*, books.title AS bookTitle FROM highlights " +
            "INNER JOIN books ON books.id = highlights.bookId " +
            "ORDER BY highlights.updatedAt DESC",
    )
    fun observeAllWithBook(): Flow<List<HighlightWithBook>>

    @Insert
    suspend fun insert(highlight: HighlightEntity): Long

    @Update
    suspend fun update(highlight: HighlightEntity)

    @Query("DELETE FROM highlights WHERE id IN (:ids)")
    suspend fun deleteByIds(ids: List<Long>)
}

@Dao
interface BookmarkDao {
    @Query("SELECT * FROM bookmarks WHERE bookId = :bookId ORDER BY chapterIndex, charOffset")
    fun observeForBook(bookId: Long): Flow<List<BookmarkEntity>>

    @Query("SELECT * FROM bookmarks WHERE bookId = :bookId ORDER BY chapterIndex, charOffset")
    suspend fun getForBook(bookId: Long): List<BookmarkEntity>

    @Query("SELECT * FROM bookmarks WHERE id = :id")
    suspend fun getById(id: Long): BookmarkEntity?

    @Insert
    suspend fun insert(bookmark: BookmarkEntity): Long

    @Query("DELETE FROM bookmarks WHERE id = :id")
    suspend fun deleteById(id: Long)
}

@Dao
interface GroupDao {
    @Query("SELECT * FROM groups ORDER BY sortOrder, id")
    fun observeAll(): Flow<List<GroupEntity>>

    @Query("SELECT * FROM book_group_ref")
    fun observeRefs(): Flow<List<BookGroupRef>>

    @Query("SELECT * FROM groups ORDER BY sortOrder, id")
    suspend fun getAll(): List<GroupEntity>

    @Query("SELECT * FROM groups WHERE id = :id")
    suspend fun getById(id: Long): GroupEntity?

    /** Every membership on the shelf, read once (as opposed to [observeRefs]). */
    @Query("SELECT * FROM book_group_ref")
    suspend fun getRefs(): List<BookGroupRef>

    @Insert
    suspend fun insert(group: GroupEntity): Long

    @Update
    suspend fun update(group: GroupEntity)

    @Query("DELETE FROM groups WHERE id = :groupId")
    suspend fun delete(groupId: Long)

    /** Takes [bookIds] out of each of [groupIds]; nothing happens for an empty list. */
    @Query("DELETE FROM book_group_ref WHERE bookId IN (:bookIds) AND groupId IN (:groupIds)")
    suspend fun removeBooks(bookIds: List<Long>, groupIds: List<Long>)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun addBooks(refs: List<BookGroupRef>)

    @Query("DELETE FROM book_group_ref WHERE groupId = :groupId")
    suspend fun clearBooks(groupId: Long)

    /** Replaces the membership of [groupId] atomically. */
    @Transaction
    suspend fun replaceBooks(groupId: Long, bookIds: List<Long>) {
        clearBooks(groupId)
        if (bookIds.isNotEmpty()) {
            addBooks(bookIds.distinct().map { BookGroupRef(bookId = it, groupId = groupId) })
        }
    }
}

@Dao
interface ReadingLogDao {
    @Query("SELECT * FROM reading_logs WHERE dayEpoch BETWEEN :fromDay AND :toDay")
    fun observeRange(fromDay: Long, toDay: Long): Flow<List<ReadingLogEntity>>

    @Query("SELECT * FROM reading_logs WHERE dayEpoch BETWEEN :fromDay AND :toDay")
    suspend fun getRange(fromDay: Long, toDay: Long): List<ReadingLogEntity>

    @Query("SELECT * FROM reading_logs WHERE bookId = :bookId")
    suspend fun getForBook(bookId: Long): List<ReadingLogEntity>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIgnore(log: ReadingLogEntity)

    @Query(
        "UPDATE reading_logs SET durationMillis = durationMillis + :deltaMillis, " +
            "charsRead = charsRead + :deltaChars WHERE bookId = :bookId AND dayEpoch = :dayEpoch",
    )
    suspend fun addToExisting(bookId: Long, dayEpoch: Long, deltaMillis: Long, deltaChars: Long): Int

    /** Adds to the day's totals, creating the row when this is the first entry of the day. */
    @Transaction
    suspend fun accumulate(bookId: Long, dayEpoch: Long, deltaMillis: Long, deltaChars: Long = 0) {
        val updated = addToExisting(bookId, dayEpoch, deltaMillis, deltaChars)
        if (updated == 0) {
            insertIgnore(ReadingLogEntity(bookId, dayEpoch, deltaMillis, deltaChars))
        }
    }
}

@Dao
interface FontDao {
    @Query("SELECT * FROM fonts ORDER BY displayName")
    fun observeAll(): Flow<List<FontEntity>>

    @Query("SELECT * FROM fonts ORDER BY displayName")
    suspend fun getAll(): List<FontEntity>

    @Query("SELECT * FROM fonts WHERE id = :id")
    suspend fun getById(id: String): FontEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(font: FontEntity)

    @Query("DELETE FROM fonts WHERE id = :id")
    suspend fun deleteById(id: String)
}

@Dao
interface SyncStateDao {
    @Query("SELECT * FROM sync_state")
    suspend fun getAll(): List<SyncStateEntity>

    @Query("SELECT * FROM sync_state WHERE bookId = :bookId")
    suspend fun get(bookId: Long): SyncStateEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(state: SyncStateEntity)

    /** Marks one flag dirty, creating the row first if the book has never been synchronised. */
    @Transaction
    suspend fun mark(bookId: Long, progress: Boolean? = null, annotations: Boolean? = null) {
        val existing = get(bookId) ?: SyncStateEntity(bookId, progressDirty = false, annotationsDirty = false, syncedAt = 0)
        upsert(
            existing.copy(
                progressDirty = progress ?: existing.progressDirty,
                annotationsDirty = annotations ?: existing.annotationsDirty,
            ),
        )
    }
}
