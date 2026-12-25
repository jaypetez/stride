package org.stride.feature.coach

import java.util.concurrent.TimeUnit
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.stride.core.shared.coach.ChatUsage

/** The streamed Messages API call (RVP) against a fake server. */
class ChatLlmTest {
    private lateinit var server: MockWebServer
    private lateinit var http: OkHttpClient
    private lateinit var client: OkHttpChatLlm
    private val body = JsonObject(mapOf("model" to JsonPrimitive("m")))

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        http = OkHttpClient()
        client = OkHttpChatLlm(http, baseUrl = server.url("/").toString().trimEnd('/'))
    }

    @After
    fun tearDown() = server.close()

    private fun sse(vararg data: String) = server.enqueue(
        MockResponse.Builder().code(200).addHeader("content-type", "text/event-stream")
            .body(data.joinToString("") { "event: x\ndata: $it\n\n" }).build()
    )

    private fun events(key: String = "sk-ant-test") = runBlocking { client.stream(key, body).toList() }

    @Test
    fun putsTextThinkingAndToolInputBackTogether() {
        sse(
            """{"type":"message_start","message":{"usage":{"input_tokens":12,"cache_read_input_tokens":900,"output_tokens":1}}}""",
            """{"type":"content_block_start","index":0,"content_block":{"type":"thinking","thinking":"","signature":""}}""",
            """{"type":"content_block_delta","index":0,"delta":{"type":"signature_delta","signature":"abc"}}""",
            """{"type":"content_block_stop","index":0}""",
            """{"type":"content_block_start","index":1,"content_block":{"type":"text","text":""}}""",
            """{"type":"ping"}""",
            """{"type":"content_block_delta","index":1,"delta":{"type":"text_delta","text":"One "}}""",
            """{"type":"content_block_delta","index":1,"delta":{"type":"text_delta","text":"moment."}}""",
            """{"type":"content_block_start","index":2,"content_block":{"type":"tool_use","id":"t1","name":"get_day","input":{}}}""",
            """{"type":"content_block_delta","index":2,"delta":{"type":"input_json_delta","partial_json":"{\"date\":"}}""",
            """{"type":"content_block_delta","index":2,"delta":{"type":"input_json_delta","partial_json":"\"2026-11-01\"}"}}""",
            """{"type":"message_delta","delta":{"stop_reason":"tool_use"},"usage":{"output_tokens":40}}""",
            """{"type":"message_stop"}"""
        )
        val events = events()
        assertEquals("One moment.", events.filterIsInstance<ChatLlmEvent.Text>().joinToString("") { it.delta })
        val usage = events.filterIsInstance<ChatLlmEvent.Usage>().map { it.usage }.reduce(ChatUsage::plus)
        assertEquals(ChatUsage(inputTokens = 12, outputTokens = 40, cacheReadTokens = 900), usage)
        val done = assertIs<ChatLlmEvent.Completed>(events.last())
        assertEquals("tool_use", done.stopReason)
        assertEquals("""{"type":"thinking","thinking":"","signature":"abc"}""", done.content[0].toString())
        assertEquals("One moment.", done.content[1].text("text"))
        assertEquals("2026-11-01", done.content[2].getValue("input").jsonObject.text("date"))
    }

    @Test
    fun sendsTheKeyOnlyInItsHeader() {
        sse("""{"type":"message_stop"}""")
        events("sk-ant-secret")
        val request = server.takeRequest()
        assertEquals("/v1/messages", request.url.encodedPath)
        assertEquals("sk-ant-secret", request.headers["x-api-key"])
        assertEquals("2023-06-01", request.headers["anthropic-version"])
        assertFalse(request.body!!.utf8().contains("sk-ant"))
    }

    @Test
    fun mapsHttpErrorsAndReadsRetryAfter() {
        fun failed(code: Int, body: String = "{}", retryAfter: String? = null): ChatLlmEvent.Failed {
            val response = MockResponse.Builder().code(code).body(body)
            retryAfter?.let { response.addHeader("retry-after", it) }
            server.enqueue(response.build())
            return assertIs(events().single())
        }
        assertEquals(ChatLlmEvent.Failed(CoachLlmError.RateLimited, 17), failed(429, retryAfter = "17"))
        assertEquals(ChatLlmEvent.Failed(CoachLlmError.RateLimited), failed(429, retryAfter = "soon"))
        assertEquals(CoachLlmError.InvalidKey, failed(401).error)
        assertEquals(CoachLlmError.Overloaded, failed(529).error)
        assertEquals(CoachLlmError.ModelUnavailable, failed(404).error)
        assertIs<CoachLlmError.Failed>(failed(400).error)
        assertEquals(CoachLlmError.InvalidKey, assertIs<ChatLlmEvent.Failed>(events("sk-\u200Bant").single()).error)
    }

    /** A server that takes the request and never answers is slow, not offline. */
    @Test
    fun aServerThatDoesNotAnswerInTimeIsATimeout() {
        val quick = http.newBuilder().readTimeout(200, TimeUnit.MILLISECONDS).build()
        server.enqueue(MockResponse.Builder().headersDelay(5, TimeUnit.SECONDS).body("{}").build())
        val slow = OkHttpChatLlm(quick, baseUrl = server.url("/").toString().trimEnd('/'))
        val events = runBlocking { slow.stream("sk-ant-test", body).toList() }
        assertEquals(listOf<ChatLlmEvent>(ChatLlmEvent.Failed(CoachLlmError.Timeout)), events)
    }

    @Test
    fun aStreamThatBreaksOffOrFailsIsAnError() {
        sse("""{"type":"message_start","message":{"usage":{"input_tokens":5}}}""")
        assertEquals(ChatLlmEvent.Failed(CoachLlmError.Network), events().last())
        sse("""{"type":"error","error":{"type":"overloaded_error","message":"busy"}}""")
        assertEquals(ChatLlmEvent.Failed(CoachLlmError.Overloaded), events().last())
        sse("""{"type":"content_block_delta"}""")
        assertIs<CoachLlmError.Failed>(assertIs<ChatLlmEvent.Failed>(events().last()).error)
        sse("not json")
        assertIs<ChatLlmEvent.Failed>(events().last())
        server.close()
        assertEquals(listOf<ChatLlmEvent>(ChatLlmEvent.Failed(CoachLlmError.Network)), events())
    }

    @Test
    fun cancellingTheCollectorCancelsTheRequest() = runBlocking {
        server.enqueue(
            MockResponse.Builder().code(200).body("data: {\"type\":\"ping\"}\n\n").bodyDelay(30, TimeUnit.SECONDS).build()
        )
        val job = launch(Dispatchers.IO) { client.stream("k", body).first() }
        assertTrue(server.takeRequest(10, TimeUnit.SECONDS) != null)
        job.cancelAndJoin()
        val end = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
        while (http.dispatcher.runningCallsCount() > 0 && System.nanoTime() < end) Thread.sleep(10)
        assertEquals(0, http.dispatcher.runningCallsCount(), "the call must not run on")
    }
}
