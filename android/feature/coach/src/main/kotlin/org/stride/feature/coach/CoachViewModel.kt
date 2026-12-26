package org.stride.feature.coach

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import org.stride.core.common.Retryable
import org.stride.core.common.StrideLog
import org.stride.core.datastore.SecretStore
import org.stride.core.datastore.UserPreferences
import org.stride.core.shared.coach.CheckedReply
import org.stride.core.shared.coach.CoachFacts
import org.stride.core.shared.coach.TrainingLimit
import org.stride.core.shared.coach.checkReplyNumbers
import org.stride.core.shared.coach.keepsToLimit
import org.stride.core.shared.metrics.MetricId
import org.stride.core.ui.UiText

enum class CoachSubject { ACTIVITY, TREND, PLAN, METRIC }

data class CoachUiState(
    val loading: Boolean = true,
    val enabled: Boolean = false,
    /** The explanations were turned on with an older note: ask before anything it did not name is sent. */
    val askNote: Boolean = false,
    val caveatAccepted: Boolean = false,
    val keyInput: String = "",
    val keyVisible: Boolean = false,
    val activityId: Long? = null,
    /** The Progress metric the coach was opened about (NAV-022); null when opened from anywhere else. */
    val metric: MetricId? = null,
    val subject: CoachSubject = CoachSubject.TREND,
    val facts: CoachFacts? = null,
    /** The day's limit that would go with [facts]; null without one, or while the note that names it is not accepted. */
    val limit: TrainingLimit? = null,
    val noData: Boolean = false,
    /** The safety layer stopped coaching today: its message replaces the facts, the button and any answer. */
    val safetyStop: SafetyStop? = null,
    val asking: Boolean = false,
    val answer: CheckedReply? = null,
    val error: UiText? = null,
    /** Settings could not be read; the screen shows an error with "Try again" (AUD-032). */
    val loadFailed: Boolean = false
)

sealed interface CoachEvent {
    data class CaveatAccepted(val accepted: Boolean) : CoachEvent

    data class KeyChanged(val key: String) : CoachEvent

    data object ToggleKeyVisible : CoachEvent

    data object Enable : CoachEvent

    data object Disable : CoachEvent

    /** The note as it is now was read and accepted: all it names may be sent. */
    data object AcceptNote : CoachEvent

    data class SubjectChosen(val subject: CoachSubject) : CoachEvent

    data object Ask : CoachEvent

    data object Retry : CoachEvent
}

/** Why [key] (trimmed) cannot be saved, or null. */
internal fun apiKeyProblem(key: String): UiText? = when {
    key.isEmpty() -> UiText(R.string.coach_error_key_empty)

    // An API key is printable ASCII with no spaces; anything else (a zero-width space, a smart quote,
    // a line break) cannot go in the x-api-key header (#912).
    !key.all { it in '!'..'~' } -> UiText(R.string.coach_error_key_characters)

    else -> null
}

@HiltViewModel
class CoachViewModel @Inject constructor(
    private val prefs: UserPreferences,
    private val secrets: SecretStore,
    private val factsSource: CoachFactsSource,
    private val llm: CoachLlm,
    private val chat: ChatStore
) : ViewModel() {
    private val state = MutableStateFlow(CoachUiState())
    val uiState: StateFlow<CoachUiState> = state.asStateFlow()
    private var factsJob: Job? = null
    private var askJob: Job? = null

    private val retryable = Retryable()

    init {
        viewModelScope.launch {
            // A check-in answered or cleared elsewhere, with this screen still open below: drop what it shows.
            var seen: ChatHold? = null
            factsSource.holds().catch { StrideLog.w(TAG, "the check-in could not be followed", it) }.collect { hold ->
                val changed = seen != null && seen != hold
                seen = hold
                if (changed || safetyStop() != state.value.safetyStop) {
                    askJob?.cancel()
                    state.update { it.copy(asking = false, answer = null) }
                    loadFacts()
                }
            }
        }
        viewModelScope.launch {
            retryable.flow(onError = { null }) {
                combine(prefs.settings, secrets.hasAnthropicKey) { settings, hasKey ->
                    val enabled = settings.coachEnabled && hasKey
                    // A demo sends nothing, and the runner's own choices stay out of it.
                    CoachChoices(enabled, askNote = enabled && !settings.coachNoteAccepted && !settings.demoMode)
                }
            }.collect { choices ->
                state.update {
                    if (choices == null) {
                        it.copy(loading = false, loadFailed = true)
                    } else {
                        it.copy(loading = false, loadFailed = false, enabled = choices.enabled, askNote = choices.askNote)
                    }
                }
            }
        }
    }

    /**
     * Called with the route's activity or metric: the coach then explains that activity, or that Progress metric
     * (NAV-022), by default; from the Plan tab, today in the plan. An id the engine does not know falls back to the fitness trend.
     */
    fun setSubject(activityId: Long?, metricId: String? = null, plan: Boolean = false) {
        val metric = metricId?.let(MetricId::of)
        val current = state.value
        if (current.activityId == activityId && current.metric == metric && current.facts != null) return
        val subject = when {
            metric != null -> CoachSubject.METRIC
            activityId != null -> CoachSubject.ACTIVITY
            plan -> CoachSubject.PLAN
            else -> CoachSubject.TREND
        }
        state.update { it.copy(activityId = activityId, metric = metric, subject = subject, answer = null) }
        loadFacts()
    }

    /** [setSubject] for a run. */
    fun setActivity(activityId: Long?) = setSubject(activityId)

    fun onEvent(event: CoachEvent) {
        when (event) {
            is CoachEvent.CaveatAccepted -> state.update { it.copy(caveatAccepted = event.accepted) }

            is CoachEvent.KeyChanged -> state.update { it.copy(keyInput = event.key, error = null) }

            CoachEvent.ToggleKeyVisible -> state.update { it.copy(keyVisible = !it.keyVisible) }

            CoachEvent.Enable -> enable()

            CoachEvent.Disable -> viewModelScope.launch {
                if (!secrets.mayDelete()) return@launch
                // Turn the coach off first, so it stays off even if deleting the key fails.
                prefs.setCoachEnabled(false)
                // The chat has its own consent and shares the key: a key added later must not switch it back on.
                chat.setConsent(false)
                secrets.clearAnthropicKey()
                state.update { it.copy(answer = null, caveatAccepted = false) }
            }

            CoachEvent.AcceptNote -> viewModelScope.launch {
                if (prefs.current().demoMode) return@launch
                prefs.acceptCoachNote()
                state.update { it.copy(error = null) }
                loadFacts()
            }

            is CoachEvent.SubjectChosen -> {
                // The reply in flight was asked for the old subject and checked against its facts: drop it. The old
                // facts go too, so Ask waits for the new subject's facts instead of sending the old ones.
                askJob?.cancel()
                state.update { it.copy(subject = event.subject, facts = null, noData = false, asking = false, answer = null, error = null) }
                loadFacts()
            }

            CoachEvent.Ask -> ask()

            CoachEvent.Retry -> {
                state.update { it.copy(loading = true, loadFailed = false) }
                retryable.retry()
            }
        }
    }

    private fun enable() {
        val current = state.value
        val key = current.keyInput.trim()
        val problem = apiKeyProblem(key)
        when {
            !current.caveatAccepted -> state.update { it.copy(error = UiText(R.string.coach_error_caveat)) }

            problem != null -> state.update { it.copy(error = problem) }

            else -> viewModelScope.launch {
                // Agreeing to explanations is not agreeing to the chat (RVP): a new key starts with the chat off.
                if (secrets.anthropicKey() == null) chat.setConsent(false)
                // Stored encrypted; never logged.
                secrets.saveAnthropicKey(key)
                prefs.acceptCoachNote()
                state.update { it.copy(keyInput = "", keyVisible = false, error = null) }
                // Now with what the note names.
                loadFacts()
            }
        }
    }

    /** Facts for the latest subject only: a newer request cancels the one in flight (AUD-030). */
    private fun loadFacts() {
        val current = state.value
        factsJob?.cancel()
        factsJob = viewModelScope.launch {
            val stop = safetyStop()
            if (stop != null) {
                state.update { it.copy(facts = null, noData = false, safetyStop = stop) }
                return@launch
            }
            val facts = try {
                when (current.subject) {
                    CoachSubject.ACTIVITY -> current.activityId?.let { factsSource.activity(it) }
                    CoachSubject.TREND -> factsSource.trend()
                    CoachSubject.PLAN -> factsSource.plan()
                    CoachSubject.METRIC -> current.metric?.let { factsSource.metric(it.wire) }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (@Suppress("TooGenericExceptionCaught") e: Exception) {
                StrideLog.w(TAG, "coach facts unavailable", e)
                null
            }
            val limit = if (prefs.current().coachNoteAccepted) trainingLimit() else null
            state.update { it.copy(facts = facts, limit = limit, noData = facts == null, safetyStop = null) }
        }
    }

    /** A failure to read the check-in counts as a check-in that cannot be read: it may have been a warning sign. */
    private suspend fun safetyStop(): SafetyStop? = try {
        factsSource.safetyStop()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (@Suppress("TooGenericExceptionCaught") e: Exception) {
        StrideLog.w(TAG, "the safety check could not be read", e)
        UNREADABLE_STOP
    }

    private fun ask() {
        val current = state.value
        val facts = current.facts
        if (current.asking || !current.enabled || facts == null) return
        state.update { it.copy(asking = true, error = null, answer = null) }
        askJob = viewModelScope.launch {
            // Checked again: the check-in may have been answered since the facts were read.
            safetyStop()?.let { stop ->
                state.update { it.copy(asking = false, facts = null, safetyStop = stop) }
                return@launch
            }
            // Read now, not from the screen's state: a demo never uses the runner's key or the network.
            val settings = prefs.current()
            if (settings.demoMode) {
                state.update { it.copy(asking = false) }
                return@launch
            }
            // The older note did not name the limit. Asking without it could explain more than the day allows: nothing is sent.
            val limit = trainingLimit()
            if (limit != null && !settings.coachNoteAccepted) {
                state.update { it.copy(asking = false, error = UiText(R.string.coach_error_caveat)) }
                return@launch
            }
            // Listed as it is sent: it may have changed since the facts were read.
            state.update { it.copy(limit = limit) }
            val key = secrets.anthropicKey()
            if (key == null) {
                state.update { it.copy(asking = false, error = UiText(R.string.coach_error_key_missing)) }
                return@launch
            }
            val result = llm.complete(key, COACH_SYSTEM_PROMPT, coachUserPrompt(facts, limit))
            // A subject change cancels this ask; never show its reply under the new subject.
            ensureActive()
            when (result) {
                is CoachLlmResult.Ok -> {
                    val checked = checkReplyNumbers(result.text, Json.parseToJsonElement(facts.toJson()))
                    val problem = overLimit(result.text, facts) ?: R.string.coach_error_numbers.takeIf { checked.rejected }
                    state.update {
                        if (problem != null) {
                            it.copy(asking = false, error = UiText(problem))
                        } else {
                            it.copy(asking = false, answer = checked)
                        }
                    }
                }

                is CoachLlmResult.Err -> state.update { it.copy(asking = false, error = result.error.message) }
            }
        }
    }

    /** What to say instead of [text] when it may go beyond what the check-in leaves; null when it surely does not. */
    private suspend fun overLimit(text: String, facts: CoachFacts): Int? {
        val limit = trainingLimit()
        return when {
            limit == null || keepsToLimit(text, limit, facts.plan?.paces) -> null
            limit.rests -> R.string.coach_error_over_rest
            else -> R.string.coach_error_over_easy
        }
    }

    /**
     * What the check-in leaves of today, for the prompt and for the check on its answer. The check reads it again: the
     * check-in may have changed since. One that cannot be read leaves nothing.
     */
    private suspend fun trainingLimit(): TrainingLimit? = try {
        factsSource.limit()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (@Suppress("TooGenericExceptionCaught") e: Exception) {
        StrideLog.w(TAG, "the check-in could not be read", e)
        TrainingLimit.REST
    }

    private class CoachChoices(val enabled: Boolean, val askNote: Boolean)

    private companion object {
        const val TAG = "Coach"
    }
}
