package io.leafbook.core.model

import io.leafbook.core.model.text.SentenceBoundaries
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SentenceBoundariesTest {
    @Test
    fun textIsSplitIntoSentencesThatCoverIt() {
        val text = "第一句。第二句！Third one? Fourth"
        val pieces = SentenceBoundaries.split(text).map { text.substring(it.first, it.last + 1) }

        assertEquals(listOf("第一句。", "第二句！", "Third one?", "Fourth"), pieces)
        // Only whitespace falls between the sentences, so every other character is spoken once.
        assertEquals(text.filterNot { it.isWhitespace() }, pieces.joinToString("").filterNot { it.isWhitespace() })
    }

    @Test
    fun whitespaceBetweenSentencesIsNotMadeIntoSentences() {
        val text = "一。\n\n  二。  \n"
        val pieces = SentenceBoundaries.split(text).map { text.substring(it.first, it.last + 1) }

        assertEquals(listOf("一。", "二。"), pieces)
    }

    @Test
    fun emptyAndBlankTextHaveNoSentences() {
        assertTrue(SentenceBoundaries.split("").isEmpty())
        assertTrue(SentenceBoundaries.split("   \n\t ").isEmpty())
    }

    @Test
    fun aDecimalPointDoesNotEndASentence() {
        val text = "He grew 3.5 centimetres. Then he stopped."
        val pieces = SentenceBoundaries.split(text).map { text.substring(it.first, it.last + 1) }

        assertEquals(listOf("He grew 3.5 centimetres.", "Then he stopped."), pieces)
    }

    @Test
    fun theSentenceAroundAnOffsetIsTheSentenceItBelongsTo() {
        val text = "开头一句。中间这一句很长，有逗号。结尾。"
        val range = SentenceBoundaries.around(text, 6)

        assertEquals("中间这一句很长，有逗号。", text.substring(range.first, range.last + 1))
    }
}
