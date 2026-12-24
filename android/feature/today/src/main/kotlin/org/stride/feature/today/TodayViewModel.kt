package org.stride.feature.today

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.stride.core.common.Retryable
import org.stride.core.common.StrideLog
import org.stride.core.data.plan.PlanAdaptation
import org.stride.core.data.readiness.ReadinessRepository
import org.stride.core.data.sync.SyncController
import org.stride.core.data.sync.orLastFailure
import org.stride.core.data.today.TodayRepository
import org.stride.core.model.CheckInSymptom
import org.stride.core.ui.checkin.CheckInState

/** Today (RVP-021): the shared engine's one answer for the day, the sync, the check-in and the self-report. */
@HiltViewModel
class TodayViewModel @Inject constructor(
    today: TodayRepository,
    private val sync: SyncController,
    private val adaptation: PlanAdaptation,
    private val readiness: ReadinessRepository
) : ViewModel() {
    private val retryable = Retryable()
    private val checkIn = MutableStateFlow(CheckInState())
    private val selfReportFailed = MutableStateFlow(false)

    val uiState: StateFlow<TodayUiState> = retryable.flow(onError = { TodayUiState(isLoading = false, loadFailed = true) }) {
        val content = today.observe().map { it.settings to todayContent(it) }
        combine(content, sync.progress, checkIn, selfReportFailed) { (settings, content), progress, c, failed ->
            TodayUiState(
                isLoading = false,
                content = content,
                // After process death the in-memory status is Idle; the persisted failure keeps the reason on screen.
                // Demo mode never syncs with Garmin, so a failure from a real sync does not apply to it.
                sync = progress.orLastFailure(settings.lastSyncFailure.takeUnless { settings.demoMode }),
                units = settings.unitSystem,
                demoMode = settings.demoMode,
                checkIn = c,
                selfReportFailed = failed
            )
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), TodayUiState())

    /** Pull-to-refresh. */
    fun refresh() = sync.syncNow()

    /** The error state's "Try again": subscribe to the data again. */
    fun retry() = retryable.retry()

    /** Opens or closes the check-in sheet; closing forgets the last answer. */
    fun setCheckInOpen(open: Boolean) = checkIn.update { CheckInState(open = open) }

    /**
     * PLAN-064: the illness check-in. Read-only: today's session follows the illness rules on this screen and the plan
     * screen until the app restarts or the athlete checks in again; a cardiac red flag shows only the safety message.
     */
    fun checkIn(symptom: CheckInSymptom) {
        viewModelScope.launch {
            checkIn.update { it.copy(running = true, selected = symptom) }
            val outcome = runCatching { adaptation.checkIn(symptom) }.getOrNull()
            checkIn.update { it.copy(running = false, outcome = outcome, failed = outcome == null) }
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
