package org.stride.feature.coach

import java.io.IOException
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.channels.trySendBlocking
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.stride.core.shared.coach.ChatUsage

/** What happens while one Messages API request streams in. */
sealed interface ChatLlmEvent {
    /** More of the reply's text. Not checked yet: never show it as it is. */
    data class Text(val delta: String) : ChatLlmEvent

    /** Tokens billed since the last [Usage] of this request. */
    data class Usage(val usage: ChatUsage) : ChatLlmEvent

    /** The whole message: its content blocks exactly as they must be sent back with tool results. */
    data class Completed(val content: List<JsonObject>, val stopReason: String?) : ChatLlmEvent

    data class Failed(val error: CoachLlmError, val retryAfterSec: Int? = null) : ChatLlmEvent
}

/** Streams one Messages API request. Cancelling the collector cancels the request. Faked in tests. */
fun interface ChatLlm {
    fun stream(apiKey: String, body: JsonObject): Flow<ChatLlmEvent>
}

/**
 * The chat's Messages API client: `POST /v1/messages` with server-sent events, straight from the phone with the user's
 * own key, on the same OkHttp as [OkHttpAnthropicClient]. No logging interceptor and no logging here: neither the key
 * nor the conversation reaches logcat.
 */
class OkHttpChatLlm(private val http: OkHttpClient, private val baseUrl: String = OkHttpAnthropicClient.BASE_URL) : ChatLlm {
    override fun stream(apiKey: String, body: JsonObject): Flow<ChatLlmEvent> {
        val request = try {
            Request.Builder()
                .url("$baseUrl/v1/messages")
                .header("x-api-key", apiKey)
                .header("anthropic-version", OkHttpAnthropicClient.API_VERSION)
                .header("accept", "text/event-stream")
                .post(body.toString().toRequestBody("application/json".toMediaType()))
                .build()
        } catch (_: IllegalArgumentException) {
            // Only the key can hold a character a header can't carry (#912).
            return flowOf(ChatLlmEvent.Failed(CoachLlmError.InvalidKey))
        }
        return callbackFlow {
            val call = http.newCall(request)
            call.enqueue(
                object : Callback {
                    override fun onResponse(call: Call, response: Response) {
                        read(response) { trySendBlocking(it) }
                        close()
                    }

                    override fun onFailure(call: Call, e: IOException) {
                        trySendBlocking(ChatLlmEvent.Failed(CoachLlmError.Network))
                        close()
                    }
                }
            )
            awaitClose { call.cancel() }
        }
    }

    private fun read(response: Response, emit: (ChatLlmEvent) -> Unit) {
        try {
            response.use {
                if (!it.isSuccessful) {
                    val retryAfter = it.header("retry-after")?.toIntOrNull()?.takeIf { s -> s > 0 }
                    emit(ChatLlmEvent.Failed(OkHttpAnthropicClient.errorFor(it.code, it.body.string()), retryAfter))
                    return
                }
                val stream = ChatStream(emit)
                val source = it.body.source()
                while (!stream.finished) {
                    val line = source.readUtf8Line() ?: break
                    // Each event's type is also in its data, so the `event:` lines are not needed.
                    if (line.startsWith("data:")) stream.event(Json.parseToJsonElement(line.removePrefix("data:").trim()).jsonObject)
                }
                // The connection closed before the message was complete.
                if (!stream.finished) emit(ChatLlmEvent.Failed(CoachLlmError.Network))
            }
        } catch (_: IOException) {
            emit(ChatLlmEvent.Failed(CoachLlmError.Network))
        } catch (_: IllegalArgumentException) {
            emit(ChatLlmEvent.Failed(CoachLlmError.Failed("unreadable reply")))
        } catch (_: NoSuchElementException) {
            emit(ChatLlmEvent.Failed(CoachLlmError.Failed("unreadable reply")))
        }
    }
}

/** Puts a streamed message back together, block by block. */
private class ChatStream(private val emit: (ChatLlmEvent) -> Unit) {
    private class Block(val start: JsonObject) {
        /** Streamed pieces by content field (`text`, `thinking`, `signature`) or `partial_json`. */
        val pieces = mutableMapOf<String, StringBuilder>()

        fun build(): JsonObject {
            val streamed = pieces.mapNotNull { (key, value) ->
                when {
                    key != PARTIAL_JSON -> key to JsonPrimitive(value.toString())
                    value.isBlank() -> null
                    else -> TOOL_INPUT to Json.parseToJsonElement(value.toString())
                }
            }
            return JsonObject(start + streamed)
        }
    }

    private val blocks = sortedMapOf<Int, Block>()
    private var stopReason: String? = null
    private var outputCounted = 0L
    var finished = false
        private set

    fun event(event: JsonObject) {
        when (event.text("type")) {
            "message_start" -> usage((event["message"] as? JsonObject)?.get("usage") as? JsonObject, start = true)

            "content_block_start" -> blocks[event.index()] = Block(event.getValue("content_block").jsonObject)

            "content_block_delta" -> delta(event.index(), event.getValue("delta").jsonObject)

            "message_delta" -> {
                stopReason = (event["delta"] as? JsonObject)?.text("stop_reason") ?: stopReason
                usage(event["usage"] as? JsonObject, start = false)
            }

            "message_stop" -> {
                finished = true
                emit(ChatLlmEvent.Completed(blocks.values.map { it.build() }, stopReason))
            }

            "error" -> {
                finished = true
                val error = when ((event["error"] as? JsonObject)?.text("type")) {
                    "rate_limit_error" -> CoachLlmError.RateLimited
                    else -> CoachLlmError.Overloaded
                }
                emit(ChatLlmEvent.Failed(error))
            }
        }
    }

    private fun delta(index: Int, delta: JsonObject) {
        val field = when (delta.text("type")) {
            "text_delta" -> "text"
            "thinking_delta" -> "thinking"
            "signature_delta" -> "signature"
            "input_json_delta" -> PARTIAL_JSON
            else -> return
        }
        val piece = delta.text(field).orEmpty()
        blocks[index]?.pieces?.getOrPut(field) { StringBuilder() }?.append(piece)
        if (field == "text" && piece.isNotEmpty()) emit(ChatLlmEvent.Text(piece))
    }

    /** Prompt tokens arrive once, with the start; output tokens are a running total. */
    private fun usage(usage: JsonObject?, start: Boolean) {
        if (usage == null) return
        fun count(key: String) = (usage[key] as? JsonPrimitive)?.longOrNull ?: 0L
        val output = (count("output_tokens") - outputCounted).coerceAtLeast(0)
        outputCounted += output
        val billed = if (start) {
            ChatUsage(count("input_tokens"), output, count("cache_creation_input_tokens"), count("cache_read_input_tokens"))
        } else {
            ChatUsage(outputTokens = output)
        }
        emit(ChatLlmEvent.Usage(billed))
    }

    private fun JsonObject.index(): Int = getValue("index").jsonPrimitive.intOrNull ?: 0

    private companion object {
        const val PARTIAL_JSON = "partial_json"
        const val TOOL_INPUT = "input"
    }
}

internal fun JsonObject.text(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull
