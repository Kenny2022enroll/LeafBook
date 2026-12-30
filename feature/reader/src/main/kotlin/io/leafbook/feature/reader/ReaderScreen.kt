package io.leafbook.feature.reader

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Bookmark
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.EditNote
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.StopCircle
import androidx.compose.material.icons.outlined.Toc
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import io.leafbook.core.data.AppGraph
import io.leafbook.core.model.ContentBlock
import io.leafbook.core.model.Highlight
import io.leafbook.core.model.HighlightColor
import io.leafbook.core.model.HighlightStyle
import io.leafbook.core.model.TextSpan
import io.leafbook.core.ui.component.LeafButton
import io.leafbook.core.ui.component.LeafIcon
import io.leafbook.core.ui.component.LeafIconButton
import io.leafbook.core.ui.component.LeafSnackbarHost
import io.leafbook.core.ui.component.LeafSnackbarHostState
import io.leafbook.core.ui.component.LeafSpinner
import io.leafbook.core.ui.component.LeafText
import io.leafbook.core.ui.text.Formats
import io.leafbook.core.layout.AdaptiveType
import io.leafbook.core.layout.Measures
import io.leafbook.core.ui.theme.Leaf
import io.leafbook.core.ui.theme.Widths
import io.leafbook.core.tts.TtsSpeaker
import io.leafbook.feature.reader.selection.SentenceSelection
import kotlinx.coroutines.delay
import io.leafbook.core.model.text.SentenceBoundaries
import kotlin.math.roundToInt
import androidx.activity.compose.BackHandler

/**
 * The reading screen, wired to the graph. The only entry point the app module needs.
 *
 * The open-and-close move of the book (the cover growing out of the shelf and turning open) is
 * owned by the app's root, which draws it above the navigation host: it needs the shelf still on
 * screen beneath the growing cover and the reader underneath while the cover opens. This route
 * only says when its first page is actually laid out ([onContentReady]) and forwards the back
 * action ([onBack]) to whoever owns that move. [modifier] is where the root fades the page out
 * while the cover folds shut.
 */
@Composable
fun ReaderRoute(
    graph: AppGraph,
    bookId: Long,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    onOpenSettings: (() -> Unit)? = null,
    onContentReady: () -> Unit = {},
    /** Whether the book is in motion - it is opening or closing. The page does not turn then. */
    moving: () -> Boolean = { false },
) {
    val viewModel: ReaderViewModel = viewModel(
        key = "reader-$bookId",
        factory = ReaderViewModel.Factory(graph, bookId),
    )
    val state by viewModel.state.collectAsStateWithLifecycle()
    // Whether the reader is on its way out. The screen behind it has the system bar, so the
    // bar is put back as soon as the reader is left - and not taken away again on the way.
    var leaving by remember { mutableStateOf(false) }
    val leave = {
        leaving = true
        onBack()
    }
    BackHandler(onBack = leave)

    Box(modifier.fillMaxSize().background(state.palette.background)) {
        ReaderScreen(
            state = state,
            viewModel = viewModel,
            onBack = leave,
            onOpenSettings = onOpenSettings,
            onContentReady = onContentReady,
            moving = { leaving || moving() },
        )
    }
}

/** Whether the reader currently wants the volume keys; the activity asks this before the system does. */
object ReaderVolumeKeys {
    @Volatile
    var handler: ((Boolean) -> Unit)? = null
}

@Composable
fun ReaderScreen(
    state: ReaderUiState,
    viewModel: ReaderViewModel,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    onOpenSettings: (() -> Unit)? = null,
    /** Called once the first page of the chapter is laid out and has been drawn. */
    onContentReady: () -> Unit = {},
    /** Whether the book is in motion - it is opening or closing. The page does not turn then. */
    moving: () -> Boolean = { false },
) {
    val context = LocalContext.current
    val view = LocalView.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val snackbar = remember { LeafSnackbarHostState() }
    var selection by remember { mutableStateOf<IntRange?>(null) }
    var highlightTarget by remember { mutableStateOf<Highlight?>(null) }
    var currentOffset by remember(state.chapterIndex) { mutableIntStateOf(0) }
    var selectedText by remember(state.chapterIndex) { mutableStateOf("") }
    // Where the floating bar has to sit: the rectangle of the selection on the screen.
    var selectionAnchor by remember { mutableStateOf<Rect?>(null) }
    // The mark that was pointed at, and how often, so that the page can show where it is.
    var pulseTarget by remember { mutableStateOf<IntRange?>(null) }
    var pulseToken by remember { mutableIntStateOf(0) }
    // The place and the size of the reader's own area, to put the bar inside it.
    var rootOrigin by remember { mutableStateOf(Offset.Zero) }
    var rootSize by remember { mutableStateOf(IntSize.Zero) }
    var toolbarSize by remember { mutableStateOf(IntSize.Zero) }

    val chapter = state.chapter
    val chapterText = remember(chapter) { chapter?.let { text -> viewModel.chapterText() }.orEmpty() }
    val tts = remember { ReaderTtsController(context, viewModel) }
    DisposableEffect(Unit) {
        onDispose { tts.release() }
    }
    // Turning to another chapter by hand ends the reading aloud; the voice does not run ahead.
    LaunchedEffect(state.chapterIndex) {
        if (tts.isPlaying) tts.stop()
    }

    // One-off effects: messages, the clipboard, sharing, and links that leave the book.
    LaunchedEffect(viewModel) {
        viewModel.eventFlow.collect { event ->
            when (event) {
                is ReaderEvent.Message -> snackbar.showSnackbar(event.text)
                is ReaderEvent.Copy -> {
                    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                    clipboard?.setPrimaryClip(ClipData.newPlainText("LeafBook", event.text))
                    snackbar.showSnackbar("已复制")
                }
                is ReaderEvent.Share -> {
                    val intent = Intent(Intent.ACTION_SEND).apply {
                        type = "text/plain"
                        putExtra(Intent.EXTRA_TEXT, event.text)
                    }
                    context.startActivity(Intent.createChooser(intent, "分享"))
                }
                is ReaderEvent.OpenUrl -> {
                    runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(event.url))) }
                        .onFailure { snackbar.showSnackbar("没有可以打开这个链接的应用") }
                }
            }
        }
    }

    // Time in front of the reader is reading time; the session writes it out in batches.
    LaunchedEffect(lifecycleOwner) {
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                delay(15_000)
                viewModel.addReadingTime(15_000)
            }
        }
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) viewModel.flush()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    DisposableEffect(state.config.keepScreenOn) {
        view.keepScreenOn = state.config.keepScreenOn
        onDispose { view.keepScreenOn = false }
    }

    // The page is the whole screen; the system bar is shown only if the reader asked for it or
    // the bars are open, and its icons follow the paper colour. While the book is on its way -
    // opening or closing - the bar stays as the shelf has it: the shelf is still on screen
    // behind the cover, and taking the bar away would lift everything under the cover.
    val showSystemBar = state.showBars || state.config.showStatusBar || moving()
    DisposableEffect(showSystemBar, state.palette.isDark) {
        val window = context.findActivity()?.window
        if (window != null) {
            val controller = WindowCompat.getInsetsController(window, view)
            controller.isAppearanceLightStatusBars = !state.palette.isDark
            if (showSystemBar) controller.show(WindowInsetsCompat.Type.statusBars()) else controller.hide(WindowInsetsCompat.Type.statusBars())
        }
        onDispose { }
    }

    // The furniture of the reader keeps the width of the text: a bar that is wider than
    // the text it belongs to has drifted away from it, and one that is narrower leaves the
    // words floating in the middle of the screen.
    val density = LocalDensity.current
    // The typography in force: the reader's own settings, or what this screen and this book ask
    // for. The width of the screen decides the size of the type and the margins, so the same
    // book reads the same way on a phone and on a tablet.
    val screenWidthPx = with(density) { LocalConfiguration.current.screenWidthDp.dp.toPx() }
    val typography = AdaptiveType.typography(
        config = state.config,
        widthPx = screenWidthPx,
        density = density.density,
        // Chinese, Japanese and Korean text want a taller line and an indented first line.
        cjk = AdaptiveType.isCjk(state.book?.language, state.book?.title.orEmpty()),
    )
    val columnWidth = remember(rootSize.width, typography, density.density) {
        if (rootSize.width <= 0) {
            Widths.content
        } else {
            val margin = typography.marginHorizontal * density.density
            val fontPx = typography.fontSize * density.density
            with(density) { Measures.textColumn(rootSize.width.toFloat(), margin, fontPx).width.toDp() }
        }
    }

    val paging: (Boolean) -> Unit = { forward -> viewModel.requestPageTurn(forward) }
    DisposableEffect(state.config.volumeKeyPaging, paging) {
        ReaderVolumeKeys.handler = if (state.config.volumeKeyPaging) paging else null
        onDispose { ReaderVolumeKeys.handler = null }
    }

    // The page and its furniture take what is left above the footnote strip; while a note is open
    // the strip stands under the page and the page is set again in the smaller room.
    Column(
        modifier
            .fillMaxSize()
            .background(state.palette.background),
    ) {
    Box(
        Modifier
            .weight(1f)
            .fillMaxWidth()
            .onGloballyPositioned {
                rootOrigin = it.positionInRoot()
                rootSize = it.size
            },
    ) {
        when {
            state.loading -> LoadingScreen(state.palette)
            state.failure != null -> FailureScreen(state.failure, onBack, state.palette)
            chapter != null -> {
                ReaderPageView(
                    state = state,
                    chapter = chapter,
                    chapterText = chapterText,
                    typography = typography,
                    onContentReady = onContentReady,
                    selection = selection,
                    onSelectionChange = { range ->
                        selection = range
                        selectedText = range?.let { span -> chapterText.substring(span.first.coerceIn(0, chapterText.length), (span.last + 1).coerceIn(0, chapterText.length)) }.orEmpty()
                    },
                    onLongPressOffset = { offset ->
                        // A press on an existing mark edits that mark, not a fresh selection.
                        val existing = state.highlights.firstOrNull { offset >= it.startChar && offset < it.endChar }
                        if (existing != null) {
                            selection = null
                            pulseTarget = existing.startChar until existing.endChar
                            pulseToken++
                            highlightTarget = existing
                            true
                        } else {
                            false
                        }
                    },
                    onTap = { offset, zone ->
                        currentOffset = offset
                        when {
                            // A tap on the page puts an open note away before it does anything else.
                            state.footnote != null -> viewModel.dismissFootnote()
                            selection != null -> selection = null
                            else -> {
                                val highlight = state.highlights.firstOrNull { offset >= it.startChar && offset < it.endChar }
                                val span = spanAt(chapter, offset)
                                when {
                                    highlight != null -> {
                                        pulseTarget = highlight.startChar until highlight.endChar
                                        pulseToken++
                                        highlightTarget = highlight
                                    }
                                    span?.note != null || span?.link != null -> viewModel.follow(span.link, span.note)
                                    // The edges of the page turn it forward; the middle of the
                                    // page is where the bars come back.
                                    zone == TapZone.EDGE -> viewModel.requestPageTurn(true)
                                    else -> viewModel.toggleBars()
                                }
                            }
                        }
                    },
                    onPageChanged = { index, offset ->
                        currentOffset = offset
                        viewModel.onPageChanged(index, offset)
                    },
                    onJumpHandled = viewModel::onJumpHandled,
                    onNextChapter = viewModel::nextChapter,
                    onPreviousChapter = viewModel::previousChapter,
                    openImage = viewModel::openImage,
                    turnRequests = viewModel.pageTurnRequests,
                    followOffset = state.ttsOffset,
                    onSelectionAnchor = { selectionAnchor = it },
                    pulseRange = pulseTarget,
                    pulseToken = pulseToken,
                    moving = moving,
                )
            }
        }

        // The bars sit in a Box, and through the enclosing Column the ColumnScope overload of
        // AnimatedVisibility is in reach; the plain one is named so that it is the one used.
        androidx.compose.animation.AnimatedVisibility(
            visible = state.showBars && state.failure == null,
            enter = fadeIn() + slideInVertically { -it },
            exit = fadeOut() + slideOutVertically { -it },
            modifier = Modifier.align(Alignment.TopCenter),
        ) {
            ReaderTopBar(
                state = state,
                columnWidth = columnWidth,
                onBack = onBack,
                onBookmark = {
                    val excerpt = excerptAt(chapterText, currentOffset)
                    viewModel.toggleBookmark(currentOffset, excerpt)
                },
                onSearch = { viewModel.showSearch(true) },
                onToc = { viewModel.showToc(true) },
                onNotes = { viewModel.showNotes(true) },
            )
        }

        // The bars sit in a Box, and through the enclosing Column the ColumnScope overload of
        // AnimatedVisibility is in reach; the plain one is named so that it is the one used.
        androidx.compose.animation.AnimatedVisibility(
            visible = state.showBars && state.failure == null,
            enter = fadeIn() + slideInVertically { it },
            exit = fadeOut() + slideOutVertically { it },
            modifier = Modifier.align(Alignment.BottomCenter),
        ) {
            ReaderBottomBar(
                state = state,
                columnWidth = columnWidth,
                onToc = { viewModel.showToc(true) },
                onSettings = { viewModel.showSettings(true) },
                onPrevious = viewModel::previousChapter,
                onNext = viewModel::nextChapter,
                onSpeak = {
                    if (state.ttsPlaying) {
                        tts.stop()
                    } else {
                        tts.play(chapterText, currentOffset, state.ttsConfig, state.book?.language)
                    }
                },
            )
        }

        // The bars sit in a Box, and through the enclosing Column the ColumnScope overload of
        // AnimatedVisibility is in reach; the plain one is named so that it is the one used.
        androidx.compose.animation.AnimatedVisibility(
            visible = state.ttsPlaying,
            enter = fadeIn() + slideInVertically { it },
            exit = fadeOut() + slideOutVertically { it },
            modifier = Modifier
                .width(columnWidth)
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(bottom = if (state.showBars) 148.dp else 24.dp, start = 16.dp, end = 16.dp),
        ) {
            SpeakingBar(text = state.ttsText, onStop = { tts.stop() }, palette = state.palette)
        }

        if (selection != null) {
            SelectionToolbar(
                selectedText = selectedText,
                onColour = { colour ->
                    viewModel.highlight(selection!!, selectedText, colour, HighlightStyle.BACKGROUND)
                    selection = null
                },
                onNote = {
                    val range = selection ?: return@SelectionToolbar
                    viewModel.highlightAndNote(range, selectedText)
                    selection = null
                },
                onCopy = {
                    viewModel.copyText(selectedText)
                    selection = null
                },
                onShare = {
                    viewModel.shareText(selectedText)
                    selection = null
                },
                onSearch = {
                    selectedText.takeIf { it.isNotBlank() }?.let { viewModel.search(it) }
                    viewModel.showSearch(true)
                    selection = null
                },
                onAi = {
                    viewModel.openAi(selectedText)
                    selection = null
                },
                onDismiss = { selection = null },
                modifier = if (selectionAnchor != null) {
                    // The bar sits on the words it belongs to: its place is measured from the
                    // selection itself, so the two can never drift apart.
                    Modifier
                        .align(Alignment.TopStart)
                        .onSizeChanged { toolbarSize = it }
                        .offset {
                            val width = toolbarSize.width.toFloat()
                            val height = toolbarSize.height.toFloat()
                            val anchor = selectionAnchor
                            val x = if (anchor == null) 0f else anchor.center.x - rootOrigin.x - width / 2f
                            val y = if (anchor == null) 0f else anchor.top - rootOrigin.y - height - 12f
                            IntOffset(
                                x = x.roundToInt().coerceIn(0, (rootSize.width - width).toInt().coerceAtLeast(0)),
                                y = y.roundToInt().coerceIn(0, (rootSize.height - height).toInt().coerceAtLeast(0)),
                            )
                        }
                } else {
                    Modifier
                        .width(columnWidth)
                        .align(Alignment.BottomCenter)
                        .navigationBarsPadding()
                        .padding(bottom = if (state.showBars) 108.dp else 20.dp, start = 16.dp, end = 16.dp)
                },
                palette = state.palette,
            )
        } else if (!state.showBars && state.failure == null) {
            ProgressPill(
                progress = state.progress,
                modifier = Modifier.align(Alignment.BottomEnd).navigationBarsPadding().padding(12.dp),
                palette = state.palette,
            )
        }

        LeafSnackbarHost(
            state = snackbar,
            modifier = Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 12.dp),
        )
    }

    FootnoteDock(
        text = state.footnote,
        palette = state.palette,
        onDismiss = viewModel::dismissFootnote,
    )
    }

    TocSheet(
        visible = state.showToc,
        toc = state.toc,
        chapterTitles = state.chapterTitles,
        currentChapter = state.chapterIndex,
        onSelect = { entry -> viewModel.goTo(entry.chapterIndex, entry.charOffset, entry.anchor) },
        onDismiss = { viewModel.showToc(false) },
    )
    SearchSheet(
        visible = state.showSearch,
        query = state.searchQuery,
        results = state.searchResults,
        searching = state.searching,
        progress = state.searchProgress,
        chapterTitles = state.chapterTitles,
        onQueryChange = viewModel::search,
        onSelect = { result -> viewModel.goTo(result.chapterIndex, result.startChar) },
        onDismiss = { viewModel.showSearch(false) },
    )
    NotesSheet(
        visible = state.showNotes,
        highlights = state.allHighlights,
        bookmarks = state.bookmarks,
        chapterTitles = state.chapterTitles,
        currentChapter = state.chapterIndex,
        onHighlight = { highlight ->
            viewModel.showNotes(false)
            // The mark's own card opens over the page it has brought the reader to.
            highlightTarget = highlight
            viewModel.goTo(highlight.chapterIndex, highlight.startChar)
        },
        onBookmark = { bookmark ->
            viewModel.showNotes(false)
            viewModel.goTo(bookmark.chapterIndex, bookmark.charOffset)
        },
        onDeleteHighlight = { viewModel.deleteHighlight(it.id) },
        onDeleteBookmark = viewModel::deleteBookmark,
        onDismiss = { viewModel.showNotes(false) },
    )
    ReaderSettingsSheet(
        visible = state.showSettings,
        config = state.config,
        typography = typography,
        onChange = viewModel::setReaderConfig,
        onDismiss = { viewModel.showSettings(false) },
    )
    if (state.showAi) {
        AiSheet(
            text = state.aiText,
            action = state.aiAction,
            answer = state.aiAnswer,
            loading = state.aiLoading,
            error = state.aiError,
            pendingConfirm = state.aiPendingConfirm,
            confirmHost = state.aiConfirmHost,
            onRun = viewModel::runAi,
            onConfirm = viewModel::confirmAi,
            onCancelConfirm = viewModel::cancelAiConfirm,
            onCopy = viewModel::copyText,
            onStop = viewModel::stopAi,
            onOpenSettings = onOpenSettings,
            onDismiss = viewModel::closeAi,
        )
    }
    val note = state.noteTarget
    NoteDialog(
        visible = note != null,
        initial = note?.note.orEmpty(),
        onSave = { text -> viewModel.setHighlightNote(note!!.id, text) },
        onDismiss = viewModel::clearNoteTarget,
    )
    val highlighted = highlightTarget
    HighlightDialog(
        visible = highlighted != null,
        highlight = highlighted,
        // The words as the chapter has them now, not the copy that was saved with the mark.
        text = highlighted?.let { liveMarkText(chapterText, state.chapterIndex, it) }.orEmpty(),
        onColour = { colour -> viewModel.setHighlightColor(highlighted!!.id, colour) },
        onNote = {
            highlightTarget = null
            viewModel.startNote(highlighted!!)
        },
        onDelete = {
            viewModel.deleteHighlight(highlighted!!.id)
            highlightTarget = null
        },
        onDismiss = { highlightTarget = null },
    )
}

/**
 * The bar over the page: which chapter this is, and the things one does while reading.
 *
 * It fades out towards the page instead of ending in a hard edge, so the text slides under it
 * rather than being cut off by it. It sits on the colours of the app rather than on the book's
 * paper, so that it is unmistakably furniture and never mistaken for part of the book.
 */
@Composable
private fun ReaderTopBar(
    state: ReaderUiState,
    columnWidth: Dp,
    onBack: () -> Unit,
    onBookmark: () -> Unit,
    onSearch: () -> Unit,
    onToc: () -> Unit,
    onNotes: () -> Unit,
) {
    // The chrome is painted in the book's own paper and ink, so that it never clashes with
    // the page: a white bar over a night page at eleven o'clock would be unkind.
    val palette = state.palette
    Column(
        Modifier
            .fillMaxWidth()
            .background(
                Brush.verticalGradient(
                    listOf(
                        palette.background.copy(alpha = 0.99f),
                        palette.background.copy(alpha = 0.98f),
                        palette.background.copy(alpha = 0.92f),
                        palette.background.copy(alpha = 0f),
                    ),
                ),
            )
            .statusBarsPadding(),
    ) {
        // The paper of the bar runs the whole width of the screen, but its furniture keeps
        // its own width: on a wide screen the back button and the search belong together.
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            Row(
                Modifier
                    .width(columnWidth)
                    .padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                LeafIconButton(Icons.AutoMirrored.Outlined.ArrowBack, "返回", onBack, tint = palette.text)
                Column(
                    Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .clickable(onClick = onToc),
                ) {
                    LeafText(
                        text = state.chapterTitle.ifBlank { state.book?.title.orEmpty() },
                        style = Leaf.type.titleSmall,
                        color = palette.text,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    LeafText(
                        text = state.book?.title.orEmpty(),
                        style = Leaf.type.labelSmall,
                        color = palette.secondaryText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                LeafIconButton(
                    icon = if (state.currentBookmark != null) Icons.Outlined.Bookmark else Icons.Outlined.BookmarkBorder,
                    contentDescription = if (state.currentBookmark != null) "删除书签" else "添加书签",
                    onClick = onBookmark,
                    tint = if (state.currentBookmark != null) Leaf.colors.river else palette.text,
                )
                LeafIconButton(Icons.Outlined.Search, "搜索", onSearch)
                LeafIconButton(Icons.Outlined.EditNote, "笔记", onNotes)
            }
        }
    }
}

/** The bar under the page: where one is in the book and the way to the rest of it. */
@Composable
private fun ReaderBottomBar(
    state: ReaderUiState,
    columnWidth: Dp,
    onToc: () -> Unit,
    onSettings: () -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onSpeak: () -> Unit,
) {
    val palette = state.palette
    Column(
        Modifier
            .fillMaxWidth()
            .background(
                Brush.verticalGradient(
                    listOf(
                        palette.background.copy(alpha = 0f),
                        palette.background.copy(alpha = 0.92f),
                        palette.background.copy(alpha = 0.98f),
                        palette.background.copy(alpha = 0.99f),
                    ),
                ),
            )
            .navigationBarsPadding()
            .padding(bottom = 4.dp),
    ) {
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            Row(
                Modifier
                    .width(columnWidth)
                    .padding(horizontal = 8.dp, vertical = 2.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                BarButton(Icons.Outlined.Toc, "目录", onToc, tint = palette.text)
                BarButton(
                    icon = Icons.Outlined.GraphicEq,
                    label = if (state.ttsPlaying) "停止" else "朗读",
                    onClick = onSpeak,
                    tint = if (state.ttsPlaying) Leaf.colors.river else palette.text,
                )
                BarButton(Icons.Outlined.Settings, "设置", onSettings, tint = palette.text)
            }
        }
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            Row(
                Modifier
                    .width(columnWidth)
                    .padding(horizontal = 8.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                LeafIconButton(Icons.AutoMirrored.Outlined.KeyboardArrowLeft, "上一章", onPrevious, tint = palette.text)
                Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                    LeafText(
                        text = "${state.chapterIndex + 1} / ${state.chapterCount}  ·  ${Formats.percent(state.progress)}",
                        style = Leaf.type.labelSmall,
                        color = palette.secondaryText,
                        textAlign = TextAlign.Center,
                    )
                }
                LeafIconButton(Icons.AutoMirrored.Outlined.KeyboardArrowRight, "下一章", onNext, tint = palette.text)
            }
        }
    }
}

@Composable
private fun BarButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    onClick: () -> Unit,
    tint: Color = Leaf.colors.ink,
) {
    Column(
        Modifier
            .heightIn(min = 48.dp)
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 5.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        LeafIcon(icon, contentDescription = label, modifier = Modifier.size(22.dp), tint = tint)
        Spacer(Modifier.height(2.dp))
        LeafText(text = label, style = Leaf.type.labelSmall, color = tint)
    }
}

/** What is being read out, with a way to stop it. */
@Composable
private fun SpeakingBar(text: String, onStop: () -> Unit, palette: io.leafbook.core.ui.theme.ReaderPalette) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(palette.background)
            .padding(start = 14.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LeafIcon(Icons.Outlined.GraphicEq, contentDescription = null, tint = Leaf.colors.river, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(8.dp))
        LeafText(
            text = text.ifBlank { "正在朗读…" },
            style = Leaf.type.bodySmall,
            color = palette.text,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        LeafIconButton(Icons.Outlined.StopCircle, "停止朗读", onStop, tint = palette.text)
    }
}

@Composable
private fun LoadingScreen(palette: io.leafbook.core.ui.theme.ReaderPalette) {
    Box(Modifier.fillMaxSize().background(palette.background), contentAlignment = Alignment.Center) {
        LeafSpinner(Modifier.size(28.dp), strokeWidth = 2.dp, color = palette.secondaryText)
    }
}

@Composable
private fun FailureScreen(message: String, onBack: () -> Unit, palette: io.leafbook.core.ui.theme.ReaderPalette) {
    Column(
        Modifier.fillMaxSize().background(palette.background).padding(32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        LeafText(text = message, style = Leaf.type.body, color = palette.text, textAlign = TextAlign.Center)
        Spacer(Modifier.height(24.dp))
        LeafButton(
            text = "返回书架",
            onClick = onBack,
            modifier = Modifier.heightIn(min = 48.dp),
        )
    }
}

/**
 * The words of a mark, taken from the chapter as it is now.
 *
 * A mark keeps a copy of the words it was made from, but the book may have been parsed again
 * since then. What the reader sees on the page is the chapter as it is now, so that is what the
 * dialog has to show - otherwise the words in the dialog and the words on the page drift apart.
 */
private fun liveMarkText(chapterText: String, chapterIndex: Int, highlight: Highlight): String {
    if (highlight.chapterIndex != chapterIndex || chapterText.isEmpty()) return highlight.text
    val from = highlight.startChar.coerceIn(0, chapterText.length)
    val to = highlight.endChar.coerceIn(from, chapterText.length)
    return chapterText.substring(from, to).ifBlank { highlight.text }
}

/** The span with a link or an inline note at [offset], if any. */
private fun spanAt(chapter: io.leafbook.core.model.Chapter, offset: Int): TextSpan? {
    val position = chapter.textIndex.locate(offset) ?: return null
    val block = chapter.blocks.getOrNull(position.blockIndex) as? ContentBlock.TextBlock ?: return null
    return block.spans.firstOrNull { position.offset >= it.start && position.offset < it.end }
}

/** A short quote around a bookmark position, for the notes list. */
private fun excerptAt(text: String, offset: Int): String {
    if (text.isEmpty()) return ""
    val from = (offset - 20).coerceAtLeast(0)
    val to = (offset + 40).coerceAtMost(text.length)
    return text.substring(from, to).replace('\n', ' ').trim()
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

/**
 * Reads the current chapter aloud, sentence by sentence, and tells the screen which sentence is
 * being spoken so that the page can follow and the bar can show it.
 *
 * Reading aloud stops at the end of the chapter: the reader decides where to go next.
 */
private class ReaderTtsController(private val context: Context, private val viewModel: ReaderViewModel) {
    private val speaker = TtsSpeaker(context) { message -> viewModel.onTtsError(message) }
    private var segments: List<IntRange> = emptyList()
    private var text: String = ""

    val isPlaying: Boolean get() = viewModel.state.value.ttsPlaying

    fun play(chapterText: String, fromOffset: Int, config: io.leafbook.core.model.TtsConfig, languageTag: String?) {
        if (chapterText.isBlank()) return
        text = chapterText
        segments = SentenceBoundaries.split(chapterText)
        if (segments.isEmpty()) return
        val start = segments.indexOfFirst { fromOffset <= it.last }.let { if (it < 0) segments.lastIndex else it }
        viewModel.setTtsPlaying(true)
        speaker.initialize(config) { ready ->
            // The reader may have stopped while the engine was starting.
            if (!ready || !viewModel.state.value.ttsPlaying) {
                if (!ready) viewModel.onTtsError("这台设备无法朗读")
                return@initialize
            }
            val sentences = segments.map { range -> text.substring(range.first, (range.last + 1).coerceAtMost(text.length)) }
            speaker.speak(
                segments = sentences,
                startIndex = start,
                config = config,
                languageTag = languageTag,
                onSegment = { index -> viewModel.onTtsSegment(segments[index].first, sentences[index]) },
                onFinished = { viewModel.onTtsFinished() },
            )
        }
    }

    fun stop() {
        speaker.stop()
        viewModel.setTtsPlaying(false)
    }

    fun release() = speaker.release()
}
