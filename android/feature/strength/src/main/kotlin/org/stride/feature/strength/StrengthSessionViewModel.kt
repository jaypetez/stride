package org.stride.feature.strength

import androidx.compose.runtime.Immutable
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.assisted.Assisted
import dagger.assisted.AssistedFactory
import dagger.assisted.AssistedInject
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.Duration
import java.time.Instant
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.stride.core.common.StrideClock
import org.stride.core.common.StrideLog
import org.stride.core.data.strength.StrengthFeel
import org.stride.core.data.strength.StrengthRepository
import org.stride.core.science.strength.StrengthSession
import org.stride.core.science.strength.StrengthStep
import org.stride.core.science.strength.StrengthStepKind
import org.stride.core.science.strength.strengthSession
import org.stride.core.science.strength.strengthSteps

enum class SessionStage {
    /** What the session holds, before it starts. */
    PREVIEW,
    ACTIVE,

    /** How it felt, then save. */
    FEEL,

    /** Pain is logged and strength is paused; it can be taken back here. */
    REPORTED,

    /** Logged or thrown away: the screen closes. */
    CLOSED
}

enum class StrengthLevel { EASIER, STANDARD, HARDER }

@Immutable
data class StrengthSessionUiState(
    /** Null for an id the library does not know. */
    val session: StrengthSession?,
    val steps: List<StrengthStep> = emptyList(),
    val stage: SessionStage = SessionStage.PREVIEW,
    val index: Int = 0,
    /** The countdown of a timed set, a rest or getting ready; null for a set counted in reps. */
    val remainingSec: Int? = null,
    /** The few seconds to get into position before a timed set. */
    val preparing: Boolean = false,
    val paused: Boolean = false,
    /** The sets done, as indices into [steps]; a skipped set is not in it. */
    val done: Set<Int> = emptySet(),
    /** The chosen way to do an exercise, by exercise id. */
    val levels: Map<String, StrengthLevel> = emptyMap(),
    /** Every step has been passed. */
    val finished: Boolean = false,
    val feel: StrengthFeel? = null,
    val saving: Boolean = false,
    val saveFailed: Boolean = false
) {
    val step: StrengthStep? get() = steps.getOrNull(index)
    val totalSets: Int get() = steps.count { it.kind == StrengthStepKind.WORK }
}

/**
 * Follows one session step by step (RVP): sets counted in reps wait for a tap, timed sets and rests count down and move
 * on by themselves. The position survives the app being closed by the system; the log is written once, at the end.
 */
@HiltViewModel(assistedFactory = StrengthSessionViewModel.Factory::class)
class StrengthSessionViewModel @AssistedInject constructor(
    @Assisted sessionId: String,
    private val repository: StrengthRepository,
    private val clock: StrideClock,
    private val saved: SavedStateHandle
) : ViewModel() {
    /** Swapped for virtual time in tests. */
    internal var timeSource: TimeSource = TimeSource.Monotonic

    private val state = MutableStateFlow(
        strengthSession(sessionId).let { StrengthSessionUiState(session = it, steps = it?.let { s -> strengthSteps(s.items) }.orEmpty()) }
    )
    val uiState: StateFlow<StrengthSessionUiState> = state.asStateFlow()

    private var timer: Job? = null

    /** The entry [undoReport] takes back. */
    private var loggedId: Long? = null

    init {
        val index = saved.get<Int>(KEY_INDEX)
        if (index != null && index in state.value.steps.indices) {
            // Back after the system closed the app: wait, paused, where the athlete was.
            state.update { it.copy(stage = SessionStage.ACTIVE, done = saved.get<IntArray>(KEY_DONE)?.toSet().orEmpty()) }
            enter(index, paused = true)
        }
    }

    fun start() {
        if (state.value.stage != SessionStage.PREVIEW || state.value.steps.isEmpty()) return
        saved[KEY_STARTED] = clock.now().toString()
        state.update { it.copy(stage = SessionStage.ACTIVE) }
        enter(0)
    }

    /** A set counted in reps is done. */
    fun setDone() {
        val now = state.value
        if (now.stage == SessionStage.ACTIVE && now.step?.kind == StrengthStepKind.WORK && now.remainingSec == null) completeStep()
    }

    /** Moves on without counting the set; also ends a rest early. */
    fun skip() {
        if (state.value.stage == SessionStage.ACTIVE) next()
    }

    /** Back to the set before this one. */
    fun previous() {
        val now = state.value
        if (now.stage != SessionStage.ACTIVE) return
        val index = (now.index - 1 downTo 0).firstOrNull { now.steps[it].kind == StrengthStepKind.WORK } ?: 0
        state.update { it.copy(done = it.done - index) }
        enter(index)
    }

    fun pauseOrResume() {
        val now = state.value
        val left = now.remainingSec ?: return
        if (now.stage != SessionStage.ACTIVE) return
        if (now.paused) {
            countDown(left)
        } else {
            timer?.cancel()
            state.update { it.copy(paused = true) }
        }
    }

    fun setLevel(exerciseId: String, level: StrengthLevel) = state.update { it.copy(levels = it.levels + (exerciseId to level)) }

    /** Ends early, or asks how it felt with [hurts] already chosen. Nothing is saved yet. */
    fun stop(hurts: Boolean = false) {
        if (state.value.stage != SessionStage.ACTIVE) return
        timer?.cancel()
        state.update { it.copy(stage = SessionStage.FEEL, paused = false, feel = if (hurts) StrengthFeel.HURT else it.feel) }
    }

    /** Back into a session that was stopped early. */
    fun keepGoing() {
        val now = state.value
        if (now.stage != SessionStage.FEEL || now.finished || now.saving) return
        state.update { it.copy(stage = SessionStage.ACTIVE, feel = null, saveFailed = false) }
        enter(now.index, paused = true)
    }

    fun setFeel(feel: StrengthFeel) = state.update { it.copy(feel = feel) }

    /** Logs the session, then closes; after a pain report it first shows what follows, with an undo. */
    fun save() {
        val now = state.value
        val session = now.session ?: return
        if (now.stage != SessionStage.FEEL || now.saving) return
        write {
            loggedId = repository.log(
                sessionId = session.id,
                durationSec = elapsedSec(session),
                completed = StrengthRepository.countsAsDone(now.done.size, now.totalSets),
                feel = now.feel
            )
            if (now.feel == StrengthFeel.HURT) {
                saved.remove<Int>(KEY_INDEX)
                state.update { it.copy(stage = SessionStage.REPORTED, saving = false) }
            } else {
                close()
            }
        }
    }

    /** "Something hurt" was a mistake: takes the entry back and asks again how it felt. */
    fun undoReport() {
        val now = state.value
        val id = loggedId ?: return
        if (now.stage != SessionStage.REPORTED || now.saving) return
        write {
            repository.deleteLog(id)
            loggedId = null
            saved[KEY_INDEX] = now.index
            state.update { it.copy(stage = SessionStage.FEEL, feel = null, saving = false) }
        }
    }

    private fun write(block: suspend () -> Unit) {
        state.update { it.copy(saving = true, saveFailed = false) }
        viewModelScope.launch {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (@Suppress("TooGenericExceptionCaught") e: Exception) {
                StrideLog.w(TAG, "the strength log could not be changed", e)
                state.update { it.copy(saving = false, saveFailed = true) }
            }
        }
    }

    fun discard() {
        if (state.value.stage == SessionStage.FEEL && !state.value.saving) close()
    }

    private fun close() {
        saved.remove<Int>(KEY_INDEX)
        state.update { it.copy(stage = SessionStage.CLOSED, saving = false) }
    }

    private fun completeStep() {
        state.update { if (it.step?.kind == StrengthStepKind.WORK) it.copy(done = it.done + it.index) else it }
        next()
    }

    private fun next() {
        val now = state.value
        if (now.index < now.steps.lastIndex) {
            enter(now.index + 1)
        } else {
            timer?.cancel()
            state.update { it.copy(stage = SessionStage.FEEL, finished = true, remainingSec = null, paused = false) }
        }
    }

    private fun enter(index: Int, paused: Boolean = false) {
        timer?.cancel()
        val step = state.value.steps[index]
        val preparing = step.kind == StrengthStepKind.WORK && step.seconds != null
        val seconds = if (preparing) GET_READY_SEC else step.seconds
        state.update { it.copy(index = index, preparing = preparing, remainingSec = seconds, paused = paused && seconds != null) }
        saved[KEY_INDEX] = index
        saved[KEY_DONE] = state.value.done.toIntArray()
        if (seconds != null && !paused) countDown(seconds)
    }

    /** Follows the clock, not the number of ticks, so a phone that dozed off catches up. */
    private fun countDown(seconds: Int) {
        timer?.cancel()
        state.update { it.copy(remainingSec = seconds, paused = false) }
        timer = viewModelScope.launch {
            val end = timeSource.markNow() + seconds.seconds
            var left = seconds
            while (left > 0) {
                // The time until the display should show left - 1.
                delay(-(end - (left - 1).seconds).elapsedNow())
                left--
                state.update { it.copy(remainingSec = left) }
            }
            timeUp()
        }
    }

    private fun timeUp() {
        val now = state.value
        val work = now.step?.seconds
        if (now.preparing && work != null) {
            state.update { it.copy(preparing = false) }
            countDown(work)
        } else {
            completeStep()
        }
    }

    /** A session left open overnight must not log ten hours. */
    private fun elapsedSec(session: StrengthSession): Int {
        val started = saved.get<String>(KEY_STARTED)?.let(Instant::parse) ?: return session.estimatedSec
        return Duration.between(started, clock.now()).seconds.toInt().coerceIn(0, session.estimatedSec * MAX_OVERRUN)
    }

    @AssistedFactory
    interface Factory {
        fun create(sessionId: String): StrengthSessionViewModel
    }

    internal companion object {
        private const val TAG = "StrengthSession"
        private const val KEY_INDEX = "strength.index"
        private const val KEY_DONE = "strength.done"
        private const val KEY_STARTED = "strength.started"

        /** Time to get into position, or change sides, before a timed set. Engineering default. */
        const val GET_READY_SEC = 5

        /** The longest a session is logged as, times its estimate. Engineering default. */
        private const val MAX_OVERRUN = 3
    }
}
