package io.leafbook.core.data

import io.leafbook.core.common.AppResult
import io.leafbook.core.common.appResult
import io.leafbook.core.datastore.SettingsStore
import io.leafbook.core.model.AiConfig
import io.leafbook.core.network.AiClient
import io.leafbook.core.network.AiException
import io.leafbook.core.network.ChatMessage
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow

/**
 * The prompts LeafBook sends, kept apart from the client so that they can be read, changed and
 * tested without a network in sight.
 *
 * Every prompt says what to do with the passage the reader selected, and nothing more: the
 * assistant is a helper inside a book, not the author of it.
 */
object AiPrompts {
    fun summarize(text: String, chinese: Boolean): List<ChatMessage> {
        val system = if (chinese) {
            "你是一位耐心的读书助手。用简洁的中文总结读者选中的段落，保留人物、地点和关键情节，不要编造原文没有的内容。"
        } else {
            "You are a patient reading companion. Summarise the passage the reader selected in a few sentences, keeping names, places and what actually happens, and invent nothing."
        }
        return listOf(ChatMessage.system(system), ChatMessage.user(text))
    }

    fun explain(text: String, chinese: Boolean): List<ChatMessage> {
        val system = if (chinese) {
            "你是一位博学的语文老师。解释读者选中的句子或词语：可能的含义、典故或背景，以及它在上下文里的作用。若不确定就说明不确定。"
        } else {
            "You are a well-read teacher. Explain the sentence or term the reader selected: its meaning, any allusion or background, and what it does in context. Say when you are unsure."
        }
        return listOf(ChatMessage.system(system), ChatMessage.user(text))
    }

    fun translate(text: String, targetLanguage: String): List<ChatMessage> {
        val system = "You are a careful literary translator. Translate the passage into $targetLanguage. " +
            "Keep the tone, the paragraph breaks and names as they read in the target language. Output only the translation."
        return listOf(ChatMessage.system(system), ChatMessage.user(text))
    }

    fun discuss(text: String, question: String, chinese: Boolean): List<ChatMessage> {
        val context = if (chinese) {
            "读者正在读下面这段文字。请结合原文回答问题，不要脱离原文发挥；原文没有提到的，就直说原文没有。"
        } else {
            "The reader is reading the passage below. Answer the question from the passage; when the passage does not say, say so."
        }
        return listOf(ChatMessage.system(context), ChatMessage.user("原文：\n$text"), ChatMessage.user(question))
    }
}

/**
 * The assistant the reader can ask from inside a book.
 *
 * The endpoint belongs to the user (an OpenAI key, a local model, a proxy) and is configured in
 * the settings; LeafBook has no AI service of its own and sends nothing anywhere until the reader
 * asks for it.
 */
class AiRepository(
    private val settings: SettingsStore,
    private val client: AiClient = AiClient(),
) {
    suspend fun config(): AiConfig = settings.aiConfig.first()

    /** Lists the models the endpoint offers; a working call is the only honest connection test. */
    suspend fun test(config: AiConfig): AppResult<List<String>> = appResult { client.listModels(config) }

    suspend fun ask(messages: List<ChatMessage>, temperature: Double? = null): AppResult<String> = appResult {
        val config = config()
        if (!config.isConfigured) throw AiException(null, "先在设置里填写 AI 地址和模型")
        client.complete(config, messages, temperature)
    }

    /** The answer as it is written, so that the first words appear while the rest is still coming. */
    fun askStream(messages: List<ChatMessage>, temperature: Double? = null): Flow<String> = flow {
        val config = settings.aiConfig.first()
        if (!config.isConfigured) throw AiException(null, "先在设置里填写 AI 地址和模型")
        emitAll(client.stream(config, messages, temperature))
    }
}
