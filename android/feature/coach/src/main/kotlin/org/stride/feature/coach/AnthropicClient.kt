package org.stride.feature.coach

import java.io.IOException
import java.io.InterruptedIOException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.stride.core.shared.coach.CoachFacts
import org.stride.core.shared.coach.TrainingLimit
import org.stride.core.ui.UiText

/** Why the coach could not answer. Messages never contain the API key; they are string resources (AUD-034). */
sealed interface CoachLlmError {
    val message: UiText

    data object InvalidKey : CoachLlmError {
        override val message = UiText(R.string.coach_error_invalid_key)
    }

    data object RateLimited : CoachLlmError {
        override val message = UiText(R.string.coach_error_rate_limited)
    }

    data object Overloaded : CoachLlmError {
        override val message = UiText(R.string.coach_error_overloaded)
    }

    data object Network : CoachLlmError {
        override val message = UiText(R.string.coach_error_network)
    }

    /** Reached or not, no answer came within the client's time limits. */
    data object Timeout : CoachLlmError {
        override val message = UiText(R.string.coach_error_timeout)
    }

    data object Refused : CoachLlmError {
        override val message = UiText(R.string.coach_error_refused)
    }

    /** The model id was retired or is unknown to this key (HTTP 404, or a 400 naming the model) (AUD-037). */
    data object ModelUnavailable : CoachLlmError {
        override val message = UiText(R.string.coach_error_model_unavailable)
    }

    data class Failed(val detail: String) : CoachLlmError {
        override val message = UiText(R.string.coach_error_failed, detail)
    }
}

/** OkHttp's connect, read and whole-call limits all throw [InterruptedIOException]; anything else is the connection. */
internal fun IOException.coachError(): CoachLlmError =
    if (this is InterruptedIOException) CoachLlmError.Timeout else CoachLlmError.Network

sealed interface CoachLlmResult {
    data class Ok(val text: String) : CoachLlmResult

    data class Err(val error: CoachLlmError) : CoachLlmResult
}

/** A one-shot text completion. The fake in tests records what would be sent. */
fun interface CoachLlm {
    suspend fun complete(apiKey: String, system: String, user: String): CoachLlmResult
}

@Serializable
internal data class MessagesRequest(
    val model: String,
    @SerialName("max_tokens") val maxTokens: Int,
    val system: String,
    val messages: List<RequestMessage>,
    @SerialName("output_config") val outputConfig: OutputConfig
)

@Serializable
internal data class RequestMessage(val role: String, val content: String)

@Serializable
internal data class OutputConfig(val effort: String)

@Serializable
internal data class MessagesResponse(
    val content: List<ResponseBlock> = emptyList(),
    @SerialName("stop_reason") val stopReason: String? = null
)

@Serializable
internal data class ResponseBlock(val type: String, val text: String? = null)

/**
 * Calls the Anthropic Messages API directly from the phone with the user's own
 * key (`POST /v1/messages`). There is no logging interceptor, so the key in
 * `x-api-key` never reaches logcat.
 */
class OkHttpAnthropicClient(
    private val http: OkHttpClient,
    private val io: CoroutineDispatcher,
    private val baseUrl: String = BASE_URL,
    private val model: String = DEFAULT_MODEL
) : CoachLlm {
    override suspend fun complete(apiKey: String, system: String, user: String): CoachLlmResult = withContext(io) {
        val body = JSON.encodeToString(MessagesRequest.serializer(), buildRequest(model, system, user))
        val request = try {
            Request.Builder()
                .url("$baseUrl/v1/messages")
                .header("x-api-key", apiKey)
                .header("anthropic-version", API_VERSION)
                .header("content-type", "application/json")
                .post(body.toRequestBody(JSON_MEDIA))
                .build()
        } catch (_: IllegalArgumentException) {
            // OkHttp rejects a header value with a character outside tab and 0x20-0x7E, e.g. a zero-width
            // space pasted with the key. Only the key comes from the user, so it is the invalid part (#912).
            return@withContext CoachLlmResult.Err(CoachLlmError.InvalidKey)
        }
        try {
            // await() rather than execute(): cancelling the coroutine (leaving the screen) cancels the HTTP call (AUD-036).
            http.newCall(request).await().use { response ->
                val text = response.body.string()
                if (response.isSuccessful) parse(text) else CoachLlmResult.Err(errorFor(response.code, text))
            }
        } catch (e: IOException) {
            CoachLlmResult.Err(e.coachError())
        }
    }

    companion object {
        const val BASE_URL = "https://api.anthropic.com"
        const val API_VERSION = "2023-06-01"

        /** Fast and cheap: the coach only rephrases computed facts. */
        const val DEFAULT_MODEL = "claude-haiku-5-5"
        const val MAX_TOKENS = 1024
        private val JSON_MEDIA = "application/json".toMediaType()
        private val JSON = Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
        }

        /** The coach's error for an unsuccessful HTTP [code] with [body]. */
        internal fun errorFor(code: Int, body: String): CoachLlmError = when {
            code == 401 || code == 403 -> CoachLlmError.InvalidKey
            code == 404 || (code == 400 && mentionsModel(body)) -> CoachLlmError.ModelUnavailable
            code == 429 -> CoachLlmError.RateLimited
            code >= 500 -> CoachLlmError.Overloaded
            else -> CoachLlmError.Failed("HTTP $code")
        }

        /** A 400 whose error message names the model (e.g. "model: claude-… not found"). */
        internal fun mentionsModel(body: String): Boolean = Regex("\\bmodel\\b", RegexOption.IGNORE_CASE).containsMatchIn(body)

        internal fun buildRequest(model: String, system: String, user: String) = MessagesRequest(
            model = model,
            maxTokens = MAX_TOKENS,
            system = system,
            messages = listOf(RequestMessage(role = "user", content = user)),
            outputConfig = OutputConfig(effort = "low")
        )

        internal fun encode(request: MessagesRequest): String = JSON.encodeToString(MessagesRequest.serializer(), request)

        internal fun parse(body: String): CoachLlmResult = try {
            val response = JSON.decodeFromString(MessagesResponse.serializer(), body)
            // Thinking blocks (if any) are skipped: only text blocks are shown.
            val text = response.content.filter { it.type == "text" }.mapNotNull { it.text }.joinToString("").trim()
            when {
                response.stopReason == "refusal" -> CoachLlmResult.Err(CoachLlmError.Refused)
                text.isEmpty() -> CoachLlmResult.Err(CoachLlmError.Failed("empty reply"))
                else -> CoachLlmResult.Ok(text)
            }
        } catch (_: SerializationException) {
            CoachLlmResult.Err(CoachLlmError.Failed("unreadable reply"))
        } catch (_: IllegalArgumentException) {
            CoachLlmResult.Err(CoachLlmError.Failed("unreadable reply"))
        }
    }
}

/** The coach's instructions (shared with iOS since IOS-051: core:shared `CoachPrompt.kt`). */
val COACH_SYSTEM_PROMPT: String = org.stride.core.shared.coach.COACH_SYSTEM_PROMPT

/** The per-request user turn (shared with iOS since IOS-051: core:shared `CoachPrompt.kt`). */
fun coachUserPrompt(facts: CoachFacts, limit: TrainingLimit? = null): String =
    org.stride.core.shared.coach.coachUserPrompt(facts, limit)

/** Suspends until the call completes; cancelling the coroutine cancels the call (same helper as the Garmin client). */
internal suspend fun Call.await(): Response = suspendCancellableCoroutine { cont ->
    enqueue(
        object : Callback {
            override fun onResponse(call: Call, response: Response) = cont.resume(response)

            override fun onFailure(call: Call, e: IOException) = cont.resumeWithException(e)
        }
    )
    cont.invokeOnCancellation { runCatching { cancel() } }
}
