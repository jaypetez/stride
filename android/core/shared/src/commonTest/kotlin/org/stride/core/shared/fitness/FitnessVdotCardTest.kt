package org.stride.core.shared.fitness

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.datetime.LocalDate
import org.stride.core.science.model.AthleteProfile
import org.stride.core.science.vdot.VdotEvidenceKind
import org.stride.core.science.vdot.VdotHistory

/** The VDOT card's model (IOS-045): Android's `progressionChartData` and `VdotCard` values, on the demo season. */
class FitnessVdotCardTest {
    private val session = FitnessGolden.session()
    private val history = assertNotNull(session.data.vdot).history
    private val card = assertNotNull(vdotCard(session.data.vdot))
    private val progression = assertNotNull(card.progression)
    private val chart = assertNotNull(progression.chart)

    @Test
    fun raceKeysFollowAndroidsDistanceBands() {
        assertEquals("5k", vdotRaceKey(5_000.0))
        assertEquals("10k", vdotRaceKey(10_050.0))
        assertEquals("half", vdotRaceKey(21_097.5))
        assertEquals("marathon", vdotRaceKey(42_195.0))
        assertNull(vdotRaceKey(15_000.0))
    }

    @Test
    fun distancesAreInTheRunnersUnit() {
        val miles = assertNotNull(vdotCard(session.data.vdot, imperial = true))
        assertEquals(listOf("5.0 km", "10.0 km", "21.1 km", "42.2 km"), card.predictions.map { it.distanceText })
        assertEquals(listOf("3.1 mi", "6.2 mi", "13.1 mi", "26.2 mi"), miles.predictions.map { it.distanceText })
        assertEquals("13.1 mi", miles.progression?.goal?.distanceText)
        val efforts = miles.progression?.steps.orEmpty().flatMap { it.evidence }.mapNotNull { it.distanceText }
        assertTrue(efforts.isNotEmpty() && efforts.all { it.endsWith(" mi") }, "$efforts")
    }

    @Test
    fun noCardWithoutAStepOrAnEstimate() {
        assertNull(vdotCard(null))
        val history = VdotHistory(
            asOf = "2026-12-10",
            from = "2026-09-17",
            weeks = 12,
            current = null,
            steps = emptyList(),
            goal = null,
            prediction = null,
            band = null,
            axis = null
        )
        assertNull(vdotCard(FitnessVdot(null, emptyList(), history)))
        // Nothing stored: no step, no estimate, no card.
        assertNull(vdotCard(fitnessVdot(emptyList(), AthleteProfile(), emptyList(), null, null, "2026-12-10")))
    }

    @Test
    fun theStepLineMovesOnlyAtStepsAndIsHeldToToday() {
        val steps = history.steps
        // One corner per step, one more per change, and the hold to today.
        assertEquals(2 * steps.size, chart.stepLine.size)
        chart.stepLine.zipWithNext { a, b -> assertTrue(a.day == b.day || a.vdot == b.vdot) }
        assertEquals(chart.todayDay, chart.stepLine.last().day)
        assertEquals(steps.last().vdot, chart.stepLine.last().vdot)
    }

    @Test
    fun marksSkipTheCarriedInStartAndKeepBreaksApart() {
        val evidence = history.steps.flatMap { it.evidence }.filter { it.kind != VdotEvidenceKind.START }
        assertEquals(evidence.size, chart.marks.size)
        assertEquals(evidence.count { it.kind == VdotEvidenceKind.BREAK }, chart.marks.count { it.mark == "break" })
        assertEquals(
            evidence.count { it.kind != VdotEvidenceKind.BREAK && it.used },
            chart.marks.count { it.mark == "used" }
        )
    }

    @Test
    fun theAxisRunsToRaceDayWithSplitsAndToday() {
        val band = assertNotNull(history.band)
        assertEquals(band.raceDate, LocalDate.fromEpochDays(chart.endDay).toString())
        assertEquals(history.from, chart.xTicks.first().date)
        assertTrue(chart.xTicks.any { it.day == chart.todayDay })
        assertEquals(chart.xTicks.sortedBy { it.day }, chart.xTicks)
        assertEquals(band.points.size, chart.band.size)
        assertEquals(band.points.size, progression.band.size)
        assertEquals(assertNotNull(history.axis).ticks.size, chart.yTicks.size)
    }

    @Test
    fun theTableCarriesEveryStepAndItsEvidence() {
        assertEquals(history.steps.size, progression.steps.size)
        progression.steps.zip(history.steps) { row, step ->
            assertEquals(step.date, row.date)
            assertEquals(FitnessFormat.number(step.vdot, 1), row.vdotText)
            assertEquals(step.evidence.size, row.evidence.size)
        }
    }
}
