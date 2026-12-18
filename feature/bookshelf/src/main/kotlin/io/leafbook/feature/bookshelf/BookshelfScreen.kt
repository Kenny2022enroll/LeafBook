package io.leafbook.feature.bookshelf

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Archive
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import io.leafbook.core.data.AppGraph
import io.leafbook.core.data.ShelfGroups
import io.leafbook.core.data.describe
import io.leafbook.core.model.BookGroup
import io.leafbook.core.model.BookSort
import io.leafbook.core.model.BookSortField
import io.leafbook.core.model.ShelfEntry
import io.leafbook.core.model.ShelfSizes
import io.leafbook.core.ui.component.BookCover
import io.leafbook.core.ui.gesture.pressClickable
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

/** The shelf, wired to the graph. */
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
    var confirmDelete by remember { mutableStateOf(false) }
    var showArchived by remember { mutableStateOf(false) }
    var showSortMenu by remember { mutableStateOf(false) }
    var showOverflow by remember { mutableStateOf(false) }
    var showGroupManager by remember { mutableStateOf(false) }

    val importer = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        viewModel.import(uris)
    }

    LeafScaffold(
        topBar = {
            if (state.selecting) {
                SelectionBar(
                    count = state.selection.size,
                    onClose = viewModel::clearSelection,
                    onSelectAll = viewModel::selectAll,
                    onArchive = { viewModel.archiveSelected(true) },
                    onGroup = { showGroupPicker = true },
                    onDelete = { confirmDelete = true },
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
                                text = "归档${if (state.archived.isEmpty()) "" else "（${state.archived.size}）"}",
                                leading = Icons.Outlined.Archive,
                                onClick = {
                                    showOverflow = false
                                    showArchived = true
                                },
                            )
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
                state.books.isEmpty() -> EmptyState(
                    title = if (state.query.isBlank()) "书架还是空的" else "没有找到“${state.query}”",
                    body = if (state.query.isBlank()) {
                        "导入 EPUB、TXT、FB2 或 Markdown 文件开始阅读。书会复制到应用自己的目录里，原文件删掉也不影响。"
                    } else {
                        "换个词试试，或者清空搜索。"
                    },
                    icon = Icons.Outlined.Upload,
                    actionLabel = if (state.query.isBlank()) "导入书籍" else null,
                    onAction = if (state.query.isBlank()) {
                        { importer.launch(arrayOf("*/*")) }
                    } else {
                        null
                    },
                    modifier = Modifier.fillMaxSize(),
                )
                else -> ShelfGrid(
                    state = state,
                    viewModel = viewModel,
                    // The box and the ledger are the end of the whole shelf; a group or a search is
                    // a part of it, and shows books only.
                    showEnd = state.query.isBlank() && state.selectedGroup == ShelfGroups.ALL && !state.selecting,
                    onArchive = { showArchived = true },
                    onStats = onStats,
                )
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

    LeafDialog(
        visible = confirmDelete,
        onDismissRequest = { confirmDelete = false },
        title = "删除 ${state.selection.size} 本书？",
        text = {
            LeafText(
                text = "书、书签、划线和阅读记录都会删除，无法恢复。原文件如果还在，可以重新导入。",
                style = Leaf.type.body,
                color = Leaf.colors.inkMuted,
            )
        },
        confirmLabel = "删除",
        onConfirm = {
            confirmDelete = false
            viewModel.deleteSelected()
        },
        dismissLabel = "取消",
        onDismiss = { confirmDelete = false },
        confirmStyle = LeafButtonStyle.Danger,
    )

    ArchivedDialog(
        visible = showArchived,
        archived = state.archived,
        selected = state.selection,
        onRestore = { viewModel.archiveSelected(false) },
        onOpen = { viewModel.openArchived(it) },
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
 * It is a book itself: a blank volume standing on a short plank in the corner of the shelf, with
 * room for one more written on its cover. A book is the one thing a reader looks for on a shelf.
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
        Box(
            Modifier
                .padding(top = 1.dp)
                .size(width = 64.dp, height = PLANK_HEIGHT + 2.dp)
                .shelfPlank(PLANK_HEIGHT, 2.dp),
        )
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

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ShelfGrid(
    state: BookshelfUiState,
    viewModel: BookshelfViewModel,
    showEnd: Boolean,
    onArchive: () -> Unit,
    onStats: () -> Unit,
) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        // The shelf follows the screen - turned, folded open, set on a tablet - so that a cover
        // keeps the size a cover should have. A number the reader has named is kept instead.
        val columns = ShelfSizes.columnsOn(state.autoColumns, state.columns, maxWidth.value)
        val rows = remember(state.books, columns) { state.books.chunked(columns) }
        LazyColumn(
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
                    onOpen = { viewModel.open(it) },
                    onLongPress = { viewModel.toggleSelection(it.book.id) },
                    onPrewarm = { viewModel.prewarm(it.book.id) },
                )
            }
            if (showEnd) {
                item(key = "shelf-end") {
                    ShelfEnd(columns = columns, archived = state.archived.size, streak = state.streak, onArchive = onArchive, onStats = onStats)
                }
            }
        }
    }
}

/**
 * The end of the shelf: the box books are put away in, and the ledger that says how much has
 * been read.
 *
 * They stand on a plank of their own, under the last row of books, and they carry their names
 * under them the way the books do - a thing on a shelf that does not say what it is is a
 * decoration.
 */
@Composable
private fun ShelfEnd(
    columns: Int,
    archived: Int,
    streak: Int,
    onArchive: () -> Unit,
    onStats: () -> Unit,
) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val cell = ((maxWidth - Spacing.s * (columns - 1)) / columns).coerceAtLeast(1.dp)
        val boxWidth = cell
        val boxHeight = cell * 0.62f
        val ledgerWidth = cell * 0.58f
        val ledgerHeight = cell * 1.16f
        Column(Modifier.fillMaxWidth()) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(ledgerHeight + PLANK_HEIGHT + PLANK_SHADE)
                    .shelfPlank(PLANK_HEIGHT, PLANK_SHADE),
            ) {
                Row(
                    Modifier
                        .align(Alignment.BottomStart)
                        .padding(bottom = PLANK_HEIGHT + PLANK_SHADE)
                        // A little more room than between two books: these are not books.
                        .padding(end = Spacing.xs),
                    horizontalArrangement = Arrangement.spacedBy(BOOK_GAP),
                    verticalAlignment = Alignment.Bottom,
                ) {
                    Ledger(width = ledgerWidth, height = ledgerHeight, streak = streak, onClick = onStats)
                    ArchiveBox(width = boxWidth, height = boxHeight, count = archived, onClick = onArchive)
                }
            }
            // The names, each under the thing it belongs to: set by place, as a book's name is.
            Box(Modifier.fillMaxWidth().padding(top = Spacing.xs)) {
                var x = 0.dp
                listOf(
                    Triple("阅读统计", if (streak > 0) "连续 ${streak} 天" else "读过多少", ledgerWidth),
                    Triple("归档", if (archived > 0) "${archived} 本" else "空的", boxWidth),
                ).forEach { (name, under, thingWidth) ->
                    ShelfEndName(
                        name = name,
                        under = under,
                        width = thingWidth,
                        modifier = Modifier.offset(x = x),
                    )
                    x += thingWidth + BOOK_GAP
                }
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
private fun ArchiveBox(width: Dp, height: Dp, count: Int, onClick: () -> Unit) {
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
            .pressable(role = Role.Button) { onClick() }
            .semantics { contentDescription = if (count > 0) "归档，$count 本" else "归档，空的" },
        contentAlignment = Alignment.Center,
    ) {
        // The label on the front of the box.
        Column(
            Modifier
                .padding(top = height * 0.14f)
                .clip(RoundedCornerShape(2.dp))
                .background(colors.leaf)
                .border(1.dp, colors.rule, RoundedCornerShape(2.dp))
                .padding(horizontal = 6.dp, vertical = 2.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            LeafText(text = "归档", style = Leaf.type.labelSmall, color = colors.ink, maxLines = 1)
            LeafText(text = if (count > 0) "${count} 本" else "空的", style = Leaf.type.labelSmall, color = colors.inkMuted, maxLines = 1)
        }
    }
}

/**
 * The ledger: a slim volume that keeps count of the reading.
 *
 * The days in a row are written on its cover, so that the streak is something the reader passes
 * on the shelf rather than a number to go and look for.
 */
@Composable
private fun Ledger(width: Dp, height: Dp, streak: Int, onClick: () -> Unit) {
    val colors = Leaf.colors
    val cover = Brush.verticalGradient(listOf(colors.riverSoft, lerp(colors.riverSoft, colors.river, 0.45f)))
    val ink = colors.riverInkSoft
    val shape = RoundedCornerShape(5.dp)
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
            .background(cover)
            .pressable(role = Role.Button) { onClick() }
            .semantics { contentDescription = "阅读统计" },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier
                .align(Alignment.CenterStart)
                .fillMaxHeight()
                .width(4.dp)
                .background(Brush.horizontalGradient(listOf(Color.Black.copy(alpha = 0.22f), Color.Transparent))),
        )
        // A ruled line across the foot of the cover, as on a ledger page.
        Box(
            Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = height * 0.14f)
                .fillMaxWidth(0.6f)
                .height(1.dp)
                .background(ink.copy(alpha = 0.35f)),
        )
        Column(
            Modifier.padding(horizontal = 5.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            LeafText(
                text = if (streak > 0) "$streak" else "阅读",
                style = Leaf.type.numeric,
                color = ink,
                maxLines = 1,
            )
            LeafText(
                text = if (streak > 0) "天连续" else "统计",
                style = Leaf.type.labelSmall,
                color = ink,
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
    onOpen: (ShelfEntry) -> Unit,
    onLongPress: (ShelfEntry) -> Unit,
    /** Told when a finger lands on a cover, so that the book can be read while it is held. */
    onPrewarm: (ShelfEntry) -> Unit,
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
                            onOpen = { onOpen(entry) },
                            onLongPress = { onLongPress(entry) },
                            onPrewarm = { onPrewarm(entry) },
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
    onOpen: () -> Unit,
    onLongPress: () -> Unit,
    /** Told when the finger lands on the cover: the book starts to be read right there. */
    onPrewarm: () -> Unit,
) {
    val shape = RoundedCornerShape(5.dp)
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
            .onGloballyPositioned { BookOpenOrigin.record(entry.book, it.boundsInRoot()) }
            // The hold is measured by the application and not by the device, so a finger
            // that rests on a cover is a hold even on a screen whose touch layer reports
            // every press as a click.
            .pressClickable(onClick = onOpen, onLongClick = onLongPress, onPressStart = onPrewarm),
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
    onArchive: () -> Unit,
    onGroup: () -> Unit,
    onDelete: () -> Unit,
) {
    LeafTopBar(
        title = "已选 ${count} 本",
        compact = true,
        navigationIcon = { LeafIconButton(Icons.Outlined.Close, "取消选择", onClose) },
        actions = {
            LeafButton(text = "全选", onClick = onSelectAll, style = LeafButtonStyle.Ghost)
            LeafIconButton(Icons.Outlined.Archive, "归档", onArchive)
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
    onSelect: (BookSortField) -> Unit,
) {
    val labels = mapOf(
        BookSortField.LAST_READ to "最近阅读",
        BookSortField.ADDED to "加入时间",
        BookSortField.TITLE to "书名",
        BookSortField.AUTHOR to "作者",
        BookSortField.PROGRESS to "阅读进度",
    )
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
    selected: Set<Long>,
    onRestore: () -> Unit,
    onOpen: (ShelfEntry) -> Unit,
    onDismiss: () -> Unit,
) {
    LeafDialog(
        visible = visible,
        onDismissRequest = onDismiss,
        title = "归档的书",
        text = {
            Column(Modifier.fillMaxWidth()) {
                if (archived.isEmpty()) {
                    LeafText(
                        text = "没有归档的书。在书架上选中书后可以放进归档，书架会更清爽。",
                        style = Leaf.type.body,
                        color = Leaf.colors.inkMuted,
                    )
                } else {
                    archived.forEach { entry ->
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .combinedClickable(onClick = { onOpen(entry) }, onLongClick = { })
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
                            if (entry.book.id in selected) {
                                LeafIcon(Icons.Outlined.Check, contentDescription = null, tint = Leaf.colors.river, modifier = Modifier.size(18.dp))
                            } else {
                                LeafIcon(Icons.Outlined.Unarchive, contentDescription = null, tint = Leaf.colors.inkFaint, modifier = Modifier.size(16.dp))
                            }
                        }
                    }
                }
            }
        },
        confirmLabel = "取回所选",
        onConfirm = onRestore,
        dismissLabel = "关闭",
        onDismiss = onDismiss,
    )
}
