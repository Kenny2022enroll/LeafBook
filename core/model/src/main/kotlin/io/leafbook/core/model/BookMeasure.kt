package io.leafbook.core.model

import kotlin.math.max

/**
 * How far into a book a position is, counted in characters. Feeds the progress bar, the reading
 * statistics and the sync format, none of which may depend on page numbers.
 *
 * The exact length is known only for chapters that have been loaded – and, for some formats, as
 * a book-wide total. Every other chapter is estimated from the size of its source file. An
 * estimate stays the same until its chapter is loaded, so the percentage shown does not wander
 * while the user reads on.
 */
class BookMeasure(chapterSizes: List<Long>, totalChars: Long = 0L, private val pageMeasured: Boolean = false) {
    private val sizes: LongArray = chapterSizes.toLongArray()
    private val weights = DoubleArray(sizes.size)
    private val starts = DoubleArray(sizes.size + 1)
    private val exact = BooleanArray(sizes.size)

    /** Characters not yet accounted for by exact chapters; `0` when the book has no exact total. */
    private var budget = max(0L, totalChars)
    private var estimatedSize = sizes.sum()

    init {
        refreshEstimates()
        refreshStarts()
    }

    val chapterCount: Int get() = sizes.size

    /** Characters in the whole book: exact where known, estimated elsewhere. */
    val totalChars: Double get() = starts[sizes.size]

    /** True while some chapter is still estimated. */
    val isEstimated: Boolean get() = exact.any { !it }

    /** Replaces the estimate of [chapterIndex] with its real [charCount]. */
    @Synchronized
    fun learn(chapterIndex: Int, charCount: Int) {
        if (chapterIndex !in sizes.indices || exact[chapterIndex]) return
        exact[chapterIndex] = true
        weights[chapterIndex] = max(0, charCount).toDouble()
        estimatedSize -= sizes[chapterIndex]
        if (budget > 0) budget = max(0L, budget - max(0, charCount))
        refreshEstimates()
        refreshStarts()
    }

    /** The real length of a chapter once it has been [learn]ed. */
    @Synchronized
    fun charsIn(chapterIndex: Int): Int? =
        if (chapterIndex in sizes.indices && exact[chapterIndex]) weights[chapterIndex].toInt() else null

    /** Characters from the start of the book to the start of [chapterIndex]. */
    @Synchronized
    fun charsBefore(chapterIndex: Int): Double = starts[chapterIndex.coerceIn(0, sizes.size)]

    /** Characters from the start of the book to [charOffset] inside [chapterIndex]. */
    @Synchronized
    fun position(chapterIndex: Int, charOffset: Int): Double {
        if (sizes.isEmpty()) return 0.0
        val index = chapterIndex.coerceIn(0, sizes.lastIndex)
        val offset = max(0, charOffset)
        return starts[index] + if (exact[index]) offset.toDouble().coerceAtMost(weights[index]) else offset.toDouble()
    }

    /** The share of the book that lies before a position, `0f`..`1f`. */
    fun fraction(chapterIndex: Int, charOffset: Int): Float {
        val total = synchronized(this) { totalChars }
        if (pageMeasured || total <= 0.0) {
            // A comic is measured in pages: its chapters are pages, so its progress is its place
            // in the page list. Text chapters that hold nothing are not progress of any kind.
            if (sizes.isEmpty() || sizes.all { it <= 0L }) return 0f
            val index = chapterIndex.coerceIn(0, sizes.lastIndex)
            return ((index + 1).toFloat() / sizes.size).coerceIn(0f, 1f)
        }
        return (position(chapterIndex, charOffset) / total).toFloat().coerceIn(0f, 1f)
    }

    /** The chapter that lies at [fraction] of the book. Empty chapters are skipped in favour of the next one with text. */
    @Synchronized
    fun chapterAt(fraction: Float): Int {
        if (sizes.isEmpty()) return 0
        if (pageMeasured || totalChars <= 0.0) {
            if (sizes.all { it <= 0L }) return 0
            return (fraction.coerceIn(0f, 1f) * sizes.size).toInt().coerceIn(0, sizes.lastIndex)
        }
        val target = fraction.toDouble().coerceIn(0.0, 1.0) * totalChars

        // Last chapter that starts at or before the target.
        var low = 0
        var high = sizes.lastIndex
        while (low < high) {
            val middle = (low + high + 1) ushr 1
            if (starts[middle] <= target) low = middle else high = middle - 1
        }
        while (low < sizes.lastIndex && weights[low] <= 0.0) low++
        return low
    }

    private fun refreshEstimates() {
        val unknown = sizes.indices.filter { !exact[it] }
        if (unknown.isEmpty()) return
        if (budget > 0 && estimatedSize <= 0) {
            // Nothing is known about the chapters but the book's total: share it out evenly, so
            // that a percentage at least moves in the right direction while the book is read.
            val each = budget.toDouble() / unknown.size
            unknown.forEach { weights[it] = each }
            return
        }
        val scale = if (budget > 0) budget.toDouble() / estimatedSize else 1.0
        for (index in unknown) weights[index] = sizes[index] * scale
    }

    private fun refreshStarts() {
        var running = 0.0
        for (index in sizes.indices) {
            starts[index] = running
            running += weights[index]
        }
        starts[sizes.size] = running
    }
}
