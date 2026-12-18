package io.leafbook.feature.onboarding

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowForward
import androidx.compose.material.icons.outlined.CloudSync
import androidx.compose.material.icons.outlined.EditNote
import androidx.compose.material.icons.outlined.MenuBook
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextIndent
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import io.leafbook.core.data.AppGraph
import io.leafbook.core.layout.AdaptiveType
import io.leafbook.core.model.FontIds
import io.leafbook.core.model.PageTransition
import io.leafbook.core.model.ReaderConfig
import io.leafbook.core.model.ReaderMode
import io.leafbook.core.model.ReaderTheme
import io.leafbook.core.model.ReaderThemes
import io.leafbook.core.model.SelectGesture
import io.leafbook.core.ui.component.LeafButton
import io.leafbook.core.ui.component.LeafButtonStyle
import io.leafbook.core.ui.component.LeafChip
import io.leafbook.core.ui.component.LeafDivider
import io.leafbook.core.ui.component.LeafIcon
import io.leafbook.core.ui.component.LeafPanel
import io.leafbook.core.ui.component.LeafText
import io.leafbook.core.ui.component.LeafTextButton
import io.leafbook.core.ui.component.LeafTextField
import io.leafbook.core.ui.component.SwitchRow
import io.leafbook.core.ui.component.Tag
import io.leafbook.core.ui.component.pressable
import io.leafbook.core.ui.theme.Leaf
import io.leafbook.core.ui.theme.LeafBookTheme
import io.leafbook.core.ui.theme.Radii
import io.leafbook.core.ui.theme.Spacing
import io.leafbook.core.ui.theme.Widths
import kotlinx.coroutines.launch

/** The pages of the introduction. */
private const val INTRO_PAGES = 4

/** The first page of the quick setup; [SETUP_PAGES] follow it. */
private const val SETUP_FIRST = INTRO_PAGES
private const val SETUP_PAGES = 4
private const val LAST_PAGE = SETUP_FIRST + SETUP_PAGES

/**
 * What a fresh install opens with: a few pages about the app, then the handful of settings
 * that make the first book comfortable.
 *
 * It is one row of pages, turned by a finger or by the button, the way a new tablet is set up:
 * the introduction first, then one thing to decide per page. Nothing here is compulsory: every
 * page can be left as it is, and all of it is in the settings later.
 */
@Composable
fun OnboardingRoute(graph: AppGraph, onFinished: () -> Unit) {
    val viewModel: OnboardingViewModel = viewModel(factory = OnboardingViewModel.Factory(graph))
    val state by viewModel.state.collectAsStateWithLifecycle()
    OnboardingScreen(state = state, viewModel = viewModel, onFinished = onFinished)
}

@Composable
fun OnboardingScreen(
    state: OnboardingUiState,
    viewModel: OnboardingViewModel,
    onFinished: () -> Unit,
) {
    LeafBookTheme {
        val pager = rememberPagerState(initialPage = 0) { LAST_PAGE + 1 }
        val scope = rememberCoroutineScope()
        val turnTo: (Int) -> Unit = { page -> scope.launch { pager.animateScrollToPage(page.coerceIn(0, LAST_PAGE)) } }
        val next: () -> Unit = { turnTo(pager.currentPage + 1) }
        val isIntro = pager.currentPage < SETUP_FIRST
        val isSetup = pager.currentPage in SETUP_FIRST until LAST_PAGE
        val isLast = pager.currentPage == LAST_PAGE

        // The introduction is walked through, not dismissed: back goes one page, and at the first
        // page it stays. Every page can be skipped forward instead.
        androidx.activity.compose.BackHandler(enabled = pager.currentPage > 0) { turnTo(pager.currentPage - 1) }

        Column(
            Modifier
                .fillMaxSize()
                .background(Leaf.colors.paper)
                .safeDrawingPadding()
                .imePadding(),
        ) {
            // The head: a way out on the left, and where in the setup one is on the right.
            Row(
                Modifier.fillMaxWidth().padding(horizontal = Spacing.s, vertical = Spacing.xs),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (!isLast) {
                    LeafTextButton(
                        text = if (isIntro) "跳过介绍" else if (isSetup) "稍后再设" else "",
                        onClick = { turnTo(if (isIntro) SETUP_FIRST else LAST_PAGE) },
                        color = Leaf.colors.inkMuted,
                        modifier = Modifier.weight(1f),
                    )
                } else {
                    Spacer(Modifier.weight(1f))
                }
                if (isSetup) {
                    StepDots(current = pager.currentPage - SETUP_FIRST, count = SETUP_PAGES)
                }
            }

            HorizontalPager(
                state = pager,
                modifier = Modifier.weight(1f).fillMaxWidth(),
                verticalAlignment = Alignment.Top,
            ) { page ->
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
                // A page stretched across a tablet is a wall; the writing keeps a book's width.
                Column(
                    Modifier
                        .fillMaxSize()
                        .widthIn(max = Widths.sheet)
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = Spacing.xl, vertical = Spacing.s),
                ) {
                    when {
                        page < INTRO_PAGES -> IntroPage(page)
                        page == SETUP_FIRST -> FontStep(state.config, viewModel::updateReader)
                        page == SETUP_FIRST + 1 -> PagingStep(state.config, viewModel::updateReader)
                        page == SETUP_FIRST + 2 -> SyncStep(state, viewModel)
                        page == SETUP_FIRST + 3 -> FeaturesStep(state, viewModel)
                        else -> DoneStep(state)
                    }
                    Spacer(Modifier.height(Spacing.xl))
                }
                }
            }

            // The foot: where one is, and the way on.
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            Row(
                Modifier
                    .widthIn(max = Widths.sheet)
                    .fillMaxWidth()
                    .padding(horizontal = Spacing.xl, vertical = Spacing.l),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.weight(1f)) {
                    if (pager.currentPage < LAST_PAGE) {
                        LeafText(
                            text = "${pager.currentPage + 1} / ${LAST_PAGE + 1}",
                            style = Leaf.type.label,
                            color = Leaf.colors.inkFaint,
                        )
                    }
                }
                LeafButton(
                    text = if (isLast) "开始阅读" else if (isSetup) "下一步" else "继续",
                    onClick = { if (isLast) onFinished() else next() },
                    style = if (isLast) LeafButtonStyle.Filled else LeafButtonStyle.Tonal,
                    icon = if (isLast) null else Icons.AutoMirrored.Outlined.ArrowForward,
                )
            }
            }
        }
    }
}

@Composable
private fun StepDots(current: Int, count: Int) {
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        repeat(count) { index ->
            Box(
                Modifier
                    .padding(vertical = 14.dp)
                    .size(width = if (index == current) 18.dp else 6.dp, height = 6.dp)
                    .clip(RoundedCornerShape(3.dp))
                    .background(if (index == current) Leaf.colors.river else Leaf.colors.rule),
            )
        }
    }
}

/** One page of the introduction: a drawing, a title and a paragraph. */
@Composable
private fun IntroPage(page: Int) {
    when (page) {
        0 -> {
            PageStack()
            Spacer(Modifier.height(Spacing.xl))
            LeafText(text = "LeafBook · 叶舟", style = Leaf.type.label, color = Leaf.colors.inkFaint)
            Spacer(Modifier.height(Spacing.s))
            LeafText(text = "一叶小舟，\n载着你和你的书。", style = Leaf.type.display, color = Leaf.colors.ink)
            Spacer(Modifier.height(Spacing.m))
            Body("把书放进来就能读。没有账号，没有广告，书和笔记都留在你自己的设备上。")
        }
        1 -> {
            ArtIcon(Icons.Outlined.MenuBook)
            Title("读起来像一本纸书")
            Body("EPUB、TXT、FB2、Markdown、CBZ 都能打开。版面随屏幕自动排好；读到哪儿只记那一句话，换字号、换设备，仍停在原处。")
            Spacer(Modifier.height(Spacing.m))
            Row(horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
                listOf("EPUB", "TXT", "FB2", "Markdown", "CBZ").forEach { Tag(text = it) }
            }
        }
        2 -> {
            ArtIcon(Icons.Outlined.EditNote)
            Title("划线、笔记、书签")
            Body("长按整句即可选中，八种颜色的划线，随手写一句笔记。全书搜索、朗读，还有用你自己密钥的 AI 助手。")
        }
        else -> {
            ArtIcon(Icons.Outlined.CloudSync)
            Title("你的书只属于你")
            Body("没有账号，也没有我们的服务器。想在几台设备间接着读，就用自己的 WebDAV：群晖、Nextcloud、坚果云都可以。书只放在你自己的服务器上。")
            Spacer(Modifier.height(Spacing.xl))
            Spacer(Modifier.height(Spacing.xl))
            Body("接下来先调好四样东西，以后都能在设置里改。", color = Leaf.colors.inkFaint)
        }
    }
}

@Composable
private fun Title(text: String) {
    Spacer(Modifier.height(Spacing.xl))
    LeafText(text = text, style = Leaf.type.display, color = Leaf.colors.ink)
    Spacer(Modifier.height(Spacing.m))
}

@Composable
private fun Body(text: String, color: Color = Leaf.colors.inkMuted) {
    LeafText(text = text, style = Leaf.type.body.copy(lineHeight = 26.sp), color = color)
}

/** A few sheets of paper lying on the desk, the top one open at its first line. */
@Composable
private fun PageStack() {
    Box(Modifier.fillMaxWidth().height(220.dp), contentAlignment = Alignment.BottomCenter) {
        val shape = RoundedCornerShape(Radii.md)
        Box(
            Modifier
                .padding(bottom = 10.dp)
                .size(width = 216.dp, height = 184.dp)
                .clip(shape)
                .background(Leaf.colors.leafHigh),
        )
        Box(
            Modifier
                .padding(bottom = 20.dp)
                .size(width = 216.dp, height = 184.dp)
                .clip(shape)
                .background(Leaf.colors.boardEdge),
        )
        Column(
            Modifier
                .size(width = 228.dp, height = 196.dp)
                .clip(shape)
                .background(Leaf.colors.leaf)
                .border(1.dp, Leaf.colors.rule, shape)
                .padding(Spacing.xl),
        ) {
            Box(
                Modifier
                    .padding(bottom = 12.dp)
                    .size(width = 36.dp, height = 4.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(Leaf.colors.river),
            )
            LeafText(
                text = "永和九年，岁在癸丑，暮春之初，会于会稽山阴之兰亭，修禊事也。群贤毕至，少长咸集。",
                style = Leaf.type.excerpt.copy(fontSize = 16.sp, lineHeight = 30.sp),
                color = Leaf.colors.ink,
                maxLines = 4,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** A thought of the page, set in a quiet disc: enough to tell the pages apart at a glance. */
@Composable
private fun ArtIcon(icon: ImageVector) {
    Box(Modifier.fillMaxWidth().height(200.dp), contentAlignment = Alignment.Center) {
        Box(
            Modifier
                .size(112.dp)
                .clip(RoundedCornerShape(40.dp))
                .background(Leaf.colors.riverSoft),
            contentAlignment = Alignment.Center,
        ) {
            LeafIcon(icon, contentDescription = null, tint = Leaf.colors.riverInkSoft, modifier = Modifier.size(52.dp))
        }
    }
}

@Composable
private fun StepHead(title: String, body: String) {
    LeafText(text = title, style = Leaf.type.display, color = Leaf.colors.ink)
    Spacer(Modifier.height(Spacing.s))
    Body(body)
    Spacer(Modifier.height(Spacing.xl))
}

@Composable
private fun SettingLabel(text: String, modifier: Modifier = Modifier) {
    LeafText(
        text = text,
        style = Leaf.type.label,
        color = Leaf.colors.inkFaint,
        modifier = modifier.padding(top = Spacing.l, bottom = Spacing.s),
    )
}

@Composable
private fun Choices(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Spacing.s)) { content() }
}

/** Type, size and paper, each shown on a few lines of a book. */
@Composable
private fun FontStep(config: ReaderConfig, onChange: ((ReaderConfig) -> ReaderConfig) -> Unit) {
    StepHead(
        "字是什么样的",
        "先挑顺眼的。这里看到的，就是翻开书时看到的；行距和边距会按屏幕自动排好。",
    )
    Preview(config)
    SettingLabel("字体")
    Choices {
        FontChoice("衬线", FontIds.SERIF, config, onChange)
        FontChoice("黑体", FontIds.SANS, config, onChange)
        FontChoice("等宽", FontIds.MONO, config, onChange)
    }
    SettingLabel("字号")
    Choices {
        SizeChoice("小", 14f, config, onChange)
        SizeChoice("标准", 18f, config, onChange)
        SizeChoice("大", 24f, config, onChange)
        SizeChoice("特大", 30f, config, onChange)
    }
    SettingLabel("纸张")
    Choices {
        ReaderThemes.builtIns.forEach { theme ->
            PaperSwatch(theme, selected = theme.id == config.themeId) { onChange { it.copy(themeId = theme.id) } }
        }
    }
}

/** A miniature of the page, set with the choices as they stand. */
@Composable
private fun Preview(config: ReaderConfig) {
    val theme = ReaderThemes.byId(config.themeId) ?: ReaderThemes.builtIns.first()
    val density = LocalDensity.current
    val widthPx = with(density) { LocalConfiguration.current.screenWidthDp.dp.toPx() }
    val typography = AdaptiveType.typography(config, widthPx, density.density, cjk = true)
    val shape = RoundedCornerShape(Radii.md)
    Column(
        Modifier
            .fillMaxWidth()
            .height(176.dp)
            .clip(shape)
            .background(Color(theme.background))
            .border(1.dp, Leaf.colors.rule, shape)
            .padding(14.dp),
    ) {
        BasicText(
            text = "永和九年，岁在癸丑，暮春之初，会于会稽山阴之兰亭，修禊事也。群贤毕至，少长咸集。此地有崇山峻岭，茂林修竹。",
            style = TextStyle(
                fontFamily = when (config.fontId) {
                    FontIds.SANS -> FontFamily.SansSerif
                    FontIds.MONO -> FontFamily.Monospace
                    else -> FontFamily.Serif
                },
                fontSize = typography.fontSize.sp,
                lineHeight = (typography.fontSize * typography.lineHeight).sp,
                letterSpacing = typography.letterSpacing.em,
                textIndent = TextIndent(firstLine = typography.firstLineIndent.em),
                color = Color(theme.text),
            ),
            maxLines = 5,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun FontChoice(label: String, id: String, config: ReaderConfig, onChange: ((ReaderConfig) -> ReaderConfig) -> Unit) {
    LeafChip(label = label, selected = config.fontId == id, onClick = { onChange { it.copy(fontId = id) } })
}

@Composable
private fun SizeChoice(label: String, size: Float, config: ReaderConfig, onChange: ((ReaderConfig) -> ReaderConfig) -> Unit) {
    val near = kotlin.math.abs(config.fontSize - size) < 0.5f ||
        (size == 30f && config.fontSize > 24.5f && config.fontSize < 30.5f)
    LeafChip(label = label, selected = near, onClick = { onChange { it.copy(fontSize = size) } })
}

/** A paper as a small page: its colour with a few lines of writing on it. */
@Composable
private fun PaperSwatch(theme: ReaderTheme, selected: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(10.dp)
    Box(
        Modifier
            .size(width = 50.dp, height = 66.dp)
            .clip(shape)
            .background(Color(theme.background))
            .border(if (selected) 2.dp else 1.dp, if (selected) Leaf.colors.river else Leaf.colors.rule, shape)
            .pressable { onClick() },
    ) {
        Column(
            Modifier.padding(7.dp).fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Box(
                Modifier
                    .fillMaxWidth(0.6f)
                    .height(3.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(Color(theme.text).copy(alpha = 0.82f)),
            )
            repeat(3) { index ->
                Box(
                    Modifier
                        .fillMaxWidth(if (index == 2) 0.46f else 1f)
                        .height(2.dp)
                        .clip(RoundedCornerShape(1.dp))
                        .background(Color(theme.text).copy(alpha = 0.3f)),
                )
            }
        }
    }
}

/** How the page turns: by a tap or a key, with a move that suits the screen. */
@Composable
private fun PagingStep(config: ReaderConfig, onChange: ((ReaderConfig) -> ReaderConfig) -> Unit) {
    StepHead("页面怎么翻", "轻点屏幕两侧翻页，或者用音量键。喜欢的话也可以像网页一样往下滚。")
    SettingLabel("阅读方式")
    Choices {
        LeafChip(label = "翻页", selected = config.mode == ReaderMode.PAGINATED, onClick = { onChange { it.copy(mode = ReaderMode.PAGINATED) } })
        LeafChip(label = "滚动", selected = config.mode == ReaderMode.SCROLL, onClick = { onChange { it.copy(mode = ReaderMode.SCROLL) } })
    }
    if (config.mode == ReaderMode.PAGINATED) {
        SettingLabel("翻页动画")
        Choices {
            TransitionChoice("滑动", PageTransition.SLIDE, config, onChange)
            TransitionChoice("覆盖", PageTransition.COVER, config, onChange)
            TransitionChoice("淡入", PageTransition.FADE, config, onChange)
            TransitionChoice("无", PageTransition.NONE, config, onChange)
        }
        LeafText(
            text = "墨水屏上“滑动”会自动改成一页换一页，不必在这里改。",
            style = Leaf.type.labelSmall,
            color = Leaf.colors.inkFaint,
            modifier = Modifier.padding(top = Spacing.xs),
        )
    }
    Spacer(Modifier.height(Spacing.l))
    LeafPanel(Modifier.fillMaxWidth(), elevated = false, container = Leaf.colors.leaf) {
        SwitchRow("轻点翻页", config.tapToTurnPage, { on -> onChange { it.copy(tapToTurnPage = on) } })
        SwitchRow("音量键翻页", config.volumeKeyPaging, { on -> onChange { it.copy(volumeKeyPaging = on) } })
    }
}

@Composable
private fun TransitionChoice(
    label: String,
    transition: PageTransition,
    config: ReaderConfig,
    onChange: ((ReaderConfig) -> ReaderConfig) -> Unit,
) {
    LeafChip(label = label, selected = config.transition == transition, onClick = { onChange { it.copy(transition = transition) } })
}

/** One's own WebDAV server, so that progress and notes follow from one device to the next. */
@Composable
private fun SyncStep(state: OnboardingUiState, viewModel: OnboardingViewModel) {
    StepHead(
        "接上你自己的同步",
        "用自己的 WebDAV 同步阅读进度、划线笔记和设置，书本原件也会带过去；现在不想填也可以，稍后在设置里填。",
    )
    LeafTextField(
        value = state.webDav.url,
        onValueChange = { value -> viewModel.updateWebDav { it.copy(url = value.trim()) } },
        label = "服务器地址",
        placeholder = "example.com/dav 或 192.168.1.5:5006/dav",
        modifier = Modifier.padding(vertical = Spacing.xs),
    )
    LeafTextField(
        value = state.webDav.username,
        onValueChange = { value -> viewModel.updateWebDav { it.copy(username = value) } },
        label = "用户名",
        placeholder = "可以留空",
        contentType = ContentType.Username,
        modifier = Modifier.padding(vertical = Spacing.xs),
    )
    val shown = remember { mutableStateOf(false) }
    LeafTextField(
        value = state.webDav.password,
        onValueChange = { value -> viewModel.updateWebDav { it.copy(password = value) } },
        label = "密码",
        placeholder = "加密后只存在这台设备上",
        singleLine = true,
        contentType = ContentType.Password,
        visualTransformation = if (shown.value) VisualTransformation.None else PasswordVisualTransformation(),
        trailing = { LeafTextButton(text = if (shown.value) "隐藏" else "显示", onClick = { shown.value = !shown.value }) },
        modifier = Modifier.padding(vertical = Spacing.xs),
    )
    LeafTextField(
        value = state.webDav.remoteDir,
        onValueChange = { value -> viewModel.updateWebDav { it.copy(remoteDir = value.trim().ifEmpty { "/leafbook" }) } },
        label = "同步文件夹",
        placeholder = "/leafbook",
        modifier = Modifier.padding(vertical = Spacing.xs),
    )
    Spacer(Modifier.height(Spacing.s))
    LeafButton(
        text = if (state.testingWebDav) "正在连接…" else "测试连接",
        onClick = viewModel::testWebDav,
        style = LeafButtonStyle.Outline,
        enabled = !state.testingWebDav,
    )
    if (state.webDavResult.isNotEmpty()) {
        Spacer(Modifier.height(Spacing.s))
        LeafText(
            text = state.webDavResult,
            style = Leaf.type.bodySmall,
            color = if (state.webDavOk == true) Leaf.colors.riverInkSoft else Leaf.colors.ember,
        )
    }
}

/** The small things that decide whether the page behaves as expected on this device. */
@Composable
private fun FeaturesStep(state: OnboardingUiState, viewModel: OnboardingViewModel) {
    val config = state.config
    StepHead("最后几样", "这些开关各有默认值；只有这台设备的脾气和你不一样时才需要动。")
    LeafPanel(Modifier.fillMaxWidth(), elevated = false, container = Leaf.colors.leaf) {
        SwitchRow("阅读时屏幕常亮", config.keepScreenOn, { on -> viewModel.updateReader { it.copy(keepScreenOn = on) } })
        SwitchRow("显示系统状态栏", config.showStatusBar, { on -> viewModel.updateReader { it.copy(showStatusBar = on) } })
        SwitchRow(
            "打开应用时自动同步",
            state.settings.autoSyncEnabled,
            { on ->
                viewModel.updateSettings { it.copy(autoSyncEnabled = on) }
                viewModel.updateWebDav { it.copy(autoSync = on) }
            },
            subtitle = "需要先填好上一页的服务器",
        )
    }
    SettingLabel("选句方式")
    Choices {
        SelectChoice("长按", SelectGesture.LONG_PRESS, config, viewModel::updateReader)
        SelectChoice("双击", SelectGesture.DOUBLE_TAP, config, viewModel::updateReader)
        SelectChoice("长按或双击", SelectGesture.BOTH, config, viewModel::updateReader)
    }
    LeafText(
        text = "屏幕的触摸层有问题、长按变成了点击时，改用双击选句。",
        style = Leaf.type.labelSmall,
        color = Leaf.colors.inkFaint,
        modifier = Modifier.padding(top = Spacing.xs),
    )
}

@Composable
private fun SelectChoice(
    label: String,
    gesture: SelectGesture,
    config: ReaderConfig,
    onChange: ((ReaderConfig) -> ReaderConfig) -> Unit,
) {
    LeafChip(label = label, selected = config.selectGesture == gesture, onClick = { onChange { it.copy(selectGesture = gesture) } })
}

/** What was decided, in a line each, so the first book holds no surprises. */
@Composable
private fun DoneStep(state: OnboardingUiState) {
    val config = state.config
    StepHead("都记下了", "从书架上导入一本书就能开始。这些以后都在设置里，随时能改。")
    SummaryLine(
        icon = Icons.Outlined.Tune,
        text = listOf(
            fontName(config.fontId),
            sizeName(config.fontSize),
            ReaderThemes.byId(config.themeId)?.let { paperName(it.id) }.orEmpty(),
        ).filter { it.isNotEmpty() }.joinToString(" · "),
    )
    SummaryLine(
        icon = Icons.AutoMirrored.Outlined.ArrowForward,
        text = if (config.mode == ReaderMode.SCROLL) "向下滚动阅读" else "翻页 · ${transitionName(config.transition)}",
    )
    SummaryLine(
        icon = Icons.Outlined.CloudSync,
        text = if (state.webDav.isConfigured) "同步到 ${state.webDav.url}" else "暂时不同步",
    )
}

@Composable
private fun SummaryLine(icon: ImageVector, text: String) {
    Row(Modifier.padding(vertical = Spacing.s), verticalAlignment = Alignment.CenterVertically) {
        LeafIcon(icon, contentDescription = null, tint = Leaf.colors.river, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(Spacing.m))
        LeafText(text = text, style = Leaf.type.body, color = Leaf.colors.ink)
    }
}

private fun fontName(id: String): String = when (id) {
    FontIds.SANS -> "黑体"
    FontIds.MONO -> "等宽"
    else -> "衬线"
}

private fun sizeName(size: Float): String = "字号 " + when {
    size < 15f -> "小"
    size < 19.5f -> "标准"
    size < 27f -> "大"
    else -> "特大"
}

private fun paperName(id: String): String = when (id) {
    ReaderThemes.PAPER -> "白纸"
    ReaderThemes.SEPIA -> "米色纸"
    ReaderThemes.EYE_GREEN -> "护眼绿"
    ReaderThemes.SOFT_BLUE -> "淡蓝纸"
    ReaderThemes.NIGHT -> "夜间"
    else -> ""
}

private fun transitionName(transition: PageTransition): String = when (transition) {
    PageTransition.SLIDE, PageTransition.SHIFT -> "滑动"
    PageTransition.COVER -> "覆盖"
    PageTransition.FADE -> "淡入"
    PageTransition.NONE -> "无动画"
}

/** The "what's new" page: the changes of one or more versions, in the words of the changelog. */
@Composable
fun WhatsNewScreen(releases: List<Release>, onFinished: () -> Unit) {
    androidx.activity.compose.BackHandler(onBack = onFinished)
    LeafBookTheme {
        Column(
            Modifier
                .fillMaxSize()
                .background(Leaf.colors.paper)
                .safeDrawingPadding(),
        ) {
            Column(
                Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .widthIn(max = Widths.sheet)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = Spacing.xl),
            ) {
                Spacer(Modifier.height(Spacing.xl))
                LeafText(text = "LeafBook 更新了", style = Leaf.type.label, color = Leaf.colors.inkFaint)
                Spacer(Modifier.height(Spacing.s))
                LeafText(text = "这次改了什么", style = Leaf.type.display, color = Leaf.colors.ink)
                Spacer(Modifier.height(Spacing.xl))
                releases.forEachIndexed { index, release ->
                    if (index > 0) {
                        Spacer(Modifier.height(Spacing.xl))
                        LeafDivider()
                        Spacer(Modifier.height(Spacing.xl))
                    }
                    ReleaseBlock(release)
                }
                Spacer(Modifier.height(Spacing.xl))
            }
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            LeafButton(
                text = "开始阅读",
                onClick = onFinished,
                modifier = Modifier
                    .widthIn(max = Widths.sheet)
                    .fillMaxWidth()
                    .padding(horizontal = Spacing.xl, vertical = Spacing.l),
            )
            }
        }
    }
}

@Composable
private fun ReleaseBlock(release: Release) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        LeafText(text = release.versionName, style = Leaf.type.title, color = Leaf.colors.ink)
        Spacer(Modifier.width(Spacing.s))
        Tag(text = "版本")
    }
    release.sections.forEach { section ->
        LeafText(
            text = section.title,
            style = Leaf.type.label,
            color = Leaf.colors.inkFaint,
            modifier = Modifier.padding(top = Spacing.l, bottom = Spacing.xs),
        )
        section.items.forEach { item ->
            Row(Modifier.padding(start = Spacing.xs, top = 3.dp, bottom = 3.dp)) {
                Box(
                    Modifier
                        .padding(top = 10.dp, end = 10.dp)
                        .size(5.dp)
                        .clip(RoundedCornerShape(3.dp))
                        .background(Leaf.colors.river),
                )
                LeafText(text = item, style = Leaf.type.body.copy(lineHeight = 24.sp), color = Leaf.colors.inkMuted)
            }
        }
    }
}
