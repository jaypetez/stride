package org.stride.feature.today

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.stride.core.common.Retryable
import org.stride.core.common.StrideClock
import org.stride.core.common.StrideLog
import org.stride.core.data.plan.PainDraft
import org.stride.core.data.plan.PlanSaveResult
import org.stride.core.data.plan.SignQuestion
import org.stride.core.data.readiness.ReadinessRepository
import org.stride.core.data.strength.StrengthRepository
import org.stride.core.data.strength.StrengthToday
import org.stride.core.data.sync.SyncController
import org.stride.core.data.sync.orLastFailure
import org.stride.core.data.today.TodayRepository
import org.stride.core.model.CheckInSymptom
import org.stride.core.science.plan.PainReport
import org.stride.core.shared.today.SignSource
import org.stride.core.shared.today.signQuestion
import org.stride.core.shared.today.withoutSign
import org.stride.core.ui.checkin.CheckInState
import org.stride.core.ui.checkin.PainDuration
import org.stride.core.ui.checkin.PainNote
import org.stride.core.ui.checkin.PainState

/** Today (RVP-021): the shared engine's one answer for the day, the sync, the check-in and the self-report. */
@HiltViewModel
class TodayViewModel @Inject constructor(
    private val today: TodayRepository,
    private val sync: SyncController,
    private val clock: StrideClock,
    private val readiness: ReadinessRepository,
    private val strength: StrengthRepository
) : ViewModel() {
    private val retryable = Retryable()
    private val checkIn = MutableStateFlow(CheckInState())
    private val pain = MutableStateFlow(PainState())
    private val painFirst = MutableStateFlow(false)
    private var painDraft: PainDraft? = null
    private var painReport: PainReport? = null

    /** Counts up when the check-in sheet is opened or closed: what an earlier one asked for is then not shown any more. */
    private var sheet = 0

    /** The open question about a warning sign in the note. With the sheet closed or this screen gone it is not answered: the stop stays. */
    private var openQuestion: SignQuestion? = null
    private val selfReportFailed = MutableStateFlow(false)
    private val holdNotChanged = Channel<Unit>(Channel.BUFFERED)

    /** A change to the kept check-in, such as deleting it, did not work: the screen says so, as the plan's does. */
    val holdFailures: Flow<Unit> = holdNotChanged.receiveAsFlow()

    val uiState: StateFlow<TodayUiState> = retryable.flow(onError = { TodayUiState(isLoading = false, loadFailed = true) }) {
        val content = combine(today.observe(), strengthToday()) { now, strength -> now to todayContent(now, strength) }
        val asked = combine(pain, painFirst, ::Pair)
        combine(content, sync.progress, checkIn, asked, selfReportFailed) { (now, content), progress, c, (p, first), failed ->
            val settings = now.settings
            TodayUiState(
                isLoading = false,
                content = content,
                // After process death the in-memory status is Idle; the persisted failure keeps the reason on screen.
                // Demo mode never syncs with Garmin, so a failure from a real sync does not apply to it.
                sync = progress.orLastFailure(settings.lastSyncFailure.takeUnless { settings.demoMode }),
                units = settings.unitSystem,
                demoMode = settings.demoMode,
                checkIn = c,
                hold = now.hold,
                pain = p,
                painFirst = first,
                selfReportFailed = failed
            )
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), TodayUiState())

    /** An extra on Today: the screen does not wait for it, or fail with it. */
    private fun strengthToday(): Flow<StrengthToday?> = strength.observeToday().onStart { emit(null) }.catch { e ->
        StrideLog.w("Today", "today's strength session failed", e)
        emit(null)
    }

    /** Pull-to-refresh. */
    fun refresh() = sync.syncNow()

    /** The note being typed in the pain check-in, as long as its sheet is open. */
    val painNote = PainNote()

    /** The error state's "Try again": subscribe to the data again. */
    fun retry() = retryable.retry()

    /** Opens or closes the check-in sheet; closing forgets the last answer. */
    fun setCheckInOpen(open: Boolean) {
        sheet++
        painDraft = null
        painReport = null
        openQuestion = null
        pain.value = PainState()
        painNote.text = ""
        painFirst.value = false
        checkIn.value = CheckInState(open = open)
    }

    /** Opens the check-in at the question about pain: the kept answer is due again, or stopped training. */
    fun openPainCheckIn() {
        setCheckInOpen(true)
        painFirst.value = true
    }

    /**
     * PLAN-064: the illness check-in. It never changes the plan: today's session follows the illness rules on this screen and
     * the plan screen for as long as the shared check-in state holds it; a cardiac red flag shows only the safety message.
     */
    fun checkIn(symptom: CheckInSymptom) {
        viewModelScope.launch {
            checkIn.update { it.copy(running = true, selected = symptom) }
            val outcome = runCatching { today.checkIn(symptom) }.getOrNull()
            checkIn.update { it.copy(running = false, outcome = outcome, failed = outcome == null) }
        }
    }

    /** "I tapped this by mistake": what was kept before the last answer is back. */
    fun takeBackCheckIn() = changeHold(stayOpen = true) { today.takeBackCheckIn() }

    /** Confirmed in the card's own question: a clinician has cleared the runner. */
    fun confirmCleared() = changeHold { today.confirmCleared() }

    fun deleteCheckIn() = changeHold { today.deleteCheckIn() }

    /** Deletes the saved pain answer: today is the saved plan's again. */
    fun deletePain() = changeHold { today.deletePain() }

    /** Deletes every saved answer that can be, in force or not. */
    fun deleteAnswers() = changeHold { today.deleteAnswers() }

    /** "Try again" on an answer that could not be saved. */
    fun saveAnswers() = changeHold(stayOpen = true) { today.saveAnswers() }

    /** Saves the eased plan of the kept pain answer; when the plan has just changed, its card shows the new one to confirm. */
    fun applyKeptPain() = changeHold { today.applyKeptPain() is PlanSaveResult.Saved }

    @Suppress("TooGenericExceptionCaught") // the hold stays, on screen too; cancellation is rethrown
    private fun changeHold(stayOpen: Boolean = false, change: suspend () -> Boolean) {
        viewModelScope.launch {
            try {
                // The sheet's last answer no longer holds; after a slip the right one can be given at once.
                if (change()) setCheckInOpen(stayOpen && checkIn.value.open) else holdNotChanged.send(Unit)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                StrideLog.w(TAG, "the check-in was not changed: ${e::class.simpleName}")
                holdNotChanged.send(Unit)
            }
        }
    }

    /** The pain check-in: today follows it at once, and the plan only when the athlete confirms ([applyPain]). */
    @Suppress("TooGenericExceptionCaught") // the sheet says it failed; cancellation is rethrown
    fun checkInPain(report: PainReport, since: PainDuration) {
        viewModelScope.launch {
            pain.value = PainState(running = true)
            openQuestion = null
            val asked = sheet
            val result = try {
                val dated = report.copy(since = clock.today().minusDays(since.days).toString())
                var question: SignQuestion? = null
                val draft = today.checkInPain(dated) { question = it }
                // The sheet was closed meanwhile: the answer is kept, but nothing of the note outlives the sheet.
                if (asked != sheet) return@launch
                painDraft = draft
                painReport = dated
                val words = question?.let { signQuestion(dated.note.orEmpty(), SignSource.NOTE) }
                openQuestion = question.takeIf { words != null }
                PainState(advice = draft.checkIn, asking = words)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                StrideLog.w(TAG, "the pain check-in failed: ${e::class.simpleName}")
                PainState(failed = true)
            }
            if (asked == sheet) pain.value = result
        }
    }

    /**
     * The answer to the question about a warning sign in the note. Training is stopped already, and stays so unless the runner
     * has not [had] it; then the rest of the check-in holds as answered. A "no" that is not saved ends nothing: the question stays.
     */
    @Suppress("TooGenericExceptionCaught") // the sheet says it failed; cancellation is rethrown
    fun answerSign(had: Boolean) {
        val question = openQuestion ?: return
        val report = painReport?.withoutSign() ?: return
        // A "no" is being saved.
        if (pain.value.running) return
        if (had) {
            openQuestion = null
            pain.update { it.copy(asking = null, signFailed = false) }
            return
        }
        pain.update { it.copy(running = true, signFailed = false) }
        val asked = sheet
        viewModelScope.launch {
            var ended = false
            try {
                val draft = today.denySign(question, report) { ended = true }
                if (asked != sheet) return@launch
                openQuestion = null
                if (draft == null) {
                    pain.update { it.copy(running = false, asking = null) }
                } else {
                    painDraft = draft
                    painReport = report
                    // "Answer again" must not start with the words just denied. First, as the form reads them when it is back.
                    painNote.text = ""
                    pain.value = PainState(advice = draft.checkIn)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                StrideLog.w(TAG, "the answer about a warning sign was not kept: ${e::class.simpleName}")
                if (asked != sheet) return@launch
                if (ended) {
                    openQuestion = null
                    pain.value = PainState(failed = true)
                } else {
                    pain.update { it.copy(running = false, signFailed = true) }
                }
            }
        }
    }

    /** Saves the eased plan the advice showed. When the plan changed meanwhile nothing is saved and it is asked again. */
    @Suppress("TooGenericExceptionCaught") // the sheet says it failed; cancellation is rethrown
    fun applyPain() {
        val draft = painDraft ?: return
        val report = painReport ?: return
        viewModelScope.launch {
            pain.update { it.copy(applying = true, planChanged = false) }
            pain.value = try {
                when (today.applyPain(draft)) {
                    is PlanSaveResult.Saved -> PainState(advice = draft.checkIn, applied = true)

                    // Nothing was saved: the advice for the plan as it is now, to confirm again.
                    PlanSaveResult.PlanChanged -> {
                        val fresh = today.checkInPain(report)
                        painDraft = fresh
                        PainState(advice = fresh.checkIn, planChanged = true)
                    }

                    PlanSaveResult.NothingToSave -> PainState(failed = true)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                StrideLog.w(TAG, "the plan was not eased: ${e::class.simpleName}")
                PainState(failed = true)
            }
        }
    }

    /** Whether today's run replaced the planned session. */
    @Suppress("TooGenericExceptionCaught") // the question stays on screen; cancellation is rethrown
    fun answerRunReplacedSession(replaced: Boolean) {
        viewModelScope.launch {
            try {
                today.runReplacedSession(replaced)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                StrideLog.w(TAG, "today's session was not marked", e)
            }
        }
    }

    /** The 10-second self-report, each answer 1 to 5. It can ease today's session, never add to it. */
    @Suppress("TooGenericExceptionCaught") // the card says it failed; cancellation is rethrown
    fun saveSelfReport(energy: Int, soreness: Int, stress: Int) {
        viewModelScope.launch {
            selfReportFailed.value = try {
                readiness.saveSelfReport(energy, soreness, stress)
                false
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                StrideLog.w(TAG, "the self-report was not saved", e)
                true
            }
        }
    }

    private companion object {
        const val STOP_TIMEOUT_MS = 5_000L
        const val TAG = "Today"
    }
}
