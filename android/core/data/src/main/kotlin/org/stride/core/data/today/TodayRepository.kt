package org.stride.core.data.today

import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.transform
import kotlinx.coroutines.flow.update
import org.stride.core.common.Dispatcher
import org.stride.core.common.StrideDispatchers
import org.stride.core.common.StrideLog
import org.stride.core.common.StrideClock
import org.stride.core.data.insights.InsightsRepository
import org.stride.core.data.plan.PlanAdaptation
import org.stride.core.data.plan.PlanProgressRepository
import org.stride.core.data.plan.PlanRepository
import org.stride.core.data.plan.SavedPlan
import org.stride.core.data.readiness.ReadinessRepository
import org.stride.core.data.repository.ActivityRepository
import org.stride.core.data.repository.WellnessRepository
import org.stride.core.data.sync.toTodayData
import org.stride.core.data.plan.PainDraft
import org.stride.core.data.plan.PlanEditing
import org.stride.core.data.plan.PlanSaveResult
import org.stride.core.datastore.UserPreferences
import org.stride.core.datastore.UserSettings
import org.stride.core.model.CheckInOutcome
import org.stride.core.model.CheckInSymptom
import org.stride.core.model.UnitSystem
import org.stride.core.science.model.PlanProgress
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.plan.PainLevel
import org.stride.core.science.plan.PainReport
import org.stride.core.science.plan.TodayAdaptation
import org.stride.core.shared.plan.PainCheckIn
import org.stride.core.shared.readiness.ReadinessScreenModel
import org.stride.core.shared.today.TodayAnswer
import org.stride.core.shared.today.TodayData
import org.stride.core.shared.today.TodayLastRun
import org.stride.core.shared.today.answerAfterPain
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
    private val editing: PlanEditing,
    private val clock: StrideClock,
    @Dispatcher(StrideDispatchers.Default) private val dispatcher: CoroutineDispatcher
) {
    /** The plan, today's view of it and what is done. */
    private class PlanNow(val saved: SavedPlan, val today: TodayAdaptation?, val progress: PlanProgress?, val pain: Pair<String, PainCheckIn>?)

    // PLAN-064: today's adapted session comes from the adaptation loop's last run. Whenever the plan has none for its
    // id, revision and today (a new plan, a re-plan or an undo, a new day), compute it again (#910).
    private val adaptedToday: Flow<TodayAdaptation?> = adaptation.state.transform { s ->
        emit(s?.today)
        if (s != null && s.today == null) refreshToday()
    }.onStart { emit(null) }

    /** Today's pain check-in; it is never stored, so it lasts until the app restarts or the athlete checks in again. */
    private val pain = MutableStateFlow<Pair<String, PainCheckIn>?>(null)

    private val planNow: Flow<PlanNow> = combine(plans.saved, adaptedToday, progress.progress, pain, ::PlanNow)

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
        val imperial = settings.unitSystem == UnitSystem.IMPERIAL
        val painToday = plan.pain?.takeIf { (day, _) -> day == data.today }?.second
        TodaySnapshot(
            data = data,
            answer = answerAfterPain(todayAnswer(data, plan.progress, ready.change, imperial), painToday, imperial),
            readiness = ready,
            saved = plan.saved,
            progress = plan.progress,
            settings = settings
        )
    }.flowOn(dispatcher)

    /**
     * The illness check-in (PLAN-064), read-only; null without a plan. Any answer without a red flag also lifts a stop
     * that a pain check-in made, as it lifts its own.
     */
    suspend fun checkIn(symptom: CheckInSymptom): CheckInOutcome? {
        val outcome = adaptation.checkIn(symptom)
        if (outcome != null && !outcome.halted) pain.update { p -> p?.takeIf { it.second.level != PainLevel.HALT } }
        return outcome
    }

    /**
     * The pain check-in: today's answer follows it at once ([answerAfterPain]), and the draft holds the eased plan to
     * confirm. A red flag in the note halts the plan too, so the plan screen, the widget and the coach stop with Today.
     */
    suspend fun checkInPain(report: PainReport): PainDraft {
        val draft = editing.previewPain(report)
        pain.value = clock.today().toString() to draft.checkIn
        if (draft.checkIn.level == PainLevel.HALT) adaptation.checkIn(CheckInSymptom.CARDIAC)
        return draft
    }

    /** Saves the eased plan of a pain check-in; today's session then comes from it. */
    suspend fun applyPain(draft: PainDraft): PlanSaveResult = editing.apply(draft)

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
