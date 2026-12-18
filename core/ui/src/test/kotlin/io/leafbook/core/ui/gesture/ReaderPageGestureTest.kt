package io.leafbook.core.ui.gesture

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The page of the reader: a press that measures itself, a swipe that turns the page, and a
 * drag that begins with a hold and grows a selection.
 *
 * These three live side by side, and they share one finger. The swipe must turn the page, the
 * drag must grow the selection, and a plain tap must do neither of them. The last one is the
 * one that is easy to get wrong: a gesture that gives up on the hold too early will begin a
 * selection that the reader never asked for, and a hold that is never given up will take the
 * page away from the swipe for good.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w1280dp-h800dp-xhdpi")
class ReaderPageGestureTest {

    @get:Rule
    val compose = createComposeRule()

    private val events = mutableListOf<String>()

    /**
     * The reader's page, built as it is built there: three pointer handlers on one box.
     */
    private fun readerPage() {
        val hold = HoldSignal()
        compose.setContent {
            Box(
                Modifier
                    .size(400.dp)
                    .background(Color.White)
                    .testTag("page")
                    .pointerInput(Unit) {
                        detectPressGestures(
                            holdMillis = 100,
                            holdTolerancePx = 24.dp.toPx(),
                            doubleTapSlopPx = 48.dp.toPx(),
                            onTap = { events += "tap" },
                            onHold = {
                                hold.begin()
                                events += "hold"
                            },
                            onHoldEnd = { hold.end() },
                        )
                    }
                    .pointerInput(Unit) {
                        var dragged = 0f
                        var turning = false
                        val threshold = 48.dp.toPx()
                        detectHorizontalDragGestures(
                            onDragStart = {
                                turning = !hold.active
                                dragged = 0f
                            },
                            onHorizontalDrag = { change, amount ->
                                if (!turning || hold.active) return@detectHorizontalDragGestures
                                change.consume()
                                dragged += amount
                            },
                            onDragEnd = {
                                if (!turning || hold.active) return@detectHorizontalDragGestures
                                if (dragged < -threshold) events += "page"
                            },
                        )
                    }
                    .pointerInput(Unit) {
                        detectDragAfterHold(
                            holdMillis = 100,
                            holdTolerancePx = 24.dp.toPx(),
                            onDragStart = {
                                hold.begin()
                                events += "select"
                            },
                            onDrag = { change ->
                                change.consume()
                                events += "drag"
                            },
                            onDragEnd = { hold.end() },
                        )
                    },
            )
        }
    }

    @Test
    fun aPlainTapIsATapAndNothingElse() {
        readerPage()
        compose.onNodeWithTag("page").performTouchInput {
            down(Offset(200f, 200f))
            advanceEventTime(10)
            up()
        }
        compose.waitForIdle()
        assertEquals(listOf("tap"), events)
    }

    @Test
    fun aSwipeTurnsThePage() {
        readerPage()
        compose.onNodeWithTag("page").performTouchInput {
            down(Offset(600f, 400f))
            moveTo(Offset(200f, 400f))
            up()
        }
        compose.waitForIdle()
        assertEquals("the swipe must turn the page", listOf("page"), events)
    }

    @Test
    fun theSwipeTurnsThePageAfterATap() {
        readerPage()
        compose.onNodeWithTag("page").performTouchInput {
            down(Offset(200f, 200f))
            advanceEventTime(10)
            up()
        }
        compose.waitForIdle()
        compose.onNodeWithTag("page").performTouchInput {
            down(Offset(600f, 400f))
            moveTo(Offset(200f, 400f))
            up()
        }
        compose.waitForIdle()
        assertEquals("the swipe after a tap must still turn the page", listOf("tap", "page"), events)
    }

    @Test
    fun theSwipeTurnsThePageAfterAHold() {
        readerPage()
        compose.onNodeWithTag("page").performTouchInput { down(Offset(400f, 400f)) }
        compose.mainClock.advanceTimeBy(300)
        compose.onNodeWithTag("page").performTouchInput { up() }
        compose.waitForIdle()
        compose.onNodeWithTag("page").performTouchInput {
            down(Offset(600f, 400f))
            moveTo(Offset(200f, 400f))
            up()
        }
        compose.waitForIdle()
        assertTrue("the swipe after a hold must still turn the page, got $events", events.contains("page"))
    }

    @Test
    fun aHoldThatGrowsASelectionDoesNotTurnThePage() {
        readerPage()
        compose.onNodeWithTag("page").performTouchInput { down(Offset(400f, 400f)) }
        compose.mainClock.advanceTimeBy(300)
        compose.onNodeWithTag("page").performTouchInput {
            moveTo(Offset(200f, 400f))
            up()
        }
        compose.waitForIdle()
        assertTrue("the hold must be seen, got $events", events.contains("hold"))
        assertTrue("the drag must begin, got $events", events.contains("select"))
        assertTrue("the drag must grow the selection, got $events", events.contains("drag"))
        assertTrue("a hold must not turn the page, got $events", !events.contains("page"))
    }
}
