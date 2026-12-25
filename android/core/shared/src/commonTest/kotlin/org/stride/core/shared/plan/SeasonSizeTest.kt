package org.stride.core.shared.plan

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import org.stride.core.science.model.PlanDay
import org.stride.core.science.model.PlanPhase
import org.stride.core.science.model.PlanProgress
import org.stride.core.science.model.PlanProgressEntry
import org.stride.core.science.model.PlanProgressSource
import org.stride.core.science.model.PlanSessionStatus
import org.stride.core.science.model.PlanWeek
import org.stride.core.science.model.RaceDistance
import org.stride.core.science.model.RaceGoal
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.model.TuneUpRace
import org.stride.core.science.model.WorkoutSuggestion
import org.stride.core.science.model.WorkoutType

/** Race week counts the race itself, so it must never be "your biggest week". */
class SeasonSizeTest {
    private fun run(km: Double, type: WorkoutType = WorkoutType.EASY) =
        WorkoutSuggestion(type = type, title = "", description = "", rationale = "", targetDistanceM = km * 1_000)

    private fun week(number: Int, vararg days: PlanDay) =
        PlanWeek(weekNumber = number, phase = PlanPhase.BASE, focus = "", days = days.toList())

    private val plan = TrainingPlan(
        id = "p",
        createdAt = "2026-11-01T00:00:00Z",
        goal = RaceGoal(distance = RaceDistance.MARATHON, date = "2026-11-22"),
        startDate = "2026-11-02",
        weeks = listOf(
            week(1, PlanDay(1, "2026-11-02", listOf(run(20.0))), PlanDay(7, "2026-11-08", listOf(run(30.0)))),
            week(2, PlanDay(1, "2026-11-09", listOf(run(30.0))), PlanDay(7, "2026-11-15", listOf(run(10.0, WorkoutType.RACE)))),
            week(3, PlanDay(1, "2026-11-16", listOf(run(24.0))), PlanDay(7, "2026-11-22", listOf(run(42.195, WorkoutType.RACE))))
        ),
        tuneUps = listOf(TuneUpRace("2026-11-15", 10_000.0))
    )

    @Test
    fun raceWeekIsNotTheBiggestWeekAndItsRaceStandsApart() {
        val size = seasonSize(plan, null)
        assertEquals(1, size.biggestWeek)
        assertEquals(50.0, size.biggestKm)
        val race = assertNotNull(size.race)
        assertEquals(3, race.weekNumber, "a tune-up race does not make a race week")
        assertEquals(42.195, race.raceKm)
        assertEquals(24.0, race.plannedKm, 1e-9)
        assertEquals(0.0, race.doneKm)
    }

    @Test
    fun theRaceRunIsNotCountedAsTrainingDone() {
        fun done(date: String, km: Double) = PlanProgressEntry(
            key = "$date.0",
            date = date,
            index = 0,
            status = PlanSessionStatus.COMPLETED,
            actualDistanceM = km * 1_000,
            source = PlanProgressSource.MATCHER
        )
        val progress = PlanProgress("p", "2026-11-22", listOf(done("2026-11-16", 23.0), done("2026-11-22", 42.3)))
        assertEquals(23.0, seasonSize(plan, progress).race?.doneKm)
    }

    @Test
    fun aPlanWithoutARaceHasNoRaceWeek() {
        val base = plan.copy(weeks = plan.weeks.take(1), tuneUps = null)
        assertNull(seasonSize(base, null).race)
        assertEquals(1, seasonSize(base, null).biggestWeek)
    }
}
