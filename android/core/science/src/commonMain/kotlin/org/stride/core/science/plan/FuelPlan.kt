package org.stride.core.science.plan

import org.stride.core.science.fuel.FuelRun
import org.stride.core.science.fuel.GUT_MIN_RUN_MIN
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.model.WorkoutType
import org.stride.core.science.util.DateKeys

/* What fuelling reads from a saved plan. Mirrors packages/core/src/coach/fuel-plan.ts; nothing here changes the plan. */

private const val SECONDS_PER_MINUTE = 60.0
private val NOT_PRACTICE = setOf(WorkoutType.REST, WorkoutType.CROSS_TRAINING, WorkoutType.RACE)

/**
 * The plan's runs from [asOf] on that are long enough for fuel practice, oldest first. The key is the plan-progress
 * key, `<date>.<index within the day>`.
 */
fun planFuelRuns(plan: TrainingPlan, asOf: String): List<FuelRun> {
    val today = DateKeys.toDateKey(asOf)
    return plan.weeks
        .flatMap { week ->
            week.days.flatMap { day ->
                val date = planDayDate(plan, week, day)
                day.sessions.mapIndexedNotNull { i, s ->
                    FuelRun("$date.$i", date, (s.targetDurationSec ?: 0.0) / SECONDS_PER_MINUTE).takeIf { s.type !in NOT_PRACTICE }
                }
            }
        }
        .filter { it.date >= today && it.durationMin >= GUT_MIN_RUN_MIN }
        .sortedBy { it.date }
}

/** How long the goal race should take, minutes: the goal time, else the plan's race session; null without either. */
fun planRaceMinutes(plan: TrainingPlan): Double? {
    val seconds = plan.goal.goalTimeSec
        ?: plan.weeks.flatMap { it.days }.flatMap { it.sessions }.lastOrNull { it.type == WorkoutType.RACE }?.targetDurationSec
    return seconds?.div(SECONDS_PER_MINUTE)
}
