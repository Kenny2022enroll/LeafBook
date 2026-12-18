package io.leafbook.feature.reader

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.EditNote
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.automirrored.outlined.StickyNote2
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextIndent
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import io.leafbook.core.model.Bookmark
import io.leafbook.core.model.FontIds
import io.leafbook.core.model.Highlight
import io.leafbook.core.model.HighlightColor
import io.leafbook.core.model.PageTransition
import io.leafbook.core.model.ReaderConfig
import io.leafbook.core.model.ReaderMode
import io.leafbook.core.model.ReaderTheme
import io.leafbook.core.model.ReaderThemes
import io.leafbook.core.model.SearchResult
import io.leafbook.core.model.SelectGesture
import io.leafbook.core.layout.AdaptiveTypography
import io.leafbook.core.model.TextAlignment
import io.leafbook.core.model.TocEntry
import io.leafbook.core.ui.component.LeafButton
import io.leafbook.core.ui.component.LeafButtonStyle
import io.leafbook.core.ui.component.LeafChip
import io.leafbook.core.ui.component.LeafDialog
import io.leafbook.core.ui.component.LeafDivider
import io.leafbook.core.ui.component.LeafIcon
import io.leafbook.core.ui.component.LeafIconButton
import io.leafbook.core.ui.component.LeafPanel
import io.leafbook.core.ui.component.LeafProgressBar
import io.leafbook.core.ui.component.LeafProgressRing
import io.leafbook.core.ui.component.LeafSheet
import io.leafbook.core.ui.component.LeafTabs
import io.leafbook.core.ui.component.LeafText
import io.leafbook.core.ui.component.LeafTextField
import io.leafbook.core.ui.component.SheetBottomPadding
import io.leafbook.core.ui.component.SheetTitle
import io.leafbook.core.ui.component.SliderRow
import io.leafbook.core.ui.component.SwitchRow
import io.leafbook.core.ui.component.Tag
import io.leafbook.core.ui.component.pressable
import io.leafbook.core.ui.text.Formats
import io.leafbook.core.ui.theme.Leaf
import io.leafbook.core.ui.theme.LeafMotion
import io.leafbook.core.ui.theme.LeafBookTheme
import io.leafbook.core.ui.theme.Radii
import io.leafbook.core.ui.theme.Spacing
import io.leafbook.core.ui.theme.ThemeMode
import io.leafbook.core.ui.theme.Widths
import io.leafbook.feature.reader.text.ReaderFonts

/** Type, spacing, colours, page turns: everything about how the book is set. */
@Composable
fun ReaderSettingsSheet(
    visible: Boolean,
    config: ReaderConfig,
    typography: AdaptiveTypography,
    onChange: ((ReaderConfig) -> ReaderConfig) -> Unit,
    onDismiss: () -> Unit,
) {
    // The sheet follows the reader's own theme, never the system's dark mode.
    val dark = ReaderThemes.byId(config.themeId)?.isDark == true
    LeafBookTheme(themeMode = if (dark) ThemeMode.DARK else ThemeMode.LIGHT) {
        ReaderSettingsContent(visible, config, typography, onChange, onDismiss)
    }
}

@Composable
private fun ReaderSettingsContent(
    visible: Boolean,
    config: ReaderConfig,
    typography: AdaptiveTypography,
    onChange: ((ReaderConfig) -> ReaderConfig) -> Unit,
    onDismiss: () -> Unit,
) {
    var tab by remember { mutableStateOf(0) }
    LeafSheet(visible = visible, onDismissRequest = onDismiss) {
        SheetTitle("阅读设置")
        LeafTabs(
            items = listOf("文字", "页面"),
            selectedIndex = tab,
            onSelect = { tab = it },
            modifier = Modifier.padding(horizontal = Spacing.l),
        )
        Spacer(Modifier.height(Spacing.s))
        Column(Modifier.fillMaxWidth().animateContentSize().verticalScroll(rememberScrollState())) {
            AnimatedContent(
                targetState = tab,
                transitionSpec = { fadeIn(LeafMotion.standard()) togetherWith fadeOut(LeafMotion.standard()) },
                label = "readerSettingsTab",
            ) { page ->
            Column(Modifier.fillMaxWidth()) {
            if (page == 0) {
                SectionLabel("预览")
                TypePreview(config, typography)
                SectionLabel("主题")
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = Spacing.l),
                    horizontalArrangement = Arrangement.spacedBy(Spacing.m),
                ) {
                    ReaderThemes.builtIns.forEach { theme ->
                        ThemeSwatch(theme, selected = theme.id == config.themeId) {
                            onChange { it.copy(themeId = theme.id) }
                        }
                    }
                }
                SectionLabel("字体")
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = Spacing.l),
                    horizontalArrangement = Arrangement.spacedBy(Spacing.s),
                ) {
                    FontChoice("衬线", FontIds.SERIF, config, onChange)
                    FontChoice("黑体", FontIds.SANS, config, onChange)
                    FontChoice("等宽", FontIds.MONO, config, onChange)
                }
                SectionLabel("字号")
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = Spacing.l),
                    horizontalArrangement = Arrangement.spacedBy(Spacing.s),
                ) {
                    SizeChoice("小", 14f, config, onChange)
                    SizeChoice("较小", 16f, config, onChange)
                    SizeChoice("标准", 18f, config, onChange)
                    SizeChoice("较大", 21f, config, onChange)
                    SizeChoice("大", 24f, config, onChange)
                }
                SectionLabel("排版")
                SwitchRow(
                    title = "自动排版",
                    subtitle = "行距、段距、首行缩进与页边距按屏幕宽度和这本书的文字自动决定",
                    checked = config.autoTypography,
                    onCheckedChange = { on -> onChange { it.copy(autoTypography = on) } },
                )
                if (!config.autoTypography) {
                    // The numbers themselves, for a reader who wants them. They are the same
                    // numbers as before, and they are still here when the reader comes back.
                    SliderRow(
                        title = "行距",
                        value = config.lineHeight,
                        onValueChange = { value -> onChange { it.copy(lineHeight = value) } },
                        valueRange = ReaderConfig.MIN_LINE_HEIGHT..ReaderConfig.MAX_LINE_HEIGHT,
                        steps = 19,
                        valueText = String.format(java.util.Locale.US, "%.1f", config.lineHeight),
                    )
                    SliderRow(
                        title = "段距",
                        value = config.paragraphSpacing,
                        onValueChange = { value -> onChange { it.copy(paragraphSpacing = value) } },
                        valueRange = 0f..2f,
                        steps = 19,
                        valueText = String.format(java.util.Locale.US, "%.1f", config.paragraphSpacing),
                    )
                    SliderRow(
                        title = "首行缩进",
                        value = config.firstLineIndent,
                        onValueChange = { value -> onChange { it.copy(firstLineIndent = value) } },
                        valueRange = 0f..4f,
                        steps = 15,
                        valueText = String.format(java.util.Locale.US, "%.1f", config.firstLineIndent),
                    )
                    SliderRow(
                        title = "页边距",
                        value = config.marginHorizontal,
                        onValueChange = { value -> onChange { it.copy(marginHorizontal = value) } },
                        valueRange = 8f..48f,
                        steps = 19,
                        valueText = "${config.marginHorizontal.toInt()}",
                    )
                }
                SectionLabel("对齐")
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = Spacing.l),
                    horizontalArrangement = Arrangement.spacedBy(Spacing.s),
                ) {
                    AlignmentChoice("两端", TextAlignment.JUSTIFY, config, onChange)
                    AlignmentChoice("左对齐", TextAlignment.START, config, onChange)
                    AlignmentChoice("居中", TextAlignment.CENTER, config, onChange)
                }
            } else {
                SectionLabel("翻页")
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = Spacing.l),
                    horizontalArrangement = Arrangement.spacedBy(Spacing.s),
                ) {
                    ModeChoice("翻页", ReaderMode.PAGINATED, config, onChange)
                    ModeChoice("滚动", ReaderMode.SCROLL, config, onChange)
                }
                if (config.mode == ReaderMode.PAGINATED) {
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = Spacing.l, vertical = Spacing.s),
                        horizontalArrangement = Arrangement.spacedBy(Spacing.s),
                    ) {
                        TransitionChoice("滑动", PageTransition.SLIDE, config, onChange)
                        TransitionChoice("覆盖", PageTransition.COVER, config, onChange)
                        TransitionChoice("淡入", PageTransition.FADE, config, onChange)
                        TransitionChoice("无", PageTransition.NONE, config, onChange)
                    }
                }
                SectionLabel("屏幕")
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = Spacing.l, vertical = Spacing.s),
                    horizontalArrangement = Arrangement.spacedBy(Spacing.s),
                ) {
                    EinkChoice("自动", null, config, onChange)
                    EinkChoice("墨水屏", true, config, onChange)
                    EinkChoice("普通屏", false, config, onChange)
                }
                LeafText(
                    text = "墨水屏：翻页不滑动，选区用实色，翻页后整屏重绘一次，清掉上一次留下的残影。",
                    style = Leaf.type.labelSmall,
                    color = Leaf.colors.inkFaint,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = Spacing.l, vertical = Spacing.xs),
                )
                SliderRow(
                    title = "屏幕压暗",
                    subtitle = "在纸上压一层暗色，夜里看书不刺眼；纸与字的颜色不变",
                    value = config.brightnessFilter,
                    onValueChange = { value -> onChange { it.copy(brightnessFilter = value) } },
                    valueRange = 0f..ReaderConfig.MAX_BRIGHTNESS_FILTER,
                    steps = 17,
                    valueText = "${(config.brightnessFilter * 100).toInt()}%",
                    onValueChangeFinished = { onChange { it.copy(useBrightnessFilter = true) } },
                )
                SectionLabel("选句方式")
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = Spacing.l, vertical = Spacing.s),
                    horizontalArrangement = Arrangement.spacedBy(Spacing.s),
                ) {
                    SelectChoice("长按", SelectGesture.LONG_PRESS, config, onChange)
                    SelectChoice("双击", SelectGesture.DOUBLE_TAP, config, onChange)
                    SelectChoice("长按或双击", SelectGesture.BOTH, config, onChange)
                }
                LeafText(
                    text = "平常是长按整句选中。屏幕的触摸层有问题、长按变成了点击时，改用双击选句；双击会让单击翻页稍等一下。",
                    style = Leaf.type.labelSmall,
                    color = Leaf.colors.inkFaint,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = Spacing.l, vertical = Spacing.xs),
                )
                SwitchRow("点击翻页", config.tapToTurnPage, { on -> onChange { it.copy(tapToTurnPage = on) } })
                SwitchRow("音量键翻页", config.volumeKeyPaging, { on -> onChange { it.copy(volumeKeyPaging = on) } })
                SwitchRow("阅读时保持屏幕常亮", config.keepScreenOn, { on -> onChange { it.copy(keepScreenOn = on) } })
                SwitchRow("显示系统状态栏", config.showStatusBar, { on -> onChange { it.copy(showStatusBar = on) } })
            }
            }
            }
            Spacer(Modifier.height(SheetBottomPadding))
        }
    }
}

/**
 * A miniature of the page, set with the settings as they are now.
 *
 * The reader adjusts these settings while holding the book, so the answer has to be visible
 * without leaving the sheet: a few lines of the book itself, set in the chosen face and size.
 */
@Composable
private fun TypePreview(config: ReaderConfig, typography: AdaptiveTypography) {
    val theme = ReaderThemes.byId(config.themeId) ?: ReaderThemes.builtIns.first()
    val family = ReaderFonts.resolve(config.fontId)
    val shape = RoundedCornerShape(Radii.md)
    Box(
        Modifier
            .fillMaxWidth()
            .height(148.dp)
            .padding(horizontal = Spacing.l)
            .clip(shape)
            .background(Color(theme.background))
            .border(1.dp, Leaf.colors.rule, shape),
    ) {
        Column(Modifier.padding(14.dp)) {
            BasicText(
                text = "永和九年，岁在癸丑，暮春之初，会于会稽山阴之兰亭，修禊事也。群贤毕至，少长咸集。",
                style = TextStyle(
                    fontFamily = family,
                    // The preview is drawn with the typography the page is actually set
                    // with: what the reader sees here is what the page will look like.
                    fontSize = typography.fontSize.sp,
                    lineHeight = (typography.fontSize * typography.lineHeight).sp,
                    letterSpacing = typography.letterSpacing.em,
                    textIndent = TextIndent(firstLine = typography.firstLineIndent.em),
                    textAlign = when (config.alignment) {
                        TextAlignment.JUSTIFY -> TextAlign.Justify
                        TextAlignment.CENTER -> TextAlign.Center
                        TextAlignment.END -> TextAlign.End
                        TextAlignment.START -> TextAlign.Start
                    },
                    color = Color(theme.text),
                ),
                maxLines = 6,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun SectionLabel(text: String) {
    LeafText(
        text = text,
        style = Leaf.type.label,
        color = Leaf.colors.inkFaint,
        modifier = Modifier.padding(start = Spacing.l, end = Spacing.l, top = Spacing.l, bottom = Spacing.s),
    )
}

/**
 * A theme as a small page: the paper's colour with a few lines of writing on it.
 *
 * A plain coloured square says which theme is which; a small page shows what it will look like.
 */
@Composable
private fun ThemeSwatch(theme: ReaderTheme, selected: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(10.dp)
    Box(
        Modifier
            .size(width = 54.dp, height = 72.dp)
            .clip(shape)
            .background(Color(theme.background))
            .border(if (selected) 2.dp else 1.dp, if (selected) Leaf.colors.river else Leaf.colors.rule, shape)
            .pressable { onClick() },
    ) {
        Column(
            Modifier.padding(8.dp).fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Box(
                Modifier
                    .fillMaxWidth(0.62f)
                    .height(3.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(Color(theme.text).copy(alpha = 0.82f)),
            )
            repeat(3) { index ->
                Box(
                    Modifier
                        .fillMaxWidth(if (index == 2) 0.48f else 1f)
                        .height(2.dp)
                        .clip(RoundedCornerShape(1.dp))
                        .background(Color(theme.text).copy(alpha = 0.3f)),
                )
            }
        }
    }
}

@Composable
private fun FontChoice(label: String, id: String, config: ReaderConfig, onChange: ((ReaderConfig) -> ReaderConfig) -> Unit) {
    LeafChip(label = label, selected = config.fontId == id, onClick = { onChange { it.copy(fontId = id) } })
}

@Composable
private fun SizeChoice(label: String, size: Float, config: ReaderConfig, onChange: ((ReaderConfig) -> ReaderConfig) -> Unit) {
    LeafChip(label = label, selected = kotlin.math.abs(config.fontSize - size) < 0.5f, onClick = { onChange { it.copy(fontSize = size) } })
}

@Composable
private fun AlignmentChoice(label: String, alignment: TextAlignment, config: ReaderConfig, onChange: ((ReaderConfig) -> ReaderConfig) -> Unit) {
    LeafChip(label = label, selected = config.alignment == alignment, onClick = { onChange { it.copy(alignment = alignment) } })
}

@Composable
private fun ModeChoice(label: String, mode: ReaderMode, config: ReaderConfig, onChange: ((ReaderConfig) -> ReaderConfig) -> Unit) {
    LeafChip(label = label, selected = config.mode == mode, onClick = { onChange { it.copy(mode = mode) } })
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

@Composable
private fun EinkChoice(
    label: String,
    mode: Boolean?,
    config: ReaderConfig,
    onChange: ((ReaderConfig) -> ReaderConfig) -> Unit,
) {
    LeafChip(label = label, selected = config.einkMode == mode, onClick = { onChange { it.copy(einkMode = mode) } })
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

/** The table of contents; nested entries are indented by level. */
@Composable
fun TocSheet(
    visible: Boolean,
    toc: List<TocEntry>,
    chapterTitles: List<String>,
    currentChapter: Int,
    onSelect: (TocEntry) -> Unit,
    onDismiss: () -> Unit,
) {
    LeafSheet(visible = visible, onDismissRequest = onDismiss) {
        SheetTitle("目录")
        if (toc.isEmpty()) {
            LeafText(
                text = "这本书没有目录",
                style = Leaf.type.body,
                color = Leaf.colors.inkMuted,
                modifier = Modifier.padding(Spacing.l),
            )
        } else {
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 520.dp)) {
                items(toc) { entry ->
                    val selected = entry.chapterIndex == currentChapter
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clickable { onSelect(entry) }
                            .padding(
                                start = Spacing.l + (entry.level.coerceIn(0, 4) * 16).dp,
                                end = Spacing.l,
                                top = 13.dp,
                                bottom = 13.dp,
                            ),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        LeafText(
                            text = entry.title.ifBlank { chapterTitles.getOrNull(entry.chapterIndex).orEmpty() },
                            style = Leaf.type.body,
                            color = if (selected) Leaf.colors.river else Leaf.colors.ink,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        if (selected) {
                            Tag(text = "正在读")
                        }
                    }
                    LeafDivider(Modifier.padding(start = Spacing.l))
                }
            }
        }
        Spacer(Modifier.height(SheetBottomPadding))
    }
}

/** Full-text search in the open book, with results as they are found. */
@Composable
fun SearchSheet(
    visible: Boolean,
    query: String,
    results: List<SearchResult>,
    searching: Boolean,
    progress: Float,
    chapterTitles: List<String>,
    onQueryChange: (String) -> Unit,
    onSelect: (SearchResult) -> Unit,
    onDismiss: () -> Unit,
) {
    val focus = remember { FocusRequester() }
    LeafSheet(visible = visible, onDismissRequest = onDismiss) {
        SheetTitle("在书中搜索")
        Column(Modifier.padding(horizontal = Spacing.l)) {
            LeafTextField(
                value = query,
                onValueChange = onQueryChange,
                label = "搜索",
                placeholder = "输入词或句子",
                leading = { LeafIcon(Icons.Outlined.Search, contentDescription = null, tint = Leaf.colors.inkFaint, modifier = Modifier.size(18.dp)) },
                trailing = {
                    if (query.isNotEmpty()) {
                        LeafIconButton(Icons.Outlined.Close, "清除", { onQueryChange("") })
                    }
                },
            )
        }
        if (searching) {
            LeafProgressBar(
                progress = progress,
                modifier = Modifier.fillMaxWidth().padding(horizontal = Spacing.l, vertical = Spacing.s),
            )
        }
        when {
            query.isBlank() -> LeafText(
                text = "搜索会读完这本书，结果按章节顺序列出",
                style = Leaf.type.bodySmall,
                color = Leaf.colors.inkMuted,
                modifier = Modifier.padding(Spacing.l),
            )
            !searching && results.isEmpty() -> LeafText(
                text = "没有找到“${query}”",
                style = Leaf.type.body,
                color = Leaf.colors.inkMuted,
                modifier = Modifier.padding(Spacing.l),
            )
            else -> LazyColumn(Modifier.fillMaxWidth().heightIn(max = 420.dp)) {
                items(results) { result ->
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .clickable { onSelect(result) }
                            .padding(horizontal = Spacing.l, vertical = 11.dp),
                    ) {
                        LeafText(
                            text = chapterTitles.getOrNull(result.chapterIndex).orEmpty(),
                            style = Leaf.type.labelSmall,
                            color = Leaf.colors.river,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        LeafText(
                            text = result.excerpt,
                            style = Leaf.type.body,
                            color = Leaf.colors.ink,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(top = 3.dp),
                        )
                    }
                    LeafDivider()
                }
            }
        }
        Spacer(Modifier.height(SheetBottomPadding))
    }
}

/**
 * Every mark and bookmark in the book, chapter by chapter from the first to the last, for
 * jumping back into it.
 *
 * The list reaches every chapter, not only the one on screen: notes are a way of finding a
 * place in a book again, and most of those places are in other chapters.
 */
@Composable
fun NotesSheet(
    visible: Boolean,
    highlights: List<Highlight>,
    bookmarks: List<Bookmark>,
    chapterTitles: List<String>,
    currentChapter: Int,
    onHighlight: (Highlight) -> Unit,
    onBookmark: (Bookmark) -> Unit,
    onDeleteHighlight: (Highlight) -> Unit,
    onDeleteBookmark: (Bookmark) -> Unit,
    onDismiss: () -> Unit,
) {
    // Marks are what the reader makes most of; a book with only bookmarks opens on that page.
    var tab by remember { mutableStateOf(if (highlights.isEmpty() && bookmarks.isNotEmpty()) 1 else 0) }
    val chapters = remember(highlights, bookmarks) { NotesOrder.byChapter(highlights, bookmarks) }
    LeafSheet(visible = visible, onDismissRequest = onDismiss) {
        SheetTitle("笔记与书签")
        if (highlights.isEmpty() && bookmarks.isEmpty()) {
            LeafText(
                text = "长按正文可以划线和写笔记；这里的每一条都能带你回到原处。",
                style = Leaf.type.body,
                color = Leaf.colors.inkMuted,
                modifier = Modifier.padding(Spacing.l),
            )
        } else {
            LeafTabs(
                items = listOf("划线 ${highlights.size}", "书签 ${bookmarks.size}"),
                selectedIndex = tab,
                onSelect = { tab = it },
                modifier = Modifier.padding(horizontal = Spacing.l),
            )
            val showMarks = tab == 0
            val hasAny = if (showMarks) highlights.isNotEmpty() else bookmarks.isNotEmpty()
            if (!hasAny) {
                LeafText(
                    text = if (showMarks) "这本书还没有划线" else "这本书还没有书签",
                    style = Leaf.type.body,
                    color = Leaf.colors.inkMuted,
                    modifier = Modifier.padding(Spacing.l),
                )
            } else {
                LazyColumn(Modifier.fillMaxWidth().heightIn(max = 520.dp)) {
                    chapters.forEach { chapter ->
                        if (showMarks) {
                            if (chapter.highlights.isNotEmpty()) {
                                item(key = "h-${chapter.chapterIndex}") {
                                    ChapterHeader(
                                        title = chapterTitle(chapterTitles, chapter.chapterIndex),
                                        count = "${chapter.highlights.size} 条",
                                        current = chapter.chapterIndex == currentChapter,
                                    )
                                }
                                items(chapter.highlights, key = { "${chapter.chapterIndex}-${it.id}" }) { mark ->
                                    NoteRow(
                                        text = mark.text,
                                        note = mark.note.takeIf { it.isNotBlank() },
                                        whenText = madeOn(mark.createdAt),
                                        colour = if (mark.color == HighlightColor.NONE) Leaf.colors.river else Color(mark.color.argb),
                                        onClick = { onHighlight(mark) },
                                        onDelete = { onDeleteHighlight(mark) },
                                    )
                                }
                            }
                        } else if (chapter.bookmarks.isNotEmpty()) {
                            item(key = "b-${chapter.chapterIndex}") {
                                ChapterHeader(
                                    title = chapterTitle(chapterTitles, chapter.chapterIndex),
                                    count = "${chapter.bookmarks.size} 个",
                                    current = chapter.chapterIndex == currentChapter,
                                )
                            }
                            items(chapter.bookmarks, key = { "${chapter.chapterIndex}-${it.id}" }) { bookmark ->
                                NoteRow(
                                    text = bookmark.excerpt,
                                    note = null,
                                    whenText = madeOn(bookmark.createdAt),
                                    colour = Leaf.colors.river,
                                    icon = Icons.AutoMirrored.Outlined.StickyNote2,
                                    onClick = { onBookmark(bookmark) },
                                    onDelete = { onDeleteBookmark(bookmark) },
                                )
                            }
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(SheetBottomPadding))
    }
}

private fun chapterTitle(titles: List<String>, index: Int): String =
    titles.getOrNull(index).orEmpty().ifBlank { "第 ${index + 1} 章" }

private fun madeOn(epochMillis: Long): String = if (epochMillis > 0) Formats.date(epochMillis) else ""

@Composable
private fun ChapterHeader(title: String, count: String, current: Boolean) {
    Row(
        Modifier.fillMaxWidth().padding(start = Spacing.l, end = Spacing.l, top = Spacing.m, bottom = Spacing.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LeafText(
            text = title,
            style = Leaf.type.label,
            color = Leaf.colors.inkMuted,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        LeafText(text = count, style = Leaf.type.label, color = Leaf.colors.inkFaint, modifier = Modifier.padding(horizontal = Spacing.s))
        if (current) Tag(text = "正在读")
    }
}

@Composable
private fun NoteRow(
    text: String,
    note: String?,
    whenText: String,
    colour: Color,
    onClick: () -> Unit,
    onDelete: () -> Unit,
    icon: ImageVector? = null,
) {
    Row(
        Modifier.fillMaxWidth().height(IntrinsicSize.Min).clickable(onClick = onClick).padding(end = Spacing.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // The colour runs the whole height of the row, so a note under the words is still the note of that mark.
        Box(
            Modifier
                .padding(start = Spacing.l, end = Spacing.m)
                .width(3.dp)
                .fillMaxHeight()
                .padding(vertical = 12.dp)
                .clip(RoundedCornerShape(2.dp))
                .background(colour),
        )
        Column(Modifier.weight(1f).padding(vertical = 11.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (icon != null) {
                    LeafIcon(icon, contentDescription = null, tint = colour, modifier = Modifier.size(15.dp))
                    Spacer(Modifier.width(5.dp))
                }
                LeafText(
                    text = text.replace('\n', ' ').ifBlank { "（空白）" },
                    // The words of the book are set as the book is: a serif, a generous line.
                    style = Leaf.type.excerpt,
                    color = Leaf.colors.ink,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (note != null) {
                Spacer(Modifier.height(6.dp))
                Row(Modifier.height(IntrinsicSize.Min)) {
                    Box(
                        Modifier
                            .width(2.dp)
                            .fillMaxHeight()
                            .clip(RoundedCornerShape(1.dp))
                            .background(colour.copy(alpha = 0.45f)),
                    )
                    Column(Modifier.padding(start = 10.dp)) {
                        LeafText(text = "笔记", style = Leaf.type.labelSmall, color = Leaf.colors.inkFaint)
                        Spacer(Modifier.height(2.dp))
                        LeafText(
                            text = note,
                            style = Leaf.type.bodySmall,
                            color = Leaf.colors.inkMuted,
                            maxLines = 4,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
            if (whenText.isNotEmpty()) {
                Spacer(Modifier.height(3.dp))
                LeafText(text = whenText, style = Leaf.type.labelSmall, color = Leaf.colors.inkFaint)
            }
        }
        LeafIconButton(Icons.Outlined.Delete, "删除", onDelete, tint = Leaf.colors.inkFaint)
    }
    LeafDivider(Modifier.padding(start = Spacing.l))
}

/**
 * A footnote from an EPUB noteref, shown in a strip under the page it belongs to.
 *
 * It does not lie over the words: the page gives up exactly as much room as the note needs and
 * is set again in what is left, the way it is when the screen is turned. The note is found again
 * on every re-setting because it is a place in the text, so the page stays on the sentence the
 * reader was on. The strip is painted in the paper and ink of the page above it. Tapping the
 * page puts it away: there is nothing here to confirm, only to read.
 */
@Composable
fun FootnoteDock(
    text: String?,
    palette: io.leafbook.core.ui.theme.ReaderPalette,
    onDismiss: () -> Unit,
) {
    androidx.activity.compose.BackHandler(enabled = text != null) { onDismiss() }
    if (text == null) return
    val density = LocalDensity.current
    // How much of the screen a note may take; a longer one scrolls inside that much.
    val mostOfScreen = LocalConfiguration.current.screenHeightDp.dp * 0.42f
    // Measured from the note itself, once per note. The page above is set again once, to the
    // height the note really needs, instead of being set again on every frame of an animation.
    var heightPx by remember(text) { mutableIntStateOf(0) }

    Box(
        Modifier
            .fillMaxWidth()
            .height(with(density) { heightPx.toDp() })
            .clipToBounds(),
    ) {
        AnimatedVisibility(
            visible = true,
            enter = fadeIn(LeafMotion.slow()) + slideInVertically(LeafMotion.slow()) { it / 6 },
            // Measured without the strip's bounds, so that the note says how tall it is before
            // the strip has any height; the strip then grows to fit it.
            modifier = Modifier.fillMaxWidth().wrapContentHeight(align = Alignment.Top, unbounded = true),
        ) {
            Column(
                Modifier
                    .heightIn(max = mostOfScreen)
                    .onSizeChanged { if (it.height != heightPx) heightPx = it.height }
                    .shadow(
                        elevation = 14.dp,
                        shape = RoundedCornerShape(topStart = Radii.lg, topEnd = Radii.lg),
                        clip = false,
                        ambientColor = palette.secondaryText.copy(alpha = 0.3f),
                        spotColor = palette.secondaryText.copy(alpha = 0.3f),
                    )
                    .clip(RoundedCornerShape(topStart = Radii.lg, topEnd = Radii.lg))
                    .background(palette.background)
                    // The edge of the page above, resting on the note.
                    .drawBehind {
                        drawLine(palette.faintSecondary, Offset(0f, 0f), Offset(size.width, 0f), strokeWidth = 1f)
                    }
                    .navigationBarsPadding()
                    .padding(start = Spacing.l, end = Spacing.xs, top = Spacing.s),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    LeafText(text = "注释", style = Leaf.type.label, color = palette.accent, modifier = Modifier.weight(1f))
                    LeafIconButton(Icons.Outlined.Close, "收起注释", onDismiss, tint = palette.secondaryText)
                }
                LeafText(
                    text = text.trim(),
                    style = Leaf.type.excerpt.copy(color = palette.text),
                    modifier = Modifier
                        .padding(bottom = Spacing.l)
                        .heightIn(max = mostOfScreen - 72.dp)
                        .verticalScroll(rememberScrollState()),
                )
            }
        }
    }
}

/**
 * The bar that appears over a selection: colours to mark it, and what else can be done with it.
 *
 * The colours come first and are the largest thing on it, because marking is what a reader
 * reaches for most often.
 */
@Composable
fun SelectionToolbar(
    selectedText: String,
    onColour: (HighlightColor) -> Unit,
    onNote: () -> Unit,
    onCopy: () -> Unit,
    onShare: () -> Unit,
    onSearch: () -> Unit,
    onAi: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    palette: io.leafbook.core.ui.theme.ReaderPalette = io.leafbook.core.ui.theme.ReaderPalette(
        background = Leaf.colors.paper,
        text = Leaf.colors.ink,
        secondaryText = Leaf.colors.inkMuted,
        isDark = false,
    ),
) {
    val shape = RoundedCornerShape(Radii.lg)
    Column(
        modifier
            .shadow(
                elevation = 18.dp,
                shape = shape,
                clip = false,
                ambientColor = Leaf.colors.shadow,
                spotColor = Leaf.colors.shadow,
            )
            .clip(shape)
            .background(palette.background)
            .padding(horizontal = Spacing.s, vertical = Spacing.xs),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            HighlightColor.entries.filter { it != HighlightColor.NONE }.forEach { colour ->
                Box(
                    Modifier
                        .padding(horizontal = 3.dp)
                        .size(26.dp)
                        .clip(CircleShape)
                        .background(Color(colour.argb))
                        .clickable { onColour(colour) },
                )
            }
            Spacer(Modifier.width(Spacing.xs))
            LeafIconButton(Icons.Outlined.EditNote, "写笔记", onNote)
            LeafIconButton(Icons.Outlined.ContentCopy, "复制", onCopy)
            LeafIconButton(Icons.Outlined.Share, "分享", onShare)
            LeafIconButton(Icons.Outlined.Search, "在书中搜索", onSearch)
            LeafIconButton(Icons.Outlined.AutoAwesome, "AI 助手", onAi)
            LeafIconButton(Icons.Outlined.Close, "取消", onDismiss)
        }
        LeafText(
            text = selectedText.take(40).replace('\n', ' '),
            style = Leaf.type.labelSmall,
            color = palette.secondaryText,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = Spacing.s, vertical = 3.dp),
        )
    }
}

/** Writes or edits the note of a highlight. */
@Composable
fun NoteDialog(visible: Boolean, initial: String, onSave: (String) -> Unit, onDismiss: () -> Unit) {
    var value by remember(initial, visible) { mutableStateOf(initial) }
    LeafDialog(
        visible = visible,
        onDismissRequest = onDismiss,
        title = if (initial.isBlank()) "写笔记" else "编辑笔记",
        text = {
            Column {
                LeafTextField(
                    value = value,
                    onValueChange = { value = it.take(2000) },
                    label = "笔记",
                    placeholder = "这段文字让你想到什么？",
                    singleLine = false,
                    minLines = 4,
                )
            }
        },
        confirmLabel = "保存",
        onConfirm = {
            onSave(value.trim())
            onDismiss()
        },
        dismissLabel = "取消",
    )
}

/** What can be done with an existing highlight. */
@Composable
fun HighlightDialog(
    visible: Boolean,
    highlight: Highlight?,
    /** The words of the mark as the chapter has them now. */
    text: String = "",
    onColour: (HighlightColor) -> Unit,
    onNote: () -> Unit,
    onDelete: () -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = Leaf.colors
    LeafDialog(
        visible = visible,
        onDismissRequest = onDismiss,
        title = "标记",
        text = {
            if (highlight != null) {
                Column {
                    LeafText(
                        text = text.ifBlank { highlight.text }.ifBlank { "（空白）" },
                        style = Leaf.type.body,
                        color = colors.inkMuted,
                        maxLines = 5,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (highlight.note.isNotBlank()) {
                        Spacer(Modifier.height(Spacing.s))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            LeafIcon(Icons.AutoMirrored.Outlined.StickyNote2, contentDescription = null, tint = colors.inkFaint, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            LeafText(text = highlight.note, style = Leaf.type.bodySmall, color = colors.inkMuted)
                        }
                    }
                }
            }
        },
        extra = {
            if (highlight != null) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    HighlightColor.entries.filter { it != HighlightColor.NONE }.forEach { colour ->
                        Box(
                            Modifier
                                .size(28.dp)
                                .clip(CircleShape)
                                .background(Color(colour.argb))
                                .border(
                                    if (colour == highlight.color) 2.dp else 0.dp,
                                    colors.ink,
                                    CircleShape,
                                )
                                .clickable { onColour(colour) },
                        )
                    }
                }
            }
        },
        confirmLabel = "笔记",
        onConfirm = onNote,
        dismissLabel = "删除",
        onDismiss = {
            onDelete()
            onDismiss()
        },
        confirmStyle = LeafButtonStyle.Tonal,
    )
}

/** The chapter's place in the book, shown while the bars are hidden. */
@Composable
fun ProgressPill(
    progress: Float,
    modifier: Modifier = Modifier,
    palette: io.leafbook.core.ui.theme.ReaderPalette = io.leafbook.core.ui.theme.ReaderPalette(
        background = Leaf.colors.paper,
        text = Leaf.colors.ink,
        secondaryText = Leaf.colors.inkMuted,
        isDark = false,
    ),
) {
    Row(
        modifier
            .clip(RoundedCornerShape(Radii.pill))
            .background(palette.background.copy(alpha = 0.9f))
            .padding(horizontal = 10.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LeafProgressRing(
            progress = progress,
            size = 12.dp,
            strokeWidth = 2.dp,
            color = Leaf.colors.river,
            trackColor = palette.secondaryText.copy(alpha = 0.4f),
        )
        Spacer(Modifier.width(6.dp))
        LeafText(text = Formats.percent(progress), style = Leaf.type.labelSmall, color = palette.secondaryText)
    }
}
