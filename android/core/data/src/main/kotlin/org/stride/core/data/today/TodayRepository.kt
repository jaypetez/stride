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
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.transform
import org.stride.core.common.Dispatcher
import org.stride.core.common.StrideDispatchers
import org.stride.core.common.StrideLog
import org.stride.core.data.plan.CheckInHoldState
import org.stride.core.data.plan.PainDraft
import org.stride.core.data.plan.PlanAdaptation
import org.stride.core.data.plan.PlanDone
import org.stride.core.data.plan.PlanEditing
import org.stride.core.data.plan.PlanProgressRepository
import org.stride.core.data.plan.PlanRepository
import org.stride.core.data.plan.PlanSaveResult
import org.stride.core.data.plan.SavedPlan
import org.stride.core.data.plan.SignQuestion
import org.stride.core.data.race.RecoveryRepository
import org.stride.core.data.repository.ActivityRepository
import org.stride.core.data.repository.WellnessRepository
import org.stride.core.datastore.UserPreferences
import org.stride.core.datastore.UserSettings
import org.stride.core.model.CheckInOutcome
import org.stride.core.model.CheckInSymptom
import org.stride.core.model.UnitSystem
import org.stride.core.science.model.PlanProgress
import org.stride.core.science.model.PlanProgressAction
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.plan.PainReport
import org.stride.core.science.plan.TodayAdaptation
import org.stride.core.shared.readiness.ReadinessScreenModel
import org.stride.core.shared.session.SessionScreenState
import org.stride.core.shared.today.CheckInPhase
import org.stride.core.shared.today.DayParts
import org.stride.core.shared.today.DayPicture
import org.stride.core.shared.today.TodayAnswer
import org.stride.core.shared.today.TodayAnswerKind
import org.stride.core.shared.today.TodayData
import org.stride.core.shared.today.TodayLastRun
import org.stride.core.shared.today.TodayWeekProgress
import org.stride.core.shared.today.answerAfterPain
import org.stride.core.shared.today.checkInWithoutPlan
import org.stride.core.shared.today.dayPicture
import org.stride.core.shared.today.withPain

/** Today as one consistent picture (core:shared's [DayPicture], shared with iOS since IOS-116), with how the plan and the settings are saved. */
data class TodaySnapshot(val day: DayPicture, val saved: SavedPlan, val settings: UserSettings) {
    val data: TodayData get() = day.data
    val answer: TodayAnswer get() = day.answer
    val readiness: ReadinessScreenModel get() = day.readiness
    val progress: PlanProgress? get() = day.progress

    /** [DayPicture.ran] */
    val ran: PlanProgress? get() = day.ran

    /** The check-in that still counts: what it pauses, and how it ends. */
    val hold: CheckInHoldState get() = day.hold

    /** [DayPicture.askIfDone] */
    val askIfDone: Boolean get() = day.askIfDone

    /** [DayPicture.heldPlan] */
    val heldPlan: TrainingPlan? get() = day.heldPlan

    /** [DayPicture.settled] */
    val settled: Boolean get() = day.settled
    val plan: TrainingPlan? get() = day.plan

    /** [plan] with today's check-ins applied: what any screen may offer to run. */
    val shownPlan: TrainingPlan? get() = day.shownPlan

    /** The week as the Plan tab draws it, from the same function: a day after a check-in is as saved on both. */
    val weekPlan: TrainingPlan? get() = day.weekPlan

    /** This week beside [answer]. */
    val week: TodayWeekProgress get() = day.week

    /** What a pain check-in leaves of today, kept or already saved in the plan; null without one. */
    val painHold: CheckInPhase? get() = day.painHold

    /** The last day the pain check-in holds anything; null without one. */
    val painUntil: String? get() = day.painUntil

    /** [data] with [answer]'s sessions and neutral words: what the widget, the morning report and the coach may say. */
    val shownData: TodayData get() = day.shownData

    /** [DayPicture.shownDays] */
    val shownDays: TrainingPlan? get() = day.shownDays

    /** The plan's view of today, as [answer] shows it; null without a plan or when it could not be worked out. */
    val shownView: TodayAdaptation? get() = day.shownView
    val imperial: Boolean get() = day.imperial

    /** A check-in holds a race on [raceDate] that is still to be run: no surface sends the runner to it. */
    fun raceHeld(raceDate: String): Boolean = day.raceHeld(raceDate)

    /** The race of [plan] was run: a check-in that holds something asks for its whole distance. */
    val raceRun: Boolean get() = day.raceRun

    /** The page of session [index] on [date]. */
    fun session(date: String, index: Int): SessionScreenState = day.session(date, index)
}

/**
 * Today's one answer (RVP-020), for every screen that says what to run today: the Today tab and the session page read
 * the same [TodaySnapshot], so they cannot disagree.
 */
@Singleton
@OptIn(ExperimentalCoroutinesApi::class)
@Suppress("LongParameterList") // everything today is worked out from
class TodayRepository @Inject constructor(
    private val recoveries: RecoveryRepository,
    private val activities: ActivityRepository,
    private val wellness: WellnessRepository,
    private val prefs: UserPreferences,
    private val adaptation: PlanAdaptation,
    private val plans: PlanRepository,
    private val progress: PlanProgressRepository,
    private val editing: PlanEditing,
    @Dispatcher(StrideDispatchers.Default) private val dispatcher: CoroutineDispatcher
) {
    /** The plan, today's view of it and what is done. */
    private class PlanNow(
        val saved: SavedPlan,
        val view: ViewNow,
        val done: PlanDone,
        val hold: CheckInHoldState
    ) {
        val plan: TrainingPlan? get() = (saved as? SavedPlan.Ready)?.stored?.plan

        /** All of it is about one plan. The parts arrive one by one, so after a change some are still the old plan's. */
        val whole: Boolean get() = (view.plan == null || view.plan == plan) && done.all?.planId == plan?.id
    }

    /** The view of today of [plan]; null while it is worked out, and for good when that [failed]. */
    private class ViewNow(val today: TodayAdaptation?, val plan: TrainingPlan? = null, val failed: Boolean = false)

    // PLAN-064: today's adapted session comes from the adaptation loop's last run. Whenever the plan has none for its
    // id, revision and today (a new plan, a re-plan or an undo, a new day), compute it again (#910).
    private val adaptedToday: Flow<ViewNow> = adaptation.state.transform { s ->
        emit(ViewNow(s?.today, s?.plan))
        if (s != null && s.today == null && !refreshToday()) emit(ViewNow(null, s.plan, failed = true))
    }.onStart { emit(ViewNow(null)) }

    private val planNow: Flow<PlanNow> =
        combine(plans.saved, adaptedToday, progress.shown, adaptation.hold, ::PlanNow)

    /** Today, again whenever the data, the plan, a check-in, the settings or the date changes. */
    fun observe(): Flow<TodaySnapshot> = combine(
        recoveries.observeToday(),
        activities.observeActivities(),
        wellness.observeLatest(),
        combine(prefs.settings, prefs.stillToDoFor, ::Pair),
        planNow
    ) { insight, all, latest, (settings, stillToDoFor), plan ->
        val lastRun = all.filter { it.activity.sport.isRun }.maxByOrNull { it.activity.startEpochSec }
        val day = dayPicture(
            DayParts(
                insights = insight,
                wellness = latest,
                lastRun = lastRun?.let { TodayLastRun(it.activity, it.metrics?.load) },
                noActivities = all.isEmpty(),
                saved = plan.plan,
                hasPlan = plan.saved is SavedPlan.Ready || !plan.whole,
                // Midnight and a new plan reach these parts one at a time. A view of another day or plan says nothing of today.
                view = plan.view.today?.takeIf { plan.whole && it.date == insight.today },
                viewFailed = plan.view.failed && plan.whole,
                done = plan.done,
                hold = plan.hold,
                imperial = settings.unitSystem == UnitSystem.IMPERIAL,
                stillToDoFor = stillToDoFor
            )
        )
        TodaySnapshot(day, plan.saved, settings)
    }.flowOn(dispatcher)

    /**
     * Today, read once, for what is not a screen: never while the plan's view is still being worked out, and without
     * waiting for one that cannot be. Then a check-in that rules any run out is still answered; without one this throws, as
     * neither the saved session nor a suggestion is today's. [fresh] works the view out again first.
     */
    suspend fun current(fresh: Boolean = false): TodaySnapshot {
        val illness = adaptation.holdToday().illness
        // A view from before the check-in, or none yet in a new process, is replaced; a good one is not published again.
        val state = adaptation.state.first()
        val view = state?.today
        if (view != null) {
            if (fresh || view.illness != illness) adaptation.todayView()
        } else if (state != null) {
            worked { adaptation.todayView() }
        }
        val now = observe().first { it.settled }
        check(now.answer.kind != TodayAnswerKind.WAITING) { "today's session cannot be worked out" }
        return now
    }

    /** The check-in answers kept now, to compare with later ones: read without working out the day. */
    suspend fun answersKept(): List<Any?> = adaptation.holdToday().let {
        listOf(it.given, it.unreadable, it.pain?.given, it.pain?.unreadable)
    }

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
        checkInWithoutPlan(CheckInSymptom.valueOf(kept.illness.name), kept.hold?.phase).withPain(kept)
    }

    /** "I tapped this by mistake", right after answering. */
    suspend fun takeBackCheckIn(): Boolean = adaptation.takeBackCheckIn()

    /** The runner confirmed that a clinician has cleared them: the only end of a cardiac stop. */
    suspend fun confirmCleared(): Boolean = adaptation.confirmClearedByClinician()

    /** Forgets the saved answer; never a cardiac one. */
    suspend fun deleteCheckIn(): Boolean = adaptation.deleteCheckIn()

    /**
     * The pain check-in: today's answer follows it at once ([answerAfterPain]), and the draft holds the eased plan to
     * confirm. The answer is kept ([PlanAdaptation.checkInPain]) before anything is worked out from it, so a stop is never
     * lost with a draft that fails or is no longer waited for; its note never is. [ask] gets the question about a warning sign
     * in the note, once the stop is kept.
     */
    suspend fun checkInPain(report: PainReport, ask: (SignQuestion) -> Unit = {}): PainDraft {
        adaptation.checkInPain(report)?.let(ask)
        return editing.previewPain(report)
    }

    /**
     * "No" to that question: the stop ends, [ended] is called, and the rest of [report] holds as answered. Null, still stopped,
     * when it is no longer open. A failure before [ended] leaves the stop and the question as they were.
     */
    suspend fun denySign(question: SignQuestion, report: PainReport, ended: () -> Unit = {}): PainDraft? {
        if (!adaptation.denySign(question)) return null
        ended()
        return checkInPain(report)
    }

    /** Saves the eased plan of a pain check-in; today's session then comes from it. */
    suspend fun applyPain(draft: PainDraft): PlanSaveResult = editing.apply(draft)

    /** As [applyPain] for the kept answer, when its draft is gone: after a restart or on a later day. */
    suspend fun applyKeptPain(): PlanSaveResult = editing.applyKeptPain()

    /** Saves the kept answers that could not be saved before. */
    suspend fun saveAnswers(): Boolean = adaptation.saveAnswers()

    /** Deletes the saved pain answer: the plan is as saved again. */
    suspend fun deletePain(): Boolean = adaptation.deletePain()

    /** Deletes every saved answer that can be: never a cardiac stop, nor one that cannot be read. */
    suspend fun deleteAnswers(): Boolean = adaptation.deleteAnswers()

    /**
     * The first open of a new day runs the adaptation loop (a process left alive overnight never re-runs
     * StrideApplication's); otherwise today's session is computed read-only. Best effort: false when it failed, and the
     * answer then stays "working it out", or what a check-in says of any run.
     */
    private suspend fun refreshToday(): Boolean = worked {
        if (adaptation.adaptIfNewDay()?.today == null) adaptation.todayView()
    }

    @Suppress("TooGenericExceptionCaught") // best effort; cancellation is rethrown
    private suspend fun worked(view: suspend () -> Unit): Boolean = try {
        view()
        true
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (e: Exception) {
        StrideLog.w("Today", "today's adapted session failed", e)
        false
    }
}
