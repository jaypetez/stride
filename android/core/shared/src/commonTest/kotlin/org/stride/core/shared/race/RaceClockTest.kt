package org.stride.core.shared.race

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.stride.core.science.fuel.FuelIntake
import org.stride.core.science.fuel.FuelSchedule
import org.stride.core.science.pacing.ElevationPoint

/** Race day by the phone's clock, the finished race and the course check. */
class RaceClockTest {
    private val plan = RaceFixtures.built(RaceFixtures.MARATHON).plan
    private val pacing = assertIs<RaceDayOutcome.Ready>(RaceDays.build(RaceDayRequest(plan.goal, 12_600.0, imperial = false))).model
    private val fuel = FuelSchedule(
        targetG = 50,
        plannedG = 50.0,
        plannedGPerHour = 25.0,
        intakes = listOf(30, 60).map { FuelIntake(it, null, "gel", "Gel", 1, 25.0, 25.0) },
        servingsTooLarge = false
    )

    private fun at(elapsedSec: Long) = RaceClocks.at(START, START + elapsedSec, pacing, fuel)

    @Test
    fun countsDownThenUpThenStops() {
        assertEquals(RaceClockPhase.UNSET, RaceClocks.at(null, START, pacing, fuel).phase)
        assertEquals("1 h 12 min", at(-72 * 60).toStartText)
        assertEquals("1 min", at(-1).toStartText)
        assertEquals("0:00", at(0).elapsedText)
        assertEquals("1:04:31", at(3871).elapsedText)
        assertEquals(RaceClockPhase.OVER, at(12_600 * 2 + 1).phase)
    }

    @Test
    fun theNextFuelAndSplitComeFromThePlan() {
        assertEquals("30 min", at(0).nextFuelInText)
        assertEquals("30 min", at(0).nextFuelAtText)
        assertEquals("now", at(30 * 60 + 60).nextFuelInText, "a serving stays up for a moment after it was due")
        assertEquals("1 h", at(32 * 60).nextFuelAtText)
        assertNull(at(63 * 60).nextFuel)
        assertEquals("1", assertNotNull(at(0).nextSplit).label)
        assertEquals("2", assertNotNull(at(pacing.splits[0].cumulativeSec.toLong() + 1).nextSplit).label)
        assertNull(at(12_601).nextSplit)
    }

    @Test
    fun stretchesPaceTheWholeStretch() {
        val hilly = List(43) { i -> ElevationPoint(i * 42_195.0 / 42, if (i % 2 == 0) 0.0 else 20.0) }
        val request = RaceDayRequest(plan.goal, 12_600.0, profile = hilly, imperial = false)
        val splits = assertIs<RaceDayOutcome.Ready>(RaceDays.build(request)).model.splits
        val rows = RaceSplits.stretches(splits, 5, imperial = false)
        assertEquals(listOf("5", "10", "15", "20", "25", "30", "35", "40", "42.2"), rows.map { it.label })
        assertEquals(splits.sumOf { it.timeSec }, rows.sumOf { it.timeSec }, 1e-6)
        assertEquals(splits.last().cumulativeText, rows.last().cumulativeText)
        assertEquals(RaceText.pace(splits.take(5).sumOf { it.timeSec } / 5, false), rows.first().paceText)
        assertTrue(rows.all { it.gradeText == null })
    }

    @Test
    fun withoutSplitsOrFuelItOnlyCounts() {
        val clock = RaceClocks.at(START, START + 60, null, null)
        assertEquals("1:00", clock.elapsedText)
        assertNull(clock.nextFuel)
        assertNull(clock.nextSplit)
    }

    @Test
    fun aFinishIsComparedWithTheGoalOnlyOverTheWholeDistance() {
        val fast = assertNotNull(RaceFinishes.build(plan, 12_521.0, 42_400.0, false))
        assertTrue(fast.goalMet)
        assertEquals("1:19 faster than your goal", fast.goalText)
        assertEquals("3:28:41", fast.timeText)
        val slow = assertNotNull(RaceFinishes.build(plan, 12_660.0, 42_195.0, false))
        assertEquals("1:00 slower than your goal" to false, slow.goalText to slow.goalMet)
        assertEquals("Exactly your goal time", RaceFinishes.build(plan, 12_600.0, 42_195.0, false)?.goalText)
        val stopped = assertNotNull(RaceFinishes.build(plan, 6000.0, 20_000.0, false))
        assertNull(stopped.goalText, "half of it says nothing about the goal")
        assertEquals(true to false, fast.fullDistance to stopped.fullDistance)
        assertNull(RaceFinishes.build(plan, 0.0, 42_195.0, false))
    }

    @Test
    fun aCourseOfAnotherLengthIsRefusedInWords() {
        fun course(metres: Double) = listOf(ElevationPoint(0.0, 10.0), ElevationPoint(metres, 20.0))
        assertNull(RaceCourses.problem(course(42_600.0), 42_195.0, false))
        assertEquals(
            "This course is 21.1 km long and your race is 42.2 km. Pick the file for your race.",
            RaceCourses.problem(course(21_097.0), 42_195.0, false)
        )
        assertNotNull(RaceCourses.problem(emptyList(), 42_195.0, false))
    }

    private companion object {
        const val START = 1_800_000_000L
    }
}
