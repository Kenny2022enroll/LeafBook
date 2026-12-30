package io.leafbook.app

import android.net.Uri
import android.widget.Toast
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import io.leafbook.core.data.AppGraph
import io.leafbook.core.data.UriImportSource
import io.leafbook.core.data.describe
import io.leafbook.core.ui.component.BookOpenController
import io.leafbook.core.ui.component.BookOpenOverlay
import io.leafbook.core.ui.component.BookOpenTiming
import io.leafbook.core.ui.component.bookOpenGrowth
import io.leafbook.core.ui.theme.LeafBookTheme
import io.leafbook.feature.bookshelf.BookshelfRoute
import io.leafbook.feature.onboarding.FirstRunGate
import io.leafbook.feature.onboarding.FirstRunPage
import io.leafbook.feature.onboarding.OnboardingRoute
import io.leafbook.feature.onboarding.PreferenceSeenVersions
import io.leafbook.feature.onboarding.WhatsNewScreen
import io.leafbook.feature.reader.ReaderRoute
import io.leafbook.feature.settings.SettingsRoute
import io.leafbook.feature.stats.StatsRoute
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val SHELF = "shelf"
private const val READER = "reader"
private const val SETTINGS = "settings"
private const val STATS = "stats"

/** The pages waiting over the shelf when the app opens, and the versions they speak for. */
private data class FirstRunOpening(val page: FirstRunPage, val seen: Int, val current: Int)

/**
 * The whole app: theme, navigation, and what happens when another app hands it a book.
 *
 * Screens know nothing of one another; this is the one place that does.
 */
@Composable
fun LeafBookRoot(
    graph: AppGraph,
    incomingUri: MutableStateFlow<Uri?>,
    onUriHandled: () -> Unit,
) {
    val uri by incomingUri.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val nav = rememberNavController()
    val scope = rememberCoroutineScope()
    // One book move for the whole app: the cover growing out of the shelf and turning open lives
    // above the navigation host, over both the shelf and the reader, so the shelf is still on
    // screen behind it and the page to be revealed is already underneath.
    val opener = remember { BookOpenController() }
    // Whether the book is in motion - it is opening or closing. The page underneath must not
    // turn while the cover is still in the air.
    val bookMoving = remember(opener) { { opener.phase != BookOpenController.Phase.IDLE } }
    val seenVersions = remember { PreferenceSeenVersions(context) }
    // Set once the app has decided whether this opening is a first run or an update.
    var firstRun by remember { mutableStateOf<FirstRunOpening?>(null) }
    val endFirstRun: (FirstRunOpening) -> Unit = { opening ->
        seenVersions.markSeen(opening.current)
        firstRun = null
    }

    // Opens a book from the shelf: its cover grows out of its place on the shelves and turns
    // open. A book opened from anywhere else (a file handed to the app, the stats screen) has no
    // shelf cover behind it, so the reader simply appears.
    val openBook: (Long) -> Unit = { bookId ->
        if (opener.canMove(bookId)) {
            opener.open(bookId, scope) { nav.navigate("$READER/$bookId") }
        } else {
            nav.navigate("$READER/$bookId")
        }
    }

    LeafBookTheme {
        Box(Modifier.fillMaxSize()) {
            NavHost(navController = nav, startDestination = SHELF) {
                composable(SHELF) {
                    BookshelfRoute(
                        graph = graph,
                        onOpenBook = openBook,
                        onSettings = { nav.navigate(SETTINGS) },
                        onStats = { nav.navigate(STATS) },
                    )
                }
                composable(
                    route = "$READER/{bookId}",
                    arguments = listOf(navArgument("bookId") { type = NavType.LongType }),
                    // The book move is drawn above the navigation host; the navigation's own
                    // cross-fade would show under it during the turn — turn it off.
                    //
                    // While the book is moving, though, the screen underneath has to stay where
                    // it is: the page grows out of the cover's place on the shelf, so the shelf
                    // has to be there under it for the whole move. These two transitions hold
                    // the old screen without changing a pixel of it.
                    enterTransition = {
                        if (opener.phase == BookOpenController.Phase.OPENING) {
                            fadeIn(animationSpec = tween(BookOpenTiming.HOLD_MILLIS), initialAlpha = 1f)
                        } else {
                            EnterTransition.None
                        }
                    },
                    exitTransition = { ExitTransition.None },
                    popEnterTransition = { EnterTransition.None },
                    popExitTransition = {
                        if (opener.phase == BookOpenController.Phase.CLOSING) {
                            fadeOut(animationSpec = tween(BookOpenTiming.CLOSE_HOLD_MILLIS), targetAlpha = 1f)
                        } else {
                            ExitTransition.None
                        }
                    },
                ) { entry ->
                    val bookId = entry.arguments?.getLong("bookId") ?: return@composable
                    // A book opened without a move - from the statistics screen, or handed in
                    // by another app - has no page folded away by an earlier move.
                    LaunchedEffect(bookId) { opener.onReaderMounted() }
                    ReaderRoute(
                        graph = graph,
                        bookId = bookId,
                        // Closing goes through the book move when there is a shelf cover to fold
                        // back into; otherwise the reader is simply popped.
                        onBack = {
                            graph.sync.scheduleSync(io.leafbook.core.data.SyncRepository.URGENT_DEBOUNCE_MILLIS)
                            opener.close(bookId, scope) { nav.popBackStack() }
                        },
                        onOpenSettings = { nav.navigate(SETTINGS) },
                        onContentReady = { opener.markContentReady() },
                        moving = bookMoving,
                        modifier = Modifier.graphicsLayer {
                            val rect = opener.from
                            if (rect != null && size.width > 0f && size.height > 0f) {
                                // The page is carried from the cover's place on the shelf to the
                                // whole screen by the cover's own transform, so the cover turns
                                // open over the page it uncovers.
                                bookOpenGrowth(rect, opener.grow.value)
                            }
                            // While the cover folds shut the page fades out beneath it.
                            alpha = opener.contentAlpha()
                        },
                    )
                }
                composable(SETTINGS) {
                    SettingsRoute(graph = graph, onBack = { nav.popBackStack() })
                }
                composable(STATS) {
                    StatsRoute(
                        graph = graph,
                        onBack = { nav.popBackStack() },
                        onOpenBook = { bookId -> nav.navigate("$READER/$bookId") },
                    )
                }
            }
            // The book cover in motion, above everything.
            BookOpenOverlay(opener)

            // On a fresh install, and after an update, a few pages stand over the shelf.
            val opening = firstRun
            if (opening != null) {
                when (opening.page) {
                    FirstRunPage.WELCOME -> OnboardingRoute(graph = graph, onFinished = { endFirstRun(opening) })
                    FirstRunPage.WHATS_NEW -> WhatsNewScreen(
                        releases = FirstRunGate.changesFor(opening.page, opening.seen, opening.current),
                        onFinished = { endFirstRun(opening) },
                    )
                }
            }
        }
    }

    // A fresh install is introduced to the app; an update is told what changed. Which one this
    // is, is decided once, when the app opens.
    LaunchedEffect(Unit) {
        val current = runCatching {
            context.packageManager.getPackageInfo(context.packageName, 0).longVersionCode.toInt()
        }.getOrDefault(0)
        // A book handed in from another app is read first; the pages wait for the next opening.
        if (current <= 0 || incomingUri.value != null) return@LaunchedEffect
        val hasBooks = graph.books.observeCount().first() > 0
        val seen = seenVersions.lastSeen()
        val page = FirstRunGate.page(seen, current, hasBooks) ?: return@LaunchedEffect
        firstRun = FirstRunOpening(page, seen, current)
    }

    // Auto-sync runs once when the app opens, never on every trip back to the shelf.
    LaunchedEffect(Unit) {
        val webDav = graph.settings.webDavConfig.first()
        val appSettings = graph.settings.settings.first()
        if (appSettings.autoSyncEnabled && webDav.isConfigured) {
            withContext(Dispatchers.IO) { graph.sync.syncNow() }
        }
    }

    // Real-time debounced sync when settings or book list change. The first thing each of
    // these flows says is the state as it was when the app opened, and that is not a change:
    // syncing it would only repeat the sync that has just been done.
    LaunchedEffect(Unit) {
        graph.settings.settings.drop(1).collect {
            graph.sync.scheduleSync()
        }
    }
    LaunchedEffect(Unit) {
        graph.settings.readerConfig.drop(1).collect {
            graph.sync.scheduleSync()
        }
    }
    LaunchedEffect(Unit) {
        graph.settings.ttsConfig.drop(1).collect {
            graph.sync.scheduleSync()
        }
    }
    LaunchedEffect(Unit) {
        graph.books.observeShelf().drop(1).collect {
            graph.sync.scheduleSync()
        }
    }

    // A file opened from another app is imported on the spot, then read.
    LaunchedEffect(uri) {
        val incoming = uri ?: return@LaunchedEffect
        onUriHandled()
        val result = withContext(Dispatchers.IO) {
            graph.books.import(UriImportSource(context.contentResolver, incoming))
        }
        when (result) {
            is io.leafbook.core.data.ImportResult.Imported -> nav.navigate("$READER/${result.book.id}")
            is io.leafbook.core.data.ImportResult.Duplicate -> nav.navigate("$READER/${result.book.id}")
            is io.leafbook.core.data.ImportResult.Failed -> Toast.makeText(
                context,
                "这个文件打不开：${result.problem.describe()}",
                Toast.LENGTH_LONG,
            ).show()
        }
    }
}
