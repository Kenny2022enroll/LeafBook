package io.leafbook.feature.bookshelf

import android.content.ContentResolver
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import io.leafbook.core.common.log.AppLog
import io.leafbook.core.data.AppGraph
import io.leafbook.core.data.ImportBatchProgress
import io.leafbook.core.data.ImportResult
import io.leafbook.core.model.ShelfGroups
import io.leafbook.core.model.ShelfOrder
import io.leafbook.core.data.UriImportSource
import io.leafbook.core.data.describe
import io.leafbook.core.model.BookGroup
import io.leafbook.core.model.BookSort
import io.leafbook.core.model.ShelfEntry
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

sealed interface BookshelfEvent {
    data class OpenBook(val bookId: Long) : BookshelfEvent
    data class Message(val text: String) : BookshelfEvent
}

/** Everything the shelf shows. */
data class BookshelfUiState(
    val books: List<ShelfEntry> = emptyList(),
    val groups: List<BookGroup> = emptyList(),
    val selectedGroup: Long = ShelfGroups.ALL,
    val query: String = "",
    val sort: BookSort = BookSort(),
    val columns: Int = 3,
    /** Whether the shelf is deciding the number of books to a row for itself. */
    val autoColumns: Boolean = true,
    val selection: Set<Long> = emptySet(),
    val importing: ImportBatchProgress? = null,
    val loading: Boolean = true,
    val archived: List<ShelfEntry> = emptyList(),
    /** The order the reader has arranged the shelf in by hand; empty while it is sorted. */
    val manualOrder: List<Long> = emptyList(),
) {
    val selecting: Boolean get() = selection.isNotEmpty()

    val selectedBooks: List<ShelfEntry> get() = books.filter { it.book.id in selection }
}

/**
 * The shelf's state holder: the books on it, the groups they are sorted into, and importing.
 *
 * The list is the database's flow narrowed by the chosen group and the search box; every change
 * to a book, a group or a setting shows up without anyone asking for a refresh.
 */
class BookshelfViewModel(
    private val graph: AppGraph,
    private val resolver: ContentResolver,
) : ViewModel() {
    private val query = MutableStateFlow("")
    private val selection = MutableStateFlow<Set<Long>>(emptySet())
    private val importing = MutableStateFlow<ImportBatchProgress?>(null)
    private val loading = MutableStateFlow(true)

    private val events = Channel<BookshelfEvent>(Channel.BUFFERED)
    val eventFlow = events.receiveAsFlow()

    /**
     * Starts getting a book ready before the reader opens it.
     *
     * The book is parsed in the background while the finger is still on its cover, so that
     * opening it is a matter of picking it up rather than of waiting for its file to be read.
     */
    fun prewarm(bookId: Long) {
        graph.reader.prewarm(bookId)
    }

    val state: StateFlow<BookshelfUiState> = combine(
        graph.books.observeShelf(),
        graph.books.observeGroups(),
        graph.books.observeMembership(),
        graph.settings.settings,
        query,
        selection,
        importing,
        loading,
        graph.books.observeArchived(),
    ) { values ->
        @Suppress("UNCHECKED_CAST")
        val shelf = values[0] as List<ShelfEntry>
        @Suppress("UNCHECKED_CAST")
        val groups = values[1] as List<BookGroup>
        @Suppress("UNCHECKED_CAST")
        val membership = values[2] as List<Pair<Long, Long>>
        val settings = values[3] as io.leafbook.core.model.AppSettings
        val search = values[4] as String
        @Suppress("UNCHECKED_CAST")
        val selected = values[5] as Set<Long>
        val progress = values[6] as ImportBatchProgress?
        val isLoading = values[7] as Boolean
        @Suppress("UNCHECKED_CAST")
        val archived = values[8] as List<ShelfEntry>

        val inGroup = ShelfOrder.filter(shelf, settings.selectedGroupId, membership)
        val searched = if (search.isBlank()) {
            inGroup
        } else {
            inGroup.filter { entry ->
                entry.book.title.contains(search, ignoreCase = true) ||
                    entry.book.author.contains(search, ignoreCase = true)
            }
        }
        val sorted = ShelfOrder.sort(searched, settings.sort)
        BookshelfUiState(
            books = ShelfOrder.applyManual(sorted, settings.shelfOrder),
            groups = groups,
            selectedGroup = settings.selectedGroupId,
            query = search,
            sort = settings.sort,
            columns = settings.gridColumns.coerceIn(2, 8),
            autoColumns = settings.shelfAutoColumns,
            selection = selected,
            importing = progress,
            loading = isLoading,
            archived = archived.sortedBy { it.book.title },
            manualOrder = settings.shelfOrder,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), BookshelfUiState())

    init {
        viewModelScope.launch {
            // Interrupted imports and deletions leave files behind; on start is a good time to clear them.
            runCatching { graph.books.tidy() }.onFailure { AppLog.w(TAG, "Tidy failed", it) }
            loading.value = false
        }
    }

    fun import(uris: List<Uri>) {
        if (uris.isEmpty() || importing.value != null) return
        viewModelScope.launch {
            val sources = uris.map { UriImportSource(resolver, it) }
            try {
                graph.books.importAll(sources).collect { progress ->
                    importing.value = progress
                }
                val finished = importing.value
                if (finished != null) {
                    events.send(BookshelfEvent.Message(summary(finished)))
                    // A single file opens straight away; a batch stays on the shelf.
                    if (finished.total == 1 && finished.imported == 1) {
                        val book = when (val result = finished.latest) {
                            is ImportResult.Imported -> result.book
                            is ImportResult.Duplicate -> result.book
                            else -> null
                        }
                        if (book != null) events.send(BookshelfEvent.OpenBook(book.id))
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                AppLog.w(TAG, "Import failed", e)
                events.send(BookshelfEvent.Message("导入没能完成"))
            } finally {
                importing.value = null
            }
        }
    }

    private fun summary(progress: ImportBatchProgress): String {
        val parts = buildList {
            if (progress.imported > 0) add("导入 ${progress.imported} 本")
            if (progress.duplicates > 0) add("${progress.duplicates} 本已在书架上")
            if (progress.failed > 0) {
                add("${progress.failed} 个文件无法打开：" + progress.failures.joinToString("；") { it.problem.describe() })
            }
        }
        return parts.joinToString("，").ifEmpty { "没有导入任何书" }
    }

    fun setQuery(text: String) {
        query.value = text
    }

    fun open(entry: ShelfEntry) {
        if (state.value.selecting) {
            toggleSelection(entry.book.id)
        } else {
            viewModelScope.launch { events.send(BookshelfEvent.OpenBook(entry.book.id)) }
        }
    }

    fun toggleSelection(bookId: Long) {
        selection.value = selection.value.let { if (bookId in it) it - bookId else it + bookId }
    }

    /**
     * Opens a book that is in the archive: it is read where it lies, and stays in the box.
     */
    fun openArchived(entry: ShelfEntry) {
        viewModelScope.launch { events.send(BookshelfEvent.OpenBook(entry.book.id)) }
    }

    fun selectAll() {
        selection.value = state.value.books.mapTo(HashSet()) { it.book.id }
    }

    fun clearSelection() {
        selection.value = emptySet()
    }

    /**
     * Puts one book away in the archive.
     *
     * This is the box at the end of the shelf's way: the book is carried to the box and put
     * down in it, without the shelf going into the mode where many books are chosen.
     */
    fun archiveBook(bookId: Long) {
        viewModelScope.launch {
            val book = graph.books.getBook(bookId) ?: return@launch
            graph.books.setArchived(listOf(bookId), true)
            events.send(BookshelfEvent.Message("《${book.title}》已放进归档"))
        }
    }

    fun deleteSelected() {
        val books = state.value.selectedBooks.map { it.book }
        if (books.isEmpty()) return
        viewModelScope.launch {
            graph.books.delete(books)
            selection.value = emptySet()
            events.send(BookshelfEvent.Message(if (books.size == 1) "已删除《${books.first().title}》" else "已删除 ${books.size} 本书"))
        }
    }

    /**
     * Takes books out of the archive and back onto the shelf.
     *
     * The archive is a box on the shelf: a book goes in when it is put down in it, and comes
     * back out when it is taken out of it again.
     */
    fun restoreArchived(bookIds: List<Long>) {
        if (bookIds.isEmpty()) return
        viewModelScope.launch {
            val books = graph.books.observeArchived().first().filter { it.book.id in bookIds }
            graph.books.setArchived(bookIds, false)
            events.send(
                BookshelfEvent.Message(
                    if (books.size == 1) "《${books.first().book.title}》已取回归架"
                    else "已取回 ${books.size} 本书",
                ),
            )
        }
    }

    /**
     * Adds books to the ones already chosen.
     *
     * A book that is held down gathers the books the other finger touches, so that a shelf
     * can be tidied up with both hands.
     */
    fun addToSelection(bookIds: Collection<Long>) {
        if (bookIds.isEmpty()) return
        selection.value = selection.value + bookIds
    }

    fun addSelectedToGroup(groupId: Long) {
        val ids = selection.value.toList()
        if (ids.isEmpty()) return
        viewModelScope.launch {
            graph.books.addToGroups(ids, listOf(groupId))
            selection.value = emptySet()
            events.send(BookshelfEvent.Message("已加入分组"))
        }
    }

    fun createGroup(name: String, addSelection: Boolean = true) {
        viewModelScope.launch {
            val id = graph.books.createGroup(name)
            if (id > 0 && addSelection && selection.value.isNotEmpty()) graph.books.addToGroups(selection.value.toList(), listOf(id))
            selection.value = emptySet()
            events.send(BookshelfEvent.Message("已创建分组「${name.trim()}」"))
        }
    }

    fun renameGroup(group: BookGroup, name: String) {
        viewModelScope.launch {
            graph.books.renameGroup(group.id, name)
        }
    }

    fun deleteGroup(group: BookGroup) {
        viewModelScope.launch {
            graph.books.deleteGroup(group.id)
            if (state.value.selectedGroup == group.id) selectGroup(ShelfGroups.ALL)
        }
    }

    fun selectGroup(groupId: Long) {
        viewModelScope.launch { graph.settings.updateSettings { it.copy(selectedGroupId = groupId) } }
    }

    /**
     * Sorts the shelf by a field, and lets go of the order the reader made by hand.
     *
     * The two cannot both stand: the shelf is either sorted or arranged, and choosing a
     * sorting is the way back to the sorted shelf.
     */
    fun setSortField(sort: BookSort) {
        viewModelScope.launch { graph.settings.updateSettings { it.copy(sort = sort, shelfOrder = emptyList()) } }
    }

    fun toggleSortDirection() {
        viewModelScope.launch {
            graph.settings.updateSettings { settings ->
                settings.copy(sort = settings.sort.copy(ascending = !settings.sort.ascending), shelfOrder = emptyList())
            }
        }
    }

    /**
     * Puts a book down in a new place on the shelf.
     *
     * The order the reader has made by hand is kept until a sorting is chosen again; the
     * books that are not on show keep the places they had.
     */
    fun reorder(bookId: Long, dropIndex: Int) {
        viewModelScope.launch {
            val settings = graph.settings.settings.first()
            val shelf = graph.books.observeShelf().first()
            val visible = state.value.books.map { it.book.id }
            if (bookId !in visible) return@launch
            val base = if (settings.shelfOrder.isNotEmpty()) {
                settings.shelfOrder
            } else {
                ShelfOrder.sort(shelf, settings.sort).map { it.book.id }
            }
            val placed = ShelfOrder.placeBook(base, visible, bookId, dropIndex)
            // The books that are no longer on the shelf are let go of.
            val onShelf = shelf.mapTo(HashSet()) { it.book.id }
            graph.settings.updateSettings { it.copy(shelfOrder = placed.filter { id -> id in onShelf }) }
        }
    }

    class Factory(
        private val graph: AppGraph,
        private val resolver: ContentResolver,
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T = BookshelfViewModel(graph, resolver) as T
    }

    private companion object {
        const val TAG = "BookshelfViewModel"
    }
}
