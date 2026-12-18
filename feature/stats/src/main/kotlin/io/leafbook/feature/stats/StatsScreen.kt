package io.leafbook.feature.stats

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import io.leafbook.core.data.AppGraph
import io.leafbook.core.data.ReadingOverview
import io.leafbook.core.data.StatsMath
import io.leafbook.core.model.DailyReading
import io.leafbook.core.model.ReadingCard
import io.leafbook.core.model.ReadingCards
import io.leafbook.core.model.ShelfEntry
import io.leafbook.core.ui.component.BookCover
import io.leafbook.core.ui.component.LeafButton
import io.leafbook.core.ui.component.LeafButtonStyle
import io.leafbook.core.ui.component.LeafIconButton
import io.leafbook.core.ui.component.LeafPanel
import io.leafbook.core.ui.component.LeafProgressBar
import io.leafbook.core.ui.component.LeafReadingCard
import io.leafbook.core.ui.component.LeafScaffold
import io.leafbook.core.ui.component.LeafSheet
import io.leafbook.core.ui.component.LeafText
import io.leafbook.core.ui.component.LeafTopBar
import io.leafbook.core.ui.component.StatTile
import io.leafbook.core.ui.component.ThinProgress
import io.leafbook.core.ui.text.Formats
import io.leafbook.core.ui.text.systemLanguage
import io.leafbook.core.ui.theme.Leaf
import io.leafbook.core.ui.theme.Radii
import io.leafbook.core.ui.theme.Spacing
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class StatsUiState(
    val overview: ReadingOverview = ReadingOverview(),
    val days: List<DailyReading> = emptyList(),
    val goalMinutes: Int = 30,
    val currentlyReading: List<ShelfEntry> = emptyList(),
    val finished: Int = 0,
    /** The books that have been read, most recent first. */
    val finishedBooks: List<ShelfEntry> = emptyList(),
)

/** A reading card, and the text that leaves the device when it is shared. */
data class ReadingCardState(val card: ReadingCard, val text: String)

class StatsViewModel(private val graph: AppGraph) : ViewModel() {
    val state: StateFlow<StatsUiState> = combine(
        graph.stats.observeOverview(),
        graph.stats.observeRecentDays(7),
        graph.settings.settings,
        graph.books.observeShelf(),
    ) { overview, days, settings, shelf ->
        StatsUiState(
            overview = overview,
            days = days,
            goalMinutes = settings.dailyGoalMinutes,
            currentlyReading = shelf.filter { entry -> entry.progress?.let { it.isStarted && !it.isFinished } == true }
                .sortedByDescending { it.book.lastReadAt }
                .take(5),
            finished = shelf.count { it.progress?.isFinished == true },
            finishedBooks = shelf.filter { it.progress?.isFinished == true }
                .sortedByDescending { it.progress?.updatedAt ?: 0L }
                .take(12),
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), StatsUiState())

    private val _card = MutableStateFlow<ReadingCardState?>(null)

    /** The reading card that is on the screen, if any. */
    val card: StateFlow<ReadingCardState?> = _card

    /**
     * Builds the reading card of a book.
     *
     * The time and the marks are read when the card is asked for, not kept up to date: a card is
     * about one book at one moment, and there is no reason to watch the database for it.
     */
    fun openCard(entry: ShelfEntry) {
        viewModelScope.launch {
            val millis = graph.stats.millisForBook(entry.book.id)
            val highlights = graph.annotations.getHighlights(entry.book.id)
            val progress = entry.progress
            val card = ReadingCards.build(
                book = entry.book,
                percent = progress?.percent ?: 0f,
                readingMillis = millis,
                highlights = highlights,
                finishedAt = progress?.updatedAt ?: entry.book.lastReadAt,
            )
            _card.value = ReadingCardState(
                card = card,
                text = card.asText(ReadingCards.dateLabel(card.finishedAt), ReadingCards.durationLabel(millis)),
            )
        }
    }

    fun closeCard() {
        _card.value = null
    }

    class Factory(private val graph: AppGraph) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T = StatsViewModel(graph) as T
    }
}

@Composable
fun StatsRoute(graph: AppGraph, onBack: () -> Unit, onOpenBook: (Long) -> Unit) {
    val viewModel: StatsViewModel = viewModel(factory = StatsViewModel.Factory(graph))
    val state by viewModel.state.collectAsStateWithLifecycle()
    val card by viewModel.card.collectAsStateWithLifecycle()
    StatsScreen(
        state = state,
        onBack = onBack,
        onOpenBook = onOpenBook,
        card = card,
        onOpenCard = viewModel::openCard,
        onDismissCard = viewModel::closeCard,
    )
}

@Composable
fun StatsScreen(
    state: StatsUiState,
    onBack: () -> Unit,
    onOpenBook: (Long) -> Unit,
    card: ReadingCardState? = null,
    onOpenCard: (ShelfEntry) -> Unit = {},
    onDismissCard: () -> Unit = {},
) {
    val language = systemLanguage()
    val context = LocalContext.current
    LeafScaffold(
        topBar = {
            LeafTopBar(
                title = "阅读统计",
                compact = true,
                navigationIcon = { LeafIconButton(Icons.AutoMirrored.Outlined.ArrowBack, "返回", onBack) },
            )
        },
    ) { padding ->
        Column(
            Modifier
                .padding(padding)
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = Spacing.l),
        ) {
            TodayCard(state, language)
            Spacer(Modifier.height(Spacing.l))
            WeekChart(state.days, language)
            Spacer(Modifier.height(Spacing.l))
            Achievements(state)
            if (state.currentlyReading.isNotEmpty()) {
                LeafText(
                    text = "正在读",
                    style = Leaf.type.label,
                    color = Leaf.colors.inkFaint,
                    modifier = Modifier.padding(top = Spacing.xl, bottom = Spacing.s),
                )
                state.currentlyReading.forEach { entry ->
                    val progress = entry.progress
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .padding(vertical = 6.dp)
                            .clip(RoundedCornerShape(Radii.md))
                            .background(Leaf.colors.leaf)
                            .padding(Spacing.s),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        BookCover(
                            title = entry.book.title,
                            author = entry.book.author,
                            coverPath = entry.book.coverPath,
                            modifier = Modifier.size(width = 36.dp, height = 52.dp),
                            cornerRadius = 4.dp,
                        )
                        Spacer(Modifier.width(Spacing.m))
                        Column(Modifier.weight(1f)) {
                            LeafText(
                                text = entry.book.title,
                                style = Leaf.type.excerpt,
                                color = Leaf.colors.ink,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            LeafText(
                                text = progress?.let { "${Formats.percent(it.percent)} · ${entry.book.author}" } ?: entry.book.author,
                                style = Leaf.type.labelSmall,
                                color = Leaf.colors.inkFaint,
                                maxLines = 1,
                            )
                            progress?.let { ThinProgress(it.percent, Modifier.fillMaxWidth().padding(top = 5.dp)) }
                        }
                        LeafButton(
                            text = if (progress?.isFinished == true) "重读" else "继续",
                            onClick = { onOpenBook(entry.book.id) },
                            style = LeafButtonStyle.Outline,
                        )
                    }
                }
            }
            if (state.finishedBooks.isNotEmpty()) {
                LeafText(
                    text = "读完的书",
                    style = Leaf.type.label,
                    color = Leaf.colors.inkFaint,
                    modifier = Modifier.padding(top = Spacing.xl, bottom = Spacing.s),
                )
                state.finishedBooks.forEach { entry ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .padding(vertical = 6.dp)
                            .clip(RoundedCornerShape(Radii.md))
                            .background(Leaf.colors.leaf)
                            .padding(Spacing.s),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        BookCover(
                            title = entry.book.title,
                            author = entry.book.author,
                            coverPath = entry.book.coverPath,
                            modifier = Modifier.size(width = 36.dp, height = 52.dp),
                            cornerRadius = 4.dp,
                        )
                        Spacer(Modifier.width(Spacing.m))
                        Column(Modifier.weight(1f)) {
                            LeafText(
                                text = entry.book.title,
                                style = Leaf.type.excerpt,
                                color = Leaf.colors.ink,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            LeafText(
                                text = entry.book.author,
                                style = Leaf.type.labelSmall,
                                color = Leaf.colors.inkFaint,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        LeafButton(
                            text = "读书卡",
                            onClick = { onOpenCard(entry) },
                            style = LeafButtonStyle.Tonal,
                        )
                    }
                }
            }
            Spacer(Modifier.height(48.dp))
        }
    }

    LeafSheet(visible = card != null, onDismissRequest = onDismissCard) {
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = Spacing.l)
                .padding(bottom = Spacing.xl),
        ) {
            LeafText(
                text = "读书卡",
                style = Leaf.type.title,
                color = Leaf.colors.ink,
            )
            Spacer(Modifier.height(Spacing.m))
            card?.let { LeafReadingCard(it.card) }
            Spacer(Modifier.height(Spacing.l))
            Row(horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
                LeafButton(
                    text = "复制文字",
                    onClick = { card?.let { copyToClipboard(context, it.text) } },
                    style = LeafButtonStyle.Outline,
                    modifier = Modifier.weight(1f),
                )
                LeafButton(
                    text = "分享",
                    onClick = { card?.let { shareText(context, it.text) } },
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

/** Puts the card on the clipboard, for pasting into a note of one's own. */
private fun copyToClipboard(context: Context, text: String) {
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
    clipboard?.setPrimaryClip(ClipData.newPlainText("LeafBook", text))
}

/** Hands the card to another app. This is the only way anything leaves LeafBook by itself. */
private fun shareText(context: Context, text: String) {
    val intent = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_TEXT, text)
    }
    context.startActivity(Intent.createChooser(intent, "分享"))
}

@Composable
private fun TodayCard(state: StatsUiState, language: String) {
    val overview = state.overview
    val goalMillis = state.goalMinutes * 60_000L
    val goalProgress = if (goalMillis <= 0) 0f else (overview.todayMillis.toFloat() / goalMillis).coerceIn(0f, 1f)
    LeafPanel(modifier = Modifier.fillMaxWidth().padding(top = Spacing.s)) {
        Column(Modifier.padding(Spacing.l)) {
            Row(verticalAlignment = Alignment.Bottom) {
                LeafText(
                    text = Formats.shortDuration(overview.todayMillis, language),
                    style = Leaf.type.numeric,
                    color = Leaf.colors.ink,
                )
                Spacer(Modifier.width(Spacing.s))
                LeafText(
                    text = "今天",
                    style = Leaf.type.bodySmall,
                    color = Leaf.colors.inkMuted,
                    modifier = Modifier.padding(bottom = 5.dp),
                )
                Spacer(Modifier.weight(1f))
                if (overview.currentStreak > 0) {
                    LeafText(
                        text = "连续 ${overview.currentStreak} 天",
                        style = Leaf.type.label,
                        color = Leaf.colors.river,
                    )
                }
            }
            if (state.goalMinutes > 0) {
                Spacer(Modifier.height(Spacing.s))
                LeafProgressBar(
                    progress = goalProgress,
                    modifier = Modifier.fillMaxWidth(),
                    height = 5.dp,
                )
                LeafText(
                    text = if (goalProgress >= 1f) "今天的目标已经完成" else "目标 ${state.goalMinutes} 分钟",
                    style = Leaf.type.labelSmall,
                    color = Leaf.colors.inkMuted,
                    modifier = Modifier.padding(top = 6.dp),
                )
            }
            if (overview.todayChars > 0) {
                LeafText(
                    text = "约 ${overview.todayChars} 字",
                    style = Leaf.type.labelSmall,
                    color = Leaf.colors.inkFaint,
                )
            }
        }
    }
}

@Composable
private fun WeekChart(days: List<DailyReading>, language: String) {
    if (days.isEmpty()) return
    val max = maxOf(days.maxOf { it.durationMillis }, 1L)
    LeafPanel {
        Column(Modifier.padding(Spacing.l)) {
            LeafText(text = "最近七天", style = Leaf.type.label, color = Leaf.colors.inkFaint)
            Spacer(Modifier.height(Spacing.m))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.Bottom) {
                days.forEach { day ->
                    val fraction = (day.durationMillis.toFloat() / max).coerceIn(0f, 1f)
                    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.weight(1f)) {
                        Box(
                            Modifier
                                .width(18.dp)
                                .height((2 + 56 * fraction).dp)
                                .clip(RoundedCornerShape(6.dp))
                                .background(
                                    if (day.durationMillis >= StatsMath.COUNTING_DAY_MILLIS) Leaf.colors.river
                                    else Leaf.colors.rule,
                                ),
                        )
                        Spacer(Modifier.height(5.dp))
                        LeafText(
                            text = Formats.weekdayLetter(day.dayEpoch, language),
                            style = Leaf.type.labelSmall,
                            color = Leaf.colors.inkMuted,
                        )
                        if (day.durationMillis > 0) {
                            LeafText(
                                text = "${day.durationMillis / 60_000}",
                                style = Leaf.type.labelSmall,
                                color = Leaf.colors.inkFaint,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Achievements(state: StatsUiState) {
    val overview = state.overview
    val language = systemLanguage()
    val tiles = listOf(
        Formats.shortDuration(overview.weekMillis, language) to "本周",
        Formats.shortDuration(overview.totalMillis, language) to "总计",
        "${overview.activeDays} 天" to "读过书的日",
        "${overview.longestStreak} 天" to "最长连续",
        "${state.finished} 本" to "读完",
        Formats.shortDuration(overview.averagePerActiveDayMillis, language) to "平均每天",
    )
    Column {
        LeafText(
            text = "累计",
            style = Leaf.type.label,
            color = Leaf.colors.inkFaint,
            modifier = Modifier.padding(top = Spacing.xl, bottom = Spacing.s),
        )
        tiles.chunked(3).forEach { row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
                row.forEach { (value, label) ->
                    LeafPanel(modifier = Modifier.weight(1f)) {
                        Column(
                            Modifier.padding(vertical = Spacing.m),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            StatTile(value = value, label = label)
                        }
                    }
                }
                repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
            }
            Spacer(Modifier.height(Spacing.s))
        }
    }
}
