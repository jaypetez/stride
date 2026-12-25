package org.stride.feature.coach

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.stride.core.model.CheckInSymptom
import org.stride.core.shared.coach.ChatFacts
import org.stride.core.shared.coach.ChatSituation
import org.stride.core.shared.coach.ChatUsage
import org.stride.core.shared.coach.CoachToolCall
import org.stride.core.shared.coach.FitnessFacts
import org.stride.core.shared.coach.PlanProposal
import org.stride.core.shared.coach.WeekFacts

internal const val CHAT_TODAY = "2026-11-01"

internal val FITNESS = ChatFacts(
    tool = "get_training_load",
    asOf = CHAT_TODAY,
    distanceUnit = "km",
    fitness = FitnessFacts(
        date = CHAT_TODAY,
        ctl = 52.4,
        atl = 61.0,
        tsb = -8.7,
        thisWeek = WeekFacts(distance = 32.4, durationMin = 180.0, load = 210.5, runs = 4),
        lastWeek = WeekFacts(distance = 28.1, durationMin = 160.0, load = 180.0, runs = 3)
    )
)

/** Scripted requests: each call to [stream] plays the next list of events and records what was sent. */
internal class FakeChatLlm(vararg rounds: List<ChatLlmEvent>) : ChatLlm {
    private val rounds = ArrayDeque(rounds.toList())
    val bodies = mutableListOf<JsonObject>()
    val keys = mutableListOf<String>()

    /** Played instead of the rounds when set, e.g. a flow that never ends. */
    var endless: Flow<ChatLlmEvent>? = null

    override fun stream(apiKey: String, body: JsonObject): Flow<ChatLlmEvent> {
        keys += apiKey
        bodies += body
        return endless ?: flowOf(*rounds.removeFirst().toTypedArray())
    }
}

internal fun says(text: String, stop: String = "end_turn") = listOf(
    ChatLlmEvent.Usage(ChatUsage(inputTokens = 1_000)),
    ChatLlmEvent.Text(text),
    ChatLlmEvent.Usage(ChatUsage(outputTokens = 100)),
    ChatLlmEvent.Completed(listOf(block("""{"type":"text","text":${Json.encodeToString(text)}}""")), stop)
)

internal fun calls(name: String, input: String = "{}") = listOf(
    ChatLlmEvent.Completed(
        listOf(
            block("""{"type":"thinking","thinking":"","signature":"sig-1"}"""),
            block("""{"type":"tool_use","id":"toolu_1","name":"$name","input":$input}""")
        ),
        "tool_use"
    )
)

private fun block(json: String) = Json.parseToJsonElement(json).jsonObject

internal class FakeChatFacts(
    var facts: ChatFacts? = FITNESS,
    var problem: String? = null,
    var moment: ChatSituation = ChatSituation(hasRuns = true, hasPlan = true)
) : ChatFactsSource {
    val calls = mutableListOf<CoachToolCall>()

    override suspend fun run(call: CoachToolCall): ChatFacts? {
        calls += call
        return facts
    }

    override suspend fun situation() = moment

    override suspend fun proposalProblem(proposal: PlanProposal) = problem
}

internal class FakeCheckIn(private val reasons: List<String> = emptyList(), private val fails: Boolean = false) : CoachCheckIn {
    val reported = mutableListOf<CheckInSymptom>()
    override val haltedToday = MutableStateFlow(false)
    override val canTakeBack = MutableStateFlow(false)
    var takenBack = 0
        private set

    override suspend fun report(symptom: CheckInSymptom): List<String> {
        reported += symptom
        check(!fails) { "no check-in" }
        return reasons
    }

    override suspend fun takeBack() {
        takenBack++
        if (canTakeBack.value) haltedToday.value = false
    }
}
