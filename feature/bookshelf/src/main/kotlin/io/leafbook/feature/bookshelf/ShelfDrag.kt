package io.leafbook.feature.bookshelf

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import kotlin.math.abs

/** A book that is standing on the shelf, and where it stands on the screen. */
data class ShelfSlot(val id: Long, val rect: Rect)

/** The place a book that is being carried would be put down. */
data class ShelfDrop(
    /** The place in the shelf, without the carried book, where the book would be put down. */
    val index: Int,
    /** The book the carried one would take the place of, when there is one on the screen. */
    val slot: ShelfSlot?,
    /** Whether the carried book would go before that book rather than after it. */
    val before: Boolean,
)

/**
 * Where a book that is being carried would be put down.
 *
 * The finger chooses the place. The books stand in rows on a plank, so the row the finger is
 * over is the row whose foot is nearest the finger, and the book the finger is nearest to in
 * that row is the book the carried one would take the place of. Which side of that book the
 * finger is on says whether the carried book goes before it or after it.
 */
object ShelfDrag {
    /**
     * The place in [others] where the book would be put down.
     *
     * [others] is the shelf as it stands without the book that is being carried, and [slots] the
     * books that are on the screen right now.
     */
    fun drop(finger: Offset, slots: List<ShelfSlot>, others: List<Long>): ShelfDrop {
        if (others.isEmpty()) return ShelfDrop(index = 0, slot = null, before = true)
        val candidates = slots.filter { it.id in others }
        if (candidates.isEmpty()) return ShelfDrop(index = others.size, slot = null, before = true)
        // The row the finger is over: the books of a row all stand on the same plank.
        val row = candidates.minBy { abs(it.rect.bottom - finger.y) }
        val foot = row.rect.bottom
        val inRow = candidates.filter { abs(it.rect.bottom - foot) <= ROW_TOLERANCE_PX }
        val target = inRow.minBy { gap(finger.x, it.rect.left, it.rect.right) }
        val index = others.indexOf(target.id)
        if (index < 0) return ShelfDrop(index = others.size, slot = null, before = true)
        val before = finger.x < target.rect.center.x
        return ShelfDrop(
            index = if (before) index else index + 1,
            slot = target,
            before = before,
        )
    }

    /**
     * Where the mark that shows the place is drawn.
     *
     * The mark is a thin line standing where the book would go: at the edge of the book it would
     * take the place of, on the side the book would stand.
     */
    fun mark(drop: ShelfDrop, gapPx: Float): Rect? {
        val slot = drop.slot ?: return null
        val rect = slot.rect
        return if (drop.before) {
            Rect(rect.left - gapPx, rect.top, rect.left, rect.bottom)
        } else {
            Rect(rect.right, rect.top, rect.right + gapPx, rect.bottom)
        }
    }

    /** How far apart the feet of two books of the same row may be and still be one row. */
    private const val ROW_TOLERANCE_PX = 2f

    /** How far the finger is from a book, sideways; zero when it is over the book. */
    private fun gap(x: Float, left: Float, right: Float): Float = when {
        x < left -> left - x
        x > right -> x - right
        else -> 0f
    }
}
