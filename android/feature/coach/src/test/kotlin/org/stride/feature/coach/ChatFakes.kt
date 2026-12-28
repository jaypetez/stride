package org.stride.feature.coach

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOf
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.stride.core.data.plan.CheckInHoldState
import org.stride.core.data.plan.SignQuestion
import org.stride.core.data.plan.WordsStop
import org.stride.core.model.CheckInSymptom
import org.stride.core.science.coach.IllnessKind
import org.stride.core.shared.coach.ChatFacts
import org.stride.core.shared.coach.ChatSituation
import org.stride.core.shared.coach.ChatUsage
import org.stride.core.shared.coach.CoachToolCall
import org.stride.core.shared.coach.FitnessFacts
import org.stride.core.shared.coach.PlanProposal
import org.stride.core.shared.coach.TrainingLimit
import org.stride.core.shared.coach.WeekFacts
import org.stride.core.shared.today.CheckInAnswer
import org.stride.core.shared.today.checkInHold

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

    /** Today cannot be read. */
    var broken = false

    override suspend fun run(call: CoachToolCall): ChatFacts? {
        check(!broken) { "today cannot be read" }
        calls += call
        return facts
    }

    override suspend fun situation() = moment

    override suspend fun proposalProblem(proposal: PlanProposal): String? {
        check(!broken) { "today cannot be read" }
        return problem
    }

    /** How long the run is that Today shows on an easy day, in minutes. */
    var easyMinutes = TrainingLimit.EASY.maxMin

    override suspend fun limit(hold: ChatHold) = if (hold == ChatHold.EASY) TrainingLimit(easyMinutes) else hold.limit()
}

/** What the check-in says on [today] after [kind] was reported on [answeredOn]. */
internal fun checkedIn(
    kind: IllnessKind,
    today: String = CHAT_TODAY,
    answeredOn: String = CHAT_TODAY,
    canTakeBack: Boolean = false
) = CheckInHoldState(hold = checkInHold(CheckInAnswer(kind, answeredOn, answeredOn), today), canTakeBack = canTakeBack)

internal val WELL = CheckInHoldState()
internal val CANNOT_READ = CheckInHoldState(unreadable = true)

internal class FakeCheckIn(private val reasons: List<String> = emptyList(), private val fails: Boolean = false) : CoachCheckIn {
    val reported = mutableListOf<CheckInSymptom>()

    /** The runner's own hold, and the demo's. */
    val real = MutableStateFlow(WELL)
    val inDemo = MutableStateFlow(WELL)
    val side = MutableStateFlow(false)

    /** How often Today confirmed a clearance; null when it cannot be read. */
    var clearances: Int? = 0
    private var before = WELL
    private val now get() = if (demo) inDemo else real
    override val demo get() = side.value

    override val hold = combine(side, real, inDemo) { demo, r, d -> if (demo) d else r }

    override suspend fun current() = now.value

    override suspend fun clearances() = clearances

    override suspend fun report(symptom: CheckInSymptom): List<String> {
        reported += symptom
        check(!fails) { "no check-in" }
        before = now.value
        now.value = checkedIn(IllnessKind.valueOf(symptom.name), canTakeBack = true)
        return reasons
    }

    private var open: SignQuestion? = null

    /** Saving a "no" fails. As in the real check-in nothing changes then. */
    var denyFails = false

    override suspend fun stopForWords(): WordsStop {
        val asks = !now.value.stopped
        report(CheckInSymptom.CARDIAC)
        now.value = now.value.copy(canTakeBack = false)
        open = if (asks) object : SignQuestion {} else null
        return WordsStop(reasons, open)
    }

    override suspend fun denySign(question: SignQuestion, left: IllnessKind): Boolean {
        if (question !== open) return false
        check(!denyFails) { "not saved" }
        open = null
        now.value = before
        if (left != IllnessKind.NONE) report(CheckInSymptom.valueOf(left.name))
        return true
    }

    override suspend fun takeBack(): Boolean {
        if (!now.value.canTakeBack) return false
        now.value = before
        return true
    }
}
