package io.leafbook.feature.reader.selection

import io.leafbook.core.model.text.SentenceBoundaries

/**
 * Selecting a whole sentence on a long press is what most readers do, and it is what makes a
 * highlight worth keeping: a range that starts and ends mid-clause reads badly in the notes list.
 */
object SentenceSelection {
    /** Sentence stays modest, so the popup above it never covers the page. */
    const val MAX_LENGTH = SentenceBoundaries.MAX_LENGTH

    fun around(text: String, offset: Int): IntRange = SentenceBoundaries.around(text, offset)
}
