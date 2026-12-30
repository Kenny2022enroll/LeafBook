package io.leafbook.core.data

import io.leafbook.core.common.time.AppClock
import io.leafbook.core.common.time.SystemAppClock
import io.leafbook.core.database.dao.BookDao
import io.leafbook.core.database.dao.GroupDao
import io.leafbook.core.database.dao.ProgressDao
import io.leafbook.core.database.dao.BookWithProgress
import io.leafbook.core.database.entity.BookGroupRef
import io.leafbook.core.database.mapper.toDomain
import io.leafbook.core.database.mapper.toEntity
import io.leafbook.core.files.BookStorage
import io.leafbook.core.model.Book
import io.leafbook.core.model.BookGroup
import io.leafbook.core.model.ShelfEntry
import io.leafbook.core.model.ShelfOrder
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/** The bookshelf: what is on it, how files get there, groups, and what happens when a book is removed. */
class BookRepository(
    private val bookDao: BookDao,
    private val progressDao: ProgressDao,
    private val groupDao: GroupDao,
    private val importer: BookImporter,
    private val storage: BookStorage,
    private val clock: AppClock = SystemAppClock,
) {
    /** Books that are on the shelf (not archived), most recently read first. Sort with [ShelfOrder]. */
    fun observeShelf(): Flow<List<ShelfEntry>> =
        bookDao.observeAll().map { rows -> rows.filterNot { it.book.isArchived }.map { it.toShelfEntry() } }

    /** Books put away by the user but kept. */
    fun observeArchived(): Flow<List<ShelfEntry>> =
        bookDao.observeAll().map { rows -> rows.filter { it.book.isArchived }.map { it.toShelfEntry() } }

    fun observeBook(bookId: Long): Flow<Book?> = bookDao.observeById(bookId).map { it?.book?.toDomain() }

    fun observeCount(): Flow<Int> = bookDao.observeCount()

    suspend fun getBook(bookId: Long): Book? = bookDao.getById(bookId)?.toDomain()

    suspend fun getBookByHash(hash: String): Book? = bookDao.getByHash(hash)?.toDomain()

    suspend fun getAll(): List<Book> = bookDao.getAll().map { it.toDomain() }

    suspend fun import(source: ImportSource): ImportResult = importer.import(source)

    fun importAll(sources: Collection<ImportSource>): Flow<ImportBatchProgress> = importer.importAll(sources)

    /**
     * Removes books from the shelf together with their files, covers, marks and reading history.
     * Rows go first (they cascade); then the files. A crash in between leaves an orphan file,
     * which [tidy] removes – never a shelf entry whose book is gone.
     */
    suspend fun delete(books: Collection<Book>) {
        if (books.isEmpty()) return
        bookDao.deleteByIds(books.map { it.id })
        books.forEach(storage::deleteBookFiles)
    }

    /**
     * Puts books away in the box at the end of the shelf, or takes them out of it.
     *
     * The moment of the change is written down: the archive is a thing about the book that
     * both devices share, and the newer of the two moments is the one that is right.
     */
    suspend fun setArchived(bookIds: Collection<Long>, archived: Boolean) {
        if (bookIds.isNotEmpty()) bookDao.setArchived(bookIds.toList(), archived, clock.now())
    }

    /** Saves edits to title and author; everything else stays as it was stored at import. */
    suspend fun update(book: Book) {
        val stored = bookDao.getById(book.id) ?: return
        bookDao.update(stored.copy(title = book.title.trim(), author = book.author.trim()))
    }

    // ---- groups ------------------------------------------------------------------------------------------

    fun observeGroups(): Flow<List<BookGroup>> = groupDao.observeAll().map { rows -> rows.map { it.toDomain() } }

    fun observeMembership(): Flow<List<Pair<Long, Long>>> =
        groupDao.observeRefs().map { refs -> refs.map { it.bookId to it.groupId } }

    suspend fun getMembership(): List<Pair<Long, Long>> = groupDao.getRefs().map { it.bookId to it.groupId }

    suspend fun createGroup(name: String): Long {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return -1
        return groupDao.insert(BookGroup(id = 0, name = trimmed, createdAt = clock.now()).toEntity())
    }

    /** Returns false when there is no group with that id or the new name is blank. */
    suspend fun renameGroup(groupId: Long, name: String): Boolean {
        val trimmed = name.trim()
        val group = groupDao.getById(groupId) ?: return false
        if (trimmed.isEmpty()) return false
        groupDao.update(group.copy(name = trimmed))
        return true
    }

    suspend fun deleteGroup(groupId: Long) = groupDao.delete(groupId)

    /** Makes [bookIds] exactly the membership of [groupId]. */
    suspend fun setGroupBooks(groupId: Long, bookIds: Collection<Long>) = groupDao.replaceBooks(groupId, bookIds.toList())

    suspend fun addToGroups(bookIds: Collection<Long>, groupIds: Collection<Long>) {
        if (bookIds.isEmpty() || groupIds.isEmpty()) return
        groupDao.addBooks(bookIds.flatMap { bookId -> groupIds.map { groupId -> BookGroupRef(bookId = bookId, groupId = groupId) } })
    }

    suspend fun removeFromGroups(bookIds: Collection<Long>, groupIds: Collection<Long>) {
        if (bookIds.isEmpty() || groupIds.isEmpty()) return
        groupDao.removeBooks(bookIds.toList(), groupIds.toList())
    }

    /**
     * Housekeeping for app start: throws away what interrupted imports and deletions left behind.
     * Returns the number of files removed.
     */
    suspend fun tidy(): Int {
        storage.clearTemp()
        return storage.sweep(bookDao.getAll().mapTo(HashSet()) { it.hash })
    }

    private fun BookWithProgress.toShelfEntry() = ShelfEntry(book.toDomain(), progress?.toDomain())
}
