package io.leafbook.feature.settings

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.MenuBook
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.CloudSync
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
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
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import io.leafbook.core.data.AppGraph
import io.leafbook.core.sync.SyncStatus
import io.leafbook.core.model.Book
import io.leafbook.core.model.BookFormat
import io.leafbook.core.model.ShelfEntry
import io.leafbook.core.model.ShelfSizes
import io.leafbook.core.ui.component.BookCover
import io.leafbook.core.ui.component.LeafButton
import io.leafbook.core.ui.component.LeafButtonStyle
import io.leafbook.core.ui.component.LeafChip
import io.leafbook.core.ui.component.LeafIcon
import io.leafbook.core.ui.component.LeafIconButton
import io.leafbook.core.ui.component.LeafPanel
import io.leafbook.core.ui.component.LeafScaffold
import io.leafbook.core.ui.component.LeafSnackbarHost
import io.leafbook.core.ui.component.LeafSnackbarHostState
import io.leafbook.core.ui.component.LeafText
import io.leafbook.core.ui.component.LeafTextButton
import io.leafbook.core.ui.component.LeafTextField
import io.leafbook.core.ui.component.LeafTopBar
import io.leafbook.core.ui.component.NoticeBar
import io.leafbook.core.ui.component.SettingsRow
import io.leafbook.core.ui.component.SliderRow
import io.leafbook.core.ui.component.SwitchRow
import io.leafbook.core.ui.component.Tag
import io.leafbook.core.ui.component.pressable
import io.leafbook.core.ui.component.shelfPlank
import io.leafbook.core.ui.text.Formats
import io.leafbook.core.ui.text.systemLanguage
import io.leafbook.core.ui.theme.Leaf
import io.leafbook.core.ui.theme.Spacing
import io.leafbook.core.ui.theme.Widths

@Composable
fun SettingsRoute(graph: AppGraph, onBack: () -> Unit) {
    val context = LocalContext.current
    val viewModel: SettingsViewModel = viewModel(factory = SettingsViewModel.Factory(graph, context))
    val state by viewModel.state.collectAsStateWithLifecycle()
    val snackbar = remember { LeafSnackbarHostState() }

    LaunchedEffect(viewModel) {
        viewModel.eventFlow.collect { event ->
            when (event) {
                is SettingsEvent.Message -> snackbar.showSnackbar(event.text)
            }
        }
    }

    SettingsScreen(state = state, viewModel = viewModel, snackbar = snackbar, onBack = onBack)
}

@Composable
fun SettingsScreen(
    state: SettingsUiState,
    viewModel: SettingsViewModel,
    snackbar: LeafSnackbarHostState,
    onBack: () -> Unit,
) {
    var syncExpanded by remember { mutableStateOf(false) }
    var webExpanded by remember { mutableStateOf(false) }
    var aiExpanded by remember { mutableStateOf(false) }
    var aboutExpanded by remember { mutableStateOf(false) }
    // The shelf follows the screen, and so does the picture of it: turn the device, or fold it
    // open, and the row on this screen changes with the row on the shelf.
    val columns = ShelfSizes.columnsOn(
        automatic = state.settings.shelfAutoColumns,
        chosen = state.settings.gridColumns,
        widthDp = LocalConfiguration.current.screenWidthDp.toFloat(),
    )
    val version = state.versionName.ifBlank { "0.1.0" }
    // The address of the web reader is in the notification bar; without the permission to
    // post notifications it is not, so it is asked for when the reader turns the server on.
    val context = LocalContext.current
    val notificationPermission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { }

    LeafScaffold(
        topBar = {
            LeafTopBar(
                title = "设置",
                compact = true,
                navigationIcon = { LeafIconButton(Icons.AutoMirrored.Outlined.ArrowBack, "返回", onBack) },
            )
        },
        snackbarHost = { LeafSnackbarHost(snackbar) },
    ) { padding ->
        // The drawers keep the width of a desk drawer: on a tablet they stand in the middle of
        // the paper rather than stretching to its edges.
        Box(
            Modifier
                .padding(padding)
                .fillMaxSize()
                .verticalScroll(rememberScrollState()),
            contentAlignment = Alignment.TopCenter,
        ) {
            Column(Modifier.widthIn(max = Widths.content).fillMaxWidth()) {
                // ---- shelf and goals -------------------------------------------------------------
                Drawer(icon = Icons.AutoMirrored.Outlined.MenuBook, title = "书架与目标") {
                    ShelfPeek(shelf = state.shelf, columns = columns)
                    val automatic = state.settings.shelfAutoColumns
                    SettingsRow(
                        title = "每行本数",
                        subtitle = if (automatic) {
                            "随屏幕宽度调整：手机一排三本，屏幕越宽放得越多"
                        } else {
                            "已固定为 $columns 本，屏幕变宽也不会多放"
                        },
                        trailing = {
                            LeafText(
                                text = if (automatic) "自动 · $columns 本" else "$columns 本",
                                style = Leaf.type.bodySmall,
                                color = Leaf.colors.inkMuted,
                            )
                        },
                    )
                    ColumnChoices(
                        automatic = automatic,
                        columns = state.settings.gridColumns,
                        onSelect = viewModel::setColumns,
                    )
                    SettingsRow(
                        title = "书架上的书",
                        trailing = {
                            LeafText(text = "${state.bookCount} 本", style = Leaf.type.bodySmall, color = Leaf.colors.inkMuted)
                        },
                    )
                    SliderRow(
                        title = "每日阅读目标",
                        value = state.settings.dailyGoalMinutes.toFloat(),
                        onValueChange = { value -> viewModel.updateSettings { it.copy(dailyGoalMinutes = value.toInt()) } },
                        valueRange = 0f..180f,
                        steps = 35,
                        valueText = if (state.settings.dailyGoalMinutes == 0) "不设目标" else "${state.settings.dailyGoalMinutes} 分钟",
                    )
                    NoticeBar("字号、行距、页边距和纸张颜色在阅读界面的「Aa」里调整；每本书打开时都会用同样的设置。")
                }

                // ---- WebDAV sync -----------------------------------------------------------------
                val syncConfigured = state.webDav.isConfigured
                Drawer(
                    icon = Icons.Outlined.CloudSync,
                    title = "同步（自建 WebDAV）",
                    expanded = syncExpanded,
                    onToggle = { syncExpanded = !syncExpanded },
                    summary = {
                        StatusTag(set = syncConfigured, setLabel = "已设置", unsetLabel = "未设置")
                        Spacer(Modifier.width(Spacing.s))
                        LeafText(
                            text = when {
                                !syncConfigured -> "进度与笔记同步到自己的服务器"
                                state.settings.autoSyncEnabled -> "打开应用及改动后自动同步"
                                else -> "自动同步未开"
                            },
                            style = Leaf.type.bodySmall,
                            color = Leaf.colors.inkMuted,
                            modifier = Modifier.weight(1f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        // The one thing a set-up drawer is for can be done without opening it.
                        if (syncConfigured) {
                            LeafTextButton(text = "立即同步", onClick = viewModel::syncNow, enabled = !state.syncing)
                        }
                    },
                ) {
                    LeafText(
                        text = "用自己的 WebDAV（群晖、Nextcloud、坚果云、Apache mod_dav 等）同步阅读进度、划线笔记和设置。" +
                            "书本原件和封面也会传到这台服务器（下面可以关掉），按内容校验值去重，另一台设备缺哪本才下载哪本。自建同步永久免费。",
                        style = Leaf.type.bodySmall,
                        color = Leaf.colors.inkMuted,
                        modifier = Modifier.padding(horizontal = Spacing.l, vertical = Spacing.s),
                    )
                    // How the last automatic sync stood. Automatic syncing happens where
                    // nobody is looking, so this is the one thing that says it happened.
                    SyncStatusLine(state.syncStatus)
                    Field(
                        label = "服务器地址",
                        value = state.webDav.url,
                        placeholder = "example.com/dav 或 192.168.1.5:5006/dav",
                        onValueChange = { value -> viewModel.updateWebDav { it.copy(url = value.trim()) } },
                    )
                    LeafText(
                        text = "地址可以不带 https://，App 会先试安全连接、再试普通连接；测通之后会自动记下能用那个。",
                        style = Leaf.type.labelSmall,
                        color = Leaf.colors.inkFaint,
                        modifier = Modifier.padding(horizontal = Spacing.l, vertical = Spacing.xs),
                    )
                    Field(
                        label = "用户名",
                        value = state.webDav.username,
                        placeholder = "可以留空",
                        contentType = ContentType.Username,
                        onValueChange = { value -> viewModel.updateWebDav { it.copy(username = value) } },
                    )
                    SecretField(
                        label = "密码",
                        value = state.webDav.password,
                        contentType = ContentType.Password,
                        onValueChange = { value -> viewModel.updateWebDav { it.copy(password = value) } },
                    )
                    Field(
                        label = "同步文件夹",
                        value = state.webDav.remoteDir,
                        placeholder = "/leafbook",
                        onValueChange = { value -> viewModel.updateWebDav { it.copy(remoteDir = value.trim().ifEmpty { "/leafbook" }) } },
                    )
                    SwitchRow(
                        title = "允许自签名证书",
                        subtitle = "家里的 NAS 常用自签名证书；打开后不再校验证书，密码仍走加密连接（仅在你信任这个地址时打开）",
                        checked = state.webDav.allowSelfSigned,
                        onCheckedChange = { on -> viewModel.updateWebDav { it.copy(allowSelfSigned = on) } },
                    )
                    SwitchRow(
                        title = "同步书本原件与封面",
                        subtitle = "按文件哈希去重，仅在缺失时传输，不重复消耗坚果云流量",
                        checked = state.webDav.syncBooks,
                        onCheckedChange = { on -> viewModel.updateWebDav { it.copy(syncBooks = on) } },
                    )
                    SwitchRow(
                        title = "云同步格式兼容",
                        subtitle = "多写一份别的软件认识的东西：每本书的元数据、封面副本和一份书库目录",
                        checked = state.webDav.compatFormat,
                        onCheckedChange = { on -> viewModel.setCompatFormat(on) },
                    )
                    LeafText(
                        text = "打开后，同步目录里会多出一个 library 文件夹：里面是每本书的 OPF 元数据和封面副本，" +
                            "还有一份 opds.xml 书库目录，支持 OPDS 的阅读器可以直接浏览。书本体仍然在 books 文件夹里" +
                            "（开着「同步书本原件与封面」时才有），不会多传一份；进度文件里也会多写一个别的阅读器认得的书名标识。",
                        style = Leaf.type.labelSmall,
                        color = Leaf.colors.inkFaint,
                        modifier = Modifier.padding(horizontal = Spacing.l, vertical = Spacing.xs),
                    )
                    SwitchRow(
                        title = "实时无感同步",
                        subtitle = "打开应用及阅读、笔记、书签、设置变更后自动合并增量同步",
                        checked = state.settings.autoSyncEnabled,
                        onCheckedChange = { on ->
                            viewModel.updateSettings { it.copy(autoSyncEnabled = on) }
                            viewModel.updateWebDav { it.copy(autoSync = on) }
                        },
                    )
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = Spacing.l, vertical = Spacing.s),
                        horizontalArrangement = Arrangement.spacedBy(Spacing.s),
                    ) {
                        LeafButton(
                            text = "测试连接",
                            onClick = viewModel::testWebDav,
                            style = LeafButtonStyle.Outline,
                            enabled = !state.testingWebDav,
                            modifier = Modifier.weight(1f),
                        )
                        LeafButton(
                            text = "立即同步",
                            onClick = viewModel::syncNow,
                            enabled = !state.syncing,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }

                // ---- web reader -----------------------------------------------------------------
                Drawer(
                    icon = Icons.Outlined.Language,
                    title = "网页版",
                    expanded = webExpanded,
                    onToggle = { webExpanded = !webExpanded },
                    summary = {
                        StatusTag(set = state.settings.webServerEnabled, setLabel = "已开启", unsetLabel = "已关闭")
                        Spacer(Modifier.width(Spacing.s))
                        LeafText(
                            text = when {
                                state.webServer.running -> state.webServer.address
                                else -> "同一网络里的设备可以用浏览器读书"
                            },
                            style = Leaf.type.bodySmall,
                            color = Leaf.colors.inkMuted,
                            modifier = Modifier.weight(1f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
) {
                    LeafText(
                        text = "手机变成一个小服务器：同一个 Wi-Fi 下的平板、电脑和手机，用浏览器打开上面的地址就能读手机上的书。" +
                            "读到哪里、划了哪些线，都会写回手机；手机锁屏以后也照样能读。",
                        style = Leaf.type.bodySmall,
                        color = Leaf.colors.inkMuted,
                        modifier = Modifier.padding(horizontal = Spacing.l, vertical = Spacing.s),
                    )
                    SwitchRow(
                        title = "在局域网里开网页版",
                        subtitle = "关掉之后，别的设备再打开这个地址就进不来了",
                        checked = state.settings.webServerEnabled,
                        onCheckedChange = { on ->
                            if (on && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
                                PackageManager.PERMISSION_GRANTED
                            ) {
                                notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
                            }
                            viewModel.setWebServerEnabled(on)
                        },
                    )
                    if (state.webServer.running) {
                        LeafText(
                            text = state.webServer.address,
                            style = Leaf.type.title,
                            color = Leaf.colors.ink,
                            modifier = Modifier.padding(horizontal = Spacing.l, vertical = Spacing.xs),
                        )
                    }
                    if (state.webServer.problem.isNotEmpty()) {
                        LeafText(
                            text = state.webServer.problem,
                            style = Leaf.type.bodySmall,
                            color = Leaf.colors.ember,
                            modifier = Modifier.padding(horizontal = Spacing.l, vertical = Spacing.xs),
                        )
                    }
                    SecretField(
                        label = "配对码（可以留空）",
                        value = state.pairingCode,
                        onValueChange = { value -> viewModel.setPairingCode(value) },
                    )
                    LeafText(
                        text = "填了配对码，别的设备要先输入这个码才能读书；留空的话，同一网络里谁都能打开。",
                        style = Leaf.type.labelSmall,
                        color = Leaf.colors.inkFaint,
                        modifier = Modifier.padding(horizontal = Spacing.l, vertical = Spacing.xs),
                    )
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = Spacing.l, vertical = Spacing.s),
                        horizontalArrangement = Arrangement.spacedBy(Spacing.s),
                    ) {
                        LeafButton(
                            text = "换一个配对码",
                            onClick = viewModel::newPairingCode,
                            style = LeafButtonStyle.Outline,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }

                // ---- AI ---------------------------------------------------------------------------
                val aiConfigured = state.ai.apiKey.isNotBlank()
                Drawer(
                    icon = Icons.Outlined.AutoAwesome,
                    title = "AI 助手（自带密钥）",
                    expanded = aiExpanded,
                    onToggle = { aiExpanded = !aiExpanded },
                    summary = {
                        StatusTag(set = aiConfigured, setLabel = "已设置", unsetLabel = "未设置")
                        Spacer(Modifier.width(Spacing.s))
                        LeafText(
                            text = if (aiConfigured) "用自己的接口总结和翻译选中的段落" else "填上自己的接口，用来总结和翻译选中的段落",
                            style = Leaf.type.bodySmall,
                            color = Leaf.colors.inkMuted,
                            modifier = Modifier.weight(1f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                ) {
                    LeafText(
                        text = "用你自己的 OpenAI 兼容接口（OpenAI、Ollama、llama.cpp、代理均可）总结、讲解和翻译选中的段落。" +
                            "密钥加密后只存在这台设备上；没有你的同意，书里的文字不会发往任何地方。",
                        style = Leaf.type.bodySmall,
                        color = Leaf.colors.inkMuted,
                        modifier = Modifier.padding(horizontal = Spacing.l, vertical = Spacing.s),
                    )
                    Field(
                        label = "接口地址",
                        value = state.ai.baseUrl,
                        placeholder = "https://api.openai.com/v1",
                        onValueChange = { value -> viewModel.updateAi { it.copy(baseUrl = value.trim()) } },
                    )
                    SecretField(
                        label = "API 密钥",
                        value = state.ai.apiKey,
                        onValueChange = { value -> viewModel.updateAi { it.copy(apiKey = value.trim()) } },
                    )
                    Field(
                        label = "模型",
                        value = state.ai.model,
                        placeholder = "gpt-4o-mini / qwen2.5:7b …",
                        onValueChange = { value -> viewModel.updateAi { it.copy(model = value.trim()) } },
                    )
                    SwitchRow(
                        title = "每次发送前确认",
                        subtitle = "把选中的原文发出去之前再问一次",
                        checked = state.ai.confirmEachRequest,
                        onCheckedChange = { on -> viewModel.updateAi { it.copy(confirmEachRequest = on) } },
                    )
                    Row(Modifier.fillMaxWidth().padding(horizontal = Spacing.l, vertical = Spacing.s)) {
                        LeafButton(
                            text = "测试连接",
                            onClick = viewModel::testAi,
                            style = LeafButtonStyle.Outline,
                            enabled = !state.testingAi,
                        )
                    }
                }

                // ---- about ------------------------------------------------------------------------
                Drawer(
                    icon = Icons.Outlined.Info,
                    title = "关于",
                    expanded = aboutExpanded,
                    onToggle = { aboutExpanded = !aboutExpanded },
                    summary = {
                        Tag(text = "版本 $version")
                        Spacer(Modifier.width(Spacing.s))
                        LeafText(
                            text = "AGPL-3.0 · 没有账号，也就没有我们的服务器",
                            style = Leaf.type.bodySmall,
                            color = Leaf.colors.inkMuted,
                            modifier = Modifier.weight(1f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                ) {
                    LeafText(
                        text = "叶舟的承诺",
                        style = Leaf.type.label,
                        color = Leaf.colors.inkFaint,
                        modifier = Modifier.padding(horizontal = Spacing.l, vertical = Spacing.s),
                    )
                    LeafText(
                        text = "书只传到你自己的服务器，或者不传。同步是你自己的服务器，AI 是你自己的密钥，没有账号，也就没有我们的服务器。" +
                            "读书卡是唯一为你准备好的、可以被你自己带走的东西：读完了，按一下，它就变成一段可以复制的文字。",
                        style = Leaf.type.bodySmall,
                        color = Leaf.colors.inkMuted,
                        modifier = Modifier.padding(horizontal = Spacing.l, vertical = Spacing.s),
                    )
                    LeafText(
                        text = "数据",
                        style = Leaf.type.label,
                        color = Leaf.colors.inkFaint,
                        modifier = Modifier.padding(horizontal = Spacing.l, vertical = Spacing.s),
                    )
                    LeafText(
                        text = "书、阅读记录、划线和密钥都在本机。卸载应用会删除书架上的书；导入的文件已经复制进应用目录，原文件可以放心删除。" +
                            "如果需要带走的备份，导出功能还在路上。",
                        style = Leaf.type.bodySmall,
                        color = Leaf.colors.inkMuted,
                        modifier = Modifier.padding(horizontal = Spacing.l, vertical = Spacing.s),
                    )
                    LeafText(
                        text = "LeafBook 是一叶小舟：书在岸上，人从水上走。",
                        style = Leaf.type.excerpt,
                        color = Leaf.colors.inkMuted,
                        modifier = Modifier.padding(horizontal = Spacing.l, vertical = Spacing.l),
                    )
                }

                Spacer(Modifier.height(Spacing.huge))
            }
        }
    }
}

/** How many books the reader may name for a row, and the choice that leaves it to the shelf. */
private val COLUMN_CHOICES = listOf(ShelfSizes.AUTO_COLUMNS, 2, 3, 4, 5, 6, 7, 8)

/** The plank of the shelf in the picture, and the shadow under it. */
private val PLANK_HEIGHT = 9.dp
private val PLANK_SHADE = 6.dp

/** Books that stand in for the shelf's own when the shelf is empty, so that the picture still shows a shelf. */
private val SAMPLE_SHELF = listOf(
    "论语" to "孔子",
    "小王子" to "圣埃克苏佩里",
    "百年孤独" to "加西亚·马尔克斯",
    "人类简史" to "尤瓦尔·赫拉利",
    "红楼梦" to "曹雪芹",
    "呐喊" to "鲁迅",
    "边城" to "沈从文",
    "朝花夕拾" to "鲁迅",
).mapIndexed { index, (title, author) ->
    ShelfEntry(
        book = Book(
            id = -(index + 1).toLong(),
            filePath = "",
            title = title,
            author = author,
            format = BookFormat.EPUB,
            // A shelf of books that are not all the same size reads as a shelf.
            totalChars = 60_000L * (index + 1),
        ),
        progress = null,
    )
}

/**
 * How the last sync stood.
 *
 * The automatic sync runs where nobody is watching it, so the reader is told what it did:
 * when it last ran, what it said, and - when the server refused - why.
 */
@Composable
private fun SyncStatusLine(status: SyncStatus) {
    val colors = Leaf.colors
    val language = systemLanguage()
    val now = System.currentTimeMillis()
    val text = when (status) {
        is SyncStatus.Idle -> "还没有同步过"
        is SyncStatus.Syncing -> "正在同步…"
        is SyncStatus.Synced -> {
            val ago = Formats.relativeTime(status.at, now, language)
            if (ago.isBlank()) "已经同步过了" else "上次同步：$ago"
        }
        is SyncStatus.Cooldown -> status.reason
        is SyncStatus.Error -> status.message
    }
    LeafText(
        text = text,
        style = Leaf.type.labelSmall,
        color = if (status is SyncStatus.Error) colors.ember else colors.inkFaint,
        modifier = Modifier.padding(horizontal = Spacing.l, vertical = Spacing.xs),
    )
}

/**
 * One drawer of the desk: a folder with a tab on it.
 *
 * The tab names what is inside, and the line under it says how things stand without opening
 * anything - whether a server is set, whether a key is in place. What is in the drawer is behind
 * that line and comes out when it is touched.
 */
@Composable
private fun Drawer(
    icon: ImageVector,
    title: String,
    modifier: Modifier = Modifier,
    expanded: Boolean = true,
    /** When the drawer can be shut: touching its line, or its tab, shuts and opens it. */
    onToggle: (() -> Unit)? = null,
    /** How things stand in this drawer, written on the line under the tab. */
    summary: (@Composable RowScope.() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(modifier.fillMaxWidth().padding(top = Spacing.l, start = Spacing.l, end = Spacing.l)) {
        DrawerTab(icon = icon, title = title, onClick = onToggle, modifier = Modifier.padding(start = Spacing.l))
        LeafPanel(Modifier.fillMaxWidth()) {
            Column(
                Modifier.padding(vertical = Spacing.xs),
                verticalArrangement = Arrangement.spacedBy(Spacing.xs),
            ) {
                if (onToggle != null) {
                    DrawerLid(expanded = expanded, onToggle = onToggle, summary = summary)
                    AnimatedVisibility(
                        visible = expanded,
                        enter = expandVertically() + fadeIn(),
                        exit = shrinkVertically() + fadeOut(),
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(Spacing.xs), content = content)
                    }
                } else {
                    if (summary != null) {
                        Row(
                            Modifier.fillMaxWidth().padding(start = Spacing.l, end = Spacing.xs),
                            verticalAlignment = Alignment.CenterVertically,
                            content = summary,
                        )
                    }
                    content()
                }
            }
        }
    }
}

/**
 * The tab on a folder.
 *
 * It is a label stuck on the corner, in the colour of a control rather than of the sheet, and it
 * stands a little proud of the folder: a shadow under it, and no edge of its own along the bottom.
 */
@Composable
private fun DrawerTab(
    icon: ImageVector,
    title: String,
    onClick: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val colors = Leaf.colors
    val radius = 10.dp
    val shape = RoundedCornerShape(topStart = radius, topEnd = radius)
    Box(
        modifier
            // A hairline over the folder's edge, so that the folder covers the bottom of the tab.
            .offset(y = 1.dp)
            .zIndex(1f)
            .shadow(elevation = 4.dp, shape = shape, clip = false, ambientColor = colors.shadow, spotColor = colors.shadow)
            .clip(shape)
            .background(colors.leafHigh)
            .drawBehind {
                val stroke = 1.dp.toPx()
                val corner = radius.toPx()
                val path = Path().apply {
                    addRoundRect(
                        RoundRect(
                            rect = Rect(stroke / 2f, stroke / 2f, size.width - stroke / 2f, size.height),
                            topLeft = CornerRadius(corner),
                            topRight = CornerRadius(corner),
                        ),
                    )
                }
                // Three sides: the fourth is the folder's own edge.
                clipRect(bottom = size.height - stroke) {
                    drawPath(path = path, color = colors.rule, style = Stroke(width = stroke))
                }
            }
            .then(if (onClick != null) Modifier.pressable(role = Role.Button) { onClick() } else Modifier)
            .heightIn(min = 34.dp)
            .padding(horizontal = Spacing.m),
        contentAlignment = Alignment.CenterStart,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            LeafIcon(icon, contentDescription = null, tint = colors.inkMuted, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(Spacing.s))
            LeafText(text = title, style = Leaf.type.label, color = colors.ink)
        }
    }
}

/**
 * The line under the tab of a drawer that can be shut: how things stand, and the way in.
 *
 * The whole line opens the drawer; what it says is still true once the drawer is open, so it
 * stays there.
 */
@Composable
private fun DrawerLid(
    expanded: Boolean,
    onToggle: () -> Unit,
    summary: (@Composable RowScope.() -> Unit)?,
) {
    val colors = Leaf.colors
    val turn by animateFloatAsState(targetValue = if (expanded) 180f else 0f, label = "lidChevron")
    Row(
        Modifier
            .fillMaxWidth()
            .pressable(role = Role.Button) { onToggle() }
            // The chevron at the end carries its own room.
            .padding(start = Spacing.l, end = Spacing.xs, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (summary != null) summary()
        LeafIcon(
            imageVector = Icons.Outlined.ExpandMore,
            contentDescription = null,
            tint = colors.inkFaint,
            modifier = Modifier
                .padding(start = Spacing.xs)
                .size(Spacing.m + Spacing.xs)
                .graphicsLayer { rotationZ = turn },
        )
    }
}

/** Whether something is set up, as a stamp on the drawer says it. */
@Composable
private fun RowScope.StatusTag(set: Boolean, setLabel: String, unsetLabel: String) {
    Tag(
        text = if (set) setLabel else unsetLabel,
        color = if (set) Leaf.colors.riverSoft else Leaf.colors.leafHigh,
        inkColor = if (set) Leaf.colors.riverInkSoft else Leaf.colors.inkMuted,
    )
}

/**
 * The shelf as it stands right now, on the plank, in the size this screen gives it.
 *
 * It is drawn by the same rules as the shelf itself - the same books, the same widths, the same
 * plank - so that the number of books to a row is something seen rather than read.
 */
@Composable
private fun ShelfPeek(shelf: List<ShelfEntry>, columns: Int) {
    BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = Spacing.l, vertical = Spacing.s)) {
        val gap = Spacing.s
        val cell = ((maxWidth - gap * (columns - 1)) / columns).coerceAtLeast(1.dp)
        val shown = shelf.take(columns).ifEmpty { SAMPLE_SHELF.take(columns) }
        val sizes = shown.map { ShelfSizes.sizeOf(it.book) }
        val tallest = sizes.maxOfOrNull { it.height } ?: 1f
        val shape = RoundedCornerShape(4.dp)
        Box(
            Modifier
                .fillMaxWidth()
                .height(cell * tallest + PLANK_HEIGHT + PLANK_SHADE)
                .shelfPlank(PLANK_HEIGHT, PLANK_SHADE),
        ) {
            Row(
                Modifier
                    .align(Alignment.BottomStart)
                    .padding(bottom = PLANK_HEIGHT + PLANK_SHADE),
                horizontalArrangement = Arrangement.spacedBy(2.dp),
                verticalAlignment = Alignment.Bottom,
            ) {
                shown.forEachIndexed { index, entry ->
                    val width = cell * sizes[index].width
                    val height = cell * sizes[index].height
                    Box(
                        Modifier
                            .width(width)
                            .height(height)
                            .shadow(
                                elevation = 6.dp,
                                shape = shape,
                                clip = false,
                                ambientColor = Leaf.colors.shadow,
                                spotColor = Leaf.colors.shadow,
                            )
                            .clip(shape),
                    ) {
                        BookCover(
                            title = entry.book.title,
                            author = entry.book.author,
                            coverPath = entry.book.coverPath,
                            modifier = Modifier.fillMaxSize(),
                            cornerRadius = 4.dp,
                            spine = true,
                            pages = true,
                        )
                        // How far the reader has got, as on the shelf.
                        entry.progress?.takeIf { it.isStarted }?.let {
                            Box(
                                Modifier
                                    .align(Alignment.BottomStart)
                                    .fillMaxWidth()
                                    .height(2.dp)
                                    .background(Leaf.colors.river),
                            )
                        }
                    }
                }
            }
        }
    }
}

/** The numbers of books to a row the reader may name, laid out as a grid of chips. */
@Composable
private fun ColumnChoices(automatic: Boolean, columns: Int, onSelect: (Int) -> Unit) {
    val chosen = if (automatic) ShelfSizes.AUTO_COLUMNS else columns
    Column(
        Modifier.padding(horizontal = Spacing.l, vertical = Spacing.xs),
        verticalArrangement = Arrangement.spacedBy(Spacing.s),
    ) {
        COLUMN_CHOICES.chunked(4).forEach { row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
                row.forEach { option ->
                    LeafChip(
                        label = if (option == ShelfSizes.AUTO_COLUMNS) "自动" else "$option 本",
                        selected = option == chosen,
                        onClick = { onSelect(option) },
                        modifier = Modifier.weight(1f),
                    )
                }
                repeat(4 - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

@Composable
private fun Field(
    label: String,
    value: String,
    placeholder: String,
    onValueChange: (String) -> Unit,
    keyboardType: KeyboardType = KeyboardType.Text,
    contentType: ContentType? = null,
) {
    LeafTextField(
        value = value,
        onValueChange = onValueChange,
        label = label,
        placeholder = placeholder,
        keyboardOptions = KeyboardOptions(keyboardType = keyboardType),
        contentType = contentType,
        modifier = Modifier.padding(horizontal = Spacing.l, vertical = 4.dp),
    )
}

@Composable
private fun SecretField(
    label: String,
    value: String,
    contentType: ContentType? = null,
    onValueChange: (String) -> Unit,
) {
    var visible by remember { mutableStateOf(false) }
    LeafTextField(
        value = value,
        onValueChange = onValueChange,
        label = label,
        singleLine = true,
        visualTransformation = if (visible) VisualTransformation.None else PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
        contentType = contentType,
        trailing = {
            // The key stays hidden by default: this is a screen someone may be looking over.
            LeafIconButton(
                icon = if (visible) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                contentDescription = if (visible) "隐藏" else "显示",
                onClick = { visible = !visible },
            )
        },
        modifier = Modifier.padding(horizontal = Spacing.l, vertical = 4.dp),
    )
}
