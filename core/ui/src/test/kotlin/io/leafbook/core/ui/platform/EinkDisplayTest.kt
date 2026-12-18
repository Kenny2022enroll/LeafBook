package io.leafbook.core.ui.platform

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Telling an ink panel from an ordinary screen.
 *
 * Getting this wrong is not a small mistake: on a panel that is treated as an ordinary screen,
 * the old words stay on the wall next to the new ones.
 */
class EinkDisplayTest {
    @Test
    fun `an ordinary phone is not an ink panel`() {
        assertFalse(EinkDisplay.detect("pixel", "google", "Google", "Pixel 8", null))
    }

    @Test
    fun `the names ink devices carry are recognised`() {
        assertTrue(EinkDisplay.detect("boox_leaf", "BOOX", "Boyue", "BOOX Leaf 2", null))
        assertTrue(EinkDisplay.detect("kobo_clara", "Kobo", "NetAdvance", "Kobo Clara", null))
        assertTrue(EinkDisplay.detect("remarkable2", "remarkable", "Remarkable", "Remarkable 2", null))
        assertTrue(EinkDisplay.detect("onyx", "Onyx", "Onyx Boox", "Note 3", null))
    }

    @Test
    fun `the system property settles it when the name does not`() {
        assertTrue(EinkDisplay.detect("mystery", "brand", "company", "model", "1"))
        assertTrue(EinkDisplay.detect("mystery", "brand", "company", "model", "true"))
    }

    @Test
    fun `a device that says nothing is not an ink panel`() {
        assertFalse(EinkDisplay.detect("mystery", "brand", "company", "model", null))
    }

    @Test
    fun `a device that says no is not an ink panel`() {
        assertFalse(EinkDisplay.detect("mystery", "brand", "company", "model", "0"))
    }

    @Test
    fun `the name is looked for wherever it stands`() {
        assertTrue(EinkDisplay.detect("", "", "", "Hanvon N10", null))
        assertTrue(EinkDisplay.detect("", "", "", "Bigpanda", null))
    }
}
