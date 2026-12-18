package io.leafbook.core.data

import io.leafbook.core.network.ChatMessage
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class AiPromptsTest {
    @Test
    fun aSummaryCarriesThePassageAndSpeaksTheReaderSLanguage() {
        val chinese = AiPrompts.summarize("他走进雨里。", chinese = true)
        assertEquals(ChatMessage.SYSTEM, chinese.first().role)
        assertTrue(chinese.first().content.contains("总结"))
        assertEquals("他走进雨里。", chinese.last().content)

        val english = AiPrompts.summarize("He walked into the rain.", chinese = false)
        assertTrue(english.first().content.contains("Summarise"))
    }

    @Test
    fun anExplanationIsAskedForWithCare() {
        val messages = AiPrompts.explain("庄生晓梦迷蝴蝶", chinese = true)

        assertTrue(messages.first().content.contains("不确定"))
        assertEquals("庄生晓梦迷蝴蝶", messages.last().content)
    }

    @Test
    fun aTranslationNamesItsTargetAndAsksForNothingElse() {
        val messages = AiPrompts.translate("The river is wide.", "Simplified Chinese")

        assertTrue(messages.first().content.contains("Simplified Chinese"))
        assertTrue(messages.first().content.contains("only the translation"))
        assertEquals("The river is wide.", messages.last().content)
    }

    @Test
    fun aDiscussionKeepsThePassageAndTheQuestionApart() {
        val messages = AiPrompts.discuss("原文一段。", "这句话是什么意思？", chinese = true)

        assertEquals(3, messages.size)
        assertTrue(messages[1].content.contains("原文一段。"))
        assertEquals("这句话是什么意思？", messages[2].content)
    }
}
