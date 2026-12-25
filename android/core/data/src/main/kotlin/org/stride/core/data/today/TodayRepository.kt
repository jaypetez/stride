package org.stride.core.data.today

import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.transform
import org.stride.core.common.Dispatcher
import org.stride.core.common.StrideDispatchers
import org.stride.core.common.StrideLog
import org.stride.core.data.insights.InsightsRepository
import org.stride.core.data.plan.CheckInHoldState
import org.stride.core.data.plan.PainDraft
import org.stride.core.data.plan.PlanAdaptation
import org.stride.core.data.plan.PlanEditing
import org.stride.core.data.plan.PlanProgressRepository
import org.stride.core.data.plan.PlanRepository
import org.stride.core.data.plan.PlanSaveResult
import org.stride.core.data.plan.SavedPlan
import org.stride.core.data.plan.planInHold
import org.stride.core.data.readiness.ReadinessRepository
import org.stride.core.data.repository.ActivityRepository
import org.stride.core.data.repository.WellnessRepository
import org.stride.core.data.sync.toTodayData
import org.stride.core.datastore.UserPreferences
import org.stride.core.datastore.UserSettings
import org.stride.core.model.CheckInOutcome
import org.stride.core.model.CheckInSymptom
import org.stride.core.model.UnitSystem
import org.stride.core.science.coach.IllnessKind
import org.stride.core.science.model.PlanProgress
import org.stride.core.science.model.PlanProgressAction
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.plan.PainLevel
import org.stride.core.science.plan.PainReport
import org.stride.core.science.plan.TodayAdaptation
import org.stride.core.shared.plan.PlanEditor
import org.stride.core.shared.readiness.ReadinessScreenModel
import org.stride.core.shared.today.TodayAnswer
import org.stride.core.shared.today.TodayData
import org.stride.core.shared.today.TodayLastRun
import org.stride.core.shared.today.answerAfterPain
import org.stride.core.shared.today.checkInWithoutPlan
import org.stride.core.shared.today.planAfterCheckIns
import org.stride.core.shared.today.runMayReplaceSession
import org.stride.core.shared.today.todayAnswer
import org.stride.core.shared.today.unreadableToday
import org.stride.core.shared.today.withTodaysRun

/** Today as one consistent picture: [answer] is what to do, the rest is what it was worked out from. */
data class TodaySnapshot(
    val data: TodayData,
    val answer: TodayAnswer,
    val readiness: ReadinessScreenModel,
    val saved: SavedPlan,
    val progress: PlanProgress?,
    val settings: UserSettings,
    /** The check-in that still counts: what it pauses, and how it ends. */
    val hold: CheckInHoldState,
    /** A run today is not matched to the plan: ask whether it replaced [answer]'s session before offering that. */
    val askIfDone: Boolean,
    private val heldPlan: TrainingPlan?,
    private val painPlan: TrainingPlan?
) {
    val plan: TrainingPlan? get() = (saved as? SavedPlan.Ready)?.stored?.plan

    /** [plan] with today's check-ins applied: what any screen may offer to run. */
    val shownPlan: TrainingPlan? get() = planAfterCheckIns(heldPlan, painPlan, ill = data.illness != IllnessKind.NONE)
    val imperial: Boolean get() = settings.unitSystem == UnitSystem.IMPERIAL
}

/**
 * Today's one answer (RVP-020), for every screen that says what to run today: the Today tab and the session page read
 * the same [TodaySnapshot], so they cannot disagree.
 */
@Singleton
@OptIn(ExperimentalCoroutinesApi::class)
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
    @Dispatcher(StrideDispatchers.Default) private val dispatcher: CoroutineDispatcher
) {
    /** The plan, today's view of it and what is done. */
    private class PlanNow(
        val saved: SavedPlan,
        val today: TodayAdaptation?,
        val progress: PlanProgress?,
        val pain: PainDraft?,
        val hold: CheckInHoldState
    )

    // PLAN-064: today's adapted session comes from the adaptation loop's last run. Whenever the plan has none for its
    // id, revision and today (a new plan, a re-plan or an undo, a new day), compute it again (#910).
    private val adaptedToday: Flow<TodayAdaptation?> = adaptation.state.transform { s ->
        emit(s?.today)
        if (s != null && s.today == null) refreshToday()
    }.onStart { emit(null) }

    // Worked out again from the stored answer, so it holds through a sync and a restart.
    private val pain: Flow<PainDraft?> = combine(plans.stored, plans.pain) { _, given -> given }.mapLatest { given ->
        val report = given?.report ?: return@mapLatest null
        val advice by lazy { PainDraft(PlanEditor.painWithoutPlan(report, given.date), null, null) }
        when {
            !given.applied -> runCatching { editing.previewPain(report) }.getOrElse { e ->
                if (e is CancellationException) throw e else advice
            }

            // The plan is eased already; easing its session again would do it twice.
            advice.checkIn.runToday -> null

            else -> advice
        }
    }

    private val planNow: Flow<PlanNow> =
        combine(plans.saved, adaptedToday, progress.progress, pain, adaptation.hold, ::PlanNow)

    /** Today, again whenever the data, the plan, a check-in, the settings or the date changes. */
    fun observe(): Flow<TodaySnapshot> = combine(
        insights.observeToday(),
        activities.observeActivities(),
        wellness.observeLatest(),
        combine(prefs.settings, prefs.stillToDoFor, ::Pair),
        planNow
    ) { insight, all, latest, (settings, stillToDoFor), plan ->
        val illness = plan.hold.illness
        val phase = plan.hold.hold?.phase
        val today = insight.after(illness, phase)
        val adapted = plan.today.takeIf { plan.saved is SavedPlan.Ready }
        val lastRun = all.filter { it.activity.sport.isRun }.maxByOrNull { it.activity.startEpochSec }
        val view = today.toTodayData(adapted, latest, illness, phase)
        val data = view.copy(
            plan = if (plan.hold.unreadable) unreadableToday(today.today) else view.plan,
            isEmpty = all.isEmpty() && today.form == null,
            // Known before today's session is, so a plan is never passed over for the suggestion.
            hasPlan = plan.saved is SavedPlan.Ready,
            lastRun = lastRun?.let { TodayLastRun(it.activity, it.metrics?.load) }
        )
        val ready = readiness.screen(today, adapted)
        val imperial = settings.unitSystem == UnitSystem.IMPERIAL
        val done = plan.progress?.withTodaysRun(data)
        val answer = answerAfterPain(todayAnswer(data, done, ready.change, imperial), plan.pain?.checkIn, imperial)
        TodaySnapshot(
            data = data,
            answer = answer,
            readiness = ready,
            saved = plan.saved,
            progress = done,
            settings = settings,
            hold = plan.hold,
            askIfDone = runMayReplaceSession(data, answer, plan.progress, stillToDoFor),
            heldPlan = (plan.saved as? SavedPlan.Ready)?.stored?.plan?.let { saved ->
                if (illness == IllnessKind.NONE) adapted?.plan ?: saved else adapted.planInHold(saved, plan.hold, today.today, done)
            },
            painPlan = plan.pain?.next?.plan
        )
    }.flowOn(dispatcher)

    /** The answer to [TodaySnapshot.askIfDone]: today's session is marked done, or stays to do and is not asked again. */
    suspend fun runReplacedSession(replaced: Boolean) {
        val now = observe().first()
        val session = now.answer.session ?: return
        if (replaced) {
            progress.mark("${now.answer.date}.${session.index}", PlanProgressAction.DONE)
        } else {
            now.data.lastRun?.let { prefs.setStillToDoFor(it.activity.id) }
        }
    }

    /** The illness check-in (PLAN-064). It holds with a plan or without, and "I feel fine" does not end a stop or a fever. */
    suspend fun checkIn(symptom: CheckInSymptom): CheckInOutcome = adaptation.checkIn(symptom) ?: adaptation.hold.first().let { kept ->
        checkInWithoutPlan(CheckInSymptom.valueOf(kept.illness.name), kept.hold?.phase)
    }

    /** "I tapped this by mistake", right after answering. */
    suspend fun takeBackCheckIn(): Boolean = adaptation.takeBackCheckIn()

    /** The runner confirmed that a clinician has cleared them: the only end of a cardiac stop. */
    suspend fun confirmCleared(): Boolean = adaptation.confirmClearedByClinician()

    /** Forgets the saved answer; never a cardiac one. */
    suspend fun deleteCheckIn(): Boolean = adaptation.deleteCheckIn()

    /**
     * The pain check-in: today's answer follows it at once ([answerAfterPain]), and the draft holds the eased plan to
     * confirm. A red flag in the note is a cardiac check-in, so everything that reads one stops: the plan, the widget, the
     * morning report and the coach. The note itself is never stored.
     */
    suspend fun checkInPain(report: PainReport): PainDraft {
        val draft = editing.previewPain(report)
        if (draft.checkIn.level == PainLevel.HALT) {
            adaptation.checkIn(CheckInSymptom.CARDIAC)
        } else {
            plans.keepPain(report)
        }
        return draft
    }

    /** Saves the eased plan of a pain check-in; today's session then comes from it. */
    suspend fun applyPain(draft: PainDraft): PlanSaveResult = editing.apply(draft).also { saved ->
        if (saved is PlanSaveResult.Saved) plans.pain.first()?.let { plans.keepPain(it.report, applied = true) }
    }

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
