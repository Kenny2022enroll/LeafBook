package io.leafbook.feature.reader.selection

import kotlin.test.Test
import kotlin.test.assertEquals

class SentenceSelectionTest {
    @Test
    fun aChineseSentenceEndsAtItsFullStop() {
        val text = "第一句。第二句，有逗号！第三句"
        assertEquals(0 until 4, SentenceSelection.around(text, 1))
        assertEquals(4 until 12, SentenceSelection.around(text, 6))
        assertEquals(12 until 15, SentenceSelection.around(text, 12))
    }

    @Test
    fun quotesAndBracketsStayWithTheirSentence() {
        val text = "他说：“走吧。”她没有回答。"
        val first = SentenceSelection.around(text, 3)
        assertEquals("他说：“走吧。”", text.substring(first.first, first.last + 1))
        val second = SentenceSelection.around(text, 10)
        assertEquals("她没有回答。", text.substring(second.first, second.last + 1))
    }

    @Test
    fun anEnglishSentenceEndsAtAPeriodOrQuestionMark() {
        val text = "One thing happened. Then another? And it ended."
        assertEquals("One thing happened.", text.substring(SentenceSelection.around(text, 5).first, SentenceSelection.around(text, 5).last + 1))
        assertEquals("Then another?", text.substring(SentenceSelection.around(text, 25).first, SentenceSelection.around(text, 25).last + 1))
    }

    @Test
    fun aLineBreakEndsASentenceWithoutPunctuation() {
        val text = "没有标点的一行\n下一行"
        assertEquals("没有标点的一行", text.substring(SentenceSelection.around(text, 2).first, SentenceSelection.around(text, 2).last + 1))
        val second = SentenceSelection.around(text, 9)
        assertEquals("下一行", text.substring(second.first, second.last + 1))
    }

    @Test
    fun offsetsAreClampedAndEmptyTextIsEmpty() {
        assertEquals(0 until 0, SentenceSelection.around("", 4))
        val text = "短句。"
        assertEquals(0 until 3, SentenceSelection.around(text, -5))
        assertEquals(0 until 3, SentenceSelection.around(text, 99))
    }

    @Test
    fun aVeryLongSentenceIsCutAroundTheCaret() {
        val text = "a".repeat(2000)
        val range = SentenceSelection.around(text, 1000)

        assertEquals(SentenceSelection.MAX_LENGTH, range.count())
        assertEquals(true, 1000 in range)
    }

    @Test
    fun leadingWhitespaceIsNotSelected() {
        val text = "上一句。\n\n  下一句开始。"
        val range = SentenceSelection.around(text, 9)
        assertEquals("下一句开始。", text.substring(range.first, range.last + 1))
    }
}
