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
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.transform
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.stride.core.common.Retryable
import org.stride.core.common.StrideLog
import org.stride.core.data.insights.InsightsRepository
import org.stride.core.data.insights.TodayInsights
import org.stride.core.data.insights.deltaFrom
import org.stride.core.data.plan.PlanAdaptation
import org.stride.core.data.repository.ActivityRepository
import org.stride.core.data.repository.WellnessRepository
import org.stride.core.data.sync.SyncController
import org.stride.core.data.sync.orLastFailure
import org.stride.core.datastore.UserPreferences
import org.stride.core.model.ActivityWithMetrics
import org.stride.core.model.CheckInSymptom
import org.stride.core.model.DailyWellness
import org.stride.core.science.model.WorkoutSuggestion
import org.stride.core.science.model.WorkoutType
import org.stride.core.science.plan.TodayAdaptation
import org.stride.core.ui.checkin.CheckInState

@HiltViewModel
class TodayViewModel @Inject constructor(
    insights: InsightsRepository,
    activities: ActivityRepository,
    wellness: WellnessRepository,
    prefs: UserPreferences,
    private val sync: SyncController,
    private val adaptation: PlanAdaptation
) : ViewModel() {
    private val retryable = Retryable()
    private val checkIn = MutableStateFlow(CheckInState())

    val uiState: StateFlow<TodayUiState> = retryable.flow(onError = { TodayUiState(isLoading = false, loadFailed = true) }) {
        val base = combine(
            insights.observeToday(),
            activities.observeActivities(),
            wellness.observeLatest(),
            prefs.settings,
            sync.progress
        ) { today, all, latestWellness, settings, progress ->
            TodayUiState(
                isLoading = false,
                content = todayContent(today, all, latestWellness),
                // After process death the in-memory status is Idle; the persisted failure keeps the reason on screen.
                // Demo mode never syncs with Garmin, so a failure from a real sync does not apply to it.
                sync = progress.orLastFailure(settings.lastSyncFailure.takeUnless { settings.demoMode }),
                units = settings.unitSystem,
                demoMode = settings.demoMode
            )
        }
        // PLAN-064: today's adapted session comes from the adaptation loop's last run. Whenever the plan has none for its
        // id, revision and today (a new plan, a re-plan or an undo, a new day), compute it again (#910).
        val planState = adaptation.state.transform { s ->
            emit(s)
            if (s != null && s.today == null) refreshPlanToday()
        }
        combine(base, planState.onStart { emit(null) }, checkIn) { state, plan, c ->
            state.copy(hasPlan = plan != null, planToday = plan?.today?.let(::planToday), checkIn = c)
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), TodayUiState())

    /**
     * The first open of a new day runs the adaptation loop (a process left alive overnight never re-runs
     * StrideApplication's); otherwise today's session is computed read-only. Best effort: without it the card keeps
     * its loading text.
     */
    @Suppress("TooGenericExceptionCaught") // best effort; cancellation is rethrown
    private suspend fun refreshPlanToday() {
        try {
            if (adaptation.adaptIfNewDay()?.today == null) adaptation.todayView()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (e: Exception) {
            StrideLog.w(TAG, "today's adapted session failed", e)
        }
    }

    /** Pull-to-refresh. */
    fun refresh() = sync.syncNow()

    /** The error state's "Try again": subscribe to the data again. */
    fun retry() = retryable.retry()

    /** PLAN-064: opens or closes the illness check-in sheet; closing forgets the last answer. */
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

    private companion object {
        const val STOP_TIMEOUT_MS = 5_000L
        const val TAG = "Today"
    }
}

/** What Today's plan card shows from the adaptation loop's view of today (PLAN-064). */
internal fun planToday(view: TodayAdaptation): PlanTodayUi {
    val titles = { list: List<WorkoutSuggestion>? ->
        list.orEmpty().filter { it.type != WorkoutType.REST }.map { it.title }
    }
    val sessions = titles(view.today)
    val planned = titles(view.planned)
    return PlanTodayUi(
        date = view.date,
        sessions = if (view.halted) emptyList() else sessions,
        planned = planned.takeIf { !view.halted && it != sessions }.orEmpty(),
        deferredTitle = view.deferred?.title,
        deferredTo = view.deferred?.to,
        reasons = view.reasons,
        halted = view.halted,
        illness = view.illness
    )
}

/** Maps the computed insights to what Today shows; null when there is nothing to show yet. */
internal fun todayContent(today: TodayInsights, activities: List<ActivityWithMetrics>, wellness: DailyWellness?): TodayContent? {
    if (activities.isEmpty() && today.form == null) return null
    return TodayContent(
        today = today.today,
        form = today.form,
        band = today.band,
        acwr = today.acwr,
        acwrFlag = today.acwrFlag,
        lastRun = activities.filter { it.activity.sport.isRun }.maxByOrNull { it.activity.startEpochSec },
        thisWeek = today.thisWeek,
        lastWeek = today.lastWeek,
        weekDelta = today.thisWeek.deltaFrom(today.lastWeek),
        wellness = wellness,
        nextWorkout = today.nextWorkout,
        readiness = today.readiness
    )
}
