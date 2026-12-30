package io.leafbook.feature.bookshelf

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.MenuBook
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.BarChart
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.EditNote
import androidx.compose.material.icons.outlined.Groups
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Sort
import androidx.compose.material.icons.outlined.Unarchive
import androidx.compose.material.icons.outlined.Upload
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import io.leafbook.core.data.AppGraph
import io.leafbook.core.model.ShelfGroups
import io.leafbook.core.data.describe
import io.leafbook.core.model.BookGroup
import io.leafbook.core.model.BookSort
import io.leafbook.core.model.BookSortField
import io.leafbook.core.model.ShelfEntry
import io.leafbook.core.model.ShelfSizes
import io.leafbook.core.ui.component.BookCover
import io.leafbook.core.ui.gesture.pressHoldDragClickable
import io.leafbook.core.ui.component.BookOpenOrigin
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import io.leafbook.core.ui.component.EmptyState
import io.leafbook.core.ui.component.shelfPlank
import io.leafbook.core.ui.component.LeafButton
import io.leafbook.core.ui.component.LeafButtonStyle
import io.leafbook.core.ui.component.LeafChip
import io.leafbook.core.ui.component.LeafDialog
import io.leafbook.core.ui.component.LeafIcon
import io.leafbook.core.ui.component.LeafIconButton
import io.leafbook.core.ui.component.LeafMenuAnchor
import io.leafbook.core.ui.component.LeafMenuItem
import io.leafbook.core.ui.component.LeafProgressBar
import io.leafbook.core.ui.component.LeafSnackbarHost
import io.leafbook.core.ui.component.LeafSnackbarHostState
import io.leafbook.core.ui.component.LeafText
import io.leafbook.core.ui.component.LeafTextField
import io.leafbook.core.ui.component.LeafTopBar
import io.leafbook.core.ui.component.LeafScaffold
import io.leafbook.core.ui.component.TextPromptDialog
import io.leafbook.core.ui.component.pressable
import io.leafbook.core.ui.theme.Leaf
import io.leafbook.core.ui.theme.Radii
import io.leafbook.core.ui.theme.Spacing
import kotlin.math.roundToInt

/**
 * A book that is in the reader's hand: it was picked up and follows the finger.
 *
 * @param grab where in the book the finger took hold, so that the book does not jump out
 *   from under it.
 * @param origin where the finger was when it took hold, in the coordinates of the screen.
 */
private data class CarriedBook(
    val id: Long,
    val title: String,
    val author: String,
    val coverPath: String?,
    val grab: Offset,
    val width: Dp,
    val height: Dp,
    val origin: Offset,
)

/**
 * The reader's hand on the shelf.
 *
 * The book that is in it, where the finger is, where the book would be put down, and where
 * every book on the shelf stands, so that a book that is carried can be put down where the
 * finger is.
 */
private class ShelfHand {
    /** The book that was picked up. */
    var carried by mutableStateOf<CarriedBook?>(null)

    /** Whether the book has been carried away from the place it was picked up. */
    var moved by mutableStateOf(false)

    /** Where the finger is, in the coordinates of the screen. */
    var finger by mutableStateOf(Offset.Zero)

    /** Where the carried book would be put down. */
    var drop by mutableStateOf<ShelfDrop?>(null)

    /** Whether the finger is over the box at the end of the shelf. */
    var overBox by mutableStateOf(false)

    /** Where every book on the shelf stands. */
    val slots = mutableMapOf<Long, Rect>()

    /** Where the box at the end of the shelf stands. */
    var box by mutableStateOf<Rect?>(null)
}

/** A deletion that is waiting to be confirmed. */
private data class DeleteRequest(val title: String, val body: String, val onConfirm: () -> Unit)

/** The shelf, wired to the graph. */
private tailrec fun android.content.Context.findActivity(): android.app.Activity? = when (this) {
    is android.app.Activity -> this
    is android.content.ContextWrapper -> baseContext.findActivity()
    else -> null
}
@Composable
fun BookshelfRoute(
    graph: AppGraph,
    onOpenBook: (Long) -> Unit,
    onSettings: () -> Unit,
    onStats: () -> Unit,
) {
    val context = LocalContext.current
    val viewModel: BookshelfViewModel = viewModel(factory = BookshelfViewModel.Factory(graph, context.contentResolver))
    val state by viewModel.state.collectAsStateWithLifecycle()
    val snackbar = remember { LeafSnackbarHostState() }
    // The shelf is drawn under the status bar, so the bar is there whenever the shelf is: the
    // reader puts it away, and nothing else brings it back when the book is closed.
    val view = LocalView.current
    val darkTheme = isSystemInDarkTheme()
    DisposableEffect(view, darkTheme) {
        context.findActivity()?.window?.let { window ->
            val controller = WindowCompat.getInsetsController(window, view)
            controller.isAppearanceLightStatusBars = !darkTheme
            controller.show(WindowInsetsCompat.Type.statusBars())
        }
        onDispose { }
    }

    LaunchedEffect(viewModel) {
        viewModel.eventFlow.collect { event ->
            when (event) {
                is BookshelfEvent.OpenBook -> onOpenBook(event.bookId)
                is BookshelfEvent.Message -> snackbar.showSnackbar(event.text)
            }
        }
    }

    BookshelfScreen(
        state = state,
        viewModel = viewModel,
        snackbar = snackbar,
        onSettings = onSettings,
        onStats = onStats,
    )
}

@Composable
fun BookshelfScreen(
    state: BookshelfUiState,
    viewModel: BookshelfViewModel,
    snackbar: LeafSnackbarHostState,
    onSettings: () -> Unit,
    onStats: () -> Unit,
) {
    var searching by remember { mutableStateOf(false) }
    var showGroupCreator by remember { mutableStateOf(false) }
    var groupToEdit by remember { mutableStateOf<BookGroup?>(null) }
    var showGroupPicker by remember { mutableStateOf(false) }
    var deleteRequest by remember { mutableStateOf<DeleteRequest?>(null) }
    var showArchived by remember { mutableStateOf(false) }
    var showSortMenu by remember { mutableStateOf(false) }
    var showOverflow by remember { mutableStateOf(false) }
    var showGroupManager by remember { mutableStateOf(false) }
    // The reader's hand on the shelf, and the list that scrolls while a book is carried.
    val hand = remember { ShelfHand() }
    val listState = rememberLazyListState()

    val importer = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        viewModel.import(uris)
    }
    val density = LocalDensity.current
    // How far the finger has to carry a book before it is a drag and not a hold.
    val dragThresholdPx = with(density) { 12.dp.toPx() }
    // The width of the mark that shows where a carried book would be put down.
    val markGapPx = with(density) { 3.dp.toPx() }
    // How near the box at the end of the shelf the finger has to be for the book to go in.
    val boxMarginPx = with(density) { 14.dp.toPx() }

    /** The book is picked up: it is in the reader's hand from now on. */
    fun pickUp(entry: ShelfEntry, grab: Offset, width: Dp, height: Dp, origin: Offset) {
        hand.carried = CarriedBook(
            id = entry.book.id,
            title = entry.book.title,
            author = entry.book.author,
            coverPath = entry.book.coverPath,
            grab = grab,
            width = width,
            height = height,
            origin = origin,
        )
        hand.finger = origin
        hand.moved = false
        hand.drop = null
        hand.overBox = false
    }

    /**
     * The book is carried: it follows the finger, and the shelf says where it would be put
     * down.
     */
    fun carry(at: Offset) {
        val book = hand.carried ?: return
        hand.finger = at
        if (!hand.moved) {
            hand.moved = (at - book.origin).getDistance() > dragThresholdPx
        }
        if (!hand.moved) {
            hand.drop = null
            hand.overBox = false
            return
        }
        val box = hand.box
        if (box != null && box.inflate(boxMarginPx).contains(at)) {
            // The box at the end of the shelf: the book goes in there.
            hand.overBox = true
            hand.drop = null
            return
        }
        hand.overBox = false
        val others = state.books.map { it.book.id } - book.id
        val slots = hand.slots.map { (id, rect) -> ShelfSlot(id, rect) }
        hand.drop = ShelfDrag.drop(at, slots, others)
    }

    /** The book is let go: it is put down where the finger is, or it is simply chosen. */
    fun putDown() {
        val book = hand.carried ?: return
        val drop = hand.drop
        val overBox = hand.overBox
        val moved = hand.moved
        hand.carried = null
        hand.drop = null
        hand.overBox = false
        hand.moved = false
        if (overBox) {
            viewModel.archiveBook(book.id)
            return
        }
        if (!moved) {
            // A book that was held and let go without being carried is simply chosen.
            viewModel.toggleSelection(book.id)
            return
        }
        val index = drop?.index ?: return
        viewModel.reorder(book.id, index)
    }

    /**
     * A book is tapped: while another one is held down, the two are gathered into a choice.
     */
    fun onBookTapped(entry: ShelfEntry) {
        val carried = hand.carried
        if (carried != null && carried.id != entry.book.id) {
            // The other finger touched another book while one was held down: the books gather
            // into a selection, and the one in the hand goes back to where it was.
            viewModel.addToSelection(listOf(carried.id, entry.book.id))
            hand.carried = null
            hand.drop = null
            hand.overBox = false
            hand.moved = false
            return
        }
        viewModel.open(entry)
    }

    // The height of the shelf on the screen, so that the shelf knows how far the finger is
    // from the edge of it.
    var rootHeight by remember { mutableStateOf(0f) }

    // While a book is carried the shelf follows the finger: the box at the end of the shelf
    // has to be within reach.
    LaunchedEffect(hand.carried?.id) {
        if (hand.carried == null) return@LaunchedEffect
        while (hand.carried != null) {
            withFrameNanos { }
            if (hand.carried == null) return@LaunchedEffect
            val height = rootHeight
            if (height <= 0f) continue
            val edge = with(density) { 110.dp.toPx() }
            val step = with(density) { 16.dp.toPx() }
            val at = hand.finger.y
            when {
                at > height - edge -> listState.scrollBy(step)
                at < edge -> listState.scrollBy(-step)
            }
        }
    }

    Box(
        Modifier
            .fillMaxSize()
            .onGloballyPositioned { rootHeight = it.size.height.toFloat() },
    ) {
        LeafScaffold(
            topBar = {
                if (state.selecting) {
                    SelectionBar(
                        count = state.selection.size,
                        onClose = viewModel::clearSelection,
                        onSelectAll = viewModel::selectAll,
                        onGroup = { showGroupPicker = true },
                        onDelete = {
                            deleteRequest = DeleteRequest(
                                title = "删除 ${state.selection.size} 本书？",
                                body = "书、书签、划线和阅读记录都会删除，无法恢复。原文件如果还在，可以重新导入。",
                            ) { viewModel.deleteSelected() }
                        },
                    )
                } else if (searching) {
                    SearchBar(
                        query = state.query,
                        onQueryChange = viewModel::setQuery,
                        onClose = {
                            viewModel.setQuery("")
                            searching = false
                        },
                    )
                } else {
                    LeafTopBar(
                        title = "书架",
                        subtitle = state.books.size.takeIf { it > 0 }?.let { "${it} 本书" },
                        actions = {
                            LeafIconButton(Icons.Outlined.Search, "搜索书架", { searching = true })
                            LeafMenuAnchor(
                                expanded = showSortMenu,
                                onDismissRequest = { showSortMenu = false },
                                anchor = {
                                    LeafIconButton(Icons.Outlined.Sort, "排序", { showSortMenu = true })
                                },
                            ) {
                                SortMenu(
                                    sort = state.sort,
                                    manual = state.manualOrder.isNotEmpty(),
                                    onSelect = { field ->
                                        showSortMenu = false
                                        if (field == state.sort.field) {
                                            viewModel.toggleSortDirection()
                                        } else {
                                            viewModel.setSortField(BookSort(field, ascending = field == BookSortField.TITLE))
                                        }
                                    },
                                )
                            }
                            LeafMenuAnchor(
                                expanded = showOverflow,
                                onDismissRequest = { showOverflow = false },
                                anchor = {
                                    LeafIconButton(Icons.Outlined.MoreVert, "更多", { showOverflow = true })
                                },
                            ) {
                                LeafMenuItem(
                                    text = "阅读统计",
                                    leading = Icons.Outlined.BarChart,
                                    onClick = {
                                        showOverflow = false
                                        onStats()
                                    },
                                )
                                LeafMenuItem(
                                    text = "设置",
                                    leading = Icons.Outlined.Settings,
                                    onClick = {
                                        showOverflow = false
                                        onSettings()
                                    },
                                )
                            }
                        },
                    )
                }
            },
            floatingActionButton = {
                if (!state.selecting) {
                    ImportButton { importer.launch(arrayOf("*/*")) }
                }
            },
            snackbarHost = {
                LeafSnackbarHost(snackbar)
            },
        ) { padding ->
            Column(Modifier.padding(padding).fillMaxSize()) {
                GroupRow(
                    groups = state.groups,
                    selectedGroup = state.selectedGroup,
                    onSelect = viewModel::selectGroup,
                    onCreate = { showGroupCreator = true },
                    onManage = { showGroupManager = true },
                )
                when {
                    state.loading -> Box(Modifier.fillMaxSize())
                    // An empty shelf is still a shelf: the box at the end of it stands there just
                    // the same.
                    state.books.isEmpty() -> EmptyShelf(
                        state = state,
                        hand = hand,
                        onArchive = { showArchived = true },
                        onImport = { importer.launch(arrayOf("*/*")) },
                    )
                    else -> ShelfGrid(
                        state = state,
                        hand = hand,
                        listState = listState,
                        onArchive = { showArchived = true },
                        onOpen = { entry -> onBookTapped(entry) },
                        onPrewarm = { viewModel.prewarm(it.book.id) },
                        // A book that is held down is picked up and carried by the finger.
                        onPickUp = { entry, grab, width, height, origin ->
                            pickUp(entry, grab, width, height, origin)
                        },
                        onCarry = { at -> carry(at) },
                        onPutDown = { putDown() },
                    )
                }
            }
        }

        // The book that is in the reader's hand, drawn over the shelf: it is the only thing
        // that follows the finger, and the mark says where it would be put down.
        hand.carried?.let { book ->
            val at = hand.finger
            val left = (at.x - book.grab.x).roundToInt()
            val top = (at.y - book.grab.y).roundToInt()
            Box(Modifier.fillMaxSize()) {
                // The mark: a thin line standing where the book would go.
                hand.drop?.let { drop ->
                    ShelfDrag.mark(drop, markGapPx)?.let { mark ->
                        Box(
                            Modifier
                                .offset { IntOffset(mark.left.toInt(), mark.top.toInt()) }
                                .size(
                                    with(density) { mark.width.toDp() },
                                    with(density) { mark.height.toDp() },
                                )
                                .background(Leaf.colors.river.copy(alpha = 0.55f)),
                        )
                    }
                }
                // The book itself, in the hand.
                Box(
                    Modifier
                        .offset { IntOffset(left, top) }
                        .size(book.width, book.height)
                        .shadow(
                            elevation = 20.dp,
                            shape = RoundedCornerShape(5.dp),
                            clip = false,
                            ambientColor = Leaf.colors.shadow,
                            spotColor = Leaf.colors.shadow,
                        )
                        .clip(RoundedCornerShape(5.dp)),
                ) {
                    BookCover(
                        title = book.title,
                        author = book.author,
                        coverPath = book.coverPath,
                        modifier = Modifier.fillMaxSize(),
                        cornerRadius = 5.dp,
                        spine = true,
                        pages = true,
                        label = true,
                        labelHeight = (book.height * 0.26f).coerceIn(22.dp, 40.dp),
                    )
                }
            }
        }
    }

    TextPromptDialog(
        visible = showGroupCreator,
        title = "新建分组",
        initial = "",
        confirmLabel = "创建",
        label = "分组名称",
        supporting = if (state.selection.isEmpty()) null else "选中的 ${state.selection.size} 本书会放进这个分组",
        onConfirm = { name ->
            showGroupCreator = false
            viewModel.createGroup(name)
        },
        onDismiss = { showGroupCreator = false },
    )

    val editing = groupToEdit
    if (editing != null) {
        GroupDialog(
            group = editing,
            onRename = { name ->
                groupToEdit = null
                viewModel.renameGroup(editing, name)
            },
            onDelete = {
                groupToEdit = null
                viewModel.deleteGroup(editing)
            },
            onDismiss = { groupToEdit = null },
        )
    }

    LeafDialog(
        visible = showGroupManager,
        onDismissRequest = { showGroupManager = false },
        title = "管理分组",
        text = {
            Column {
                if (state.groups.isEmpty()) {
                    LeafText(
                        text = "还没有分组。分组只是书架的一层筛选，不会移动或删除书。",
                        style = Leaf.type.body,
                        color = Leaf.colors.inkMuted,
                    )
                } else {
                    state.groups.forEach { group ->
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .pressable {
                                    showGroupManager = false
                                    groupToEdit = group
                                }
                                .padding(vertical = Spacing.s),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            LeafText(text = group.name, style = Leaf.type.body, color = Leaf.colors.ink, modifier = Modifier.weight(1f))
                            LeafIcon(Icons.Outlined.EditNote, contentDescription = "编辑", tint = Leaf.colors.inkFaint, modifier = Modifier.size(18.dp))
                        }
                    }
                }
            }
        },
        confirmLabel = "关闭",
        onConfirm = { showGroupManager = false },
        dismissLabel = "新建分组",
        onDismiss = {
            showGroupManager = false
            showGroupCreator = true
        },
    )

    LeafDialog(
        visible = showGroupPicker,
        onDismissRequest = { showGroupPicker = false },
        title = "加入分组",
        text = {
            Column {
                if (state.groups.isEmpty()) {
                    LeafText(text = "还没有分组。", style = Leaf.type.body, color = Leaf.colors.inkMuted)
                } else {
                    state.groups.forEach { group ->
                        LeafText(
                            text = group.name,
                            style = Leaf.type.body,
                            color = Leaf.colors.ink,
                            modifier = Modifier
                                .fillMaxWidth()
                                .combinedClickable(onClick = {
                                    showGroupPicker = false
                                    viewModel.addSelectedToGroup(group.id)
                                }, onLongClick = { })
                                .padding(vertical = 12.dp),
                        )
                    }
                }
            }
        },
        confirmLabel = "新建分组",
        onConfirm = {
            showGroupPicker = false
            showGroupCreator = true
        },
        dismissLabel = "取消",
        onDismiss = { showGroupPicker = false },
    )

    val delete = deleteRequest
    if (delete != null) {
        LeafDialog(
            visible = true,
            onDismissRequest = { deleteRequest = null },
            title = delete.title,
            text = {
                LeafText(
                    text = delete.body,
                    style = Leaf.type.body,
                    color = Leaf.colors.inkMuted,
                )
            },
            confirmLabel = "删除",
            onConfirm = {
                deleteRequest = null
                delete.onConfirm()
            },
            dismissLabel = "取消",
            onDismiss = { deleteRequest = null },
            confirmStyle = LeafButtonStyle.Danger,
        )
    }

    ArchivedDialog(
        visible = showArchived,
        archived = state.archived,
        onRestore = { ids -> viewModel.restoreArchived(ids) },
        onOpen = { entry -> viewModel.openArchived(entry) },
        onDismiss = { showArchived = false },
    )

    val importing = state.importing
    LeafDialog(
        visible = importing != null,
        onDismissRequest = {},
        title = "正在导入",
        text = {
            Column {
                LeafText(
                    text = "${importing?.done ?: 0} / ${importing?.total ?: 0}",
                    style = Leaf.type.body,
                    color = Leaf.colors.ink,
                )
                Spacer(Modifier.height(Spacing.m))
                LeafProgressBar(
                    progress = if ((importing?.total ?: 0) == 0) 0f else (importing?.done ?: 0).toFloat() / (importing?.total ?: 1).toFloat(),
                    modifier = Modifier.fillMaxWidth(),
                )
                if (importing?.latest is io.leafbook.core.data.ImportResult.Failed) {
                    val failed = importing.latest as io.leafbook.core.data.ImportResult.Failed
                    LeafText(
                        text = failed.fileName + " 无法打开：" + failed.problem.describe(),
                        style = Leaf.type.bodySmall,
                        color = Leaf.colors.inkMuted,
                        modifier = Modifier.padding(top = Spacing.s),
                    )
                }
            }
        },
    )
}

/**
 * The button that brings a book in.
 *
 * It is a book itself: a blank volume with room for one more written on its cover. A book is
 * the one thing a reader looks for on a shelf.
 *
 * It stands on nothing: the button floats over the shelf like everything else that floats, and
 * a plank drawn under it would be a line of shelf lying in mid-air.
 */
@Composable
private fun ImportButton(onClick: () -> Unit) {
    val colors = Leaf.colors
    val cover = Brush.verticalGradient(
        listOf(colors.river, lerp(Color.Black, colors.river, 0.72f)),
    )
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            Modifier
                .size(width = 54.dp, height = 78.dp)
                .shadow(
                    elevation = 10.dp,
                    shape = RoundedCornerShape(5.dp),
                    clip = false,
                    ambientColor = colors.shadow,
                    spotColor = colors.shadow,
                )
                .clip(RoundedCornerShape(5.dp))
                .background(cover)
                .pressable(role = Role.Button) { onClick() }
                .semantics { contentDescription = "导入书籍" },
            contentAlignment = Alignment.Center,
        ) {
            // The fold of the spine, as on every other book on the shelf.
            Box(
                Modifier
                    .align(Alignment.CenterStart)
                    .fillMaxHeight()
                    .width(5.dp)
                    .background(Brush.horizontalGradient(listOf(Color.Black.copy(alpha = 0.26f), Color.Transparent))),
            )
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                LeafIcon(Icons.Outlined.Add, contentDescription = null, tint = colors.riverInk, modifier = Modifier.size(26.dp))
                LeafText(text = "导入", style = Leaf.type.label, color = colors.riverInk)
            }
        }
    }
}

@Composable
private fun GroupRow(
    groups: List<BookGroup>,
    selectedGroup: Long,
    onSelect: (Long) -> Unit,
    onCreate: () -> Unit,
    onManage: () -> Unit,
) {
    var actionsExpanded by remember { mutableStateOf(false) }
    LazyRow(
        Modifier.fillMaxWidth().padding(horizontal = Spacing.m, vertical = Spacing.xs),
        horizontalArrangement = Arrangement.spacedBy(Spacing.s),
    ) {
        item {
            LeafChip(
                label = "全部",
                selected = selectedGroup == ShelfGroups.ALL,
                onClick = { onSelect(ShelfGroups.ALL) },
            )
        }
        item {
            LeafChip(
                label = "未分组",
                selected = selectedGroup == ShelfGroups.UNGROUPED,
                onClick = { onSelect(ShelfGroups.UNGROUPED) },
            )
        }
        items(groups) { group ->
            LeafChip(
                label = group.name,
                selected = selectedGroup == group.id,
                onClick = { onSelect(group.id) },
            )
        }
        item {
            LeafMenuAnchor(
                expanded = actionsExpanded,
                onDismissRequest = { actionsExpanded = false },
                anchor = {
                    LeafChip(
                        label = "分组",
                        selected = false,
                        onClick = { actionsExpanded = true },
                        leading = Icons.Outlined.Groups,
                    )
                },
            ) {
                LeafMenuItem(
                    text = "新建分组",
                    leading = Icons.Outlined.Add,
                    onClick = {
                        actionsExpanded = false
                        onCreate()
                    },
                )
                if (groups.isNotEmpty()) {
                    LeafMenuItem(
                        text = "管理分组",
                        leading = Icons.Outlined.EditNote,
                        onClick = {
                            actionsExpanded = false
                            onManage()
                        },
                    )
                }
            }
        }
    }
}

/**
 * The shelf with nothing standing on it.
 *
 * An empty shelf is still a shelf: the box at the end of it stands there just the same, so
 * that the books put away in it can still be taken out. Otherwise a reader who had put every
 * book away would never see the box again, and the archive would be a place with no way in.
 */
@Composable
private fun EmptyShelf(
    state: BookshelfUiState,
    hand: ShelfHand,
    onArchive: () -> Unit,
    onImport: () -> Unit,
) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        // The shelf follows the screen, so the box is as wide as a book that stands on it.
        val columns = ShelfSizes.columnsOn(state.autoColumns, state.columns, maxWidth.value)
        val searching = state.query.isNotBlank()
        val body = if (searching) {
            "换个词试试，或者清空搜索。"
        } else {
            val archived = state.archived.size
            if (archived > 0) {
                "导入 EPUB、TXT、FB2 或 Markdown 文件开始阅读。书会复制到应用自己的目录里，原文件删掉也不影响。架末端的归档箱里还有 $archived 本书。"
            } else {
                "导入 EPUB、TXT、FB2 或 Markdown 文件开始阅读。书会复制到应用自己的目录里，原文件删掉也不影响。"
            }
        }
        Column(Modifier.fillMaxSize()) {
            EmptyState(
                title = if (searching) "没有找到“${state.query}”" else "书架还是空的",
                body = body,
                icon = Icons.Outlined.Upload,
                actionLabel = if (searching) null else "导入书籍",
                onAction = if (searching) null else { { onImport() } },
                modifier = Modifier.weight(1f),
            )
            // The box stands at the end of the shelf, even when the shelf is empty.
            ShelfEnd(columns = columns, archived = state.archived.size, hand = hand, onArchive = onArchive)
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ShelfGrid(
    state: BookshelfUiState,
    hand: ShelfHand,
    listState: LazyListState,
    onArchive: () -> Unit,
    onOpen: (ShelfEntry) -> Unit,
    onPrewarm: (ShelfEntry) -> Unit,
    onPickUp: (ShelfEntry, Offset, Dp, Dp, Offset) -> Unit,
    onCarry: (Offset) -> Unit,
    onPutDown: () -> Unit,
) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        // The shelf follows the screen - turned, folded open, set on a tablet - so that a cover
        // keeps the size a cover should have. A number the reader has named is kept instead.
        val columns = ShelfSizes.columnsOn(state.autoColumns, state.columns, maxWidth.value)
        val rows = remember(state.books, columns) { state.books.chunked(columns) }
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                start = Spacing.m,
                end = Spacing.m,
                top = Spacing.s,
                bottom = 96.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(Spacing.xl),
        ) {
            items(rows, key = { row -> row.first().book.id }) { row ->
                ShelfRow(
                    entries = row,
                    columns = columns,
                    selection = state.selection,
                    hand = hand,
                    onOpen = onOpen,
                    onPrewarm = onPrewarm,
                    onPickUp = onPickUp,
                    onCarry = onCarry,
                    onPutDown = onPutDown,
                )
            }
            item(key = "shelf-end") {
                ShelfEnd(columns = columns, archived = state.archived.size, hand = hand, onArchive = onArchive)
            }
        }
    }
}

/**
 * The end of the shelf: the box books are put away in.
 *
 * It stands on a plank of its own, under the last row of books, and it carries its name under
 * it the way the books do - a thing on a shelf that does not say what it is is a decoration.
 *
 * It stands there whatever the shelf happens to be showing. A group or a search narrows the
 * books that stand on the shelf, not the box at the end of it: the way into the archive must
 * not disappear at the moment the reader is tidying up.
 */
@Composable
private fun ShelfEnd(
    columns: Int,
    archived: Int,
    hand: ShelfHand,
    onArchive: () -> Unit,
) {
    // The box is only on the shelf while it is on the screen: a book that is carried can only
    // be put into a box that is there.
    DisposableEffect(Unit) {
        onDispose { hand.box = null }
    }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val cell = ((maxWidth - Spacing.s * (columns - 1)) / columns).coerceAtLeast(1.dp)
        val boxWidth = cell
        val boxHeight = cell * 0.62f
        Column(Modifier.fillMaxWidth()) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(boxHeight + PLANK_HEIGHT + PLANK_SHADE)
                    .shelfPlank(PLANK_HEIGHT, PLANK_SHADE),
            ) {
                Row(
                    Modifier
                        .align(Alignment.BottomStart)
                        .padding(bottom = PLANK_HEIGHT + PLANK_SHADE)
                        // A little more room than between two books: this is not a book.
                        .padding(end = Spacing.xs),
                    horizontalArrangement = Arrangement.spacedBy(BOOK_GAP),
                    verticalAlignment = Alignment.Bottom,
                ) {
                    ArchiveBox(
                        width = boxWidth,
                        height = boxHeight,
                        count = archived,
                        lit = hand.overBox,
                        hand = hand,
                        onClick = onArchive,
                    )
                }
            }
            // The name, under the thing it belongs to: set by place, as a book's name is.
            Box(Modifier.fillMaxWidth().padding(top = Spacing.xs)) {
                ShelfEndName(
                    name = "归档",
                    under = if (archived > 0) "${archived} 本" else "空的",
                    width = boxWidth,
                )
            }
        }
    }
}

/** The name under a thing on the shelf, set the way a book's name is. */
@Composable
private fun ShelfEndName(name: String, under: String, width: Dp, modifier: Modifier = Modifier) {
    Column(modifier.width(width)) {
        LeafText(text = name, style = Leaf.type.excerpt, color = Leaf.colors.ink, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
        LeafText(text = under, style = Leaf.type.labelSmall, color = Leaf.colors.inkFaint, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
    }
}

/**
 * The archive box.
 *
 * A cardboard box with its flaps folded shut and a label on the front that says how many books
 * are inside. It is wider than it is tall, because a box of books is.
 */
@Composable
private fun ArchiveBox(width: Dp, height: Dp, count: Int, lit: Boolean, hand: ShelfHand, onClick: () -> Unit) {
    val colors = Leaf.colors
    // Cardboard is wood that has lost its grain: the plank's colour, most of the way to paper.
    val kraft = lerp(colors.paper, colors.board, 0.78f)
    val inside = lerp(Color.Black, kraft, 0.70f)
    val lid = lerp(colors.paper, kraft, 0.45f)
    val shape = RoundedCornerShape(3.dp)
    Box(
        Modifier
            .width(width)
            .height(height)
            .shadow(
                elevation = 8.dp,
                shape = shape,
                clip = false,
                ambientColor = colors.shadow,
                spotColor = colors.shadow,
            )
            .clip(shape)
            .drawBehind {
                val flapHeight = size.height * 0.17f
                val hairline = 1.dp.toPx()
                // The front of the box.
                drawRect(
                    brush = Brush.verticalGradient(
                        0f to kraft,
                        1f to inside,
                        startY = flapHeight,
                        endY = size.height,
                    ),
                    topLeft = Offset(0f, flapHeight),
                    size = Size(size.width, size.height - flapHeight),
                )
                // The flaps, folded over the top, and the seam where they meet.
                drawRect(color = lid, topLeft = Offset.Zero, size = Size(size.width, flapHeight))
                drawLine(
                    color = inside,
                    start = Offset(size.width / 2f, 0f),
                    end = Offset(size.width / 2f, flapHeight),
                    strokeWidth = hairline,
                )
                // The shadow the folded flaps throw on the front.
                drawRect(
                    color = Color.Black.copy(alpha = 0.10f),
                    topLeft = Offset(0f, flapHeight),
                    size = Size(size.width, flapHeight * 0.55f),
                )
            }
            .onGloballyPositioned { hand.box = it.boundsInRoot() }
            .pressable(role = Role.Button) { onClick() }
            .semantics { contentDescription = if (count > 0) "归档，$count 本" else "归档，空的" },
        contentAlignment = Alignment.Center,
    ) {
        // The label on the front of the box. It lights up when a book is held over it.
        Column(
            Modifier
                .padding(top = height * 0.14f)
                .clip(RoundedCornerShape(2.dp))
                .background(if (lit) colors.riverSoft else colors.leaf)
                .border(1.dp, if (lit) colors.river else colors.rule, RoundedCornerShape(2.dp))
                .padding(horizontal = 6.dp, vertical = 2.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            LeafText(text = "归档", style = Leaf.type.labelSmall, color = if (lit) colors.riverInk else colors.ink, maxLines = 1)
            LeafText(
                text = if (count > 0) "${count} 本" else "空的",
                style = Leaf.type.labelSmall,
                color = if (lit) colors.riverInk else colors.inkMuted,
                maxLines = 1,
            )
        }
    }
}

/** The plank the books stand on. */
private val PLANK_HEIGHT = 9.dp

/** The wall below the plank, in the shadow the plank throws on it. */
private val PLANK_SHADE = 6.dp

/** The space two books leave between them, so their spines do not merge. */
private val BOOK_GAP = 2.dp

/**
 * One shelf: a row of books standing on a plank.
 *
 * The books do not all have the same height and they do not all take the same room, because
 * they are not the same book. A thick volume stands taller than a pamphlet and leaves less
 * space beside it, the way books do in a room. They all stand on the same line, and the plank
 * under them is the only thing that is the same size.
 */
@Composable
private fun ShelfRow(
    entries: List<ShelfEntry>,
    columns: Int,
    selection: Set<Long>,
    hand: ShelfHand,
    onOpen: (ShelfEntry) -> Unit,
    /** Told when a finger lands on a cover, so that the book can be read while it is held. */
    onPrewarm: (ShelfEntry) -> Unit,
    /** Told when a cover is held down: the book is picked up. */
    onPickUp: (ShelfEntry, Offset, Dp, Dp, Offset) -> Unit,
    /** Told where the finger goes while the book is carried. */
    onCarry: (Offset) -> Unit,
    /** Told when the book is let go. */
    onPutDown: () -> Unit,
) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val gap = Spacing.s
        val cellWidth = ((maxWidth - gap * (columns - 1)) / columns).coerceAtLeast(1.dp)
        val sizes = entries.map { ShelfSizes.sizeOf(it.book) }
        val tallest = sizes.maxOfOrNull { it.height } ?: 1f
        val rowHeight = cellWidth * tallest
        val colors = Leaf.colors
        Column(Modifier.fillMaxWidth()) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(rowHeight + PLANK_HEIGHT + PLANK_SHADE)
                    .shelfPlank(PLANK_HEIGHT, PLANK_SHADE),
            ) {
                Row(
                    Modifier
                        .align(Alignment.BottomStart)
                        .padding(bottom = PLANK_HEIGHT + PLANK_SHADE),
                    horizontalArrangement = Arrangement.spacedBy(BOOK_GAP),
                    verticalAlignment = Alignment.Bottom,
                ) {
                    entries.forEachIndexed { index, entry ->
                        ShelfBook(
                            entry = entry,
                            width = cellWidth * sizes[index].width,
                            height = cellWidth * sizes[index].height,
                            selected = entry.book.id in selection,
                            carried = entry.book.id == hand.carried?.id,
                            hand = hand,
                            onOpen = { onOpen(entry) },
                            onPrewarm = { onPrewarm(entry) },
                            onPickUp = { grab, bookWidth, bookHeight, origin ->
                                onPickUp(entry, grab, bookWidth, bookHeight, origin)
                            },
                            onCarry = onCarry,
                            onPutDown = onPutDown,
                        )
                    }
                }
            }
            // The name on the shelf, written under the book it belongs to.
            Box(
                Modifier
                    .fillMaxWidth()
                    .padding(top = Spacing.xs),
            ) {
                var x = 0.dp
                entries.forEachIndexed { index, entry ->
                    Column(
                        Modifier
                            .offset(x = x)
                            .width(cellWidth * sizes[index].width),
                    ) {
                        LeafText(
                            text = entry.book.title,
                            style = Leaf.type.excerpt,
                            color = Leaf.colors.ink,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (entry.book.author.isNotBlank()) {
                            LeafText(
                                text = entry.book.author,
                                style = Leaf.type.labelSmall,
                                color = Leaf.colors.inkFaint,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    x += cellWidth * sizes[index].width + BOOK_GAP
                }
            }
        }
    }
}

/**
 * One book on the shelf.
 *
 * It is a printed object: it has an edge, a shadow of its own, the fold of its spine, and the
 * line that says how far the reader has got.
 */
@Composable
private fun ShelfBook(
    entry: ShelfEntry,
    width: Dp,
    height: Dp,
    selected: Boolean,
    /** Whether this book is the one in the reader's hand. */
    carried: Boolean,
    hand: ShelfHand,
    onOpen: () -> Unit,
    /** Told when the finger lands on the cover: the book starts to be read right there. */
    onPrewarm: () -> Unit,
    /** Told when the cover is held down: the book is picked up. */
    onPickUp: (Offset, Dp, Dp, Offset) -> Unit,
    /** Told where the finger goes while the book is carried. */
    onCarry: (Offset) -> Unit,
    /** Told when the book is let go. */
    onPutDown: () -> Unit,
) {
    val shape = RoundedCornerShape(5.dp)
    // Where the cover stands on the screen, so that the places the finger reports can be put
    // on the screen and not only on the cover.
    var bounds by remember { mutableStateOf<Rect?>(null) }
    // A book that leaves the screen leaves its place behind: a carried book is not to be put
    // down where a book stood a moment ago.
    DisposableEffect(entry.book.id) {
        onDispose { hand.slots.remove(entry.book.id) }
    }
    Box(
        Modifier
            .width(width)
            .height(height)
            .shadow(
                elevation = 12.dp,
                shape = shape,
                clip = false,
                ambientColor = Leaf.colors.shadow,
                spotColor = Leaf.colors.shadow,
            )
            .clip(shape)
            .then(
                if (selected) {
                    Modifier.border(2.dp, Leaf.colors.river, shape)
                } else {
                    Modifier
                },
            )
            // The book that is in the hand is only a ghost on the shelf: it is really in the
            // reader's hand, and it will be put down somewhere else.
            .alpha(if (carried) 0.28f else 1f)
            .onGloballyPositioned {
                val rect = it.boundsInRoot()
                bounds = rect
                // Where the book stands, so that a carried book can be put down where the
                // finger is.
                hand.slots[entry.book.id] = rect
                BookOpenOrigin.record(entry.book, rect)
            }
            // The hold is measured by the application and not by the device, so a finger
            // that rests on a cover is a hold even on a screen whose touch layer reports
            // every press as a click. What the finger does after the hold is followed as
            // well: the book is picked up and carried by the finger.
            .pressHoldDragClickable(
                onPressStart = onPrewarm,
                onTap = onOpen,
                onHold = { at ->
                    val topLeft = bounds?.topLeft ?: Offset.Zero
                    onPickUp(at, width, height, topLeft + at)
                },
                onDrag = { at -> onCarry((bounds?.topLeft ?: Offset.Zero) + at) },
                onRelease = { onPutDown() },
            ),
    ) {
        BookCover(
            title = entry.book.title,
            author = entry.book.author,
            coverPath = entry.book.coverPath,
            modifier = Modifier.fillMaxSize(),
            cornerRadius = 5.dp,
            spine = true,
            pages = true,
            label = true,
            labelHeight = (height * 0.26f).coerceIn(22.dp, 40.dp),
        )
        // How far the reader has got: a thin line along the foot of the cover.
        entry.progress?.takeIf { it.isStarted }?.let {
            Box(
                Modifier
                    .align(Alignment.BottomStart)
                    .fillMaxWidth()
                    .height(3.dp)
                    .background(Leaf.colors.river),
            )
        }
        if (selected) {
            Box(
                Modifier
                    .align(Alignment.TopEnd)
                    .padding(6.dp)
                    .size(22.dp)
                    .clip(CircleShape)
                    .background(Leaf.colors.river),
                contentAlignment = Alignment.Center,
            ) {
                LeafIcon(Icons.Outlined.Check, contentDescription = null, tint = Leaf.colors.riverInk, modifier = Modifier.size(14.dp))
            }
        }
        val progress = entry.progress
        if (progress != null && progress.isFinished) {
            Box(
                Modifier
                    .align(Alignment.TopStart)
                    .padding(6.dp)
                    .clip(RoundedCornerShape(4.dp))
                    .background(Leaf.colors.riverSoft.copy(alpha = 0.94f))
                    .padding(horizontal = 6.dp, vertical = 2.dp),
            ) {
                LeafText(text = "读完", style = Leaf.type.labelSmall, color = Leaf.colors.riverInkSoft)
            }
        }
    }
}

@Composable
private fun SelectionBar(
    count: Int,
    onClose: () -> Unit,
    onSelectAll: () -> Unit,
    onGroup: () -> Unit,
    onDelete: () -> Unit,
) {
    LeafTopBar(
        title = "已选 ${count} 本",
        compact = true,
        navigationIcon = { LeafIconButton(Icons.Outlined.Close, "取消选择", onClose) },
        actions = {
            LeafButton(text = "全选", onClick = onSelectAll, style = LeafButtonStyle.Ghost)
            LeafIconButton(Icons.Outlined.Add, "加入分组", onGroup)
            LeafIconButton(Icons.Outlined.Delete, "删除", onDelete, tint = Leaf.colors.ember)
        },
    )
}

@Composable
private fun SearchBar(query: String, onQueryChange: (String) -> Unit, onClose: () -> Unit) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    Column(
        Modifier
            .fillMaxWidth()
            .background(Leaf.colors.paper)
            .padding(horizontal = Spacing.l, vertical = Spacing.s),
    ) {
        LeafTextField(
            value = query,
            onValueChange = onQueryChange,
            label = "搜索书架",
            placeholder = "书名或作者",
            leading = { LeafIcon(Icons.Outlined.Search, contentDescription = null, tint = Leaf.colors.inkFaint, modifier = Modifier.size(18.dp)) },
            trailing = { LeafIconButton(Icons.Outlined.Close, "关闭搜索", onClose) },
            focusRequester = focus,
        )
    }
}

@Composable
private fun SortMenu(
    sort: BookSort,
    /** Whether the shelf is standing in the order the reader put the books in. */
    manual: Boolean,
    onSelect: (BookSortField) -> Unit,
) {
    val labels = mapOf(
        BookSortField.LAST_READ to "最近阅读",
        BookSortField.ADDED to "加入时间",
        BookSortField.TITLE to "书名",
        BookSortField.AUTHOR to "作者",
        BookSortField.PROGRESS to "阅读进度",
    )
    if (manual) {
        LeafText(
            text = "书架现在按拖动的次序摆着；选一种排法，就回到按排法排。",
            style = Leaf.type.bodySmall,
            color = Leaf.colors.inkMuted,
            modifier = Modifier.padding(horizontal = Spacing.m, vertical = Spacing.xs),
        )
    }
    BookSortField.entries.forEach { field ->
        LeafMenuItem(
            text = labels.getValue(field) +
                if (sort.field == field) " · ${if (sort.ascending) "升序" else "降序"}" else "",
            selected = sort.field == field,
            onClick = { onSelect(field) },
        )
    }
}

@Composable
private fun GroupDialog(
    group: BookGroup,
    onRename: (String) -> Unit,
    onDelete: () -> Unit,
    onDismiss: () -> Unit,
) {
    var renaming by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    if (renaming) {
        TextPromptDialog(
            visible = true,
            title = "重命名分组",
            initial = group.name,
            confirmLabel = "保存",
            label = "分组名称",
            onConfirm = onRename,
            onDismiss = onDismiss,
        )
    } else if (confirmDelete) {
        LeafDialog(
            visible = true,
            onDismissRequest = onDismiss,
            title = "删除分组「${group.name}」？",
            text = {
                LeafText(
                    text = "分组里的书会回到书架上，不会被删除。",
                    style = Leaf.type.body,
                    color = Leaf.colors.inkMuted,
                )
            },
            confirmLabel = "删除",
            onConfirm = onDelete,
            dismissLabel = "取消",
            onDismiss = onDismiss,
            confirmStyle = LeafButtonStyle.Danger,
        )
    } else {
        LeafDialog(
            visible = true,
            onDismissRequest = onDismiss,
            title = group.name,
            text = {
                LeafText(
                    text = "分组里的书始终留在书架上，分组只是一层筛选。",
                    style = Leaf.type.body,
                    color = Leaf.colors.inkMuted,
                )
            },
            confirmLabel = "重命名",
            onConfirm = { renaming = true },
            dismissLabel = "删除分组",
            onDismiss = {
                confirmDelete = true
            },
        )
    }
}

@Composable
private fun ArchivedDialog(
    visible: Boolean,
    archived: List<ShelfEntry>,
    /** Told which books are to be taken out of the box and put back on the shelf. */
    onRestore: (List<Long>) -> Unit,
    /** Told that a book in the box is to be read. */
    onOpen: (ShelfEntry) -> Unit,
    onDismiss: () -> Unit,
) {
    // The books that are picked in the box: these are the ones that are taken out of it.
    var picked by remember { mutableStateOf(emptySet<Long>()) }
    // A book that is taken out of the box is no longer in it, and is let go of.
    LaunchedEffect(archived) {
        val there = archived.mapTo(HashSet()) { it.book.id }
        picked = picked.intersect(there)
    }
    LeafDialog(
        visible = visible,
        onDismissRequest = onDismiss,
        title = "归档的书",
        text = {
            Column(Modifier.fillMaxWidth()) {
                if (archived.isEmpty()) {
                    LeafText(
                        text = "箱子是空的。把书拖到书架末端的归档箱里，它就收起来了；再点开箱子，它就回来了。",
                        style = Leaf.type.body,
                        color = Leaf.colors.inkMuted,
                    )
                } else {
                    LeafText(
                        text = "点一本书就是把它挑出来，右侧的「取回」把它放回书架。",
                        style = Leaf.type.bodySmall,
                        color = Leaf.colors.inkMuted,
                    )
                    archived.forEach { entry ->
                        val isPicked = entry.book.id in picked
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .pressable {
                                    picked = if (isPicked) picked - entry.book.id else picked + entry.book.id
                                }
                                .padding(vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            BookCover(
                                title = entry.book.title,
                                author = entry.book.author,
                                coverPath = entry.book.coverPath,
                                modifier = Modifier.size(width = 32.dp, height = 46.dp),
                                cornerRadius = 3.dp,
                            )
                            Spacer(Modifier.width(Spacing.m))
                            LeafText(
                                text = entry.book.title,
                                style = Leaf.type.body,
                                color = Leaf.colors.ink,
                                modifier = Modifier.weight(1f),
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                            // A book in the box can be read as well as taken out of it.
                            LeafIconButton(
                                icon = Icons.AutoMirrored.Outlined.MenuBook,
                                contentDescription = "阅读《${entry.book.title}》",
                                onClick = { onOpen(entry) },
                            )
                            if (isPicked) {
                                LeafIcon(Icons.Outlined.Check, contentDescription = null, tint = Leaf.colors.river, modifier = Modifier.size(18.dp))
                            } else {
                                LeafIcon(Icons.Outlined.Unarchive, contentDescription = null, tint = Leaf.colors.inkFaint, modifier = Modifier.size(16.dp))
                            }
                        }
                    }
                }
            }
        },
        confirmLabel = if (picked.isEmpty()) "取回所选" else "取回所选（${picked.size}）",
        onConfirm = { onRestore(picked.toList()) },
        dismissLabel = "关闭",
        onDismiss = onDismiss,
    )
}
