package io.leafbook.feature.bookshelf

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

/**
 * Where a book that is carried would be put down.
 *
 * The books stand in rows on a plank; the finger chooses the row and the book in it, and which
 * side of that book the finger is on says whether the carried book goes before it or after it.
 */
class ShelfDragTest {
    /** Three books on one row, each forty wide, standing on the plank at y = 200. */
    private fun slot(id: Long, left: Float) = ShelfSlot(id, Rect(left, 100f, left + 40f, 200f))

    private val slots = listOf(slot(1, 0f), slot(2, 42f), slot(3, 84f))

    private val onShelf = listOf(1L, 2L, 3L)

    @Test
    fun theBookNearestTheFingerIsTheOneItWouldTakeThePlaceOf() {
        val drop = ShelfDrag.drop(Offset(60f, 150f), slots, onShelf)

        assertEquals(2L, drop.slot?.id)
    }

    @Test
    fun theSideOfTheBookTheFingerIsOnSaysWhetherItGoesBeforeOrAfter() {
        // The left half of the second book: the carried book goes before it.
        assertEquals(1, ShelfDrag.drop(Offset(45f, 150f), slots, onShelf).index)
        // The right half of it: the carried book goes after it.
        assertEquals(2, ShelfDrag.drop(Offset(75f, 150f), slots, onShelf).index)
    }

    @Test
    fun theCarriedBookIsNotOneOfTheBooksItWouldTakeThePlaceOf() {
        // The second book is the one that is being carried, so it is not on the shelf.
        val drop = ShelfDrag.drop(Offset(60f, 150f), slots, listOf(1L, 3L))

        assertEquals(1L, drop.slot?.id)
        assertEquals(1, drop.index)
    }

    @Test
    fun aFingerThatIsNowherePutsTheBookAtTheEnd() {
        val drop = ShelfDrag.drop(Offset(600f, 900f), slots, onShelf)

        assertEquals(3, drop.index)
    }

    @Test
    fun aShelfWithNothingOnItTakesTheBookBackToTheStart() {
        val drop = ShelfDrag.drop(Offset(60f, 150f), slots, emptyList())

        assertEquals(0, drop.index)
    }

    @Test
    fun theMarkStandsWhereTheBookWouldGo() {
        val drop = ShelfDrag.drop(Offset(45f, 150f), slots, onShelf)
        val mark = ShelfDrag.mark(drop, gapPx = 3f)

        assertNotNull(mark)
        // The mark stands at the left edge of the book the carried one would take the place of.
        assertEquals(39f, mark.left)
        assertEquals(42f, mark.right)
        assertEquals(100f, mark.top)
        assertEquals(200f, mark.bottom)
    }
}
