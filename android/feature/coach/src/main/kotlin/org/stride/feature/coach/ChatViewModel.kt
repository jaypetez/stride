package org.stride.feature.coach

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.LocalDate
import java.util.Optional
import javax.inject.Inject
import kotlin.coroutines.cancellation.CancellationException
import kotlin.jvm.optionals.getOrNull
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.takeWhile
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import org.stride.core.common.Retryable
import org.stride.core.common.StrideClock
import org.stride.core.common.StrideLog
import org.stride.core.data.plan.CheckInHoldState
import org.stride.core.data.plan.SignQuestion
import org.stride.core.datastore.SecretStore
import org.stride.core.datastore.UserPreferences
import org.stride.core.model.CheckInSymptom
import org.stride.core.science.coach.IllnessKind
import org.stride.core.shared.coach.AnswerStyle
import org.stride.core.shared.coach.CHAT_DAILY_QUESTIONS
import org.stride.core.shared.coach.ChatFacts
import org.stride.core.shared.coach.ChatScreen
import org.stride.core.shared.coach.ChatScreening
import org.stride.core.shared.coach.ChatSituation
import org.stride.core.shared.coach.CoachPlanPreview
import org.stride.core.shared.coach.CoachQuestion
import org.stride.core.shared.coach.CoachTool
import org.stride.core.shared.coach.CoachToolCall
import org.stride.core.shared.coach.PlanProposal
import org.stride.core.shared.coach.PlanProposalKind
import org.stride.core.shared.coach.expectedQuestionNanoUsd
import org.stride.core.shared.coach.hasOwnAnswers
import org.stride.core.shared.coach.matchQuestion
import org.stride.core.shared.coach.screenChatText
import org.stride.core.shared.coach.suggestQuestions
import org.stride.core.shared.metrics.MetricId
import org.stride.core.shared.today.CheckInHold
import org.stride.core.shared.today.CheckInPhase
import org.stride.core.shared.today.SignQuestionWords
import org.stride.core.shared.today.SignSource
import org.stride.core.shared.today.illnessWithoutSign
import org.stride.core.shared.today.signQuestion
import org.stride.core.ui.UiText

/** Where the chat was opened from ([org.stride.core.navigation.CoachRoute]). */
data class ChatEntry(
    val activityId: Long? = null,
    val metric: MetricId? = null,
    val sessionDate: String? = null,
    /** Opened from the Plan tab. */
    val plan: Boolean = false
) {
    /** The facts of that screen, sent with every question. */
    val calls: List<CoachToolCall>
        get() = listOfNotNull(
            activityId?.let(CoachToolCall::OneActivity),
            metric?.let(CoachToolCall::Metric),
            sessionDate?.let(CoachToolCall::Day),
            CoachToolCall.PlanWeek(null).takeIf { plan }
        )

    val question: CoachQuestion?
        get() = when {
            activityId != null -> CoachQuestion.THIS_RUN
            metric != null -> CoachQuestion.THIS_METRIC
            sessionDate != null -> CoachQuestion.THIS_SESSION
            plan -> CoachQuestion.WEEK
            else -> null
        }

    companion object {
        /** Unknown metrics and dates that are none (a deep link can hold anything) are dropped. */
        fun of(activityId: Long?, metricId: String?, sessionDate: String?, plan: Boolean = false) = ChatEntry(
            activityId = activityId,
            metric = metricId?.let(MetricId::of),
            sessionDate = sessionDate?.let { runCatching { LocalDate.parse(it).toString() }.getOrNull() },
            plan = plan
        )
    }
}

/** The question being answered, or the one that failed. */
data class ChatPending(
    val question: String,
    val preset: CoachQuestion? = null,
    /** The checked sentences so far. */
    val text: String = "",
    val reading: Boolean = false,
    val error: UiText? = null
)

/** The opt-in form. */
data class ChatSetup(
    val accepted: Boolean = false,
    val keyInput: String = "",
    val keyVisible: Boolean = false,
    val error: UiText? = null
)

data class ChatUiState(
    val loading: Boolean = true,
    /** Settings could not be read. */
    val loadFailed: Boolean = false,
    val demo: Boolean = false,
    /** The chat's own opt-in is given and there is a key. A demo needs neither, and shows none of the runner's settings. */
    val enabled: Boolean = false,
    /** The one-tap explanations are on and the chat is not: they open first, as before. */
    val explainOnly: Boolean = false,
    val hasKey: Boolean = false,
    /** The chat was on, but what it sends has changed since: the opt-in says so and asks again. */
    val askAgain: Boolean = false,
    /** Nothing else uses the key, so turning the chat off or keeping it off deletes it. */
    val offDeletesKey: Boolean = false,
    /** What the check-in leaves of the chat; [ChatHold.closed] answers nothing. */
    val hold: ChatHold = ChatHold.NONE,
    /** The check-in's own words for [hold]: until when. Null without one. */
    val checkIn: CheckInHold? = null,
    /** Pain shortens today's run further than [checkIn] does: its minutes are not named. */
    val painToo: Boolean = false,
    /** The last check-in was a moment ago, so "that was a mistake" is possible. Later only Today ends a stop. */
    val canTakeBack: Boolean = false,
    /** The question about a warning sign just typed: coaching is paused until it is answered. */
    val signQuestion: SignQuestionWords? = null,
    /** The "no" to it is being saved. */
    val signSaving: Boolean = false,
    /** The "no" could not be saved: training is still stopped and the question still open. */
    val signFailed: Boolean = false,
    val style: AnswerStyle = AnswerStyle.NORMAL,
    val spentNanoUsd: Long = 0,
    val questions: Int = 0,
    /** Questions today that cost something; [CHAT_DAILY_QUESTIONS] is the most. */
    val askedToday: Int = 0,
    val turns: List<ChatTurn> = emptyList(),
    /** The ids of kept answers whose numbers are not the same any more. */
    val outdated: Set<Long> = emptySet(),
    val entry: ChatEntry = ChatEntry(),
    val suggestions: List<CoachQuestion> = emptyList(),
    val input: String = "",
    val pending: ChatPending? = null,
    val setup: ChatSetup = ChatSetup(),
    /** The facts a first question would send, as JSON, once the runner asks to see them. */
    val example: String? = null,
    /** Why a suggested change can no longer be opened. */
    val proposalGone: Boolean = false
) {
    val busy: Boolean get() = pending != null && pending.error == null

    val halted: Boolean get() = hold.closed

    /** Nothing more is sent today. The input stays: a warning sign can always be typed. */
    val limitReached: Boolean get() = enabled && askedToday >= CHAT_DAILY_QUESTIONS

    /** A question would be answered now. */
    val canAsk: Boolean get() = !loading && !busy && !halted && (demo || enabled)
    val nextQuestionNanoUsd: Long get() = expectedQuestionNanoUsd(spentNanoUsd, questions)
}

sealed interface ChatEvent {
    data class InputChanged(val text: String) : ChatEvent

    data object Send : ChatEvent

    /** A suggested question, with the words shown to the runner. */
    data class Suggested(val question: CoachQuestion, val text: String) : ChatEvent

    data object Cancel : ChatEvent

    data object RetryQuestion : ChatEvent

    data object DismissError : ChatEvent

    /** "That was a mistake", moments after a check-in. It never ends an older one. */
    data object TakeBack : ChatEvent

    /** The answer to the question about a warning sign just typed. */
    data class SignAnswered(val had: Boolean) : ChatEvent

    data class OpenProposal(val proposal: PlanProposal) : ChatEvent

    data class StyleChosen(val style: AnswerStyle) : ChatEvent

    data object DeleteConversation : ChatEvent

    data object ShowExample : ChatEvent

    data class Accepted(val accepted: Boolean) : ChatEvent

    data class KeyChanged(val key: String) : ChatEvent

    data object ToggleKeyVisible : ChatEvent

    data object TurnOn : ChatEvent

    data object TurnOff : ChatEvent

    data object RetryLoad : ChatEvent
}

/** The plan editor holds the proposal now: open it. */
data object OpenPlanEditor

/**
 * The coach chat (RVP). The order in [answer] is the safety contract: the runner's words are screened first, and only a
 * clean question, outside demo mode, with the runner's consent and key, is ever sent.
 */
@HiltViewModel
class ChatViewModel @Inject constructor(
    private val prefs: UserPreferences,
    private val secrets: SecretStore,
    private val store: ChatStore,
    private val source: ChatFactsSource,
    private val engine: ChatEngine,
    private val checkIn: CoachCheckIn,
    private val answers: ChatAnswers,
    preview: Optional<CoachPlanPreview>,
    private val clock: StrideClock
) : ViewModel() {
    private val state = MutableStateFlow(ChatUiState())
    val uiState: StateFlow<ChatUiState> = state.asStateFlow()

    private val effectChannel = Channel<OpenPlanEditor>(Channel.BUFFERED)
    val effects: Flow<OpenPlanEditor> = effectChannel.receiveAsFlow()

    private val planPreview: CoachPlanPreview? = preview.getOrNull()
    private val retryable = Retryable()
    private var askJob: Job? = null
    private var recheckJob: Job? = null

    /** Whose chat the screen shows; null until it is read. */
    private var shown: ChatSpace? = null

    /** The chat whose own stop was already given to the check-in, once. */
    private var handedOver: ChatSpace? = null

    /** The open question about a warning sign typed here. With this screen gone it is not answered: the stop stays. */
    private var openQuestion: OpenQuestion? = null

    /** [left]: the illness in the rest of the message, for after a "no". The words themselves are not needed. */
    private class OpenQuestion(val question: SignQuestion, val left: IllnessKind)

    /** The chat's own stop that was seen while the check-in was stopped too: it ends with that one. */
    private var stoppedWith: OwnStop? = null

    private data class OwnStop(val space: ChatSpace, val day: String, val clearances: Int?)

    private class Loaded(
        val demo: Boolean,
        val explain: Boolean,
        val hasKey: Boolean,
        val stored: ChatStored,
        val checkIn: CheckInHoldState,
        val pain: CheckInPhase?,
        /** [checkIn] is of the same side, demo or real, as the settings. */
        val sameSide: Boolean
    ) {
        private val usable = hasKey && !demo
        val enabled = usable && stored.consent
        val askAgain = usable && stored.askAgain
        val explainOnly = usable && explain && !enabled && !askAgain
        val offDeletesKey = usable && !explain
    }

    init {
        viewModelScope.launch {
            retryable.flow(onError = { null }) {
                combine(
                    prefs.settings,
                    secrets.hasAnthropicKey,
                    store.stored,
                    checkIn.hold,
                    checkIn.pain
                ) { settings, hasKey, stored, followed, pain ->
                    // Read again: these do not change in the same moment. The way back ends when either says so.
                    val now = checkIn.current().let { it.copy(canTakeBack = it.canTakeBack && followed.canTakeBack) }
                    Loaded(settings.demoMode, settings.coachEnabled, hasKey, stored, now, pain, checkIn.demo == settings.demoMode)
                }
            }.collect { loaded ->
                show(loaded)
                loaded?.let { quietly("a kept stop") { settle(it) } }
            }
        }
    }

    private fun show(loaded: Loaded?) {
        if (loaded == null) {
            state.update { it.copy(loading = false, loadFailed = true) }
            return
        }
        val stored = loaded.stored
        val space = stored.space(loaded.demo)
        val opened = shown != space
        if (shown != null && opened) startOver()
        shown = space
        val hold = holdOf(stored.of(space), loaded.checkIn, loaded.pain)
        val held = state.value.hold != hold
        state.update {
            it.copy(
                loading = false,
                loadFailed = false,
                demo = loaded.demo,
                enabled = loaded.enabled,
                explainOnly = loaded.explainOnly,
                askAgain = loaded.askAgain,
                offDeletesKey = loaded.offDeletesKey,
                hasKey = loaded.hasKey,
                hold = hold,
                // Its dates are the illness's own: not said for a hold that pain made stricter.
                checkIn = loaded.checkIn.hold?.takeIf { loaded.checkIn.chatHold() == hold },
                painToo = loaded.pain != null,
                // Not for a stop only the chat kept: the last check-in is then another one.
                // Its stop ended elsewhere: nothing is left to ask.
                signQuestion = it.signQuestion.takeIf { _ -> hold.closed || !it.halted },
                canTakeBack = loaded.checkIn.canTakeBack && loaded.checkIn.chatHold() == hold,
                style = if (loaded.demo) AnswerStyle.NORMAL else stored.style,
                spentNanoUsd = if (loaded.demo) 0 else stored.spentNanoUsd,
                questions = if (loaded.demo) 0 else stored.questions,
                askedToday = if (loaded.demo) 0 else stored.askedOn(today()),
                turns = stored.of(space).turns
            )
        }
        if (held) suggest(state.value.entry)
        if (held || opened) recheck()
    }

    /** The screen is in front again, maybe after a sync or on another day. */
    fun refresh() {
        viewModelScope.launch {
            val stored = quietly("settings") {
                store.keepLimitDay(today())
                store.stored.first()
            } ?: return@launch
            state.update { it.copy(askedToday = if (it.demo) 0 else stored.askedOn(today())) }
        }
        recheck()
    }

    /** Reads again what each kept answer was based on, and marks those whose numbers have changed. What cannot be read is not marked. */
    private fun recheck() {
        recheckJob?.cancel()
        recheckJob = viewModelScope.launch {
            val turns = state.value.turns.filter { it.calls.isNotEmpty() }
            val now = turns.flatMap { it.calls }.distinct().associateWith { call -> quietly("kept facts") { source.run(call) } }
            val outdated = turns.filter { turn ->
                turn.calls.zip(turn.facts).any { (call, then) -> now[call]?.sameNumbers(then) == false }
            }
            state.update { s -> s.copy(outdated = outdated.map { it.id }.toSet()) }
        }
    }

    /**
     * A stop only the chat kept, because the check-in could not take it. Only the check-in can end a stop, so it is given
     * to it again, once; and when a stop it did hold ends there, or a clearance was confirmed after this one was typed, the
     * chat's own ends too. When it is not known which came first, the stop stays.
     */
    private suspend fun settle(loaded: Loaded) {
        if (!loaded.sameSide) return
        val space = loaded.stored.space(loaded.demo)
        val own = loaded.stored.of(space).let { kept -> kept.haltedOn?.let { OwnStop(space, it, kept.haltedAfter) } }
        val hold = loaded.checkIn.chatHold()
        val ended = own != null && own == stoppedWith && !hold.closed
        if (hold == ChatHold.STOPPED) {
            stoppedWith = own
        } else if (!hold.closed) {
            stoppedWith = null
        }
        when {
            own == null -> Unit

            ended || clearedSince(own) -> store.setHaltedOn(null, space)

            handedOver != space -> {
                handedOver = space
                viewModelScope.launch {
                    if (quietly("check-in") { checkIn.stopForWords() } != null) store.setHaltedOn(null, space)
                }
            }
        }
    }

    /** A clearance was confirmed on Today after [own] was typed. */
    private suspend fun clearedSince(own: OwnStop): Boolean {
        val typedAfter = own.clearances ?: return false
        val now = quietly("clearances") { checkIn.clearances() } ?: return false
        return now > typedAfter && sameSide(own.space)
    }

    /** Whatever was typed, asked, opened or suggested belongs to the data it was about: another space starts without it. */
    private fun startOver() {
        askJob?.cancel()
        recheckJob?.cancel()
        planPreview?.take()
        openQuestion = null
        state.update {
            it.copy(
                input = "",
                signQuestion = null,
                signSaving = false,
                signFailed = false,
                pending = null,
                setup = ChatSetup(),
                example = null,
                proposalGone = false,
                suggestions = emptyList(),
                outdated = emptySet()
            )
        }
        setEntry(ChatEntry())
    }

    /** Whose chat it is, read now and not from the screen. */
    private suspend fun space(): ChatSpace = store.stored.first().space(prefs.current().demoMode)

    fun setEntry(entry: ChatEntry) {
        state.update { it.copy(entry = entry) }
        suggest(entry)
    }

    private fun suggest(entry: ChatEntry) {
        viewModelScope.launch {
            val situation = quietly("situation") { source.situation() } ?: ChatSituation()
            val suggestions = suggestQuestions(situation.copy(canPropose = planPreview != null, entry = entry.question))
            state.update { it.copy(suggestions = suggestions) }
        }
    }

    fun onEvent(event: ChatEvent) {
        when (event) {
            is ChatEvent.InputChanged -> state.update { it.copy(input = event.text.take(MAX_QUESTION)) }

            ChatEvent.Send -> ask(state.value.input, null)

            is ChatEvent.Suggested -> ask(event.text, event.question)

            ChatEvent.Cancel -> cancel()

            ChatEvent.RetryQuestion -> state.value.pending?.takeIf { it.error != null }?.let { ask(it.question, it.preset) }

            ChatEvent.DismissError -> state.update { it.copy(pending = null, input = it.input.ifEmpty { it.pending?.question.orEmpty() }) }

            ChatEvent.TakeBack -> viewModelScope.launch {
                // The check-in decides whether it still can; what the chat kept follows it (settle).
                if (sameSide(space())) quietly("check-in") { checkIn.takeBack() }
            }

            is ChatEvent.SignAnswered -> answerSign(event.had)

            is ChatEvent.OpenProposal -> open(event.proposal)

            is ChatEvent.StyleChosen -> viewModelScope.launch { if (!prefs.current().demoMode) store.setStyle(event.style) }

            ChatEvent.DeleteConversation -> {
                cancel()
                // The next conversation counts its ids from the start again.
                recheckJob?.cancel()
                state.update { it.copy(input = "", outdated = emptySet()) }
                viewModelScope.launch { store.deleteTurns(space()) }
            }

            ChatEvent.RetryLoad -> {
                state.update { it.copy(loading = true, loadFailed = false) }
                retryable.retry()
            }

            else -> onSetupEvent(event)
        }
    }

    private fun onSetupEvent(event: ChatEvent) {
        when (event) {
            is ChatEvent.Accepted -> setup { it.copy(accepted = event.accepted, error = null) }
            is ChatEvent.KeyChanged -> setup { it.copy(keyInput = event.key, error = null) }
            ChatEvent.ToggleKeyVisible -> setup { it.copy(keyVisible = !it.keyVisible) }
            ChatEvent.TurnOn -> turnOn()
            ChatEvent.TurnOff -> turnOff()
            ChatEvent.ShowExample -> showExample()
            else -> Unit
        }
    }

    private fun setup(change: (ChatSetup) -> ChatSetup) = state.update { it.copy(setup = change(it.setup)) }

    private fun turnOn() {
        val current = state.value
        val key = current.setup.keyInput.trim()
        val problem = when {
            !current.setup.accepted -> UiText(R.string.coach_error_caveat)
            current.hasKey -> null
            else -> apiKeyProblem(key)
        }
        if (problem != null) {
            setup { it.copy(error = problem) }
            return
        }
        viewModelScope.launch {
            // The opt-in is for the runner's own data only.
            if (prefs.current().demoMode) return@launch
            // Stored encrypted; never logged. The explanations keep their own switch.
            if (!current.hasKey) secrets.saveAnthropicKey(key)
            store.setConsent(true)
            state.update { it.copy(setup = ChatSetup(), example = null) }
        }
    }

    private fun turnOff() {
        cancel()
        viewModelScope.launch {
            val settings = prefs.current()
            // A demo keeps the runner's own consent and key (the shell says so).
            if (settings.demoMode) return@launch
            val deletesKey = !settings.coachEnabled
            if (deletesKey && !secrets.mayDelete()) return@launch
            // Consent first, so the chat stays off even if deleting the key fails.
            store.setConsent(false)
            setup { ChatSetup() }
            if (deletesKey) secrets.clearAnthropicKey()
        }
    }

    private fun showExample() {
        viewModelScope.launch {
            val calls = state.value.entry.calls + EXAMPLE_CALLS
            val json = calls.mapNotNull { quietly("example") { source.run(it) } }.joinToString("\n\n") { prettyFacts(it) }
            state.update { it.copy(example = json) }
        }
    }

    private fun cancel() {
        val pending = state.value.pending
        askJob?.cancel()
        // The words go back to the input, so nothing typed is lost.
        if (pending != null) state.update { it.copy(pending = null, input = it.input.ifEmpty { pending.question }) }
    }

    private fun ask(text: String, preset: CoachQuestion?) {
        val question = text.trim().take(MAX_QUESTION)
        if (question.isEmpty() || !state.value.canAsk) return
        state.update { it.copy(pending = ChatPending(question, preset), input = "", proposalGone = false) }
        askJob = viewModelScope.launch {
            try {
                answer(question, preset)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (@Suppress("TooGenericExceptionCaught") e: Exception) {
                // Only the type: a message could quote the conversation.
                StrideLog.w(TAG, "question failed: ${e::class.simpleName}")
                fail(UiText(R.string.chat_error_unexpected))
            }
        }
    }

    private suspend fun answer(question: String, preset: CoachQuestion?) {
        // Read now, not from the screen's state: demo mode must never reach the network.
        val demo = prefs.current().demoMode
        val stored = store.stored.first()
        val space = stored.space(demo)
        val screen = screenChatText(question)
        if (screen.result != ChatScreening.CLEAR && !screen.result.refers) {
            // Not cancelled half-way: leaving the screen or the demo must not lose a stop.
            withContext(NonCancellable) { stop(question, screen, space) }
            return
        }
        // While a demo opens or closes, the data and the settings are briefly not of the same side: answer from neither.
        if (checkIn.demo != demo) {
            fail(UiText(R.string.chat_error_unexpected))
            return
        }
        val hold = holdOf(stored.of(space), checkIn.current(), checkIn.pain.first())
        if (hold.closed) {
            state.update { it.copy(pending = null) }
            return
        }
        when {
            // Fixed words, in a demo as well: nobody is asked.
            screen.result.refers -> {
                val answer = answers.referral(screen.result)
                finish(ChatTurn(day = today(), question = question, answer = answer, kind = ReplyKind.REFERRAL, hold = hold), space)
            }

            demo -> demoAnswer(question, preset, space, hold)

            else -> sendToCoach(question, stored, hold)
        }
    }

    private suspend fun sendToCoach(question: String, stored: ChatStored, hold: ChatHold) {
        val key = secrets.anthropicKey()
        store.keepLimitDay(today())
        val asked = stored.askedOn(today())
        when {
            !stored.consent || key == null -> fail(UiText(R.string.coach_error_key_missing))

            // The screen says so; the question goes back to the input for tomorrow.
            asked >= CHAT_DAILY_QUESTIONS ->
                state.update { it.copy(pending = null, askedToday = asked, input = it.input.ifEmpty { question }) }

            else -> coachAnswer(question, key, stored, hold)
        }
    }

    /** What [calls] read, each with its call; what cannot be read is left out. */
    private suspend fun read(calls: List<CoachToolCall>): List<Pair<CoachToolCall, ChatFacts>> =
        calls.mapNotNull { call -> source.run(call)?.let { call to it } }

    /** The check-in's own hold; a warning sign typed here also counts when the check-in could not take it. */
    private fun holdOf(kept: ChatConversation, checkedIn: CheckInHoldState, pain: CheckInPhase?): ChatHold =
        checkedIn.chatHold().or(pain).let { if (kept.haltedOn != null && !it.closed) ChatHold.STOPPED else it }

    /** A red flag, an illness or pain: fixed words, the existing check-in, and nothing sent. */
    private suspend fun stop(question: String, screen: ChatScreen, space: ChatSpace) {
        if (screen.result == ChatScreening.HALT) {
            if (sameSide(space)) handedOver = space
            val day = today()
            store.setHaltedOn(day, space)
            // Then what tells a later clearance from an earlier one; without it the stop stays.
            val clearances = if (sameSide(space)) quietly("clearances") { checkIn.clearances() } else null
            if (clearances != null && sameSide(space)) store.setHaltedOn(day, space, clearances)
        }
        // The halt above stands when the check-in fails or is the other side's; once it has the answer, only it decides.
        val reasons = screen.symptom?.takeIf { sameSide(space) }?.let { symptom ->
            quietly("check-in") {
                if (screen.result == ChatScreening.HALT) stopAndAsk(question, space) else checkIn.report(symptom)
            }
        }
        if (reasons != null && sameSide(space)) store.setHaltedOn(null, space)
        val answer = answers.safety(screen, reasons.orEmpty())
        finish(ChatTurn(day = today(), question = question, answer = answer, kind = ReplyKind.SAFETY), space)
    }

    /** Training stops first; the question about it comes with the answer, when core:shared has one: else the stop just stays. */
    private suspend fun stopAndAsk(typed: String, space: ChatSpace): List<String> {
        val stop = checkIn.stopForWords()
        if (sameSide(space) && shown == space) {
            val words = stop.question?.let { signQuestion(typed, SignSource.MESSAGE) }
            openQuestion = stop.question?.takeIf { words != null }?.let { OpenQuestion(it, illnessWithoutSign(typed)) }
            state.update { it.copy(signQuestion = words, signSaving = false, signFailed = false) }
        }
        return stop.reasons
    }

    /** What was typed is not sent after a "no" either: it still names a warning sign. A fever in it counts as if typed alone. */
    private fun answerSign(had: Boolean) {
        val open = openQuestion ?: return
        if (state.value.signSaving) return
        if (had) {
            closeQuestion()
            return
        }
        state.update { it.copy(signSaving = true, signFailed = false) }
        viewModelScope.launch {
            val answered = quietly("check-in") { checkIn.denySign(open.question, open.left) } != null
            when {
                // Another conversation's by now.
                openQuestion !== open -> Unit

                answered -> closeQuestion()

                // A "no" that is not saved ends nothing: the stop and its question stay.
                else -> state.update { it.copy(signSaving = false, signFailed = true) }
            }
        }
    }

    private fun closeQuestion() {
        openQuestion = null
        state.update { it.copy(signQuestion = null, signSaving = false, signFailed = false) }
    }

    /** Whether the check-in is [space]'s own: a demo's stop never reaches the real one, nor the other way round. */
    private fun sameSide(space: ChatSpace) = checkIn.demo == (space is ChatSpace.Demo)

    private suspend fun demoAnswer(question: String, preset: CoachQuestion?, space: ChatSpace, hold: ChatHold) {
        val entry = state.value.entry
        val matched = preset ?: matchQuestion(question) ?: entry.question
        val read = read(matched?.let { it.calls.ifEmpty { entry.calls } }.orEmpty())
        val facts = read.map { it.second }
        finish(
            ChatTurn(
                day = today(),
                question = question,
                answer = if (matched == null) answers.demoUnmatched() else answers.scripted(matched, facts, hold),
                kind = ReplyKind.DEMO,
                facts = facts,
                proposal = if (matched == CoachQuestion.MOVE_LONG_RUN) demoProposal(facts) else null,
                hold = hold,
                calls = read.map { it.first }
            ),
            space
        )
    }

    /** The demo's suggestion: the week's coming long run, one day later. Shown only when the plan editor could open it. */
    private suspend fun demoProposal(facts: List<ChatFacts>): PlanProposal? {
        if (planPreview == null) return null
        val longRun = facts.firstNotNullOfOrNull { f -> f.planWeek?.days?.firstOrNull { d -> d.sessions.any { it.type == "long" } } }
        val date = longRun?.date ?: return null
        val proposal = PlanProposal(PlanProposalKind.MOVE_SESSION, date, LocalDate.parse(date).plusDays(1).toString())
        return proposal.takeIf { source.proposalProblem(it) == null }
    }

    private suspend fun coachAnswer(question: String, key: String, stored: ChatStored, hold: ChatHold) {
        val day = today()
        val limit = source.limit(hold)
        val context = read(state.value.entry.calls)
        val ask = ChatAsk(
            apiKey = key,
            question = question,
            today = day,
            style = stored.style,
            history = history(stored.real.turns, day, hold),
            context = context.map { it.second },
            contextCalls = context.map { it.first },
            canPropose = planPreview != null,
            limit = limit
        )

        suspend fun asBefore() = !checkIn.demo && checkIn.current().chatHold().or(checkIn.pain.first()) == hold

        // Another check-in can shorten today and leave it easy: read once more before the whole answer is kept.
        suspend fun sameLimit() = source.limit(hold) == limit
        var counted = false
        // A check-in made or a demo opened meanwhile ends the answer; what was already billed is still counted.
        val answering = engine.ask(ask).takeWhile {
            it is ChatProgress.Spent || (asBefore() && (it !is ChatProgress.Answered || sameLimit()))
        }
        answering.collect { progress ->
            when (progress) {
                ChatProgress.Reading -> pending { it.copy(reading = true, text = "") }

                is ChatProgress.Writing -> pending { it.copy(text = progress.text) }

                // Paid for, whatever happens to the question.
                is ChatProgress.Spent -> withContext(NonCancellable) {
                    store.addUsage(progress.usage, firstOfQuestion = !counted, day = day)
                    counted = true
                }

                is ChatProgress.Failed -> fail(failure(progress))

                is ChatProgress.Answered -> finish(turn(question, day, progress, hold), ChatSpace.Real)

                is ChatProgress.OverLimit -> finish(
                    ChatTurn(
                        day = day,
                        question = question,
                        answer = answers.withinHold(progress.facts, hold),
                        kind = ReplyKind.FACTS,
                        facts = progress.facts,
                        hold = hold
                    ),
                    ChatSpace.Real
                )
            }
        }
        if (!asBefore() || !sameLimit()) {
            // The question goes back to the input: it can be asked again under the new hold.
            state.update { if (it.busy) it.copy(pending = null, input = it.input.ifEmpty { question }) else it }
        }
    }

    private fun turn(question: String, day: String, answered: ChatProgress.Answered, hold: ChatHold): ChatTurn {
        val rejected = answered.reply.rejected
        return ChatTurn(
            day = day,
            question = question,
            answer = if (rejected) answers.fromFacts(answered.facts) else answered.reply.text,
            kind = if (rejected) ReplyKind.FACTS else ReplyKind.COACH,
            removed = if (rejected) 0 else answered.reply.removed.size,
            facts = answered.facts,
            proposal = answered.proposal,
            hold = hold,
            calls = answered.calls
        )
    }

    private fun failure(failed: ChatProgress.Failed): UiText {
        val wait = failed.retryAfterSec
        return if (failed.error == CoachLlmError.RateLimited && wait != null) {
            UiText.plural(R.plurals.chat_error_wait, wait, wait)
        } else {
            failed.error.message
        }
    }

    /** Checks the suggestion against the plan as it is now, hands it to the editor and opens that. Applies nothing. */
    private fun open(proposal: PlanProposal) {
        val editor = planPreview ?: return
        viewModelScope.launch {
            // One that cannot be checked is not opened either.
            val fits = quietly("proposal") { source.proposalProblem(proposal) == null } ?: false
            if (!fits) {
                state.update { it.copy(proposalGone = true) }
            } else {
                editor.offer(proposal)
                effectChannel.send(OpenPlanEditor)
            }
        }
    }

    private suspend fun finish(turn: ChatTurn, space: ChatSpace) {
        withContext(NonCancellable) { store.add(turn, space) }
        state.update { it.copy(pending = null) }
    }

    private fun fail(error: UiText) = pending { it.copy(error = error, text = "", reading = false) }

    private fun pending(change: (ChatPending) -> ChatPending) = state.update { s -> s.copy(pending = s.pending?.let(change)) }

    private fun today(): String = clock.today().toString()

    @Suppress("TooGenericExceptionCaught") // best effort; cancellation is rethrown
    private suspend fun <T> quietly(what: String, block: suspend () -> T): T? = try {
        block()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (e: Exception) {
        StrideLog.w(TAG, "$what unavailable", e)
        null
    }

    companion object {
        const val MAX_QUESTION = 500

        /** Earlier questions of the day sent along, so a follow-up makes sense. */
        const val MAX_HISTORY = 4
        private const val TAG = "CoachChat"

        /** What a typical first question makes Claude ask for. */
        private val EXAMPLE_CALLS = listOf(
            CoachToolCall.Simple(CoachTool.TODAY),
            CoachToolCall.Simple(CoachTool.TRAINING_LOAD),
            CoachToolCall.RecentActivities(1)
        )

        /**
         * Today's answered questions only: older numbers are out of date, a safety question is never sent, and an answer from
         * before a check-in may offer what its [hold] forbids. One from a version that sent the runner's own answers is
         * left out: it may repeat them. So is a question the screen would stop now but did not when it was asked.
         */
        internal fun history(turns: List<ChatTurn>, day: String, hold: ChatHold = ChatHold.NONE): List<ChatExchange> =
            turns.filter { it.day == day && it.hold == hold && (it.kind == ReplyKind.COACH || it.kind == ReplyKind.FACTS) }
                .filterNot { turn -> turn.facts.any { it.hasOwnAnswers } }
                .filter { screenChatText(it.question).result == ChatScreening.CLEAR }
                .takeLast(MAX_HISTORY)
                .map { ChatExchange(it.question, it.answer, it.facts) }
    }
}

private val PRETTY = Json { prettyPrint = true }

/** [facts] exactly as sent, only spread over lines. */
internal fun prettyFacts(facts: ChatFacts): String =
    PRETTY.encodeToString(JsonElement.serializer(), Json.parseToJsonElement(facts.toJson()))
