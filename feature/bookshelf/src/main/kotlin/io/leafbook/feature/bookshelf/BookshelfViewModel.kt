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
import io.leafbook.core.data.ShelfGroups
import io.leafbook.core.data.ShelfOrder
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
    /** Days in a row the reader has read for; it is written on the ledger at the end of the shelf. */
    val streak: Int = 0,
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
        graph.stats.observeOverview(),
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
        val streak = (values[9] as io.leafbook.core.data.ReadingOverview).currentStreak

        val inGroup = ShelfOrder.filter(shelf, settings.selectedGroupId, membership)
        val searched = if (search.isBlank()) {
            inGroup
        } else {
            inGroup.filter { entry ->
                entry.book.title.contains(search, ignoreCase = true) ||
                    entry.book.author.contains(search, ignoreCase = true)
            }
        }
        BookshelfUiState(
            books = ShelfOrder.sort(searched, settings.sort),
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
            streak = streak,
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
     * Opens a book from the archive dialog; when the reader is selecting, a tap marks it instead
     * so the dialog's "take back" action can reach the archived copy.
     */
    fun openArchived(entry: ShelfEntry) {
        if (state.value.selecting) toggleSelection(entry.book.id) else open(entry)
    }

    fun selectAll() {
        selection.value = state.value.books.mapTo(HashSet()) { it.book.id }
    }

    fun clearSelection() {
        selection.value = emptySet()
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

    fun archiveSelected(archived: Boolean) {
        val ids = selection.value.toList()
        if (ids.isEmpty()) return
        viewModelScope.launch {
            graph.books.setArchived(ids, archived)
            selection.value = emptySet()
            events.send(BookshelfEvent.Message(if (archived) "已放进归档" else "已从归档取回"))
        }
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

    fun setSortField(sort: BookSort) {
        viewModelScope.launch { graph.settings.updateSettings { it.copy(sort = sort) } }
    }

    fun toggleSortDirection() {
        viewModelScope.launch {
            graph.settings.updateSettings { settings -> settings.copy(sort = settings.sort.copy(ascending = !settings.sort.ascending)) }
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
