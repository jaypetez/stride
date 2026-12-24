package org.stride.feature.session

import org.stride.core.science.coach.QUALITY_TYPES
import org.stride.core.science.model.PlanSessionStatus
import org.stride.core.science.model.RaceDistance
import org.stride.core.science.model.RaceGoal
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.model.WorkoutSuggestion
import org.stride.core.science.model.WorkoutType
import org.stride.core.science.plan.DanielsPlanParams
import org.stride.core.science.plan.buildDanielsPlan
import org.stride.core.shared.readiness.SessionChange
import org.stride.core.shared.readiness.SessionChangeKind
import org.stride.core.shared.session.SessionScreenModel
import org.stride.core.shared.session.SessionScreenState
import org.stride.core.shared.session.SessionScreens
import org.stride.core.shared.today.TodayAnswer
import org.stride.core.shared.today.TodayAnswerKind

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

    private fun build(date: String, today: String, source: TrainingPlan = plan) =
        SessionScreens.build(date, 0, today, TodayAnswer(TodayAnswerKind.REST, today), source, null, imperial = false) as SessionScreenState.Session

    /** The quality session as today's, after [edit]. */
    fun session(edit: (WorkoutSuggestion) -> WorkoutSuggestion = { it }): SessionScreenState.Session {
        val edited = plan.copy(
            weeks = plan.weeks.map { w ->
                w.copy(days = w.days.map { d -> if (d.date == DATE) d.copy(sessions = d.sessions.map(edit)) else d })
            }
        )
        return build(DATE, today = plan.startDate, source = edited).let { it.copy(model = it.model.copy(isToday = true)) }
    }

    fun edit(change: (SessionScreenModel) -> SessionScreenModel) = session().let { it.copy(model = change(it.model)) }

    fun done() = edit {
        it.copy(status = PlanSessionStatus.COMPLETED, session = it.session.copy(done = true, runId = 7))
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
            )
        )
    }

    fun longRun() = build(checkNotNull(long.date), today = DATE)
}
