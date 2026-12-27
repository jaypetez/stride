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
import org.stride.core.data.plan.holdingRaces
import org.stride.core.data.plan.holdsRace
import org.stride.core.data.plan.over
import org.stride.core.data.plan.planInHold
import org.stride.core.data.plan.raceRun
import org.stride.core.data.plan.ranUnder
import org.stride.core.data.race.RecoveryRepository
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
import org.stride.core.science.model.WorkoutSuggestion
import org.stride.core.science.plan.PainReport
import org.stride.core.science.plan.TodayAdaptation
import org.stride.core.science.plan.planDayDate
import org.stride.core.shared.readiness.ReadinessScreenModel
import org.stride.core.shared.today.CheckInPhase
import org.stride.core.shared.today.TodayAnswer
import org.stride.core.shared.today.TodayAnswerKind
import org.stride.core.shared.today.TodayData
import org.stride.core.shared.today.TodayLastRun
import org.stride.core.shared.today.afterPain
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
    /** [progress] with only the races that were really run, for the rules of a check-in ([PlanDone.ran]). */
    val ran: PlanProgress?,
    val settings: UserSettings,
    /** The check-in that still counts: what it pauses, and how it ends. */
    val hold: CheckInHoldState,
    /** A run today is not matched to the plan: ask whether it replaced [answer]'s session before offering that. */
    val askIfDone: Boolean,
    /** [plan] after readiness and illness, before pain: the view [CheckInHoldState.over] takes, so pain never eases a day twice. */
    val heldPlan: TrainingPlan?,
    private val painPlan: TrainingPlan?,
    private val view: TodayAdaptation? = null,
    /**
     * Nothing about today is still being worked out. Until the plan's view is, [answer] can already rule running out (a pain
     * check-in), but not yet say what of: a race it holds is not named. Also true without a plan, and when the view fails.
     */
    val settled: Boolean = true
) {
    val plan: TrainingPlan? get() = (saved as? SavedPlan.Ready)?.stored?.plan

    /** [plan] with today's check-ins applied: what any screen may offer to run. */
    val shownPlan: TrainingPlan? get() = planAfterCheckIns(heldPlan, painPlan, ill = data.illness != IllnessKind.NONE)

    /** The week as the Plan tab draws it, from the same function: a day after a check-in is as saved on both. */
    val weekPlan: TrainingPlan? get() =
        if (hold.stopped) shownPlan else plan?.let { hold.over(it, ran, data.today, view?.plan).plan }

    /** What a pain check-in leaves of today, kept or already saved in the plan; null without one. */
    val painHold: CheckInPhase? get() = hold.painPhase

    /** The last day the pain check-in holds anything; null without one. */
    val painUntil: String? get() = hold.pain?.until

    /** [data] with [answer]'s sessions and neutral words: what the widget, the morning report and the coach may say. */
    val shownData: TodayData get() = data.afterPain(answer, painHold)

    /** [shownPlan] with the sessions of [shownData] today, so that a day by day reading never brings back what [answer] took out. */
    val shownDays: TrainingPlan? get() {
        val day = shownData.plan?.takeIf { it.scheduled && (painHold != null || answer.noRacing || it.halted) } ?: return shownPlan
        return shownPlan?.let { plan -> plan.withSessions(data.today, day.todaySessions) }
    }

    /** The plan's view of today, as [answer] shows it; null without a plan or when it could not be worked out. */
    val shownView: TodayAdaptation? get() {
        val shown = shownData.plan ?: return view
        return when {
            view == null || view.halted -> view
            answer.kind == TodayAnswerKind.HALTED -> view.copy(plan = null, today = null, halted = true, reasons = answer.messages)
            painHold == null && !answer.noRacing -> view
            else -> view.copy(plan = shownDays, today = shown.todaySessions, reasons = shown.reasons)
        }
    }

    val imperial: Boolean get() = settings.unitSystem == UnitSystem.IMPERIAL

    /** A check-in holds a race on [raceDate] that is still to be run: no surface sends the runner to it. */
    fun raceHeld(raceDate: String): Boolean = hold.holdsRace(plan, ran, raceDate, data.today)

    /** The race of [plan] was run: a check-in that holds something asks for its whole distance. */
    val raceRun: Boolean get() = plan?.raceRun(hold.ranUnder(plan, ran, data.today)) == true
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
    private val readiness: ReadinessRepository,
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
        combine(plans.saved, adaptedToday, progress.done, adaptation.hold, ::PlanNow)

    /** Today, again whenever the data, the plan, a check-in, the settings or the date changes. */
    fun observe(): Flow<TodaySnapshot> = combine(
        recoveries.observeToday(),
        activities.observeActivities(),
        wellness.observeLatest(),
        combine(prefs.settings, prefs.stillToDoFor, ::Pair),
        planNow
    ) { insight, all, latest, (settings, stillToDoFor), plan ->
        val illness = plan.hold.illness
        val phase = plan.hold.hold?.phase
        val today = insight.after(illness, phase)
        // Midnight and a new plan reach these parts one at a time. A view of another day or plan says nothing of today: until
        // its own is there the answer waits, and never falls back on the suggestion.
        val adapted = plan.view.today?.takeIf { plan.whole && it.date == today.today }
        val lastRun = all.filter { it.activity.sport.isRun }.maxByOrNull { it.activity.startEpochSec }
        val view = today.toTodayData(adapted, latest, illness, phase)
        val data = view.copy(
            plan = if (plan.hold.unreadable) unreadableToday(today.today) else view.plan,
            isEmpty = all.isEmpty() && today.form == null,
            // Known before today's session is, so a plan is never passed over for the suggestion.
            hasPlan = plan.saved is SavedPlan.Ready || !plan.whole,
            lastRun = lastRun?.let { TodayLastRun(it.activity, it.metrics?.load) }
        )
        val ready = readiness.screen(today, adapted)
        val imperial = settings.unitSystem == UnitSystem.IMPERIAL
        val done = plan.done.all?.withTodaysRun(data)
        val ran = plan.done.ran?.withTodaysRun(data)
        val saved = plan.plan
        val ill = illness != IllnessKind.NONE
        val heldPlan = saved?.let {
            if (!ill && !plan.hold.stopped) {
                (adapted?.plan ?: it).holdingRaces(it, ran, today.today)
            } else {
                adapted.planInHold(it, plan.hold, today.today, ran)
            }
        }
        val painPlan =
            if (saved == null || heldPlan == null) null else plan.hold.painPlan(saved, heldPlan, ran, today.today, adapted?.plan)
        val run = plan.hold.ranUnder(saved, ran, today.today)
        val before = todayAnswer(data, run, ready.change, imperial, painHeld = plan.hold.painInPlan != null, saved = saved)
        // The workout suggested in place of a plan is in no plan, so none has shortened it.
        val suggested = before.kind == TodayAnswerKind.SUGGESTED
        val pain = if (suggested) plan.hold.pain?.copy(inPlan = false) else plan.hold.pain
        val answer = answerAfterPain(
            before,
            pain?.advice,
            imperial,
            pain?.shareLeft(saved.takeIf { !suggested }) ?: 1.0,
            held = painPlan?.takeIf { ill && !suggested }?.sessionsOn(today.today)
        )
        TodaySnapshot(
            data = data,
            answer = answer,
            readiness = readiness.screen(today, adapted, plan.hold),
            saved = plan.saved,
            progress = done,
            ran = ran,
            settings = settings,
            hold = plan.hold,
            askIfDone = runMayReplaceSession(data, answer, plan.done.all, stillToDoFor),
            heldPlan = heldPlan,
            painPlan = painPlan,
            view = adapted,
            settled = before.kind != TodayAnswerKind.WAITING || (plan.view.failed && plan.whole)
        )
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

/**
 * The days ahead as the Plan tab shows them while the eased plan is not saved: pain on the [saved] plan, or with an illness
 * both of them on the plan it left ([held]). [view] is today's adapted view, as the Plan tab takes it: a run that low
 * readiness made shorter stays that short. Null without such an answer.
 */
private fun CheckInHoldState.painPlan(
    saved: TrainingPlan,
    held: TrainingPlan,
    ran: PlanProgress?,
    today: String,
    view: TrainingPlan?
): TrainingPlan? {
    val given = pain?.takeIf { !it.stopped && !it.inPlan } ?: return null
    return if (illness == IllnessKind.NONE) {
        CheckInHoldState(pain = given).over(saved, ran, today, view).plan
    } else {
        over(saved, ran, today, held).over(held)
    }
}

/** The sessions of this plan on [date]; null when it has no such day. */
private fun TrainingPlan.sessionsOn(date: String): List<WorkoutSuggestion>? =
    weeks.firstNotNullOfOrNull { w -> w.days.firstOrNull { planDayDate(this, w, it) == date } }?.sessions

/** This plan with [sessions] on [date]. */
private fun TrainingPlan.withSessions(date: String, sessions: List<WorkoutSuggestion>): TrainingPlan = copy(
    weeks = weeks.map { w -> w.copy(days = w.days.map { d -> if (planDayDate(this, w, d) == date) d.copy(sessions = sessions) else d }) }
)
