package org.stride.core.shared.today

import org.stride.core.model.DailyWellness
import org.stride.core.science.coach.IllnessKind
import org.stride.core.science.model.PlanProgress
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.model.WorkoutSuggestion
import org.stride.core.science.plan.TodayAdaptation
import org.stride.core.science.plan.planDayDate
import org.stride.core.science.plan.shownIn
import org.stride.core.shared.plan.AdaptationLog
import org.stride.core.shared.plan.HeldPlan
import org.stride.core.shared.plan.PlanModels
import org.stride.core.shared.plan.PlanPaces
import org.stride.core.shared.plan.PlanPacing
import org.stride.core.shared.plan.PlanPage
import org.stride.core.shared.plan.PlanSeason
import org.stride.core.shared.plan.PlanWeekModel
import org.stride.core.shared.plan.SafetyChange
import org.stride.core.shared.plan.SessionModel
import org.stride.core.shared.plan.WatchSession
import org.stride.core.shared.plan.WatchWorkouts
import org.stride.core.shared.plan.under
import org.stride.core.shared.readiness.ReadinessScreenModel
import org.stride.core.shared.readiness.readinessScreen
import org.stride.core.shared.session.SessionScreenState
import org.stride.core.shared.session.SessionScreens
import org.stride.core.shared.widget.RaceCountdowns

/*
 * Today put together (RVP-020, IOS-116): the training data, the plan's view, what is done and the kept check-ins make one
 * answer. The one copy both apps use: the platform reads the rows and says which of them belong together.
 */

/** What today is worked out from. */
data class DayParts(
    /** After the recovery block ([TodayInsights.inRecovery]) and before any check-in. */
    val insights: TodayInsights,
    /** The newest wellness day. */
    val wellness: DailyWellness?,
    val lastRun: TodayLastRun?,
    /** Nothing at all is stored yet. */
    val noActivities: Boolean,
    /** The saved plan. */
    val saved: TrainingPlan?,
    /** A plan is saved, or may be: until its view is there the answer waits and never falls back on the suggestion. */
    val hasPlan: Boolean,
    /** Today's view of [saved]; null without a plan and while it is not worked out. Never one of another plan or day. */
    val view: TodayAdaptation?,
    /** The view could not be worked out: there is nothing to wait for. */
    val viewFailed: Boolean,
    val done: PlanDone,
    val hold: CheckInHoldState,
    val imperial: Boolean,
    /** The run the runner said did not replace today's session. */
    val stillToDoFor: Long? = null
)

/** Today as one consistent picture: [answer] is what to do, the rest is what it was worked out from. */
data class DayPicture(
    val data: TodayData,
    val answer: TodayAnswer,
    val readiness: ReadinessScreenModel,
    /** The saved plan. */
    val plan: TrainingPlan?,
    val progress: PlanProgress?,
    /** [progress] with only the races that were really run, for the rules of a check-in ([PlanDone.ran]). */
    val ran: PlanProgress?,
    /** The check-in that still counts: what it pauses, and how it ends. */
    val hold: CheckInHoldState,
    /** A run today is not matched to the plan: ask whether it replaced [answer]'s session before offering that. */
    val askIfDone: Boolean,
    /** [plan] after readiness and illness, before pain: the view [CheckInHoldState.over] takes, so pain never eases a day twice. */
    val heldPlan: TrainingPlan?,
    private val painPlan: TrainingPlan?,
    private val view: TodayAdaptation?,
    val imperial: Boolean,
    /**
     * Nothing about today is still being worked out. Until the plan's view is, [answer] can already rule running out (a pain
     * check-in), but not yet say what of: a race it holds is not named. Also true without a plan, and when the view fails.
     */
    val settled: Boolean
) {
    /** [plan] with today's check-ins applied: what any screen may offer to run. */
    val shownPlan: TrainingPlan? get() = planAfterCheckIns(heldPlan, painPlan, ill = data.illness != IllnessKind.NONE)

    /** The plan as every screen, file and device that shows the days ahead takes it; null without one. */
    val held: HeldPlan? get() = plan?.let { hold.over(it, ran, data.today, view?.plan) }

    /** The week as the Plan tab draws it, from the same function: a day after a check-in is as saved on both. */
    val weekPlan: TrainingPlan? get() = if (hold.stopped) shownPlan else held?.plan

    /** What a pain check-in leaves of today, kept or already saved in the plan; null without one. */
    val painHold: CheckInPhase? get() = hold.painPhase

    /** The last day the pain check-in holds anything; null without one. */
    val painUntil: String? get() = hold.pain?.until

    /** [data] with [answer]'s sessions and neutral words: what the widget, the morning report and the coach may say. */
    val shownData: TodayData get() = data.afterPain(answer, painHold)

    /** [shownPlan] with the sessions of [shownData] today, so that a day by day reading never brings back what [answer] took out. */
    val shownDays: TrainingPlan? get() {
        val day = shownData.plan?.takeIf { it.scheduled && (painHold != null || answer.noRacing || it.halted) } ?: return shownPlan
        return shownPlan?.withSessions(data.today, day.todaySessions)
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

    /** A check-in holds a race on [raceDate] that is still to be run: no surface sends the runner to it. */
    fun raceHeld(raceDate: String): Boolean = hold.holdsRace(plan, ran, raceDate, data.today)

    /** The race of [plan] was run: a check-in that holds something asks for its whole distance. */
    val raceRun: Boolean get() = plan?.raceRun(hold.ranUnder(plan, ran, data.today)) == true

    /** This week beside [answer]. */
    val week: TodayWeekProgress get() = todayWeek(data, answer, weekPlan, progress, imperial)

    /** The page of session [index] on [date]. Today's sessions come from [answer], so the page and Today can never disagree. */
    fun session(date: String, index: Int): SessionScreenState = if (hold.stopped) {
        SessionScreenState.Halted(answer.messages)
    } else {
        // The held days come from the check-in itself, so no hard session shows while today's view is worked out.
        val held = plan?.let { hold.over(it, ran, data.today, heldPlan) }
        SessionScreens.build(date, index, data.today, answer, shownPlan, progress, imperial, plan, held)
    }

    /** The plan that may go into a calendar or a file; null without one and while training is stopped. */
    val exported: HeldPlan? get() = held?.takeIf { !it.stopped }

    /** One week of the plan as the Plan tab draws it, the week of today without a [number]; null as [exported], and without such a week. */
    fun planWeek(number: Int? = null): PlanWeekModel? =
        exported?.let { held -> PlanModels.week(held.plan, progress, data.today, imperial, number)?.under(held) }

    /** The Plan tab's This week view, with what [log] says changed the plan; null as [exported]. */
    fun planPage(log: AdaptationLog?): PlanPage? = exported?.let { held ->
        val countdown = RaceCountdowns.build(data.today, held.plan, profileGoal = null, imperial, halted = false, held = ::raceHeld)
        PlanPage.build(held, hold, progress, data.today, imperial, countdown, raceRun, log)
    }

    /** The Plan tab's Season view, with the [safety] list stored as the plan was built; null as [exported]. */
    fun planSeason(safety: List<SafetyChange>?): PlanSeason? =
        exported?.let { PlanSeason.build(it, hold, progress, data.today, imperial, safety) }

    /** The Plan tab's Paces view at the saved plan's fitness score; null as [exported], and for a plan that goes by effort. */
    fun planPaces(): PlanPaces? = plan?.takeIf { exported != null }?.let { PlanPacing.trainingVdot(it, data.today) }
        ?.let { PlanPacing.build(it, imperial) }

    /** The plan's session with [key] as the Plan tab draws it; null as [exported], and when the plan has none. */
    fun planSession(key: String): SessionModel? = exported?.let { PlanModels.session(it.plan, progress, key, data.today, imperial) }

    /** The coming week for the watch: nothing while training is stopped, no session already run, and no race on a held day. */
    val watchWeek: List<WatchSession> get() {
        val held = exported ?: return emptyList()
        val races = held.days.filterValues { it.race }.keys
        return WatchWorkouts.week(held.plan, data.today, progress, plan?.let { ranKeys(it, ran) }.orEmpty()).filter { it.date !in races }
    }
}

/** Puts today together. Nothing here reads a clock or a store. */
fun dayPicture(p: DayParts): DayPicture {
    val illness = p.hold.illness
    val phase = p.hold.hold?.phase
    val today = p.insights.after(illness, phase)
    val day = today.today
    val seen = today.toTodayData(p.view, p.wellness, illness, phase)
    val raw = seen.copy(
        plan = if (p.hold.unreadable) unreadableToday(day) else seen.plan,
        isEmpty = p.noActivities && today.form == null,
        // Known before today's session is, so a plan is never passed over for the suggestion.
        hasPlan = p.hasPlan,
        lastRun = p.lastRun
    )
    val ran = p.done.ran?.withTodaysRun(raw)
    val progress = p.done.all?.withTodaysRun(raw)
    val saved = p.saved
    val ill = illness != IllnessKind.NONE
    val heldPlan = saved?.let {
        if (!ill && !p.hold.stopped) (p.view?.plan ?: it).holdingRaces(it, ran, day) else p.view.planInHold(it, p.hold, day, ran)
    }
    val painPlan = if (saved == null || heldPlan == null) null else p.hold.painPlan(saved, heldPlan, ran, day, p.view?.plan)
    // Today's sessions by the names the plan's screens show, which draw the week after every rule.
    val drawn = p.drawn(ran, day)
    val view = p.view?.shownIn(saved, drawn, progress)
    val data = if (p.hold.unreadable) raw else raw.copy(plan = today.toTodayData(view, p.wellness, illness, phase).plan)
    val change = today.readinessScreen(view).change
    val run = p.hold.ranUnder(saved, ran, day)
    val before = todayAnswer(data, run, change, p.imperial, painHeld = p.hold.painInPlan != null, saved = saved)
    // The workout suggested in place of a plan is in no plan, so none has shortened it.
    val suggested = before.kind == TodayAnswerKind.SUGGESTED
    val pain = if (suggested) p.hold.pain?.copy(inPlan = false) else p.hold.pain
    val answer = answerAfterPain(
        before,
        pain?.advice,
        p.imperial,
        pain?.shareLeft(saved.takeIf { !suggested }) ?: 1.0,
        held = painPlan?.takeIf { ill && !suggested }?.sessionsOn(day)
    ).shownIn(drawn.takeIf { !suggested }, progress)
    return DayPicture(
        data = data,
        answer = answer,
        readiness = today.readinessScreen(view, p.hold),
        plan = saved,
        progress = progress,
        ran = ran,
        hold = p.hold,
        askIfDone = runMayReplaceSession(data, answer, p.done.all, p.stillToDoFor),
        heldPlan = heldPlan,
        painPlan = painPlan,
        view = view,
        imperial = p.imperial,
        settled = before.kind != TodayAnswerKind.WAITING || p.viewFailed
    )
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

/** The saved plan as the plan's screens draw it; null without one and while training is stopped. */
private fun DayParts.drawn(ran: PlanProgress?, today: String): TrainingPlan? =
    saved?.takeIf { !hold.stopped }?.let { hold.over(it, ran, today, view?.plan).plan }

/** This view with today's sessions by the names the screens show: what was planned as in [saved], what is left as in [drawn]. */
internal fun TodayAdaptation.shownIn(saved: TrainingPlan?, drawn: TrainingPlan?, progress: PlanProgress?): TodayAdaptation {
    if (saved == null || drawn == null) return this
    val left = today?.shownIn(drawn, date, progress)
    // A day no rule changed must not look changed by its name.
    return copy(planned = if (planned == today) left else planned?.shownIn(saved, date, progress), today = left)
}

/** This answer with its sessions by the names [drawn] shows them by. */
private fun TodayAnswer.shownIn(drawn: TrainingPlan?, progress: PlanProgress?): TodayAnswer {
    if (drawn == null) return this
    fun shown(v: TodaySessionView): TodaySessionView {
        val s = listOf(v.session).shownIn(drawn, date, progress, first = v.index).single()
        return if (s == v.session) v else v.copy(title = PlanModels.titleOf(s), description = s.description, session = s)
    }
    val hero = session?.let(::shown)
    return copy(session = hero, others = others.map(::shown), why = if (hero == session) why else hero?.session?.rationale)
}

/** The sessions of this plan on [date]; null when it has no such day. */
private fun TrainingPlan.sessionsOn(date: String): List<WorkoutSuggestion>? =
    weeks.firstNotNullOfOrNull { w -> w.days.firstOrNull { planDayDate(this, w, it) == date } }?.sessions

/** This plan with [sessions] on [date]. */
private fun TrainingPlan.withSessions(date: String, sessions: List<WorkoutSuggestion>): TrainingPlan = copy(
    weeks = weeks.map { w -> w.copy(days = w.days.map { d -> if (planDayDate(this, w, d) == date) d.copy(sessions = sessions) else d }) }
)
