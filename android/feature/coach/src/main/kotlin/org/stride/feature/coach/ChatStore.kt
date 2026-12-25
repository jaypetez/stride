package org.stride.feature.coach

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import org.stride.core.common.StrideLog
import org.stride.core.data.local.LocalDataCleaner
import org.stride.core.shared.coach.AnswerStyle
import org.stride.core.shared.coach.ChatFacts
import org.stride.core.shared.coach.ChatUsage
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
    SAFETY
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
    val proposal: PlanProposal? = null
)

/** Everything the chat keeps, apart from the API key (SecretStore). */
data class ChatStored(
    /** The chat's own opt-in; the explanations have theirs (`coachEnabled`). */
    val consent: Boolean = false,
    val style: AnswerStyle = AnswerStyle.NORMAL,
    val spentNanoUsd: Long = 0,
    /** Questions that cost something. */
    val questions: Int = 0,
    /** The day a red flag stopped the chat; it stays closed that day until the runner clears it. */
    val haltedOn: String? = null,
    val turns: List<ChatTurn> = emptyList(),
    /** Demo mode's conversation, kept apart so neither shows up in the other. */
    val demoTurns: List<ChatTurn> = emptyList()
)

/** The chat's settings, spending and conversations, in their own file on this phone only. */
class ChatStore(private val store: DataStore<Preferences>) : LocalDataCleaner {
    val stored: Flow<ChatStored> = store.data.map { p ->
        ChatStored(
            consent = p[CONSENT] ?: false,
            style = AnswerStyle.entries.firstOrNull { it.name == p[STYLE] } ?: AnswerStyle.NORMAL,
            spentNanoUsd = p[SPENT] ?: 0,
            questions = p[QUESTIONS] ?: 0,
            haltedOn = p[HALTED_ON],
            turns = decode(p[TURNS]),
            demoTurns = decode(p[DEMO_TURNS])
        )
    }

    suspend fun setConsent(consent: Boolean) {
        store.edit { it[CONSENT] = consent }
    }

    suspend fun setStyle(style: AnswerStyle) {
        store.edit { it[STYLE] = style.name }
    }

    suspend fun setHaltedOn(day: String?) {
        store.edit { if (day == null) it.remove(HALTED_ON) else it[HALTED_ON] = day }
    }

    /** Adds one request's cost; [firstOfQuestion] counts the question once however many requests it takes. */
    suspend fun addUsage(usage: ChatUsage, firstOfQuestion: Boolean) {
        store.edit {
            it[SPENT] = (it[SPENT] ?: 0) + chatCostNanoUsd(usage)
            if (firstOfQuestion) it[QUESTIONS] = (it[QUESTIONS] ?: 0) + 1
        }
    }

    suspend fun add(turn: ChatTurn, demo: Boolean) {
        val key = if (demo) DEMO_TURNS else TURNS
        store.edit {
            val turns = decode(it[key])
            it[key] = JSON.encodeToString(SERIALIZER, (turns + turn.copy(id = (turns.lastOrNull()?.id ?: 0) + 1)).takeLast(MAX_TURNS))
        }
    }

    suspend fun deleteTurns(demo: Boolean) {
        store.edit { it.remove(if (demo) DEMO_TURNS else TURNS) }
    }

    override suspend fun clean() {
        store.edit { it.clear() }
    }

    private fun decode(json: String?): List<ChatTurn> = try {
        json?.let { JSON.decodeFromString(SERIALIZER, it) }.orEmpty()
    } catch (e: IllegalArgumentException) {
        // The exception's message quotes the conversation: log only its type.
        StrideLog.w("CoachChat", "conversation unreadable: ${e::class.simpleName}")
        emptyList()
    }

    companion object {
        const val FILE_NAME = "stride_coach"

        /** Older questions drop off: this is a chat, not an archive. */
        const val MAX_TURNS = 40

        private val JSON = Json { ignoreUnknownKeys = true }
        private val SERIALIZER = ListSerializer(ChatTurn.serializer())
        private val CONSENT = booleanPreferencesKey("chat_consent")
        private val STYLE = stringPreferencesKey("answer_style")
        private val SPENT = longPreferencesKey("spent_nano_usd")
        private val QUESTIONS = intPreferencesKey("questions")
        private val HALTED_ON = stringPreferencesKey("halted_on")
        private val TURNS = stringPreferencesKey("turns")
        private val DEMO_TURNS = stringPreferencesKey("demo_turns")
    }
}
