package io.leafbook.core.data

import io.leafbook.core.database.dao.BookDao
import io.leafbook.core.database.dao.BookmarkDao
import io.leafbook.core.database.dao.BookWithProgress
import io.leafbook.core.database.dao.GroupDao
import io.leafbook.core.database.dao.HighlightDao
import io.leafbook.core.database.dao.HighlightWithBook
import io.leafbook.core.database.dao.ProgressDao
import io.leafbook.core.database.dao.ReadingLogDao
import io.leafbook.core.database.dao.SyncStateDao
import io.leafbook.core.database.entity.BookEntity
import io.leafbook.core.database.entity.BookGroupRef
import io.leafbook.core.database.entity.BookmarkEntity
import io.leafbook.core.database.entity.GroupEntity
import io.leafbook.core.database.entity.HighlightEntity
import io.leafbook.core.database.entity.ProgressEntity
import io.leafbook.core.database.entity.ReadingLogEntity
import io.leafbook.core.database.entity.SyncStateEntity
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/**
 * The shelf database as plain maps, standing in for Room where no Android runtime is at hand.
 * It copies what Room is relied on for – foreign keys that cascade, flows that re-emit on every
 * write – and nothing else.
 */
class FakeDatabase {
    val books = LinkedHashMap<Long, BookEntity>()
    val progress = LinkedHashMap<Long, ProgressEntity>()
    val highlights = LinkedHashMap<Long, HighlightEntity>()
    val bookmarks = LinkedHashMap<Long, BookmarkEntity>()
    val groups = LinkedHashMap<Long, GroupEntity>()
    val refs = mutableListOf<BookGroupRef>()
    val logs = LinkedHashMap<Pair<Long, Long>, ReadingLogEntity>()
    val syncStates = LinkedHashMap<Long, SyncStateEntity>()

    private var nextId = 1L
    private val version = MutableStateFlow(0L)

    val bookDao: BookDao = FakeBookDao(this)
    val progressDao: ProgressDao = FakeProgressDao(this)
    val highlightDao: HighlightDao = FakeHighlightDao(this)
    val bookmarkDao: BookmarkDao = FakeBookmarkDao(this)
    val groupDao: GroupDao = FakeGroupDao(this)
    val readingLogDao: ReadingLogDao = FakeReadingLogDao(this)
    val syncStateDao: SyncStateDao = FakeSyncStateDao(this)

    fun changed() {
        version.value = version.value + 1
    }

    fun <T> observe(snapshot: () -> T): Flow<T> = version.map { snapshot() }.distinctUntilChanged()

    fun nextId(): Long = nextId++

    fun shelf(): List<BookWithProgress> = books.values
        .sortedWith(compareByDescending<BookEntity> { it.lastReadAt }.thenByDescending { it.addedAt })
        .map { BookWithProgress(it, progress[it.id]) }

    fun withProgress(bookId: Long): BookWithProgress? = books[bookId]?.let { BookWithProgress(it, progress[bookId]) }

    fun insertBook(book: BookEntity): Long {
        val id = if (book.id == 0L) nextId() else book.id
        books[id] = book.copy(id = id)
        changed()
        return id
    }

    fun deleteBooks(ids: Collection<Long>) {
        for (id in ids) {
            books.remove(id)
            progress.remove(id)
            highlights.values.removeAll { it.bookId == id }
            bookmarks.values.removeAll { it.bookId == id }
            refs.removeAll { it.bookId == id }
            logs.keys.removeAll { it.first == id }
            syncStates.remove(id)
        }
        changed()
    }
}

private class FakeBookDao(private val db: FakeDatabase) : BookDao {
    override fun observeAll(): Flow<List<BookWithProgress>> = db.observe { db.shelf() }
    override fun observeById(id: Long): Flow<BookWithProgress?> = db.observe { db.withProgress(id) }
    override suspend fun getWithProgressById(id: Long): BookWithProgress? = db.withProgress(id)
    override suspend fun getById(id: Long): BookEntity? = db.books[id]
    override suspend fun getByHash(hash: String): BookEntity? = db.books.values.firstOrNull { it.hash == hash }
    override suspend fun getAll(): List<BookEntity> = db.books.values.toList()
    override suspend fun insert(book: BookEntity): Long = db.insertBook(book)
    override suspend fun update(book: BookEntity) {
        db.books[book.id] = book
        db.changed()
    }

    override suspend fun touchLastRead(id: Long, time: Long) {
        db.books[id]?.let { db.books[id] = it.copy(lastReadAt = time) }
        db.changed()
    }

    override suspend fun setArchived(ids: List<Long>, archived: Boolean, archivedAt: Long) {
        ids.forEach { id -> db.books[id]?.let { db.books[id] = it.copy(isArchived = archived, archivedAt = archivedAt) } }
        db.changed()
    }

    override suspend fun deleteByIds(ids: List<Long>) = db.deleteBooks(ids)
    override fun observeCount(): Flow<Int> = db.observe { db.books.size }
}

private class FakeProgressDao(private val db: FakeDatabase) : ProgressDao {
    override fun observe(bookId: Long): Flow<ProgressEntity?> = db.observe { db.progress[bookId] }
    override suspend fun get(bookId: Long): ProgressEntity? = db.progress[bookId]
    override suspend fun getAll(): List<ProgressEntity> = db.progress.values.toList()
    override suspend fun upsert(progress: ProgressEntity) {
        db.progress[progress.bookId] = progress
        db.changed()
    }

    override suspend fun deleteForBooks(bookIds: List<Long>) {
        bookIds.forEach { db.progress.remove(it) }
        db.changed()
    }
}

private class FakeHighlightDao(private val db: FakeDatabase) : HighlightDao {
    private fun forBook(bookId: Long) = db.highlights.values.filter { it.bookId == bookId }.sortedWith(compareBy({ it.chapterIndex }, { it.startChar }))

    override fun observeForBook(bookId: Long): Flow<List<HighlightEntity>> = db.observe { forBook(bookId) }
    override suspend fun getForBook(bookId: Long): List<HighlightEntity> = forBook(bookId)
    override suspend fun getById(id: Long): HighlightEntity? = db.highlights[id]
    override suspend fun getAll(): List<HighlightEntity> = db.highlights.values.toList()
    override fun observeAllWithBook(): Flow<List<HighlightWithBook>> = db.observe {
        db.highlights.values.sortedByDescending { it.updatedAt }.map { HighlightWithBook(it, db.books[it.bookId]?.title.orEmpty()) }
    }

    override suspend fun insert(highlight: HighlightEntity): Long {
        val id = if (highlight.id == 0L) db.nextId() else highlight.id
        db.highlights[id] = highlight.copy(id = id)
        db.changed()
        return id
    }

    override suspend fun update(highlight: HighlightEntity) {
        db.highlights[highlight.id] = highlight
        db.changed()
    }

    override suspend fun deleteByIds(ids: List<Long>) {
        ids.forEach { db.highlights.remove(it) }
        db.changed()
    }
}

private class FakeBookmarkDao(private val db: FakeDatabase) : BookmarkDao {
    private fun forBook(bookId: Long) = db.bookmarks.values.filter { it.bookId == bookId }.sortedWith(compareBy({ it.chapterIndex }, { it.charOffset }))

    override fun observeForBook(bookId: Long): Flow<List<BookmarkEntity>> = db.observe { forBook(bookId) }
    override suspend fun getForBook(bookId: Long): List<BookmarkEntity> = forBook(bookId)
    override suspend fun getById(id: Long): BookmarkEntity? = db.bookmarks[id]

    override suspend fun insert(bookmark: BookmarkEntity): Long {
        val id = if (bookmark.id == 0L) db.nextId() else bookmark.id
        db.bookmarks[id] = bookmark.copy(id = id)
        db.changed()
        return id
    }

    override suspend fun deleteById(id: Long) {
        db.bookmarks.remove(id)
        db.changed()
    }
}

private class FakeGroupDao(private val db: FakeDatabase) : GroupDao {
    private val ordered: List<GroupEntity> get() = db.groups.values.sortedWith(compareBy({ it.sortOrder }, { it.id }))

    override fun observeAll(): Flow<List<GroupEntity>> = db.observe { ordered }
    override fun observeRefs(): Flow<List<BookGroupRef>> = db.observe { db.refs.toList() }
    override suspend fun getAll(): List<GroupEntity> = ordered
    override suspend fun getById(id: Long): GroupEntity? = db.groups[id]
    override suspend fun getRefs(): List<BookGroupRef> = db.refs.toList()

    override suspend fun insert(group: GroupEntity): Long {
        val id = if (group.id == 0L) db.nextId() else group.id
        db.groups[id] = group.copy(id = id)
        db.changed()
        return id
    }

    override suspend fun update(group: GroupEntity) {
        db.groups[group.id] = group
        db.changed()
    }

    override suspend fun delete(groupId: Long) {
        db.groups.remove(groupId)
        db.refs.removeAll { it.groupId == groupId }
        db.changed()
    }

    override suspend fun addBooks(refs: List<BookGroupRef>) {
        refs.forEach { if (it !in db.refs) db.refs.add(it) }
        db.changed()
    }

    override suspend fun removeBooks(bookIds: List<Long>, groupIds: List<Long>) {
        db.refs.removeAll { it.bookId in bookIds && it.groupId in groupIds }
        db.changed()
    }

    override suspend fun clearBooks(groupId: Long) {
        db.refs.removeAll { it.groupId == groupId }
        db.changed()
    }
}

private class FakeReadingLogDao(private val db: FakeDatabase) : ReadingLogDao {
    override fun observeRange(fromDay: Long, toDay: Long): Flow<List<ReadingLogEntity>> = db.observe { inRange(fromDay, toDay) }
    override suspend fun getRange(fromDay: Long, toDay: Long): List<ReadingLogEntity> = inRange(fromDay, toDay)
    override suspend fun getForBook(bookId: Long): List<ReadingLogEntity> = db.logs.values.filter { it.bookId == bookId }

    private fun inRange(fromDay: Long, toDay: Long): List<ReadingLogEntity> =
        db.logs.values.filter { it.dayEpoch in fromDay..toDay }.sortedWith(compareBy({ it.dayEpoch }, { it.bookId }))

    override suspend fun insertIgnore(log: ReadingLogEntity) {
        db.logs.putIfAbsent(log.bookId to log.dayEpoch, log)
        db.changed()
    }

    override suspend fun addToExisting(bookId: Long, dayEpoch: Long, deltaMillis: Long, deltaChars: Long): Int {
        val key = bookId to dayEpoch
        val existing = db.logs[key] ?: return 0
        db.logs[key] = existing.copy(
            durationMillis = existing.durationMillis + deltaMillis,
            charsRead = existing.charsRead + deltaChars,
        )
        db.changed()
        return 1
    }
}

private class FakeSyncStateDao(private val db: FakeDatabase) : SyncStateDao {
    override suspend fun getAll(): List<SyncStateEntity> = db.syncStates.values.toList()
    override suspend fun get(bookId: Long): SyncStateEntity? = db.syncStates[bookId]
    override suspend fun upsert(state: SyncStateEntity) {
        db.syncStates[state.bookId] = state
        db.changed()
    }
}
