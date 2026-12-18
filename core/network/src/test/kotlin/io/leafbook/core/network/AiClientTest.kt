package io.leafbook.core.network

import io.leafbook.core.model.AiConfig
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import java.util.concurrent.TimeUnit
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AiClientTest {
    private val server = MockWebServer()
    private val client = AiClient(OkHttpClient.Builder().readTimeout(5, TimeUnit.SECONDS).build())
    private val json = Json { ignoreUnknownKeys = true }

    @BeforeTest
    fun setUp() {
        server.start()
    }

    @AfterTest
    fun tearDown() {
        server.shutdown()
    }

    private fun config(path: String = "/v1", key: String = "key-1") =
        AiConfig(baseUrl = server.url(path).toString(), apiKey = key, model = "a-model")

    private fun answer(text: String): MockResponse = MockResponse().setResponseCode(200)
        .setBody("""{"id":"x","choices":[{"index":0,"message":{"role":"assistant","content":${kotlinx.serialization.json.JsonPrimitive(text)}}}]}""")

    @Test
    fun anAnswerIsReadOutOfTheReply() = runBlocking {
        server.enqueue(answer("这本书讲的是文明与生存。"))

        val text = client.complete(config(), listOf(ChatMessage.system("总结"), ChatMessage.user("正文")))

        assertEquals("这本书讲的是文明与生存。", text)
        val request = server.takeRequest()
        assertEquals("POST", request.method)
        assertEquals("/v1/chat/completions", request.path)
        assertEquals("Bearer key-1", request.getHeader("Authorization"))
        val body = json.parseToJsonElement(request.body.readUtf8()).jsonObject
        assertEquals("a-model", body["model"]!!.jsonPrimitive.content)
        assertEquals(2, body["messages"]!!.toString().let { Regex("\"role\"").findAll(it).count() })
        assertNull(body["stream"], "a plain request does not ask for a stream")
    }

    @Test
    fun aTrailingSlashInTheAddressMakesNoDoubleSlash() = runBlocking {
        server.enqueue(answer("好"))

        client.complete(config("/v1/"), listOf(ChatMessage.user("嗨")))

        assertEquals("/v1/chat/completions", server.takeRequest().path)
    }

    @Test
    fun aServerThatNeedsNoKeyGetsNone() = runBlocking {
        server.enqueue(answer("好"))

        client.complete(config(key = ""), listOf(ChatMessage.user("嗨")))

        assertNull(server.takeRequest().getHeader("Authorization"))
    }

    @Test
    fun anAddressWithoutAModelIsRefusedBeforeAnythingIsSent() {
        val failure = assertFailsWith<AiException> {
            runBlocking { client.complete(config().copy(model = ""), listOf(ChatMessage.user("嗨"))) }
        }

        assertTrue(failure.message!!.contains("model"))
        assertEquals(0, server.requestCount)
    }

    @Test
    fun anAddressThatIsNotAUrlIsRefused() {
        val failure = assertFailsWith<AiException> {
            runBlocking { client.complete(AiConfig(baseUrl = "nope", model = "m"), listOf(ChatMessage.user("嗨"))) }
        }

        assertTrue(failure.message!!.contains("valid URL"))
    }

    @Test
    fun aRefusedKeyIsNamedAsSuch() {
        server.enqueue(MockResponse().setResponseCode(401).setBody("""{"error":{"message":"bad key"}}"""))

        val failure = assertFailsWith<AiException> { runBlocking { client.complete(config(), listOf(ChatMessage.user("嗨"))) } }

        assertTrue(failure.isUnauthorized)
        assertEquals(401, failure.status)
        assertTrue(!failure.retryable)
    }

    @Test
    fun beingBusyIsWorthRetrying() {
        server.enqueue(MockResponse().setResponseCode(429))
        server.enqueue(MockResponse().setResponseCode(503))

        val busy = assertFailsWith<AiException> { runBlocking { client.complete(config(), listOf(ChatMessage.user("嗨"))) } }
        val broken = assertFailsWith<AiException> { runBlocking { client.complete(config(), listOf(ChatMessage.user("嗨"))) } }

        assertTrue(busy.isRateLimited)
        assertTrue(busy.retryable)
        assertTrue(broken.retryable)
    }

    @Test
    fun aReportedReasonIsPassedOn() {
        server.enqueue(MockResponse().setResponseCode(400).setBody("""{"error":{"message":"model not found"}}"""))

        val failure = assertFailsWith<AiException> { runBlocking { client.complete(config(), listOf(ChatMessage.user("嗨"))) } }

        assertEquals(400, failure.status)
        assertTrue(failure.message!!.contains("model not found"))
    }

    @Test
    fun anEmptyAnswerIsAnErrorRatherThanAnEmptySummary() {
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"choices":[{"message":{"content":""}}]}"""))

        val failure = assertFailsWith<AiException> { runBlocking { client.complete(config(), listOf(ChatMessage.user("嗨"))) } }

        assertTrue(failure.message!!.contains("nothing"))
    }

    @Test
    fun aReplyThatIsNotJsonIsReported() {
        server.enqueue(MockResponse().setResponseCode(200).setBody("<html>proxy</html>"))

        val failure = assertFailsWith<AiException> { runBlocking { client.complete(config(), listOf(ChatMessage.user("嗨"))) } }

        assertTrue(failure.message!!.contains("unreadable"), "message was: ${failure.message}")
    }

    @Test
    fun contentSentAsPartsIsJoined() = runBlocking {
        server.enqueue(
            MockResponse().setResponseCode(200)
                .setBody("""{"choices":[{"message":{"content":[{"type":"text","text":"第一"},{"type":"text","text":"第二"}]}}]}"""),
        )

        assertEquals("第一第二", client.complete(config(), listOf(ChatMessage.user("嗨"))))
    }

    @Test
    fun streamingYieldsTheAnswerAsItArrives() = runBlocking {
        server.enqueue(
            MockResponse().setResponseCode(200)
                .setHeader("Content-Type", "text/event-stream")
                .setBody(
                    """
                    : keep-alive

                    data: {"choices":[{"delta":{"content":"文"}}]}

                    data: {"choices":[{"delta":{"content":"明"}}]}

                    data: {"choices":[{"delta":{}}]}

                    data: [DONE]

                    """.trimIndent().replace("\n", "\r\n"),
                ),
        )

        val pieces = client.stream(config(), listOf(ChatMessage.user("嗨"))).toList()

        assertEquals(listOf("文", "明"), pieces)
        val body = json.parseToJsonElement(server.takeRequest().body.readUtf8()).jsonObject
        assertEquals("true", body["stream"].toString())
    }

    @Test
    fun aStreamingFailureMidwayIsToldApartFromAnEmptyOne() {
        server.enqueue(
            MockResponse().setResponseCode(200)
                .setBody("data: {\"error\":{\"message\":\"context too long\"}}\n\ndata: [DONE]\n\n"),
        )

        val failure = assertFailsWith<AiException> { runBlocking { client.stream(config(), listOf(ChatMessage.user("嗨"))).toList() } }

        assertTrue(failure.message!!.contains("context too long"))
    }

    @Test
    fun theModelsAnEndpointOffersAreListed() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"data":[{"id":"a"},{"id":"b"},{"object":"x"}]}"""))

        val models = client.listModels(config())

        assertEquals(listOf("a", "b"), models)
        val request = server.takeRequest()
        assertEquals("GET", request.method)
        assertEquals("/v1/models", request.path)
        assertEquals("Bearer key-1", request.getHeader("Authorization"))
    }
}
