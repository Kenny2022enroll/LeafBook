package io.leafbook.feature.reader.text

import io.leafbook.feature.reader.TapZone
import io.leafbook.feature.reader.tapZone
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Where a tap on the page lands, and what it means.
 *
 * The edges of the page turn it forward; the middle of the page is the page itself, where a tap
 * brings the bars back. A tap that falls exactly on the line between the two belongs to the
 * middle: the words must not turn the page by accident.
 */
class TapZoneTest {

    @Test
    fun theEdgesOfThePageTurnIt() {
        val width = 1000f
        assertEquals(TapZone.EDGE, tapZone(10f, width))
        assertEquals(TapZone.EDGE, tapZone(249f, width))
        assertEquals(TapZone.EDGE, tapZone(751f, width))
        assertEquals(TapZone.EDGE, tapZone(990f, width))
    }

    @Test
    fun theMiddleOfThePageIsThePageItself() {
        val width = 1000f
        assertEquals(TapZone.MIDDLE, tapZone(250f, width))
        assertEquals(TapZone.MIDDLE, tapZone(500f, width))
        assertEquals(TapZone.MIDDLE, tapZone(750f, width))
    }

    @Test
    fun aPageWithNoWidthHasNoEdges() {
        assertEquals(TapZone.MIDDLE, tapZone(10f, 0f))
    }
}
