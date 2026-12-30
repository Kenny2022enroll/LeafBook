package io.leafbook.core.database

import android.content.Context
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The upgrade from the version that had no archive column to the one that has it.
 *
 * The books of an older install have to survive it, and the new column has to be there with
 * the value that says: this book was never put away.
 *
 * The database of the older version is made from the schema that version exported, so that
 * the test starts from the same shape the readers of that version had.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class LeafBookMigrationTest {
    private lateinit var context: Context
    private lateinit var database: LeafBookDatabase

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        context.deleteDatabase(DATABASE_NAME)
    }

    @After
    fun tearDown() {
        if (::database.isInitialized) database.close()
        context.deleteDatabase(DATABASE_NAME)
    }

    @Test
    fun theBooksOfAnOlderInstallKeepTheirPlace() = runBlocking<Unit> {
        val legacy = legacyDatabase()
        legacy.execSQL(
            "INSERT INTO books (id, filePath, title, author, format, sizeBytes, hash, coverPath, language, " +
                "publisher, description, publishDate, isbn, subjectsJson, seriesName, seriesIndex, chapterCount, " +
                "totalChars, addedAt, lastReadAt, isArchived) VALUES " +
                "(1, '/books/abc.epub', '三体', '刘慈欣', 'EPUB', 10, 'abc', NULL, 'zh', NULL, NULL, NULL, NULL, " +
                "'[]', NULL, NULL, 10, 1000, 1, 0, 0)",
        )
        legacy.execSQL(
            "INSERT INTO books (id, filePath, title, author, format, sizeBytes, hash, coverPath, language, " +
                "publisher, description, publishDate, isbn, subjectsJson, seriesName, seriesIndex, chapterCount, " +
                "totalChars, addedAt, lastReadAt, isArchived) VALUES " +
                "(2, '/books/def.epub', '球状闪电', '刘慈欣', 'EPUB', 10, 'def', NULL, 'zh', NULL, NULL, NULL, NULL, " +
                "'[]', NULL, NULL, 10, 1000, 1, 0, 1)",
        )
        legacy.close()

        // Room checks the shape of the database when it opens it: if the migration did not
        // leave the shape the app expects, this is where it says so.
        database = Room.databaseBuilder(context, LeafBookDatabase::class.java, DATABASE_NAME)
            .addMigrations(LeafBookDatabase.MIGRATION_1_2)
            .allowMainThreadQueries()
            .build()

        val onShelf = database.bookDao().getById(1)!!
        assertEquals("三体", onShelf.title, "the book is still there")
        assertTrue(!onShelf.isArchived, "the book is on the shelf")
        assertEquals(0L, onShelf.archivedAt, "a book that was never put away has no moment")

        val inTheBox = database.bookDao().getById(2)!!
        assertTrue(inTheBox.isArchived, "the book is still in the box")
        assertTrue(inTheBox.archivedAt > 0L, "the book has a moment, so that it cannot come back")
    }

    /** The database as the previous version left it, made from the schema it exported. */
    private fun legacyDatabase(): SupportSQLiteDatabase {
        val schema = schemaFile()
        val root = Json.parseToJsonElement(schema.readText()).jsonObject
        val entities = root["database"]!!.jsonObject["entities"]!!.jsonArray
        val helper = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(DATABASE_NAME)
                .callback(object : SupportSQLiteOpenHelper.Callback(1) {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        for (entity in entities) {
                            val table = entity.jsonObject["tableName"]!!.jsonPrimitive.content
                            val sql = entity.jsonObject["createSql"]!!.jsonPrimitive.content
                            // The exported schema writes the name of the table as a placeholder,
                            // so that the same statement serves every table.
                            db.execSQL(sql.replace("\${TABLE_NAME}", table))
                            // The indices are separate statements in the exported schema.
                            val indices = entity.jsonObject["indices"]?.jsonArray ?: continue
                            for (index in indices) {
                                val indexSql = index.jsonObject["createSql"]!!.jsonPrimitive.content
                                db.execSQL(indexSql.replace("\${TABLE_NAME}", table))
                            }
                        }
                    }

                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
                })
                .build(),
        )
        return helper.writableDatabase
    }

    /** The schema of the version before this one, as that version exported it. */
    private fun schemaFile(): File {
        val candidates = listOf(
            File("schemas/io.leafbook.core.database.LeafbookDatabase/1.json"),
            File("core/database/schemas/io.leafbook.core.database.LeafbookDatabase/1.json"),
        )
        return candidates.firstOrNull { it.isFile }
            ?: error("the exported schema of the first version is missing: " + candidates.joinToString())
    }

    private companion object {
        const val DATABASE_NAME = "migration-test.db"
    }
}
