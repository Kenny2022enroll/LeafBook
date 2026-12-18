package io.leafbook.core.database

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import io.leafbook.core.database.entity.BookEntity
import io.leafbook.core.database.entity.BookGroupRef
import io.leafbook.core.database.entity.BookmarkEntity
import io.leafbook.core.database.entity.GroupEntity
import io.leafbook.core.database.entity.HighlightEntity
import io.leafbook.core.database.entity.ProgressEntity
import io.leafbook.core.database.entity.ReadingLogEntity
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The real schema against the real SQLite that ships with Android: what Room can check at
 * compile time is the shape of the queries, not what they do.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class LeafBookDatabaseTest {
    private lateinit var database: LeafBookDatabase

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        database = Room.inMemoryDatabaseBuilder(context, LeafBookDatabase::class.java).allowMainThreadQueries().build()
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun deletingABookRemovesEverythingThatBelongedToIt() = runBlocking<Unit> {
        val bookId = database.bookDao().insert(book("三体"))
        val otherId = database.bookDao().insert(book("球状闪电"))
        val group = database.groupDao().insert(GroupEntity(name = "科幻", sortOrder = 0, createdAt = 1))
        database.progressDao().upsert(ProgressEntity(bookId, 3, 120, 0.5f, 10, false))
        database.highlightDao().insert(HighlightEntity(bookId = bookId, chapterIndex = 1, startChar = 0, endChar = 9, text = "x", note = "", color = "YELLOW", style = "BACKGROUND", createdAt = 1, updatedAt = 1))
        database.bookmarkDao().insert(BookmarkEntity(bookId = bookId, chapterIndex = 2, charOffset = 0, chapterTitle = "", excerpt = "", createdAt = 1))
        database.readingLogDao().accumulate(bookId, 100, 60000, 500)
        database.syncStateDao().mark(bookId, progress = true)
        database.groupDao().replaceBooks(group, listOf(bookId, otherId))

        database.bookDao().deleteByIds(listOf(bookId))

        assertNull(database.bookDao().getById(bookId))
        assertNull(database.progressDao().get(bookId))
        assertTrue(database.highlightDao().getForBook(bookId).isEmpty())
        assertTrue(database.bookmarkDao().getForBook(bookId).isEmpty())
        assertTrue(database.readingLogDao().getForBook(bookId).isEmpty())
        assertNull(database.syncStateDao().get(bookId))
        assertEquals(listOf(otherId), database.groupDao().getRefs().map { it.bookId })
        // The other book lost nothing.
        assertNotNull(database.bookDao().getById(otherId))
    }

    @Test
    fun deletingAGroupLeavesItsBooksAlone() = runBlocking<Unit> {
        val bookId = database.bookDao().insert(book("三体"))
        val group = database.groupDao().insert(GroupEntity(name = "科幻", sortOrder = 0, createdAt = 1))
        database.groupDao().replaceBooks(group, listOf(bookId))

        database.groupDao().delete(group)

        assertNotNull(database.bookDao().getById(bookId))
        assertTrue(database.groupDao().getRefs().isEmpty())
    }

    @Test
    fun theShelfComesWithProgressAndMostRecentlyReadFirst() = runBlocking<Unit> {
        val first = database.bookDao().insert(book("甲", lastReadAt = 100))
        val second = database.bookDao().insert(book("乙", lastReadAt = 300))
        val neverOpened = database.bookDao().insert(book("丙", lastReadAt = 0, addedAt = 900))
        database.progressDao().upsert(ProgressEntity(second, 0, 40, 0.1f, 300, false))

        val shelf = database.bookDao().observeAll().first()

        assertEquals(listOf(second, first, neverOpened), shelf.map { it.book.id })
        assertEquals(40, shelf[0].progress?.charOffset)
        assertNull(shelf[1].progress)
    }

    @Test
    fun readingTimeAddsUpPerBookAndDay() = runBlocking<Unit> {
        val bookId = database.bookDao().insert(book("三体"))

        database.readingLogDao().accumulate(bookId, 1000, 60_000, 300)
        database.readingLogDao().accumulate(bookId, 1000, 30_000, 120)
        database.readingLogDao().accumulate(bookId, 1001, 10_000, 0)

        val logs = database.readingLogDao().getForBook(bookId).sortedBy { it.dayEpoch }
        assertEquals(2, logs.size)
        assertEquals(90_000, logs[0].durationMillis)
        assertEquals(420, logs[0].charsRead)
        assertEquals(10_000, logs[1].durationMillis)
        assertEquals(listOf(1000L), database.readingLogDao().getRange(1000, 1000).map { it.dayEpoch })
    }

    @Test
    fun syncStateRemembersEveryDirtyFlag() = runBlocking<Unit> {
        val bookId = database.bookDao().insert(book("三体"))

        database.syncStateDao().mark(bookId, progress = true)
        database.syncStateDao().mark(bookId, annotations = true)

        val state = database.syncStateDao().get(bookId)
        assertTrue(state!!.progressDirty)
        assertTrue(state.annotationsDirty)
        assertEquals(0, state.syncedAt)
    }

    @Test
    fun groupMembershipIgnoresDuplicatesAndRemovesSingleBooks() = runBlocking<Unit> {
        val a = database.bookDao().insert(book("甲"))
        val b = database.bookDao().insert(book("乙"))
        val novels = database.groupDao().insert(GroupEntity(name = "小说", sortOrder = 0, createdAt = 1))
        val favourites = database.groupDao().insert(GroupEntity(name = "最爱", sortOrder = 1, createdAt = 2))

        database.groupDao().addBooks(listOf(BookGroupRef(a, novels), BookGroupRef(a, novels), BookGroupRef(b, novels), BookGroupRef(a, favourites)))
        database.groupDao().removeBooks(listOf(a, b), listOf(favourites))
        database.groupDao().removeBooks(emptyList(), listOf(novels))

        val membership = database.groupDao().getRefs().map { it.bookId to it.groupId }.toSet()
        assertEquals(setOf(a to novels, b to novels), membership)

        database.groupDao().replaceBooks(novels, listOf(a, a, b))
        assertEquals(setOf(a to novels, b to novels), database.groupDao().getRefs().map { it.bookId to it.groupId }.toSet())
    }

    @Test
    fun theNotesListCarriesTheBookTitle() = runBlocking<Unit> {
        val bookId = database.bookDao().insert(book("三体"))
        database.highlightDao().insert(
            HighlightEntity(bookId = bookId, chapterIndex = 1, startChar = 0, endChar = 9, text = "给岁月以文明", note = "", color = "YELLOW", style = "BACKGROUND", createdAt = 1, updatedAt = 5),
        )
        database.highlightDao().insert(
            HighlightEntity(bookId = bookId, chapterIndex = 2, startChar = 0, endChar = 9, text = "", note = "笔记", color = "BLUE", style = "UNDERLINE", createdAt = 1, updatedAt = 9),
        )

        val rows = database.highlightDao().observeAllWithBook().first()

        assertEquals(listOf("笔记", ""), rows.map { it.highlight.note })
        assertEquals(listOf("", "给岁月以文明"), rows.map { it.highlight.text })
        assertEquals(listOf("三体", "三体"), rows.map { it.bookTitle })
    }

    private fun book(title: String, lastReadAt: Long = 0, addedAt: Long = 1) = BookEntity(
        filePath = "/books/$title.epub",
        title = title,
        author = "刘慈欣",
        format = "EPUB",
        sizeBytes = 10,
        hash = title,
        coverPath = null,
        language = null,
        publisher = null,
        description = null,
        publishDate = null,
        isbn = null,
        subjectsJson = "[]",
        seriesName = null,
        seriesIndex = null,
        chapterCount = 3,
        totalChars = 100,
        addedAt = addedAt,
        lastReadAt = lastReadAt,
        isArchived = false,
    )
}
