package io.leafbook.core.data

import android.content.Context
import androidx.room.Room
import io.leafbook.core.common.time.SystemAppClock
import io.leafbook.core.database.LeafBookDatabase
import io.leafbook.core.datastore.EntitlementGate
import io.leafbook.core.datastore.SettingsStore
import io.leafbook.core.datastore.SettingsStoreFactory
import io.leafbook.core.files.BookStorage
import io.leafbook.core.model.ProFeature
import io.leafbook.core.web.WebReaderController
import java.io.File

/**
 * Everything the app is made of, wired together once per process.
 *
 * There is no service locator or DI framework: the graph is one object with `val`s, built in
 * [create], that features receive through their constructors. That keeps it greppable, and it
 * means a test can build any piece by hand with fakes in place of the database.
 */
class AppGraph internal constructor(
    val context: Context,
    val storage: BookStorage,
    val database: LeafBookDatabase,
    val settings: SettingsStore,
    val entitlements: EntitlementGate,
    val books: BookRepository,
    val reader: ReaderRepository,
    val annotations: AnnotationRepository,
    val stats: ReadingStatsRepository,
    val sync: SyncRepository,
    val ai: AiRepository,
    /** The web reader this phone serves to the other devices in the network. */
    val web: WebReaderController,
) {
    companion object {
        /**
         * @param debug lets a database from an older development build be thrown away instead of
         * crashing, as it would in a release where a missing migration is a bug that must be seen.
         */
        fun create(
            context: Context,
            freeFeatures: Set<ProFeature> = Edition.freeFeatures,
            debug: Boolean = false,
        ): AppGraph {
            val app = context.applicationContext
            val storage = BookStorage(app.filesDir)
            storage.prepare()

            val builder = Room.databaseBuilder(app, LeafBookDatabase::class.java, LeafBookDatabase.NAME)
                .addMigrations(LeafBookDatabase.MIGRATION_1_2)
            if (debug) builder.fallbackToDestructiveMigration(dropAllTables = true)
            val database = builder.build()

            val settings = SettingsStoreFactory.create(app)
            val clock = SystemAppClock

            val bookDao = database.bookDao()
            val importer = BookImporter(storage, bookDao, clock = clock)
            val books = BookRepository(bookDao, database.progressDao(), database.groupDao(), importer, storage, clock)
            // The books that have been parsed already; one is enough to let the next book open
            // without waiting for its file to be read.
            val prewarmer = BookPrewarmer()
            val reader = ReaderRepository(
                bookDao = bookDao,
                progressDao = database.progressDao(),
                readingLogDao = database.readingLogDao(),
                syncStateDao = database.syncStateDao(),
                storage = storage,
                clock = clock,
                prewarmer = prewarmer,
            )
            val annotations = AnnotationRepository(database.highlightDao(), database.bookmarkDao(), database.syncStateDao(), clock)

            return AppGraph(
                context = app,
                storage = storage,
                database = database,
                settings = settings,
                entitlements = EntitlementGate(settings.entitlement, freeFeatures, clock),
                books = books,
                reader = reader,
                annotations = annotations,
                stats = ReadingStatsRepository(database.readingLogDao(), clock),
                sync = SyncRepository(
                    settings = settings,
                    bookDao = bookDao,
                    progressDao = database.progressDao(),
                    highlightDao = database.highlightDao(),
                    bookmarkDao = database.bookmarkDao(),
                    syncStateDao = database.syncStateDao(),
                    storage = storage,
                    cacheFile = File(app.filesDir, "sync_cache.json"),
                    clock = clock,
                ),
                ai = AiRepository(settings),
                // The web reader is the phone's own shelf, read over the network.
                web = WebReaderController(app, PhoneBookSource(books, reader, annotations, storage)),
            )
        }
    }
}
