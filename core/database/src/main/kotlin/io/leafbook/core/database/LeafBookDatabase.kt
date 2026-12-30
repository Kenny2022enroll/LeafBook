package io.leafbook.core.database

import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import io.leafbook.core.database.dao.BookmarkDao
import io.leafbook.core.database.dao.BookDao
import io.leafbook.core.database.dao.FontDao
import io.leafbook.core.database.dao.GroupDao
import io.leafbook.core.database.dao.HighlightDao
import io.leafbook.core.database.dao.ProgressDao
import io.leafbook.core.database.dao.ReadingLogDao
import io.leafbook.core.database.dao.SyncStateDao
import io.leafbook.core.database.entity.BookEntity
import io.leafbook.core.database.entity.BookGroupRef
import io.leafbook.core.database.entity.BookmarkEntity
import io.leafbook.core.database.entity.FontEntity
import io.leafbook.core.database.entity.GroupEntity
import io.leafbook.core.database.entity.HighlightEntity
import io.leafbook.core.database.entity.ProgressEntity
import io.leafbook.core.database.entity.ReadingLogEntity
import io.leafbook.core.database.entity.SyncStateEntity

/**
 * Local store. Every write goes through a DAO; repositories own the transactional logic.
 * Schemas are exported to `core/database/schemas` so that future migrations can be tested.
 */
@Database(
    entities = [
        BookEntity::class,
        ProgressEntity::class,
        HighlightEntity::class,
        BookmarkEntity::class,
        GroupEntity::class,
        BookGroupRef::class,
        ReadingLogEntity::class,
        FontEntity::class,
        SyncStateEntity::class,
    ],
    version = 2,
    exportSchema = true,
)
abstract class LeafBookDatabase : RoomDatabase() {
    abstract fun bookDao(): BookDao
    abstract fun progressDao(): ProgressDao
    abstract fun highlightDao(): HighlightDao
    abstract fun bookmarkDao(): BookmarkDao
    abstract fun groupDao(): GroupDao
    abstract fun readingLogDao(): ReadingLogDao
    abstract fun fontDao(): FontDao
    abstract fun syncStateDao(): SyncStateDao

    companion object {
        const val NAME = "leafbook.db"

        /**
         * The archive became a thing about the book that both devices share.
         *
         * The column remembers when a book was put away or taken out, so that two devices
         * can settle on the newer of the two. Zero for the books that were never put away.
         */
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE books ADD COLUMN archivedAt INTEGER NOT NULL DEFAULT 0")
                // The books that were already in the box get the moment of the upgrade. The
                // column has no other moment to give them, and a book that was put away must
                // not come back just because the other device has never heard of it.
                db.execSQL("UPDATE books SET archivedAt = ${System.currentTimeMillis()} WHERE isArchived = 1")
            }
        }
    }
}
