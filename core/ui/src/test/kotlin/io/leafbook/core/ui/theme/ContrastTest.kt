package io.leafbook.core.ui.theme

import androidx.compose.ui.graphics.Color
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The palette is checked rather than trusted.
 *
 * A reading app is looked at for hours, in daylight and at night, and the writing has to stay
 * readable in every one of its colours. These are the pairs that carry text; if one of them
 * falls below the WCAG AA ratio of 4.5 to 1, the build should not ship.
 */
class ContrastTest {

    private fun assertReadable(first: Color, second: Color, what: String) {
        val ratio = Contrast.ratio(first, second)
        assertTrue(ratio >= 4.5f, "$what: contrast is ${"%.2f".format(ratio)} to 1, below 4.5")
    }

    @Test
    fun daylightWritingIsReadable() {
        val c = LeafBookLightColors
        assertReadable(c.ink, c.paper, "ink on paper")
        assertReadable(c.inkMuted, c.paper, "muted ink on paper")
        assertReadable(c.inkFaint, c.paper, "faint ink on paper")
        assertReadable(c.ink, c.leaf, "ink on a leaf")
        assertReadable(c.inkMuted, c.leaf, "muted ink on a leaf")
        assertReadable(c.inkFaint, c.leafHigh, "faint ink on a control")
        assertReadable(c.riverInk, c.river, "writing on the accent")
        assertReadable(c.riverInkSoft, c.riverSoft, "writing on the quiet accent")
        assertReadable(c.emberInk, c.ember, "writing on the warning colour")
    }

    @Test
    fun nightWritingIsReadable() {
        val c = LeafBookDarkColors
        assertReadable(c.ink, c.paper, "ink on paper")
        assertReadable(c.inkMuted, c.paper, "muted ink on paper")
        assertReadable(c.inkFaint, c.paper, "faint ink on paper")
        assertReadable(c.ink, c.leaf, "ink on a leaf")
        assertReadable(c.inkMuted, c.leaf, "muted ink on a leaf")
        assertReadable(c.inkFaint, c.leafHigh, "faint ink on a control")
        assertReadable(c.riverInk, c.river, "writing on the accent")
        assertReadable(c.riverInkSoft, c.riverSoft, "writing on the quiet accent")
        assertReadable(c.emberInk, c.ember, "writing on the warning colour")
    }

    @Test
    fun aCardIsAlwaysAStepAwayFromTheDesk() {
        // The card must be visible against the background it lies on, in both hours.
        assertTrue(Contrast.ratio(LeafBookLightColors.leaf, LeafBookLightColors.paper) > 1.02f)
        assertTrue(Contrast.ratio(LeafBookDarkColors.leaf, LeafBookDarkColors.paper) > 1.02f)
    }

    @Test
    fun everySeasonIsReadableInBothLights() {
        // The seasons are fitted, not trusted: a colour chosen for its character is kept only
        // if the writing on it can still be read.
        for (season in Season.entries) {
            for (dark in listOf(false, true)) {
                val base = if (dark) LeafBookDarkColors else LeafBookLightColors
                val c = base.withSeason(season, dark)
                val hour = "${season.name.lowercase()} ${if (dark) "night" else "day"}"
                assertReadable(c.riverInk, c.river, "writing on the accent, $hour")
                assertReadable(c.riverInkSoft, c.riverSoft, "writing on the quiet accent, $hour")
                assertTrue(Contrast.ratio(c.river, c.paper) > 3f, "the accent shows on the paper, $hour")
                // The paper and the ink are not the season's to change.
                assertEquals(base.paper, c.paper, hour)
                assertEquals(base.ink, c.ink, hour)
            }
        }
    }

    @Test
    fun oneSeasonDoesNotWearAnotherSeasonsColour() {
        val day = Season.entries.map { LeafBookLightColors.withSeason(it, dark = false).river }
        val night = Season.entries.map { LeafBookDarkColors.withSeason(it, dark = true).river }
        assertEquals(Season.entries.size, day.toSet().size, "each season has an accent of its own by day")
        assertEquals(Season.entries.size, night.toSet().size, "each season has an accent of its own by night")
    }
}
