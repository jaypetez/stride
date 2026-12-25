package org.stride.core.shared.plan

import kotlin.math.max
import org.stride.core.science.model.PlanProgress
import org.stride.core.science.model.PlanSessionStatus
import org.stride.core.science.model.PlanWeek
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.model.WorkoutType
import org.stride.core.science.plan.planDayDate
import org.stride.core.science.util.DateKeys

/** The goal race's week with the race apart from the running around it, in km. */
data class RaceWeekSize(val weekNumber: Int, val raceKm: Double, val plannedKm: Double, val doneKm: Double)

/** How big a season gets. Race week is left out of [biggestWeek]: a marathon is not a training week. */
data class SeasonSize(val biggestWeek: Int?, val biggestKm: Double, val race: RaceWeekSize?)

private const val METRES_PER_KM = 1_000.0
private const val DATE_KEY = 10

/** The season's biggest training week (the first of equals) and its race, from the plan and what was run of it. */
fun seasonSize(plan: TrainingPlan, progress: PlanProgress?): SeasonSize {
    val (raceWeeks, training) = plan.weeks.partition { PlanModels.isRaceWeek(plan, it) }
    val biggest = training.maxByOrNull { it.plannedM() }?.takeIf { it.plannedM() > 0 }
    return SeasonSize(
        biggestWeek = biggest?.weekNumber,
        biggestKm = (biggest?.plannedM() ?: 0.0) / METRES_PER_KM,
        race = raceWeeks.lastOrNull()?.let { raceWeek(plan, it, progress) }
    )
}

private fun PlanWeek.plannedM(): Double = days.sumOf { d -> d.sessions.sumOf { it.targetDistanceM ?: 0.0 } }

private fun raceWeek(plan: TrainingPlan, week: PlanWeek, progress: PlanProgress?): RaceWeekSize {
    val tuneUps = plan.tuneUps.orEmpty().map { DateKeys.toDateKey(it.date) }
    val dates = week.days.map { planDayDate(plan, week, it) }
    val races = week.days.zip(dates).filter { (_, date) -> date !in tuneUps }
        .flatMap { (day, date) -> day.sessions.mapIndexed { i, s -> "$date.$i" to s } }
        .filter { (_, s) -> s.type == WorkoutType.RACE }.toMap()
    val raceM = races.values.sumOf { it.targetDistanceM ?: 0.0 }
    val done = progress?.takeIf { it.planId == plan.id }?.entries.orEmpty().filter {
        it.date.take(DATE_KEY) in dates && it.key !in races &&
            (it.status == PlanSessionStatus.COMPLETED || it.status == PlanSessionStatus.PARTIAL)
    }
    return RaceWeekSize(
        weekNumber = week.weekNumber,
        raceKm = raceM / METRES_PER_KM,
        plannedKm = max(0.0, week.plannedM() - raceM) / METRES_PER_KM,
        doneKm = done.sumOf { it.actualDistanceM ?: 0.0 } / METRES_PER_KM
    )
}
