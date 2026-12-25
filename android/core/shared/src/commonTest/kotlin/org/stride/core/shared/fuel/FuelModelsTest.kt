package org.stride.core.shared.fuel

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.stride.core.science.coach.IllnessKind
import org.stride.core.science.fuel.FuelProduct
import org.stride.core.science.fuel.FuelVisibility
import org.stride.core.science.fuel.StomachComfort
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.model.WorkoutType
import org.stride.core.science.plan.RaceChecklistEdit
import org.stride.core.science.plan.RaceWeekPhase
import org.stride.core.science.plan.RecoveryRun
import org.stride.core.science.plan.RecoverySignal
import org.stride.core.science.plan.RecoveryStatus
import org.stride.core.science.util.DateKeys
import org.stride.core.shared.plan.PlanBuildOutcome
import org.stride.core.shared.plan.PlanBuilder
import org.stride.core.shared.plan.PlanFixtures
import org.stride.core.shared.race.RaceHolds
import org.stride.core.shared.today.CheckInAnswer
import org.stride.core.shared.today.checkInHold

/** The Fuel, race week and recovery screen models over the demo season's 24-week marathon plan. */
class FuelModelsTest {
    private val gel = FuelProduct("gel", "Gel", 25.0)

    private fun plan(name: String): TrainingPlan {
        val request = PlanFixtures.requests.first { it.first.startsWith(name) }.second
        return assertIs<PlanBuildOutcome.Built>(PlanBuilder.build(request, PlanFixtures.context())).plan
    }

    private val marathon by lazy { plan("marathon") }
    private val inputs get() = FuelInputs(PlanFixtures.TODAY, marathon, listOf(gel))

    private fun log(date: String, takenG: Double, comfort: StomachComfort) =
        FuelLogEntry(date, date, 120.0, takenG, takenG, comfort, sweatLossMlPerHour = 700)

    @Test
    fun fuelScreenStepsUpOverThePlansLongRuns() {
        val model = FuelScreens.build(inputs)
        val race = assertNotNull(model.race)
        assertEquals(60.0, race.goalGPerHour)
        assertEquals(30.0, race.raceGPerHour, "nothing practised yet")
        val steps = assertNotNull(model.training).steps
        assertEquals(30.0, steps.first().gPerHour)
        assertEquals(60.0, steps.last().gPerHour)
        assertTrue(steps.all { it.date < RACE })
        assertTrue(assertNotNull(model.nextRun).schedule.plannedG <= steps.first().totalG)
        assertTrue(assertNotNull(model.raceSchedule).intakes.all { it.atDistanceM != null })
        assertEquals(steps[3], FuelScreens.forSession(model, steps[3].key)?.step)
        assertNull(FuelScreens.forSession(model, "2026-12-14.9"))
    }

    @Test
    fun theLogDrivesTheNextStep() {
        val good = FuelScreens.build(inputs.copy(logs = listOf(log("2026-12-01", 100.0, StomachComfort.GOOD))))
        assertEquals(50.0, good.race?.raceGPerHour)
        assertEquals(60.0, good.training?.steps?.first()?.gPerHour)
        assertEquals(700.0, good.hydration.ceilingMlPerHour)
        val bad = FuelScreens.build(inputs.copy(logs = listOf(log("2026-12-01", 100.0, StomachComfort.BAD))))
        assertEquals(20.0, bad.training?.steps?.first()?.gPerHour)
        assertEquals(20.0, bad.race?.raceGPerHour, "the starting rate already upset the stomach")
        assertEquals(true, bad.race?.limitedByPractice)
    }

    @Test
    fun onlyBadPracticeIsSaidAsSuch() {
        fun after(vararg logs: FuelLogEntry) = FuelScreens.build(inputs.copy(logs = logs.toList())).startsLowerAfterUpset
        val bad = log("2026-12-01", 100.0, StomachComfort.BAD)
        assertTrue(after(bad))
        assertTrue(after(bad, log("2026-12-05", 40.0, StomachComfort.BAD)))
        assertFalse(after(), "nothing practised yet")
        assertFalse(after(bad, log("2026-12-05", 40.0, StomachComfort.GOOD)), "a comfortable run since")
        assertFalse(after(log("2026-12-01", 40.0, StomachComfort.MILD)), "mild discomfort alone")
    }

    @Test
    fun healthFlagsHideEveryTargetButKeepTheLog() {
        val logs = listOf(log("2026-12-01", 100.0, StomachComfort.GOOD))
        for ((flagged, halted) in listOf(true to false, false to true)) {
            val model = FuelScreens.build(inputs.copy(logs = logs, hasHealthFlags = flagged, halted = halted))
            assertEquals(if (halted) FuelVisibility.STOP else FuelVisibility.HEALTH_FLAG, model.visibility)
            assertTrue(model.seeProfessional)
            assertNull(model.race)
            assertNull(model.raceSchedule)
            assertNull(model.training)
            assertNull(model.nextRun)
            assertNull(model.hydration.ceilingMlPerHour)
            assertEquals(logs, model.log)
            val week = assertNotNull(RaceWeekScreens.build("2027-05-28", marathon, emptyList(), model))
            assertNull(week.fuel)
            assertTrue(week.seeProfessional)
        }
    }

    @Test
    fun aFeverPausesPracticeOnTheHeldDaysAndHidesARaceInsideThem() {
        val steps = assertNotNull(FuelScreens.build(inputs).training).steps
        val answer = CheckInAnswer(IllnessKind.SYSTEMIC, steps[0].date, steps[0].date)
        val today = steps[0].date
        val kept = checkInHold(answer, today)
        val hold = assertNotNull(RaceHolds.of(kept, RACE, today))
        val held = FuelScreens.build(inputs.copy(today = today, hold = hold))
        val left = assertNotNull(held.training).steps
        assertEquals(steps.map { it.date }.filter { it > hold.until }, left.map { it.date })
        assertTrue(left.size < steps.size)
        assertNotNull(held.race)
        val covered = FuelScreens.build(inputs.copy(today = today, hold = RaceHolds.of(kept, hold.until, today)))
        assertNull(covered.race)
        assertNull(covered.raceSchedule)
        assertNull(covered.training)
        assertNull(covered.nextRun)
    }

    @Test
    fun raceWeekPullsTheTaperAndTheTicks() {
        val fuel = FuelScreens.build(inputs.copy(today = "2027-05-28"))
        val edits = listOf(RaceChecklistEdit("race_details", doneAt = "2027-05-23T08:00:00Z"))
        val model = assertNotNull(RaceWeekScreens.build("2027-05-28", marathon, edits, fuel))
        assertTrue(model.isRaceWeek)
        assertEquals(2, model.week.daysToRace)
        assertEquals(1, model.week.doneCount)
        assertEquals(WorkoutType.RACE, model.race?.type)
        assertNotNull(model.fuel)
        assertEquals(RaceWeekPhase.BEFORE, RaceWeekScreens.build("2027-01-01", marathon, edits, fuel)?.week?.phase)
        assertNull(RaceWeekScreens.build("2027-01-01", plan("8-week"), edits, fuel), "a build has no race")
    }

    @Test
    fun recoveryStartsAfterTheRaceAndEndsWithAnOffer() {
        val runs = (0..60).map { RecoveryRun(DateKeys.addDays(RACE, -it), 45.0) }
        val base = RecoveryInputs("2027-05-31", marathon, raceRun = true, runs = runs)
        assertNull(RecoveryScreens.build(base.copy(today = RACE)))
        assertNull(RecoveryScreens.build(base.copy(raceRun = false)))
        val first = assertNotNull(RecoveryScreens.build(base))
        assertEquals(1 to 28, first.dayNumber to first.totalDays)
        assertEquals(WorkoutType.REST, first.today?.type)
        assertEquals("2027-06-28", first.nextPlanFrom)
        val sore = assertNotNull(RecoveryScreens.build(base.copy(signals = listOf(RecoverySignal("2027-05-31", pain = true)))))
        assertEquals("2027-06-29", sore.nextPlanFrom)
        val over = assertNotNull(RecoveryScreens.build(base.copy(today = "2027-06-28")))
        assertEquals(RecoveryStatus.DONE, over.block.status)
        assertTrue(over.offerNextGoal)
        assertNull(over.today)
        val tooSoon = marathon.copy(
            startDate = "2027-05-31",
            weeks = marathon.weeks.map { w ->
                w.copy(days = w.days.map { it.copy(date = null) })
            }
        )
        assertTrue(assertNotNull(RecoveryScreens.build(base.copy(nextPlan = tooSoon))).conflicts.isNotEmpty())
    }

    private companion object {
        const val RACE = "2027-05-30"
    }
}
