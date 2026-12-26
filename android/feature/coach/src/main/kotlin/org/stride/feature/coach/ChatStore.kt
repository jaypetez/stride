package org.stride.feature.coach

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import org.stride.core.common.StrideLog
import org.stride.core.data.local.LocalDataCleaner
import org.stride.core.shared.coach.AnswerStyle
import org.stride.core.shared.coach.ChatFacts
import org.stride.core.shared.coach.ChatUsage
import org.stride.core.shared.coach.CoachToolCall
import org.stride.core.shared.coach.PlanProposal
import org.stride.core.shared.coach.chatCostNanoUsd

/** Who wrote a reply; the screen always says it. */
@Serializable
enum class ReplyKind {
    /** Claude, after the number check. */
    COACH,

    /** Stride's own facts, because Claude's answer did not pass the number check. */
    FACTS,

    /** Demo mode's scripted answer. */
    DEMO,

    /** The safety layer's fixed message; the question was sent to nobody. */
    SAFETY,

    /** A medical, rehab or diet question: who to ask instead, in fixed words. It was sent to nobody. */
    REFERRAL
}

/** One question and its reply, as stored on the phone. */
@Serializable
data class ChatTurn(
    val id: Long = 0,
    /** YYYY-MM-DD. */
    val day: String,
    val question: String,
    val answer: String,
    val kind: ReplyKind,
    /** Sentences the number check dropped. */
    val removed: Int = 0,
    /** The facts behind the answer; for [ReplyKind.COACH] and [ReplyKind.FACTS], what was sent to Anthropic. */
    val facts: List<ChatFacts> = emptyList(),
    val proposal: PlanProposal? = null,
    /** The hold it was answered under, said above it. */
    val hold: ChatHold = ChatHold.NONE,
    /** What was read for each of [facts], to read it again later; empty in answers kept by an earlier version. */
    val calls: List<CoachToolCall> = emptyList()
)

/** Whose chat it is: the runner's own, or that of one demo. Neither ever reads or changes the other's. */
sealed interface ChatSpace {
    data object Real : ChatSpace

    /** The demo loaded as number [id]; the next demo or scenario is another one, and starts empty. */
    data class Demo(val id: Int) : ChatSpace
}

/** What one [ChatSpace] keeps. */
data class ChatConversation(
    val turns: List<ChatTurn> = emptyList(),
    /** The day a red flag stopped this chat before the check-in had it; closed until the check-in has it and decides. */
    val haltedOn: String? = null,
    /** How many clearances had been confirmed when that was typed ([CoachCheckIn.clearances]); null when unknown. */
    val haltedAfter: Int? = null
)

/** Everything the chat keeps, apart from the API key (SecretStore). Consent, style and cost are the runner's own only. */
data class ChatStored(
    /** The chat's own opt-in; the explanations have theirs (`coachEnabled`). */
    val consent: Boolean = false,
    /** It was given to an older text of what is sent, so it does not count: ask again. */
    val askAgain: Boolean = false,
    val style: AnswerStyle = AnswerStyle.NORMAL,
    val spentNanoUsd: Long = 0,
    /** Questions that cost something. */
    val questions: Int = 0,
    /** The last day with a question that cost something, and how many it had: the daily limit's count. */
    val askedDay: String? = null,
    val askedCount: Int = 0,
    val real: ChatConversation = ChatConversation(),
    val demo: ChatConversation = ChatConversation(),
    val demoId: Int = 0
) {
    fun space(demoMode: Boolean): ChatSpace = if (demoMode) ChatSpace.Demo(demoId) else ChatSpace.Real

    /** Questions that cost something on [day]. An earlier day than the counted one is still that day: the date went back. */
    fun askedOn(day: String): Int = if (askedDay != null && day <= askedDay) askedCount else 0

    /** What [space] keeps; nothing for a demo that is over. */
    fun of(space: ChatSpace): ChatConversation = when (space) {
        ChatSpace.Real -> real
        is ChatSpace.Demo -> if (space.id == demoId) demo else ChatConversation()
    }
}

/** The chat's settings, spending and conversations on this phone only: the runner's in [store], a demo's in [demoStore]. */
class ChatStore(private val store: DataStore<Preferences>, private val demoStore: DataStore<Preferences>) : LocalDataCleaner {
    val stored: Flow<ChatStored> = combine(store.data, demoStore.data) { p, demo ->
        val agreed = p[CONSENT] ?: false
        val current = (p[CONSENT_VERSION] ?: 1) >= CHAT_CONSENT_VERSION
        ChatStored(
            consent = agreed && current,
            askAgain = agreed && !current,
            style = AnswerStyle.entries.firstOrNull { it.name == p[STYLE] } ?: AnswerStyle.NORMAL,
            spentNanoUsd = p[SPENT] ?: 0,
            questions = p[QUESTIONS] ?: 0,
            askedDay = p[ASKED_DAY],
            askedCount = p[ASKED_COUNT] ?: 0,
            real = conversation(p),
            demo = conversation(demo),
            demoId = demo[DEMO_ID] ?: 0
        )
    }

    /** A new demo or scenario starts with an empty chat; what an earlier one still writes is dropped. */
    suspend fun startDemo() {
        demoStore.edit {
            val next = (it[DEMO_ID] ?: 0) + 1
            it.clear()
            it[DEMO_ID] = next
        }
    }

    private suspend fun edit(space: ChatSpace, change: (MutablePreferences) -> Unit) {
        when (space) {
            ChatSpace.Real -> store.edit(change)
            is ChatSpace.Demo -> demoStore.edit { if ((it[DEMO_ID] ?: 0) == space.id) change(it) }
        }
    }

    suspend fun setConsent(consent: Boolean) {
        store.edit {
            it[CONSENT] = consent
            if (consent) it[CONSENT_VERSION] = CHAT_CONSENT_VERSION else it.remove(CONSENT_VERSION)
        }
    }

    suspend fun setStyle(style: AnswerStyle) {
        store.edit { it[STYLE] = style.name }
    }

    /** Keeps a stop typed on [day] after [clearances] confirmed ones, or with null ends it. */
    suspend fun setHaltedOn(day: String?, space: ChatSpace, clearances: Int? = null) = edit(space) {
        if (day == null) it.remove(HALTED_ON) else it[HALTED_ON] = day
        if (day == null || clearances == null) it.remove(HALTED_AFTER) else it[HALTED_AFTER] = clearances
    }

    /** Adds one request's cost; [firstOfQuestion] counts the question, asked on [day], once however many requests it takes. */
    suspend fun addUsage(usage: ChatUsage, firstOfQuestion: Boolean, day: String) {
        store.edit {
            it[SPENT] = (it[SPENT] ?: 0) + chatCostNanoUsd(usage)
            if (firstOfQuestion) {
                it[QUESTIONS] = (it[QUESTIONS] ?: 0) + 1
                val counted = it[ASKED_DAY]
                it[ASKED_COUNT] = (if (counted != null && day <= counted) it[ASKED_COUNT] ?: 0 else 0) + 1
                it[ASKED_DAY] = day
            }
        }
    }

    /**
     * When the date went back (travel, a corrected clock), the count stays and moves to [day]. So it is not reset, and a
     * clock that once was years ahead does not hold it for years.
     */
    suspend fun keepLimitDay(day: String) {
        val counted = stored.first().askedDay
        if (counted != null && day < counted) store.edit { it[ASKED_DAY] = day }
    }

    suspend fun add(turn: ChatTurn, space: ChatSpace) = edit(space) {
        val turns = decode(it[TURNS])
        it[TURNS] = JSON.encodeToString(SERIALIZER, (turns + turn.copy(id = (turns.lastOrNull()?.id ?: 0) + 1)).takeLast(MAX_TURNS))
    }

    suspend fun deleteTurns(space: ChatSpace) = edit(space) { it.remove(TURNS) }

    override suspend fun clean() {
        store.edit { it.clear() }
        demoStore.edit { it.clear() }
    }

    private fun conversation(p: Preferences) =
        ChatConversation(turns = decode(p[TURNS]), haltedOn = p[HALTED_ON], haltedAfter = p[HALTED_AFTER])

    private fun decode(json: String?): List<ChatTurn> = try {
        json?.let { JSON.decodeFromString(SERIALIZER, it) }.orEmpty()
    } catch (e: IllegalArgumentException) {
        // The exception's message quotes the conversation: log only its type.
        StrideLog.w("CoachChat", "conversation unreadable: ${e::class.simpleName}")
        emptyList()
    }

    companion object {
        const val FILE_NAME = "stride_coach"
        const val DEMO_FILE_NAME = "stride_coach_demo"

        /** Older questions drop off: this is a chat, not an archive. */
        const val MAX_TURNS = 40

        /** Raise it when the opt-in names something new that is sent. 2: the day's training limit. */
        const val CHAT_CONSENT_VERSION = 2

        private val JSON = Json { ignoreUnknownKeys = true }
        private val SERIALIZER = ListSerializer(ChatTurn.serializer())
        private val CONSENT = booleanPreferencesKey("chat_consent")
        private val CONSENT_VERSION = intPreferencesKey("chat_consent_version")
        private val STYLE = stringPreferencesKey("answer_style")
        private val SPENT = longPreferencesKey("spent_nano_usd")
        private val QUESTIONS = intPreferencesKey("questions")
        private val ASKED_DAY = stringPreferencesKey("asked_day")
        private val ASKED_COUNT = intPreferencesKey("asked_count")
        private val HALTED_ON = stringPreferencesKey("halted_on")
        private val HALTED_AFTER = intPreferencesKey("halted_after")
        private val TURNS = stringPreferencesKey("turns")
        private val DEMO_ID = intPreferencesKey("demo_id")
    }
}
