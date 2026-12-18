package io.leafbook.feature.reader.text

import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.test.junit4.createComposeRule
import io.leafbook.core.model.Book
import io.leafbook.core.model.BookFormat
import io.leafbook.core.ui.component.BookOpenController
import io.leafbook.core.ui.component.BookOpenOrigin
import kotlinx.coroutines.CoroutineScope
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

/**
 * The book move: the cover's scale and the cover's turn are one move, not one after the other.
 *
 * The old move grew the cover to the screen, waited for the reader, and only then turned the
 * cover open, so the book appeared to grow, stop dead, and then open. The book has to come
 * toward the reader and open while it comes.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class BookOpenMoveTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun theScaleAndTheTurnRunAtTheSameTime() {
        val book = Book(id = 7L, filePath = "/books/7.txt", title = "一本书", format = BookFormat.TXT)
        BookOpenOrigin.record(book, Rect(100f, 500f, 260f, 800f))
        lateinit var controller: BookOpenController
        compose.mainClock.autoAdvance = false
        compose.setContent {
            controller = remember { BookOpenController() }
            val scope = rememberCoroutineScope()
            LaunchedEffect(Unit) {
                // The reader is mounted at once, and its first page is ready at once.
                controller.open(book.id, scope) { controller.markContentReady() }
            }
        }

        // While the cover is still on its way, it is already turning open: the book opens
        // as it comes. The old move grew the cover first and only then turned it, so at this
        // point the turn had not even begun.
        compose.mainClock.advanceTimeBy(200)
        assertTrue("the cover has not grown: ${controller.grow.value}", controller.grow.value > 0f)
        assertTrue("the cover has not turned: ${controller.turn.value}", controller.turn.value > 0f)
        assertTrue(
            "the cover had already finished growing before it started turning: ${controller.grow.value}",
            controller.grow.value < 1f,
        )
    }

    /**
     * Closing is one move as well: the cover folds shut over the page and the page shrinks
     * back to the shelf at the same time.
     */
    @Test
    fun theFoldAndTheShrinkRunAtTheSameTime() {
        val book = Book(id = 8L, filePath = "/books/8.txt", title = "另一本书", format = BookFormat.TXT)
        BookOpenOrigin.record(book, Rect(100f, 500f, 260f, 800f))
        lateinit var controller: BookOpenController
        lateinit var scope: CoroutineScope
        var popped = false
        compose.mainClock.autoAdvance = false
        compose.setContent {
            controller = remember { BookOpenController() }
            scope = rememberCoroutineScope()
            LaunchedEffect(Unit) {
                controller.open(book.id, scope) { controller.markContentReady() }
            }
        }

        // The whole opening move is over: the cover fills the screen and is fully open.
        compose.mainClock.advanceTimeBy(2000)
        assertEquals(1f, controller.grow.value, 0.001f)
        assertEquals(1f, controller.turn.value, 0.001f)

        controller.close(book.id, scope) { popped = true }
        compose.mainClock.advanceTimeBy(150)
        assertTrue("the reader was not popped", popped)
        assertTrue("the cover did not fold shut: ${controller.turn.value}", controller.turn.value < 1f)
        assertTrue("the cover did not shrink: ${controller.grow.value}", controller.grow.value < 1f)
    }
}
