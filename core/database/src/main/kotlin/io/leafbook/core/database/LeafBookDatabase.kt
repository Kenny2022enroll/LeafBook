package io.leafbook.core.database

import androidx.room.Database
import androidx.room.RoomDatabase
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
    version = 1,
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
    }
}
