package org.stride.feature.session

import org.stride.core.science.coach.IllnessKind
import org.stride.core.science.coach.QUALITY_TYPES
import org.stride.core.science.model.PlanPreferences
import org.stride.core.science.model.PlanSessionStatus
import org.stride.core.science.model.RaceDistance
import org.stride.core.science.model.RaceGoal
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.model.WorkoutSuggestion
import org.stride.core.science.model.WorkoutType
import org.stride.core.science.plan.DanielsPlanParams
import org.stride.core.science.plan.PlanEditRequest
import org.stride.core.science.plan.PlanEditStatus
import org.stride.core.science.plan.buildDanielsPlan
import org.stride.core.science.plan.planSessions
import org.stride.core.science.util.DateKeys
import org.stride.core.shared.plan.PlanEditPreview
import org.stride.core.shared.plan.PlanModels
import org.stride.core.shared.plan.PreviewAlternative
import org.stride.core.shared.plan.PreviewDay
import org.stride.core.shared.plan.heldPlan
import org.stride.core.shared.readiness.SessionChange
import org.stride.core.shared.readiness.SessionChangeKind
import org.stride.core.shared.session.SessionScreenModel
import org.stride.core.shared.session.SessionScreenState
import org.stride.core.shared.session.SessionScreens
import org.stride.core.shared.today.CheckInAnswer
import org.stride.core.shared.today.TodayAnswer
import org.stride.core.shared.today.TodayAnswerKind
import org.stride.core.shared.today.checkInHold

/** Session pages over a real engine-built half-marathon plan. The page's day is a quality day of its fifth week. */
internal object SessionSamples {
    private val plan: TrainingPlan = buildDanielsPlan(
        DanielsPlanParams(
            goal = RaceGoal(distance = RaceDistance.HALF, date = "2027-01-24", goalTimeSec = 6_300.0),
            vdot = 45.0,
            recentWeeklyKm = 40.0,
            weeks = 12,
            startDate = "2026-11-02",
            asOf = "2026-11-01T07:00:00Z",
            planId = "session-sample"
        )
    ).plan

    private val quality = plan.weeks.drop(4).flatMap { it.days }.first { d -> d.sessions.firstOrNull()?.type in QUALITY_TYPES }
    private val long = plan.weeks.drop(4).flatMap { it.days }.first { d ->
        d.sessions.firstOrNull()?.type == WorkoutType.LONG && checkNotNull(d.date) > checkNotNull(quality.date)
    }

    val DATE: String = checkNotNull(quality.date)

    private fun build(date: String, today: String, source: TrainingPlan = plan): SessionScreenState.Session {
        val rest = TodayAnswer(TodayAnswerKind.REST, today)
        return SessionScreens.build(date, 0, today, rest, source, null, imperial = false) as SessionScreenState.Session
    }

    /** The quality session as today's, after [edit]. */
    fun session(edit: (WorkoutSuggestion) -> WorkoutSuggestion = { it }): SessionScreenState.Session {
        val edited = plan.copy(
            weeks = plan.weeks.map { w ->
                w.copy(days = w.days.map { d -> if (d.date == DATE) d.copy(sessions = d.sessions.map(edit)) else d })
            }
        )
        val built = build(DATE, today = plan.startDate, source = edited)
        val later = built.model.moveDays.filter { it.date > DATE }
        return built.copy(model = built.model.copy(isToday = true, moveDays = later))
    }

    fun edit(change: (SessionScreenModel) -> SessionScreenModel) = session().let { it.copy(model = change(it.model)) }

    fun done() = edit {
        it.copy(
            status = PlanSessionStatus.COMPLETED,
            session = it.session.copy(done = true, runId = 7, paceText = null, workText = null),
            moveDays = emptyList(),
            shorterMinutes = emptyList()
        )
    }

    fun changed() = edit {
        it.copy(
            change = SessionChange(
                SessionChangeKind.EASED,
                "Made easier",
                "Two signals are outside your normal range, so today is easier.",
                planned = "Threshold 3 × 2 km",
                today = it.session.title,
                byReadiness = true
            ),
            // As SessionScreens gives a changed day.
            reason = it.detail.why
        )
    }

    /** The quality day on the first easy day of a fever: eased, with what was planned and why. */
    fun held(): SessionScreenState.Session {
        val today = DateKeys.addDays(DATE, -1)
        val answered = DateKeys.addDays(DATE, -2)
        val hold = checkInHold(CheckInAnswer(IllnessKind.SYSTEMIC, answered, answered), today)
        val held = heldPlan(plan, null, hold, stopped = false, today = today)
        val rest = TodayAnswer(TodayAnswerKind.REST, today)
        return SessionScreens.build(DATE, 0, today, rest, held.plan, null, false, plan, held) as SessionScreenState.Session
    }

    const val RACE_DATE = "2027-01-24"

    /** The race seen [daysBefore] it, with [symptom] reported that day; null for a healthy runner. */
    fun race(daysBefore: Int, symptom: IllnessKind?): SessionScreenState.Session {
        val today = DateKeys.addDays(RACE_DATE, -daysBefore)
        val hold = symptom?.let { checkInHold(CheckInAnswer(it, today, today), today) }
        val held = heldPlan(plan, null, hold, stopped = false, today = today)
        val index = checkNotNull(plan.weeks.last().days.last().sessions.indexOfFirst { it.type == WorkoutType.RACE }.takeIf { it >= 0 })
        // The answer of the day before: a healthy race day's own comes from Today.
        val rest = TodayAnswer(TodayAnswerKind.REST, today)
        return SessionScreens.build(RACE_DATE, index, today, rest, held.plan, null, false, plan, held) as SessionScreenState.Session
    }

    private val easy: WorkoutSuggestion = plan.weeks.flatMap { it.days }.flatMap { it.sessions }.first { it.type == WorkoutType.EASY }

    /** The quality day with an easy run in the evening. */
    private val twoADay = plan.copy(
        weeks = plan.weeks.map { w -> w.copy(days = w.days.map { d -> if (d.date == DATE) d.copy(sessions = d.sessions + easy) else d }) }
    )

    /** Session [index] of a day with two, seen before that day, or on it from Today's one answer. */
    fun ofTwo(index: Int, isToday: Boolean): SessionScreenState.Session {
        fun page(today: String, answer: TodayAnswer, at: Int) =
            SessionScreens.build(DATE, at, today, answer, twoADay, null, imperial = false) as SessionScreenState.Session
        val before = TodayAnswer(TodayAnswerKind.REST, plan.startDate)
        if (!isToday) return page(plan.startDate, before, index)
        val (first, second) = listOf(0, 1).map { page(plan.startDate, before, it).model.session }
        return page(DATE, TodayAnswer(TodayAnswerKind.SESSION, DATE, session = first, others = listOf(second)), index)
    }

    /** Session [index] of [date] in the plan as it is saved, seen from [today]. */
    fun page(date: String, index: Int = 0, today: String = DATE): SessionScreenState =
        SessionScreens.build(date, index, today, TodayAnswer(TodayAnswerKind.REST, today), plan, null, imperial = false)

    val REST_DATE: String = checkNotNull(
        plan.weeks.drop(4).flatMap { it.days }.first { d -> d.sessions.all { it.type == WorkoutType.REST } }.date
    )
    val BEFORE_PLAN: String = DateKeys.addDays(plan.startDate, -1)
    val AFTER_PLAN: String = DateKeys.addDays("2027-01-24", 8)

    /** The first longer long run (#1219) of a marathon plan, seen the day before. */
    fun longerLongRun(): SessionScreenState.Session {
        val marathon = buildDanielsPlan(
            DanielsPlanParams(
                goal = RaceGoal(
                    distance = RaceDistance.MARATHON,
                    date = "2027-03-07",
                    preferences = PlanPreferences(extraLongRuns = true)
                ),
                vdot = 50.0,
                recentWeeklyKm = 70.0,
                longestRecentRunM = 21_000.0,
                weeks = 18,
                startDate = "2026-11-02",
                asOf = "2026-11-01T07:00:00Z",
                planId = "longer-sample"
            )
        ).plan
        val run = planSessions(marathon).first { PlanModels.isLongerLongRun(it.session) }
        return build(run.date, today = DateKeys.addDays(run.date, -1), source = marathon)
    }

    fun longRun() = build(checkNotNull(long.date), today = DATE)

    val adjusted = PlanEditPreview(
        status = PlanEditStatus.ADJUSTED,
        title = "Move the threshold run from Wed 2 Dec to Fri 4 Dec",
        message = "On its own this would be too much, so some running is eased to make it safe.",
        limits = listOf("Week 5: Two hard days would be back to back."),
        changes = listOf(
            PreviewDay("2026-12-02", "Wed 2 Dec", "Threshold run, 58m · 11.2 km", "Rest day", "Moved."),
            PreviewDay("2026-12-04", "Fri 4 Dec", "Rest day", "Threshold run, 58m · 11.2 km", "Moved."),
            PreviewDay("2026-12-05", "Sat 5 Dec", "Interval run, 50m · 9.4 km", "Easy run, 45m · 7.8 km", "Eased.")
        ),
        weeks = emptyList(),
        notes = emptyList(),
        alternative = null,
        canApply = true
    )

    val refused = adjusted.copy(
        status = PlanEditStatus.REFUSED,
        message = "It would put your long run the day before your race.",
        limits = emptyList(),
        changes = emptyList(),
        alternative = PreviewAlternative("Move it to Thu 3 Dec", PlanEditRequest.Move("2026-12-02", "2026-12-03")),
        canApply = false
    )
}
