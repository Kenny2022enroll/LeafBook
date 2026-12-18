package io.leafbook.core.ui.gesture

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The rule that tells a tap from a hold.
 *
 * The rule is checked here rather than trusted, because the whole point of writing it in the
 * application is that the device cannot be trusted to answer the same question. A finger that
 * rested must be a hold; a finger that brushed must be a tap; and two taps that follow one
 * another closely must be one gesture.
 */
class PressRuleTest {

    @Test
    fun aFingerThatBrushedIsATap() {
        assertEquals(PressKind.TAP, PressRule.kind(0))
        assertEquals(PressKind.TAP, PressRule.kind(120))
        assertEquals(PressKind.TAP, PressRule.kind(449))
    }

    @Test
    fun aFingerThatRestedIsAHold() {
        assertEquals(PressKind.HOLD, PressRule.kind(450))
        assertEquals(PressKind.HOLD, PressRule.kind(4500))
    }

    @Test
    fun theThresholdIsTheOneTheApplicationPicked() {
        assertEquals(PressKind.TAP, PressRule.kind(599, thresholdMillis = 600))
        assertEquals(PressKind.HOLD, PressRule.kind(600, thresholdMillis = 600))
    }

    @Test
    fun twoTapsCloseInTimeAndPlaceAreOneGesture() {
        assertTrue(PressRule.isDoubleTap(firstAtMillis = 1000, secondAtMillis = 1200, distancePx = 12f, slopPx = 48f))
    }

    @Test
    fun twoTapsTooFarApartInTimeAreTwoGestures() {
        assertFalse(PressRule.isDoubleTap(firstAtMillis = 1000, secondAtMillis = 1400, distancePx = 12f, slopPx = 48f))
    }

    @Test
    fun twoTapsTooFarApartInPlaceAreTwoGestures() {
        assertFalse(PressRule.isDoubleTap(firstAtMillis = 1000, secondAtMillis = 1100, distancePx = 90f, slopPx = 48f))
    }

    @Test
    fun aSecondTapCannotComeBeforeTheFirst() {
        assertFalse(PressRule.isDoubleTap(firstAtMillis = 1000, secondAtMillis = 900, distancePx = 0f, slopPx = 48f))
    }
}
