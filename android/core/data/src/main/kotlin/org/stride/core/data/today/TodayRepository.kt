package org.stride.core.data.today

import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.transform
import org.stride.core.common.Dispatcher
import org.stride.core.common.StrideDispatchers
import org.stride.core.common.StrideLog
import org.stride.core.data.insights.InsightsRepository
import org.stride.core.data.plan.PlanAdaptation
import org.stride.core.data.plan.PlanProgressRepository
import org.stride.core.data.plan.PlanRepository
import org.stride.core.data.plan.SavedPlan
import org.stride.core.data.readiness.ReadinessRepository
import org.stride.core.data.repository.ActivityRepository
import org.stride.core.data.repository.WellnessRepository
import org.stride.core.data.sync.toTodayData
import org.stride.core.datastore.UserPreferences
import org.stride.core.datastore.UserSettings
import org.stride.core.model.UnitSystem
import org.stride.core.science.model.PlanProgress
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.plan.TodayAdaptation
import org.stride.core.shared.readiness.ReadinessScreenModel
import org.stride.core.shared.today.TodayAnswer
import org.stride.core.shared.today.TodayData
import org.stride.core.shared.today.TodayLastRun
import org.stride.core.shared.today.todayAnswer

/** Today as one consistent picture: [answer] is what to do, the rest is what it was worked out from. */
data class TodaySnapshot(
    val data: TodayData,
    val answer: TodayAnswer,
    val readiness: ReadinessScreenModel,
    val saved: SavedPlan,
    val progress: PlanProgress?,
    val settings: UserSettings
) {
    val plan: TrainingPlan? get() = (saved as? SavedPlan.Ready)?.stored?.plan
    val imperial: Boolean get() = settings.unitSystem == UnitSystem.IMPERIAL
}

/**
 * Today's one answer (RVP-020), for every screen that says what to run today: the Today tab and the session page read
 * the same [TodaySnapshot], so they cannot disagree.
 */
@Singleton
@Suppress("LongParameterList") // everything today is worked out from
class TodayRepository @Inject constructor(
    private val insights: InsightsRepository,
    private val activities: ActivityRepository,
    private val wellness: WellnessRepository,
    private val prefs: UserPreferences,
    private val adaptation: PlanAdaptation,
    private val plans: PlanRepository,
    private val progress: PlanProgressRepository,
    private val readiness: ReadinessRepository,
    @Dispatcher(StrideDispatchers.Default) private val dispatcher: CoroutineDispatcher
) {
    /** The plan, today's view of it and what is done. */
    private class PlanNow(val saved: SavedPlan, val today: TodayAdaptation?, val progress: PlanProgress?)

    // PLAN-064: today's adapted session comes from the adaptation loop's last run. Whenever the plan has none for its
    // id, revision and today (a new plan, a re-plan or an undo, a new day), compute it again (#910).
    private val adaptedToday: Flow<TodayAdaptation?> = adaptation.state.transform { s ->
        emit(s?.today)
        if (s != null && s.today == null) refreshToday()
    }.onStart { emit(null) }

    private val planNow: Flow<PlanNow> = combine(plans.saved, adaptedToday, progress.progress, ::PlanNow)

    /** Today, again whenever the data, the plan, a check-in, the settings or the date changes. */
    fun observe(): Flow<TodaySnapshot> = combine(
        insights.observeToday(),
        activities.observeActivities(),
        wellness.observeLatest(),
        prefs.settings,
        planNow
    ) { today, all, latest, settings, plan ->
        val adapted = plan.today.takeIf { plan.saved is SavedPlan.Ready }
        val lastRun = all.filter { it.activity.sport.isRun }.maxByOrNull { it.activity.startEpochSec }
        val data = today.toTodayData(adapted, latest).copy(
            isEmpty = all.isEmpty() && today.form == null,
            // Known before today's session is, so a plan is never passed over for the suggestion.
            hasPlan = plan.saved is SavedPlan.Ready,
            lastRun = lastRun?.let { TodayLastRun(it.activity, it.metrics?.load) }
        )
        val ready = readiness.screen(today, adapted)
        TodaySnapshot(
            data = data,
            answer = todayAnswer(data, plan.progress, ready.change, settings.unitSystem == UnitSystem.IMPERIAL),
            readiness = ready,
            saved = plan.saved,
            progress = plan.progress,
            settings = settings
        )
    }.flowOn(dispatcher)

    /**
     * The first open of a new day runs the adaptation loop (a process left alive overnight never re-runs
     * StrideApplication's); otherwise today's session is computed read-only. Best effort: without it the answer stays
     * "working it out".
     */
    @Suppress("TooGenericExceptionCaught") // best effort; cancellation is rethrown
    private suspend fun refreshToday() {
        try {
            if (adaptation.adaptIfNewDay()?.today == null) adaptation.todayView()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (e: Exception) {
            StrideLog.w("Today", "today's adapted session failed", e)
        }
    }
}
