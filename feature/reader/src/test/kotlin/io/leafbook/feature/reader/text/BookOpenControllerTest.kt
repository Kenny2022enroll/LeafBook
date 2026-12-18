package io.leafbook.feature.reader.text

import io.leafbook.core.ui.component.BookOpenController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Leaving a reader that was not opened through the book move: it is popped straight away, with
 * no cover to fold back and nothing to wait for.
 */
class BookOpenControllerTest {

    @Test
    fun closingWithoutAMoveJustLeaves() {
        val controller = BookOpenController()
        var popped = false
        runBlocking {
            controller.close(99L, CoroutineScope(Dispatchers.Unconfined)) { popped = true }
        }
        assertTrue(popped)
    }

    @Test
    fun openingAnUnknownBookDoesNothing() {
        val controller = BookOpenController()
        var navigated = false
        controller.open(12345L, CoroutineScope(Dispatchers.Unconfined)) { navigated = true }
        assertTrue(!navigated)
        assertTrue(controller.phase == BookOpenController.Phase.IDLE)
    }
}
