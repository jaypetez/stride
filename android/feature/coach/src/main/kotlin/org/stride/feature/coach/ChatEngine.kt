package org.stride.feature.coach

import javax.inject.Inject
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.flow
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import org.stride.core.shared.coach.AnswerStyle
import org.stride.core.shared.coach.CHAT_SYSTEM_PROMPT
import org.stride.core.shared.coach.ChatFacts
import org.stride.core.shared.coach.ChatUsage
import org.stride.core.shared.coach.CheckedReply
import org.stride.core.shared.coach.CoachTool
import org.stride.core.shared.coach.CoachToolCall
import org.stride.core.shared.coach.PaceFacts
import org.stride.core.shared.coach.PlanProposal
import org.stride.core.shared.coach.TrainingLimit
import org.stride.core.shared.coach.chatUserTurn
import org.stride.core.shared.coach.checkChatReply
import org.stride.core.shared.coach.finishedSentences
import org.stride.core.shared.coach.keepsToLimit
import org.stride.core.shared.coach.needsEasyPace
import org.stride.core.shared.coach.parseCoachToolCall
import org.stride.core.shared.coach.streamedPreview

/** An earlier question and its (checked) answer. Only the text is sent again; [facts] are what a new answer may still quote. */
data class ChatExchange(val question: String, val answer: String, val facts: List<ChatFacts> = emptyList())

/** One question for [ChatEngine]. The caller has already screened [question] for red flags. */
data class ChatAsk(
    val apiKey: String,
    val question: String,
    /** YYYY-MM-DD. */
    val today: String,
    val style: AnswerStyle = AnswerStyle.NORMAL,
    val history: List<ChatExchange> = emptyList(),
    /** Facts sent with the question: the screen the chat was opened from. */
    val context: List<ChatFacts> = emptyList(),
    /** What was read for each of [context]. */
    val contextCalls: List<CoachToolCall> = emptyList(),
    /** Whether a plan editor can preview a change; without one the tool is not offered. */
    val canPropose: Boolean = false,
    /** What a check-in's hold leaves of training; null without one. */
    val limit: TrainingLimit? = null
)

sealed interface ChatProgress {
    /** The coach asked for facts and is reading them. */
    data object Reading : ChatProgress

    /** The checked sentences so far. */
    data class Writing(val text: String) : ChatProgress

    /** Tokens one request billed; price each on its own. */
    data class Spent(val usage: ChatUsage) : ChatProgress

    /** The answer after the number check, with every fact this question sent and, one for one, the [calls] they came from. */
    data class Answered(
        val reply: CheckedReply,
        val facts: List<ChatFacts>,
        val proposal: PlanProposal?,
        val calls: List<CoachToolCall> = emptyList()
    ) : ChatProgress

    /** The answer did not surely keep to [ChatAsk.limit]: nothing of it is passed on, only the facts it was sent. */
    data class OverLimit(val facts: List<ChatFacts>) : ChatProgress

    data class Failed(val error: CoachLlmError, val retryAfterSec: Int? = null) : ChatProgress
}

/**
 * The chat's tool loop (RVP): sends the question, runs the read-only fact tools the model asks for against the app's own
 * repositories, and checks every number of the answer. The conversation inside one question is only ever appended to,
 * thinking blocks included, as the API requires.
 */
class ChatEngine @Inject constructor(private val llm: ChatLlm, private val source: ChatFactsSource) {
    fun ask(ask: ChatAsk): Flow<ChatProgress> = flow {
        val facts = ask.context.toMutableList()
        val read = ask.contextCalls.toMutableList()
        val earlier = ask.history.flatMap { it.facts }
        val messages = openingMessages(ask).toMutableList()
        val limit = LimitCheck(ask.limit)
        var proposal: PlanProposal? = null
        for (round in 1..MAX_ROUNDS) {
            val done = request(ask, messages, earlier + facts, limit, lastRound = round == MAX_ROUNDS) ?: return@flow
            if (done.stopReason == "refusal") {
                emit(ChatProgress.Failed(CoachLlmError.Refused))
                return@flow
            }
            val calls = done.content.filter { it.text("type") == "tool_use" }
            if (done.stopReason != "tool_use" || calls.isEmpty()) {
                answer(done, facts, read, earlier, limit, proposal)
                return@flow
            }
            emit(ChatProgress.Reading)
            messages += message("assistant", JsonArray(done.content))
            val results = calls.map { call ->
                val result = run(call, ask.canPropose)
                result.facts?.let(facts::add)
                result.call?.let(read::add)
                proposal = result.proposal ?: proposal
                result.block
            }
            messages += message("user", JsonArray(results))
        }
        emit(ChatProgress.Failed(CoachLlmError.Failed("no answer")))
    }

    /** One streamed request; null when it failed (already reported). */
    private suspend fun FlowCollector<ChatProgress>.request(
        ask: ChatAsk,
        messages: List<JsonObject>,
        facts: List<ChatFacts>,
        limit: LimitCheck,
        lastRound: Boolean
    ): ChatLlmEvent.Completed? {
        var written = ""
        var shown = ""
        var done: ChatLlmEvent.Completed? = null
        llm.stream(ask.apiKey, chatRequest(messages, ask.canPropose, lastRound)).collect { event ->
            when (event) {
                is ChatLlmEvent.Text -> {
                    written += event.delta
                    val preview = if (limit.keeps(finishedSentences(written))) streamedPreview(written, facts, ask.limit) else ""
                    if (preview != shown) {
                        shown = preview
                        emit(ChatProgress.Writing(preview))
                    }
                }

                is ChatLlmEvent.Usage -> emit(ChatProgress.Spent(event.usage))

                is ChatLlmEvent.Failed -> emit(ChatProgress.Failed(event.error, event.retryAfterSec))

                is ChatLlmEvent.Completed -> done = event
            }
        }
        return done
    }

    private suspend fun FlowCollector<ChatProgress>.answer(
        done: ChatLlmEvent.Completed,
        facts: List<ChatFacts>,
        read: List<CoachToolCall>,
        earlier: List<ChatFacts>,
        limit: LimitCheck,
        proposal: PlanProposal?
    ) {
        val written = done.content.filter { it.text("type") == "text" }.joinToString("") { it.text("text").orEmpty() }.trim()
        // Cut off at the token limit: the last sentence is unfinished, so it cannot be checked.
        val whole = if (done.stopReason == "max_tokens") finishedSentences(written) else written
        when {
            whole.isEmpty() -> emit(ChatProgress.Failed(CoachLlmError.Failed("empty reply")))

            limit.keeps(whole) -> {
                val reply = checkChatReply(whole, earlier + facts, limit.limit)
                emit(ChatProgress.Answered(reply, facts.toList(), proposal, read.toList()))
            }

            else -> emit(ChatProgress.OverLimit(facts.toList()))
        }
    }

    /** What is written under [limit] must keep to it. A sentence that does not stays, so the rest is refused as well. */
    private inner class LimitCheck(val limit: TrainingLimit?) {
        private var asked = false
        private var paces: PaceFacts? = null

        suspend fun keeps(text: String): Boolean {
            if (limit == null) return true
            // Read once, and only for an answer with a pace or a distance in it.
            if (!limit.rests && !asked && needsEasyPace(text)) {
                paces = source.run(CoachToolCall.Simple(CoachTool.TRAINING_PACES))?.paces
                asked = true
            }
            return keepsToLimit(text, limit, paces)
        }
    }

    /** [call] is what [facts] came from. */
    private class ToolResult(
        val block: JsonObject,
        val facts: ChatFacts? = null,
        val call: CoachToolCall? = null,
        val proposal: PlanProposal? = null
    )

    private suspend fun run(call: JsonObject, canPropose: Boolean): ToolResult {
        val id = call.text("id").orEmpty()
        val parsed = parseCoachToolCall(call.text("name").orEmpty(), call["input"] as? JsonObject ?: JsonObject(emptyMap()))
        if (parsed == null) return ToolResult(toolResult(id, "Unknown tool or invalid input.", isError = true))
        if (parsed is CoachToolCall.Propose) {
            val problem = if (canPropose) source.proposalProblem(parsed.proposal) else "Plan changes are not available here."
            return if (problem != null) {
                ToolResult(toolResult(id, problem, isError = true))
            } else {
                val shown = "The runner now sees a card with this suggestion. Nothing has changed: only they can open and confirm it."
                ToolResult(toolResult(id, shown), proposal = parsed.proposal)
            }
        }
        val facts = source.run(parsed) ?: return ToolResult(toolResult(id, "Stride could not read this.", isError = true))
        return ToolResult(toolResult(id, facts.toJson()), facts = facts, call = parsed)
    }

    companion object {
        /** Requests per question: the model gets at most three rounds of facts, then has to answer. */
        const val MAX_ROUNDS = 4

        /** Room for thinking and the longest answer style. */
        const val MAX_TOKENS = 4096

        internal fun openingMessages(ask: ChatAsk): List<JsonObject> = ask.history.flatMap {
            listOf(message("user", JsonPrimitive(it.question)), message("assistant", JsonPrimitive(it.answer)))
        } + message("user", JsonPrimitive(chatUserTurn(ask.question, ask.today, ask.style, ask.context, ask.limit)))

        internal fun chatRequest(messages: List<JsonObject>, canPropose: Boolean, lastRound: Boolean): JsonObject = buildJsonObject {
            put("model", OkHttpAnthropicClient.DEFAULT_MODEL)
            put("max_tokens", MAX_TOKENS)
            put("stream", true)
            putJsonObject("output_config") { put("effort", "low") }
            // Caches the tools, the prompt and the conversation so far for the next request.
            putJsonObject("cache_control") { put("type", "ephemeral") }
            put("tools", tools(canPropose))
            if (lastRound) putJsonObject("tool_choice") { put("type", "none") }
            put("system", CHAT_SYSTEM_PROMPT)
            // A copy: JsonArray only wraps the list, which grows after this request.
            put("messages", JsonArray(messages.toList()))
        }

        private fun tools(canPropose: Boolean) = buildJsonArray {
            CoachTool.entries.filter { canPropose || it != CoachTool.PROPOSE_PLAN_CHANGE }.forEach { tool ->
                add(
                    buildJsonObject {
                        put("name", tool.wire)
                        put("description", tool.about)
                        put("input_schema", tool.inputSchema)
                    }
                )
            }
        }

        private fun message(role: String, content: JsonElement) = buildJsonObject {
            put("role", role)
            put("content", content)
        }

        private fun toolResult(id: String, content: String, isError: Boolean = false) = buildJsonObject {
            put("type", "tool_result")
            put("tool_use_id", id)
            put("content", content)
            if (isError) put("is_error", true)
        }
    }
}
