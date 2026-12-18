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
 * A move that is cut short.
 *
 * A reader who touches the screen while the book is opening or closing wants the book, not the
 * movement: the cover goes where it belongs at once, and the page is left alone. The move can
 * be ended at any moment - half grown, half turned - and it ends in the state it was heading
 * for.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class BookOpenSkipTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun anOpeningMoveCanBeCutShort() {
        val book = Book(id = 11L, filePath = "/books/11.txt", title = "一本书", format = BookFormat.TXT)
        BookOpenOrigin.record(book, Rect(100f, 500f, 260f, 800f))
        lateinit var controller: BookOpenController
        compose.mainClock.autoAdvance = false
        compose.setContent {
            controller = remember { BookOpenController() }
            val scope = rememberCoroutineScope()
            LaunchedEffect(Unit) {
                controller.open(book.id, scope) { controller.markContentReady() }
            }
        }

        // The cover is on its way out of the shelf.
        compose.mainClock.advanceTimeBy(200)
        assertTrue("the cover has not grown: ${controller.grow.value}", controller.grow.value > 0f)

        controller.skip()
        compose.mainClock.advanceTimeBy(16)

        assertEquals(1f, controller.grow.value, 0.001f)
        assertEquals(1f, controller.turn.value, 0.001f)
        assertEquals(BookOpenController.Phase.IDLE, controller.phase)
    }

    @Test
    fun aClosingMoveCanBeCutShort() {
        val book = Book(id = 12L, filePath = "/books/12.txt", title = "另一本书", format = BookFormat.TXT)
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

        controller.close(book.id, scope) { popped = true }
        compose.mainClock.advanceTimeBy(150)
        assertTrue("the reader was not popped", popped)

        controller.skip()
        compose.mainClock.advanceTimeBy(16)

        assertEquals(0f, controller.grow.value, 0.001f)
        assertEquals(0f, controller.turn.value, 0.001f)
        // The reader stays on screen until the navigation has put the shelf behind it: the
        // page must not come back for a moment after the cover has shut over it.
        assertEquals(BookOpenController.Phase.CLOSING, controller.phase)
        compose.mainClock.advanceTimeBy(1000)
        assertEquals(BookOpenController.Phase.IDLE, controller.phase)
    }
}
