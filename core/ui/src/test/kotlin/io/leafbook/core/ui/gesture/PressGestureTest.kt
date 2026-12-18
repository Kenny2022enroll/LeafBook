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
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The press, measured by the application.
 *
 * These are the cases of a screen whose touch layer is faulty. The hold has to be recognised
 * while the finger is down, and it has to be recognised when the whole press arrives in one
 * breath and only the times of the events are left to tell how long the finger rested. The
 * tap has to stay a tap, or every tap on the page would turn it.
 *
 * The page of the reader is built here as it is built there: a press that measures itself, and
 * a swipe that turns the page. The two have to live side by side — the swipe still turns the
 * page, and a hold that grows a selection never does.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w1280dp-h800dp-xhdpi")
class PressGestureTest {

    @get:Rule
    val compose = createComposeRule()

    private val events = mutableListOf<String>()

    private fun pressArea(doubleTap: Boolean = false) {
        compose.setContent {
            Box(
                Modifier
                    .size(200.dp)
                    .background(Color.White)
                    .testTag("target")
                    .pointerInput(Unit) {
                        detectPressGestures(
                            holdMillis = 100,
                            holdTolerancePx = 24.dp.toPx(),
                            doubleTapSlopPx = 48.dp.toPx(),
                            doubleTap = doubleTap,
                            onTap = { events += "tap" },
                            onHold = { events += "hold" },
                            onDoubleTap = { events += "double" },
                        )
                    },
            )
        }
    }

    @Test
    fun aFingerThatBrushedIsATap() {
        pressArea()
        compose.onNodeWithTag("target").performTouchInput {
            down(Offset(20f, 20f))
            advanceEventTime(10)
            up()
        }
        compose.waitForIdle()
        assertEquals(listOf("tap"), events)
    }

    @Test
    fun aFingerThatRestedIsAHoldAndNotATap() {
        pressArea()
        compose.onNodeWithTag("target").performTouchInput { down(Offset(20f, 20f)) }
        compose.mainClock.advanceTimeBy(300)
        compose.onNodeWithTag("target").performTouchInput { up() }
        compose.waitForIdle()
        assertEquals(listOf("hold"), events)
    }

    @Test
    fun twoTapsInARowAreOneGestureWhenTwoTapsAreWatchedFor() {
        pressArea(doubleTap = true)
        compose.onNodeWithTag("target").performTouchInput {
            down(Offset(20f, 20f))
            advanceEventTime(10)
            up()
            advanceEventTime(80)
            down(Offset(20f, 20f))
            advanceEventTime(10)
            up()
        }
        compose.waitForIdle()
        assertEquals(listOf("double"), events)
    }

    @Test
    fun aSingleTapIsStillATapWhenTwoTapsAreWatchedFor() {
        pressArea(doubleTap = true)
        compose.onNodeWithTag("target").performTouchInput {
            down(Offset(20f, 20f))
            advanceEventTime(10)
            up()
        }
        compose.mainClock.advanceTimeBy(500)
        compose.waitForIdle()
        assertEquals(listOf("tap"), events)
    }

    @Test
    fun aPressThatArrivesInOneBreathIsStillMeasured() {
        pressArea()
        // The touch layer hands over the whole press at once, but the times of the events are
        // the times the finger really had: the press lasted a second, so it was a hold.
        compose.onNodeWithTag("target").performTouchInput {
            down(Offset(20f, 20f))
            advanceEventTime(1000)
            up()
        }
        compose.waitForIdle()
        assertEquals(listOf("hold"), events)
    }

    @Test
    fun thePageTurnsAgainAfterAHoldThatCameInOneBreath() {
        pageWithPressAndSwipe()
        // The whole press arrives at once, and it was a hold.
        compose.onNodeWithTag("page").performTouchInput {
            down(Offset(400f, 400f))
            advanceEventTime(1000)
            up()
        }
        compose.waitForIdle()
        // And the next swipe still turns the page: the hold is over.
        compose.onNodeWithTag("page").performTouchInput {
            down(Offset(600f, 400f))
            moveTo(Offset(200f, 400f))
            up()
        }
        compose.waitForIdle()
        assertEquals(listOf("hold", "page"), events)
    }

    @Test
    fun aSwipeStillTurnsThePageBesideAPressThatMeasuresItself() {
        pageWithPressAndSwipe()
        compose.onNodeWithTag("page").performTouchInput {
            down(Offset(600f, 400f))
            moveTo(Offset(200f, 400f))
            up()
        }
        compose.waitForIdle()
        assertEquals(listOf("page"), events)
    }

    @Test
    fun aHoldThatGrowsASelectionDoesNotTurnThePage() {
        pageWithPressAndSwipe()
        compose.onNodeWithTag("page").performTouchInput { down(Offset(400f, 400f)) }
        compose.mainClock.advanceTimeBy(300)
        compose.onNodeWithTag("page").performTouchInput {
            moveTo(Offset(200f, 400f))
            up()
        }
        compose.waitForIdle()
        assertEquals(listOf("hold"), events)
    }

    /**
     * The page of the reader: a press that measures itself, and a swipe that turns the page.
     */
    private fun pageWithPressAndSwipe() {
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
                    },
            )
        }
    }
}
