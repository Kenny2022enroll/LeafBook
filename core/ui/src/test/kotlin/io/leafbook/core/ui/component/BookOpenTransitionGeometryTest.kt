package io.leafbook.core.ui.component

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The shape of the cover at one point of the turn: a bent sheet hinged at the spine.
 *
 * A flat board turning about its spine would turn every part of it by the same angle and show a
 * single `cos` projection. A real cover curls: the outer edge leads the turn and the side near
 * the spine lags, so the sheet bends across its width — that bend is what these numbers describe.
 */
class BookOpenTransitionGeometryTest {

    @Test
    fun aShutCoverIsFlat() {
        assertEquals(0f, sheetAngle(turn = 0f, s = 0f))
        assertEquals(0f, sheetAngle(turn = 0f, s = 1f))
        assertEquals(1f, visibleAlpha(0f))
        // Lying flat, the whole sheet is visible.
        assertEquals(1000f, fanOf(1000f, 0f).projectedWidth, 0.5f)
    }

    @Test
    fun theOuterEdgeLeadsAndTheSpineLags() {
        val turn = 0.5f
        val spine = sheetAngle(turn, s = 0f)
        val middle = sheetAngle(turn, s = 0.5f)
        val edge = sheetAngle(turn, s = 1f)
        assertTrue(spine < middle, "the spine side leads the free edge: $spine vs $edge")
        assertTrue(middle < edge, "the bend is not monotonic: $middle vs $edge")
        assertTrue(edge - spine > 10f, "the sheet does not bend at all: $spine vs $edge")
    }

    @Test
    fun theSheetIsNoWiderThanWhenFlatButWiderThanARigidBoard() {
        val width = 1000f
        val turn = 0.5f
        val bent = fanOf(width, turn).projectedWidth
        // A rigid board turned by the free edge's angle would project to width * cos(angle).
        val rigid = width * kotlin.math.cos(Math.toRadians(sheetAngle(turn, 1f).toDouble())).toFloat()
        assertTrue(bent < width - 1f, "the bent sheet is wider than when flat")
        assertTrue(bent > rigid, "the bent sheet is narrower than a rigid board")
    }

    @Test
    fun theCoverFadesAwayOnlyAfterItHasFoldedPastEdgeOn() {
        assertEquals(1f, visibleAlpha(0.5f))
        assertTrue(visibleAlpha(1f) == 0f)
        assertTrue(visibleAlpha(0.93f) in 0f..1f)
        // Once fully turned past the page, nothing of the cover is projected onto it.
        assertEquals(0f, fanOf(1000f, 1f).shadowStrength)
    }

    /**
     * The transform that carries the cover - and the page under it - from the shelf to the
     * screen.
     *
     * The two are given the same transform, so the page is exactly where the cover is at every
     * point of the move: the cover turns open over the page it uncovers.
     */
    @Test
    fun thePageIsCarriedByTheCoverItsOwnTransform() {
        val shelf = Rect(120f, 400f, 300f, 700f)
        val screen = Size(1080f, 1920f)

        // On the shelf the layer sits exactly on the cover's rectangle.
        val closed = growthAt(shelf, screen, 0f)
        assertEquals(shelf.width / screen.width, closed.scaleX, 0.001f)
        assertEquals(shelf.height / screen.height, closed.scaleY, 0.001f)
        assertEquals(shelf.center.x - screen.width / 2f, closed.translationX, 0.001f)
        assertEquals(shelf.center.y - screen.height / 2f, closed.translationY, 0.001f)

        // Open, the layer fills the screen.
        val open = growthAt(shelf, screen, 1f)
        assertEquals(1f, open.scaleX, 0.001f)
        assertEquals(1f, open.scaleY, 0.001f)
        assertEquals(0f, open.translationX, 0.001f)
        assertEquals(0f, open.translationY, 0.001f)

        // Halfway, the layer is on its way and not on either end.
        val half = growthAt(shelf, screen, 0.5f)
        assertTrue(half.scaleX > closed.scaleX && half.scaleX < open.scaleX)
        assertTrue(half.scaleY > closed.scaleY && half.scaleY < open.scaleY)
    }
}
