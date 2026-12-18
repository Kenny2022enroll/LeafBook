package io.leafbook.core.network

import io.leafbook.core.model.AiConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import java.util.concurrent.TimeUnit

/** One turn of a conversation with the assistant. */
data class ChatMessage(val role: String, val content: String) {
    companion object {
        const val SYSTEM = "system"
        const val USER = "user"
        const val ASSISTANT = "assistant"

        fun system(text: String) = ChatMessage(SYSTEM, text)
        fun user(text: String) = ChatMessage(USER, text)
        fun assistant(text: String) = ChatMessage(ASSISTANT, text)
    }
}

/** A refused or failed AI request. [retryable] marks the failures that trying again may cure. */
class AiException(
    val status: Int?,
    message: String,
    val retryable: Boolean = false,
    cause: Throwable? = null,
) : IOException(message, cause) {
    val isUnauthorized: Boolean get() = status == 401 || status == 403
    val isRateLimited: Boolean get() = status == 429
}

/**
 * A client for any endpoint that speaks the OpenAI chat completions API.
 *
 * LeafBook has no AI service of its own: the user brings an address, a key and a model name (an
 * OpenAI key, a local llama.cpp or Ollama server, a proxy). Nothing is sent anywhere until the
 * user asks for it from inside a book.
 */
class AiClient(private val client: OkHttpClient = LeafBookHttp.client()) {
    private val json = Json { ignoreUnknownKeys = true }

    /** Reads longer than this from a model still thinking are treated as a timeout. */
    private val patient: OkHttpClient by lazy {
        client.newBuilder().readTimeout(3, TimeUnit.MINUTES).build()
    }

    /** The answer to [messages] as one piece of text. */
    suspend fun complete(
        config: AiConfig,
        messages: List<ChatMessage>,
        temperature: Double? = null,
        maxTokens: Int? = null,
    ): String = withContext(Dispatchers.IO) {
        val request = request(config, stream = false, messages = messages, temperature = temperature, maxTokens = maxTokens)
        patient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw failure(response)
            val body = response.body?.string().orEmpty()
            extractAnswer(body)
        }
    }

    /**
     * The answer as it is being written, one piece at a time. Collecting this shows the first
     * words seconds after asking, which is what makes a summary usable.
     */
    fun stream(
        config: AiConfig,
        messages: List<ChatMessage>,
        temperature: Double? = null,
        maxTokens: Int? = null,
    ): Flow<String> = flow {
        val request = request(config, stream = true, messages = messages, temperature = temperature, maxTokens = maxTokens)
        patient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw failure(response)
            val source = response.body?.source() ?: throw AiException(response.code, "The assistant sent nothing")
            while (true) {
                val line = source.readUtf8Line() ?: break
                if (!line.startsWith("data:")) continue
                val payload = line.removePrefix("data:").trim()
                if (payload.isEmpty()) continue
                if (payload == DONE) break
                textPiece(payload)?.let { piece -> if (piece.isNotEmpty()) emit(piece) }
            }
        }
    }.flowOn(Dispatchers.IO)

    /** Model names the endpoint offers, for the settings screen. Empty when the endpoint does not list them. */
    suspend fun listModels(config: AiConfig): List<String> = withContext(Dispatchers.IO) {
        val url = endpoint(config, "models")
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", LeafBookHttp.USER_AGENT)
            .apply { authorization(config) }
            .get()
            .build()
        patient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw failure(response)
            val body = response.body?.string().orEmpty()
            val data = runCatching { json.parseToJsonElement(body).jsonObject["data"] as? JsonArray }.getOrNull() ?: return@use emptyList()
            data.mapNotNull { it.elementString("id") }
        }
    }

    private fun request(
        config: AiConfig,
        stream: Boolean,
        messages: List<ChatMessage>,
        temperature: Double?,
        maxTokens: Int?,
    ): Request {
        if (config.baseUrl.isBlank()) throw AiException(null, "The assistant address is not set")
        if (config.model.isBlank()) throw AiException(null, "The model name is not set")

        val body = buildJsonObject {
            put("model", config.model)
            putJsonArray("messages") {
                messages.forEach { message ->
                    add(
                        buildJsonObject {
                            put("role", message.role)
                            put("content", message.content)
                        },
                    )
                }
            }
            if (stream) put("stream", true)
            if (temperature != null) put("temperature", temperature)
            if (maxTokens != null) put("max_tokens", maxTokens)
        }
        return Request.Builder()
            .url(endpoint(config, "chat/completions"))
            .header("User-Agent", LeafBookHttp.USER_AGENT)
            .header("Accept", if (stream) "text/event-stream" else "application/json")
            .apply { authorization(config) }
            .post(json.encodeToString(JsonObject.serializer(), body).toRequestBody(JSON_MEDIA_TYPE))
            .build()
    }

    private fun Request.Builder.authorization(config: AiConfig): Request.Builder =
        // A local server needs no key; sending an empty one would look like a mistake to some proxies.
        if (config.apiKey.isBlank()) this else header("Authorization", "Bearer ${config.apiKey}")

    private fun endpoint(config: AiConfig, path: String) =
        "${config.baseUrl.trim().trimEnd('/')}/$path".toHttpUrlOrNull()
            ?: throw AiException(null, "The assistant address is not a valid URL")

    private fun extractAnswer(body: String): String {
        val root = try {
            json.parseToJsonElement(body)
        } catch (e: Exception) {
            throw AiException(null, "The assistant sent an unreadable answer", cause = e)
        }
        // A proxy that answers with a login page and status 200 lands here as well.
        val answer = root as? JsonObject ?: throw AiException(null, "The assistant sent an unreadable answer")
        val choices = answer["choices"] as? JsonArray ?: throw AiException(null, "The assistant sent an unreadable answer")
        val first = choices.firstOrNull() as? JsonObject
        val message = first?.get("message") as? JsonObject
        val content = message?.get("content")
        val text = when (content) {
            is JsonPrimitive -> content.contentOrEmpty()
            is JsonArray -> content.mapNotNull { it.elementString("text") ?: (it as? JsonPrimitive)?.contentOrEmpty() }.joinToString("")
            else -> ""
        }
        if (text.isEmpty()) throw AiException(null, "The assistant answered with nothing")
        return text
    }

    private fun textPiece(payload: String): String? {
        val root = runCatching { json.parseToJsonElement(payload) }.getOrNull() as? JsonObject ?: return null
        (root["error"] as? JsonObject)?.let { error ->
            throw AiException(null, error.elementString("message") ?: "The assistant reported an error", retryable = true)
        }
        val choices = root["choices"] as? JsonArray ?: return null
        val delta = (choices.firstOrNull() as? JsonObject)?.get("delta") as? JsonObject ?: return null
        return (delta["content"] as? JsonPrimitive)?.contentOrEmpty()
    }

    private fun failure(response: Response): AiException {
        val body = runCatching { response.body?.string().orEmpty() }.getOrDefault("")
        val reported = runCatching {
            ((json.parseToJsonElement(body) as? JsonObject)?.get("error") as? JsonObject)?.elementString("message")
        }.getOrNull()
        val status = response.code
        val message = when {
            status == 401 || status == 403 -> "The assistant refused the key"
            status == 429 -> "The assistant is busy; try again in a moment"
            status >= 500 -> "The assistant failed (status $status)"
            reported != null -> "The assistant refused the request: $reported"
            else -> "The assistant refused the request (status $status)"
        }
        return AiException(status, message, retryable = status == 429 || status >= 500)
    }

    private fun JsonElement.elementString(key: String): String? =
        (this as? JsonObject)?.get(key)?.let { it as? JsonPrimitive }?.contentOrEmpty()?.takeIf { it.isNotEmpty() }

    private fun JsonPrimitive.contentOrEmpty(): String = if (isString) content else ""

    private companion object {
        const val DONE = "[DONE]"
        val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
    }
}
