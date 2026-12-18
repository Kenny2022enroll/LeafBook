package io.leafbook.feature.reader

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import io.leafbook.core.common.log.AppLog
import io.leafbook.core.data.AppGraph
import io.leafbook.core.data.AiPrompts
import io.leafbook.core.data.AnnotationRepository
import io.leafbook.core.data.OpenBookResult
import io.leafbook.core.data.ReaderRepository
import io.leafbook.core.data.ReaderSession
import io.leafbook.core.datastore.SettingsStore
import io.leafbook.core.model.Book
import io.leafbook.core.model.Bookmark
import io.leafbook.core.model.Chapter
import io.leafbook.core.model.Highlight
import io.leafbook.core.model.HighlightColor
import io.leafbook.core.model.HighlightStyle
import io.leafbook.core.model.ReaderConfig
import io.leafbook.core.model.ReaderTheme
import io.leafbook.core.model.ReaderThemes
import io.leafbook.core.model.SearchResult
import io.leafbook.core.model.TextSpan
import io.leafbook.core.model.TocEntry
import io.leafbook.core.model.TtsConfig
import io.leafbook.core.parser.CURRENT_CHAPTER
import io.leafbook.core.parser.DocumentSearch
import io.leafbook.core.parser.LinkTarget
import io.leafbook.core.ui.theme.ReaderPalette
import io.leafbook.core.ui.theme.toPalette
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** One-off things the screen has to do: show a message, open a browser, copy text. */
sealed interface ReaderEvent {
    data class Message(val text: String) : ReaderEvent
    data class OpenUrl(val url: String) : ReaderEvent
    data class Copy(val text: String) : ReaderEvent
    data class Share(val text: String) : ReaderEvent
}

/** What the assistant is asked to do with the selected passage. */
enum class AiAction { SUMMARIZE, EXPLAIN, TRANSLATE }

data class AiRequest(val action: AiAction, val text: String, val language: String = "")

/** Everything the reading screen draws. */
data class ReaderUiState(
    val loading: Boolean = true,
    val book: Book? = null,
    val failure: String? = null,
    val chapterIndex: Int = 0,
    val chapterCount: Int = 0,
    val chapterTitle: String = "",
    val chapter: Chapter? = null,
    val chapterTitles: List<String> = emptyList(),
    val toc: List<TocEntry> = emptyList(),
    val progress: Float = 0f,
    val config: ReaderConfig = ReaderConfig(),
    val palette: ReaderPalette = ReaderThemes.builtIns.first().toPalette(),
    /** The marks of the chapter on screen; these are the ones the page draws. */
    val highlights: List<Highlight> = emptyList(),
    /** Every mark in the book, for the notes list: it reaches the chapters not on screen. */
    val allHighlights: List<Highlight> = emptyList(),
    val bookmarks: List<Bookmark> = emptyList(),
    val currentBookmark: Bookmark? = null,
    val showBars: Boolean = true,
    val showSettings: Boolean = false,
    val showToc: Boolean = false,
    val showSearch: Boolean = false,
    val showNotes: Boolean = false,
    val footnote: String? = null,
    /** A highlight whose note the user is writing right now. */
    val noteTarget: Highlight? = null,
    val searchQuery: String = "",
    val searchResults: List<SearchResult> = emptyList(),
    val searching: Boolean = false,
    val searchProgress: Float = 0f,
    /** Set when a chapter is opened at a particular offset, e.g. from search or the table of contents. */
    val jumpToOffset: Int? = null,
    /** The kind of move that brought the reader here; it decides how the page arrives. */
    val move: ReaderMove = ReaderMove.PAGE,
    val finished: Boolean = false,
    val ttsConfig: TtsConfig = TtsConfig(),
    val ttsPlaying: Boolean = false,
    /** The sentence being read out, for the bar that shows what is being spoken. */
    val ttsText: String = "",
    /** Where the voice is now, so the page can follow it. */
    val ttsOffset: Int? = null,
    val showAi: Boolean = false,
    val aiText: String = "",
    val aiAction: AiAction? = null,
    val aiAnswer: String = "",
    val aiLoading: Boolean = false,
    val aiError: String? = null,
    /** Set when the settings say to ask before sending text; the screen shows a confirmation. */
    val aiPendingConfirm: AiRequest? = null,
    val aiConfirmHost: String = "",
) {
    val hasNextChapter: Boolean get() = chapterIndex + 1 < chapterCount
    val hasPreviousChapter: Boolean get() = chapterIndex > 0
}

/**
 * The reading screen's state holder.
 *
 * It owns the open book for as long as the screen lives, and keeps the document, the measured
 * positions and the annotations in one place. Page numbers are not kept here: the same text forms
 * different pages on a different screen, so everything is expressed in chapter character offsets.
 */
class ReaderViewModel(
    private val reader: ReaderRepository,
    private val annotations: AnnotationRepository,
    private val settings: SettingsStore,
    private val ai: io.leafbook.core.data.AiRepository,
    private val bookId: Long,
) : ViewModel() {
    private val _state = MutableStateFlow(ReaderUiState())
    val state: StateFlow<ReaderUiState> = _state.asStateFlow()

    private val events = Channel<ReaderEvent>(Channel.BUFFERED)
    val eventFlow = events.receiveAsFlow()

    /** Volume keys ask the page view to turn; the view answers by drawing the next page. */
    private val pageTurns = MutableSharedFlow<Boolean>(extraBufferCapacity = 4)
    val pageTurnRequests: SharedFlow<Boolean> = pageTurns.asSharedFlow()

    private var session: ReaderSession? = null
    private var searchJob: Job? = null
    private var aiJob: Job? = null

    /** Writing continues after the screen has gone, so this scope is not the view model's. */
    private val closing = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    init {
        viewModelScope.launch {
            settings.readerConfig.collect { config ->
                _state.update { it.copy(config = config, palette = paletteOf(config)) }
            }
        }
        viewModelScope.launch {
            settings.ttsConfig.collect { config -> _state.update { it.copy(ttsConfig = config) } }
        }
        viewModelScope.launch { open() }
    }

    private suspend fun open() {
        val result = try {
            reader.open(bookId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            AppLog.w(TAG, "Book $bookId could not be opened", e)
            fail(e.message ?: "这本书无法打开")
            return
        }
        when (result) {
            is OpenBookResult.Opened -> {
                val opened = result.session
                session = opened
                val chapterIndex = opened.startLocation.chapterIndex
                _state.update {
                    it.copy(
                        loading = false,
                        book = opened.book,
                        chapterCount = opened.document.chapterCount,
                        chapterTitles = opened.document.chapterTitles,
                        toc = opened.document.toc,
                    )
                }
                loadChapter(chapterIndex, opened.startLocation.charOffset)
            }
            OpenBookResult.NotFound -> fail("这本书已经不在书架上了")
            OpenBookResult.FileMissing -> fail("这本书的文件已经丢失，可以重新导入同一个文件")
            OpenBookResult.TooLarge -> fail("这本书太大，这台设备的内存放不下")
            is OpenBookResult.Unreadable -> fail(result.reason ?: "这本书无法打开")
        }
    }

    private fun fail(message: String) {
        _state.update { it.copy(loading = false, failure = message) }
    }

    private suspend fun loadChapter(index: Int, offset: Int = 0, move: ReaderMove = ReaderMove.PAGE) = coroutineScope {
        val current = session ?: return@coroutineScope
        // The chapter and the annotations of the book do not depend on one another: they are
        // asked for at once, so that reading the chapter is not held up by the database.
        val chapterDeferred = async { current.loadChapter(index) }
        val highlightsDeferred = async { annotations.getHighlights(bookId) }
        val bookmarksDeferred = async { annotations.getBookmarks(bookId) }
        val chapter = try {
            chapterDeferred.await()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            AppLog.w(TAG, "Chapter $index of book $bookId could not be read", e)
            fail("这一章无法读取")
            return@coroutineScope
        }
        val allHighlights = highlightsDeferred.await()
        val bookmarks = bookmarksDeferred.await()
        _state.update {
            it.copy(
                chapterIndex = index,
                chapter = chapter,
                chapterTitle = chapter.title.ifBlank { it.chapterTitles.getOrNull(index).orEmpty() },
                allHighlights = allHighlights,
                highlights = allHighlights.filter { mark -> mark.chapterIndex == index },
                bookmarks = bookmarks,
                currentBookmark = bookmarks.firstOrNull { bookmark -> bookmark.chapterIndex == index && bookmark.charOffset == offset },
                progress = current.fractionAt(index, offset),
                // The screen lays the chapter out again and then scrolls to this offset.
                jumpToOffset = offset,
                // Turning the page, stepping into a chapter and jumping to a place are three
                // different moves: they land on different pages and they have to arrive
                // differently.
                move = move,
            )
        }
        current.prefetch(index + 1)
    }

    /** The screen reports the first offset of the page it is showing. */
    fun onPageChanged(chapterIndex: Int, startOffset: Int) {
        val current = session ?: return
        current.moveTo(chapterIndex, startOffset)
        val progress = current.fractionAt(chapterIndex, startOffset)
        _state.update {
            it.copy(
                progress = progress,
                currentBookmark = it.bookmarks.firstOrNull { bookmark -> bookmark.chapterIndex == chapterIndex && bookmark.charOffset == startOffset },
            )
        }
    }

    /** The last page of the book was shown and the user turned past it. */
    fun onBookEnded() {
        val current = session ?: return
        val chapter = _state.value.chapter ?: return
        current.moveTo(chapter.index, chapter.charCount, atEnd = true)
        _state.update { it.copy(progress = 1f, finished = true) }
        events.trySend(ReaderEvent.Message("读完了这本书"))
    }

    fun nextChapter() {
        val st = _state.value
        if (!st.hasNextChapter) {
            onBookEnded()
            return
        }
        viewModelScope.launch { loadChapter(st.chapterIndex + 1, move = ReaderMove.CHAPTER) }
    }

    fun previousChapter() {
        val st = _state.value
        if (!st.hasPreviousChapter) {
            events.trySend(ReaderEvent.Message(if (st.chapterIndex == 0) "已经是第一页了" else "已经是开头了"))
            return
        }
        viewModelScope.launch { loadChapter(st.chapterIndex - 1, offset = Int.MAX_VALUE, move = ReaderMove.CHAPTER) }
    }

    /** Opens a place in the book: from the table of contents, a search result or a link. */
    fun goTo(chapterIndex: Int, charOffset: Int = 0, anchor: String? = null) {
        val current = session ?: return
        viewModelScope.launch {
            val resolved = if (anchor != null) {
                val chapter = try {
                    current.loadChapter(chapterIndex)
                } catch (e: Exception) {
                    null
                }
                chapter?.anchors?.get(anchor) ?: charOffset
            } else {
                charOffset
            }
            _state.update { it.copy(showToc = false, showSearch = false, showNotes = false) }
            loadChapter(chapterIndex, resolved, move = ReaderMove.JUMP)
        }
    }

    /** Called by the screen once it has scrolled to a [ReaderUiState.jumpToOffset] it was given. */
    fun onJumpHandled() {
        _state.update { it.copy(jumpToOffset = null) }
    }

    // ---- bars and panels -----------------------------------------------------------------------------

    fun toggleBars() = _state.update { it.copy(showBars = !it.showBars) }

    fun showSettings(show: Boolean) = _state.update { it.copy(showSettings = show) }

    fun showToc(show: Boolean) = _state.update { it.copy(showToc = show) }

    fun showSearch(show: Boolean) {
        _state.update { it.copy(showSearch = show, searchResults = if (show) it.searchResults else emptyList(), searchQuery = if (show) it.searchQuery else "") }
        if (!show) searchJob?.cancel()
    }

    fun showNotes(show: Boolean) = _state.update { it.copy(showNotes = show) }

    fun dismissFootnote() = _state.update { it.copy(footnote = null) }

    fun showFootnote(text: String) = _state.update { it.copy(footnote = text) }

    fun clearNoteTarget() = _state.update { it.copy(noteTarget = null) }

    /** Opens the note editor for a highlight that already exists. */
    fun startNote(highlight: Highlight) = _state.update { it.copy(noteTarget = highlight) }

    fun requestPageTurn(forward: Boolean) {
        pageTurns.tryEmit(forward)
    }

    // ---- reading aloud ---------------------------------------------------------------------------

    fun setTtsPlaying(playing: Boolean) = _state.update { it.copy(ttsPlaying = playing, ttsText = if (playing) it.ttsText else "", ttsOffset = if (playing) it.ttsOffset else null) }

    fun onTtsSegment(offset: Int, text: String) {
        _state.update { it.copy(ttsPlaying = true, ttsOffset = offset, ttsText = text.trim()) }
        session?.moveTo(_state.value.chapterIndex, offset)
    }

    fun onTtsFinished() {
        _state.update { it.copy(ttsPlaying = false, ttsText = "", ttsOffset = null) }
        events.trySend(ReaderEvent.Message("这一章读完了"))
    }

    fun onTtsError(message: String) {
        _state.update { it.copy(ttsPlaying = false, ttsText = "", ttsOffset = null) }
        events.trySend(ReaderEvent.Message(message))
    }

    // ---- settings -----------------------------------------------------------------------------------

    fun setReaderConfig(transform: (ReaderConfig) -> ReaderConfig) {
        viewModelScope.launch { settings.updateReaderConfig(transform) }
    }

    // ---- annotations --------------------------------------------------------------------------------

    fun highlight(range: IntRange, text: String, color: HighlightColor, style: HighlightStyle) {
        val st = _state.value
        if (range.isEmpty()) return
        viewModelScope.launch {
            val highlight = annotations.addHighlight(
                bookId = bookId,
                chapterIndex = st.chapterIndex,
                startChar = range.first,
                endChar = range.last + 1,
                text = text,
                color = color,
                style = style,
            )
            if (highlight == null) {
                events.send(ReaderEvent.Message("这一段太长，不能这样标记"))
                return@launch
            }
            refreshAnnotations()
        }
    }

    /** Changes the note, the colour or removes the mark. The mark may be in a chapter that is not on screen, so it is looked for among all of them. */
    private fun findHighlight(id: Long): Highlight? = _state.value.allHighlights.firstOrNull { it.id == id }

    fun setHighlightNote(id: Long, note: String) {
        viewModelScope.launch {
            val highlight = findHighlight(id) ?: return@launch
            annotations.updateHighlight(highlight.copy(note = note))
            _state.update { it.copy(noteTarget = null) }
            refreshAnnotations()
        }
    }

    /** Marks a range and opens the note editor on it in one go. */
    fun highlightAndNote(range: IntRange, text: String) {
        val st = _state.value
        if (range.isEmpty()) return
        viewModelScope.launch {
            val highlight = annotations.addHighlight(
                bookId = bookId,
                chapterIndex = st.chapterIndex,
                startChar = range.first,
                endChar = range.last + 1,
                text = text,
                color = HighlightColor.YELLOW,
                style = HighlightStyle.BACKGROUND,
            )
            if (highlight == null) {
                events.send(ReaderEvent.Message("这一段太长，不能这样标记"))
                return@launch
            }
            refreshAnnotations()
            _state.update { it.copy(noteTarget = highlight) }
        }
    }

    fun setHighlightColor(id: Long, color: HighlightColor) {
        viewModelScope.launch {
            val highlight = findHighlight(id) ?: return@launch
            annotations.updateHighlight(highlight.copy(color = color))
            refreshAnnotations()
        }
    }

    fun deleteHighlight(id: Long) {
        viewModelScope.launch {
            annotations.deleteHighlights(bookId, listOf(id))
            refreshAnnotations()
        }
    }

    fun deleteBookmark(bookmark: Bookmark) {
        viewModelScope.launch {
            annotations.deleteBookmark(bookmark.id)
            refreshAnnotations()
        }
    }

    /** Adds or removes a bookmark at [charOffset] on the current chapter. */
    fun toggleBookmark(charOffset: Int, excerpt: String) {
        val st = _state.value
        val chapter = st.chapter ?: return
        viewModelScope.launch {
            val existing = st.bookmarks.firstOrNull { it.chapterIndex == chapter.index && it.charOffset == charOffset }
            if (existing != null) {
                annotations.deleteBookmark(existing.id)
                events.send(ReaderEvent.Message("已删除书签"))
            } else {
                annotations.addBookmark(bookId, chapter.index, charOffset, chapter.title, excerpt)
                events.send(ReaderEvent.Message("已添加书签"))
            }
            refreshAnnotations()
        }
    }

    private suspend fun refreshAnnotations() {
        val st = _state.value
        val allHighlights = annotations.getHighlights(bookId)
        val bookmarks = annotations.getBookmarks(bookId)
        val offset = session?.currentLocation?.takeIf { it.chapterIndex == st.chapterIndex }?.charOffset
        _state.update {
            it.copy(
                allHighlights = allHighlights,
                highlights = allHighlights.filter { mark -> mark.chapterIndex == st.chapterIndex },
                bookmarks = bookmarks,
                currentBookmark = bookmarks.firstOrNull { bookmark -> bookmark.chapterIndex == it.chapterIndex && bookmark.charOffset == offset },
            )
        }
    }

    // ---- search -------------------------------------------------------------------------------------

    fun search(query: String) {
        searchJob?.cancel()
        val trimmed = query.trim()
        if (trimmed.isEmpty()) {
            _state.update { it.copy(searchQuery = "", searchResults = emptyList(), searching = false, searchProgress = 0f) }
            return
        }
        val document = session?.document ?: return
        _state.update { it.copy(searchQuery = trimmed, searching = true, searchProgress = 0f, searchResults = emptyList()) }
        searchJob = viewModelScope.launch {
            try {
                val results = DocumentSearch(document).search(trimmed, maxResults = MAX_SEARCH_RESULTS) { progress ->
                    _state.update { it.copy(searchProgress = progress) }
                }
                _state.update { it.copy(searchResults = results, searching = false, searchProgress = 1f) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                AppLog.w(TAG, "Search failed in book $bookId", e)
                _state.update { it.copy(searching = false, searchResults = emptyList()) }
                events.send(ReaderEvent.Message("搜索没能完成"))
            }
        }
    }

    // ---- links and notes ----------------------------------------------------------------------------

    /** Follows a span's link or shows its inline note. */
    fun follow(link: String?, note: String?) {
        if (!note.isNullOrBlank()) {
            showFootnote(note)
            return
        }
        if (link.isNullOrBlank()) return
        val target = session?.document?.resolveTarget(link)
        when (target) {
            is LinkTarget.External -> viewModelScope.launch { events.send(ReaderEvent.OpenUrl(target.url)) }
            is LinkTarget.Internal -> {
                val chapter = if (target.chapterIndex == CURRENT_CHAPTER) _state.value.chapterIndex else target.chapterIndex
                goTo(chapter, anchor = target.anchor)
            }
            null -> events.trySend(ReaderEvent.Message("这个链接指向书里没有的位置"))
        }
    }

    fun copyText(text: String) = viewModelScope.launch { events.send(ReaderEvent.Copy(text)) }

    fun shareText(text: String) = viewModelScope.launch { events.send(ReaderEvent.Share(text)) }

    /** Raw bytes of a picture in the book, for the screen to decode at the size it needs. */
    fun openImage(source: String): ByteArray? = try {
        session?.document?.openImage(source)?.use { it.readBytes() }
    } catch (e: Exception) {
        null
    }

    /** The chapter's text stream, for turning a caret into a sentence or a quote. */
    fun chapterText(): String = _state.value.chapter?.textIndex?.let { index ->
        if (index.charCount == 0) "" else index.substring(0, index.charCount)
    }.orEmpty()

    // ---- the assistant --------------------------------------------------------------------------

    fun openAi(text: String) {
        _state.update { it.copy(showAi = true, aiText = text, aiAnswer = "", aiError = null, aiAction = null, aiPendingConfirm = null) }
    }

    fun closeAi() {
        aiJob?.cancel()
        _state.update { it.copy(showAi = false, aiAnswer = "", aiError = null, aiLoading = false, aiPendingConfirm = null) }
    }

    /**
     * Asks the assistant about the selected passage. When the settings say to confirm every
     * request, nothing is sent until [confirmAi]; the screen shows where it would go.
     */
    fun runAi(action: AiAction, language: String = "") {
        val st = _state.value
        if (st.aiText.isBlank()) return
        val request = AiRequest(action, st.aiText, language)
        aiJob?.cancel()
        viewModelScope.launch {
            val config = ai.config()
            if (!config.isConfigured) {
                _state.update { it.copy(aiError = "还没有配置 AI：在设置里填写接口地址、密钥和模型") }
                return@launch
            }
            if (config.confirmEachRequest) {
                _state.update {
                    it.copy(
                        aiAction = action,
                        aiPendingConfirm = request,
                        aiConfirmHost = runCatching { java.net.URI(config.baseUrl).host }.getOrNull() ?: config.baseUrl,
                    )
                }
            } else {
                startAi(request)
            }
        }
    }

    fun confirmAi() {
        val request = _state.value.aiPendingConfirm ?: return
        _state.update { it.copy(aiPendingConfirm = null) }
        startAi(request)
    }

    fun cancelAiConfirm() = _state.update { it.copy(aiPendingConfirm = null, aiAction = null) }

    fun stopAi() {
        aiJob?.cancel()
        _state.update { it.copy(aiLoading = false) }
    }

    private fun startAi(request: AiRequest) {
        val chinese = java.util.Locale.getDefault().language.startsWith("zh")
        val messages = when (request.action) {
            AiAction.SUMMARIZE -> AiPrompts.summarize(request.text, chinese)
            AiAction.EXPLAIN -> AiPrompts.explain(request.text, chinese)
            AiAction.TRANSLATE -> AiPrompts.translate(request.text, request.language.ifBlank { "Simplified Chinese" })
        }
        aiJob?.cancel()
        _state.update { it.copy(aiAction = request.action, aiAnswer = "", aiError = null, aiLoading = true) }
        aiJob = viewModelScope.launch {
            try {
                ai.askStream(messages).collect { piece ->
                    _state.update { it.copy(aiAnswer = it.aiAnswer + piece) }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { it.copy(aiError = e.message ?: "助手没有回答") }
            } finally {
                _state.update { it.copy(aiLoading = false) }
            }
        }
    }

    // ---- lifecycle ----------------------------------------------------------------------------------

    /** Time the screen was actually in front of the reader; the session writes it out in batches. */
    fun addReadingTime(millis: Long) = session?.addReadingTime(millis)

    /** Called when the screen goes away (but not on rotation): everything pending is written. */
    fun flush() {
        val current = session ?: return
        closing.launch { current.flush() }
    }

    override fun onCleared() {
        searchJob?.cancel()
        aiJob?.cancel()
        session?.close()
        session = null
        super.onCleared()
    }

    private fun paletteOf(config: ReaderConfig): ReaderPalette {
        val theme: ReaderTheme = ReaderThemes.byId(config.themeId) ?: ReaderThemes.builtIns.first()
        return theme.toPalette()
    }

    class Factory(
        private val graph: AppGraph,
        private val bookId: Long,
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T =
            ReaderViewModel(graph.reader, graph.annotations, graph.settings, graph.ai, bookId) as T
    }

    private companion object {
        const val TAG = "ReaderViewModel"
        const val MAX_SEARCH_RESULTS = 200
    }
}
