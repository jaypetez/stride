package org.stride.core.shared.fitness

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.datetime.LocalDate
import org.stride.core.model.DailyLoadPoint
import org.stride.core.science.model.WellnessDay

class FitnessInsightsTest {
    private fun day(date: String, load: Double = 10.0, acwr: Double? = null) = DailyLoadPoint(date, load, 40.0, 45.0, -5.0, acwr)

    @Test
    fun mondayOfIsTheWeekStart() {
        assertEquals(LocalDate(2026, 12, 7), mondayOf(LocalDate(2026, 12, 10)))
        assertEquals(LocalDate(2026, 12, 7), mondayOf(LocalDate(2026, 12, 7)))
        assertEquals(LocalDate(2026, 12, 7), mondayOf(LocalDate(2026, 12, 13)))
        assertEquals(LocalDate(2026, 9, 21), zoneWeeksStart(LocalDate(2026, 12, 10)))
    }

    @Test
    fun pmcWindowKeepsTheLastDaysEndingAtTheNewestPoint() {
        val pmc = listOf(day("2026-12-01"), day("2026-12-05"), day("2026-12-06"), day("2026-12-07"))
        assertEquals(listOf("2026-12-05", "2026-12-06", "2026-12-07"), pmcWindow(pmc, 3).map { it.date })
        assertTrue(pmcWindow(emptyList(), 3).isEmpty())
    }

    @Test
    fun restingHrUsesTheThirtySevenDayWindow() {
        val today = LocalDate(2026, 12, 10)
        assertEquals(LocalDate(2026, 11, 4), restingHrWindowStart(today))
        assertNull(restingHrInsights(listOf(WellnessDay("2026-11-03", 50.0)), today))
        val rhr = restingHrInsights(listOf(WellnessDay("2026-12-09", 50.0), WellnessDay("2026-11-03", 49.0)), today)!!
        assertEquals(listOf("2026-12-09"), rhr.days.map { it.date })
        val chart = restingHrChartDays(rhr)
        assertEquals(37, chart.size)
        assertEquals("2026-11-04" to null, chart.first())
        assertEquals(50.0, chart[chart.size - 2].second)
    }

    @Test
    fun rampNeedsMoreThanAWeek() {
        assertNull(fitnessRampRate((1..7).map { day("2026-12-0$it") }))
        assertEquals(0.0, fitnessRampRate((1..8).map { day("2026-12-0$it") }))
    }

    @Test
    fun loadDaysSkipRestDays() {
        assertEquals(listOf("2026-12-02"), loadDays(listOf(day("2026-12-01", load = 0.0), day("2026-12-02"))).map { it.date })
    }

    @Test
    fun rangesDefaultToThreeMonths() {
        assertEquals(FitnessRange.THREE_MONTHS, FitnessRange.of(null))
        assertEquals(FitnessRange.THREE_MONTHS, FitnessRange.of("bogus"))
        assertEquals(FitnessRange.ONE_YEAR, FitnessRange.of("ONE_YEAR"))
        assertEquals(listOf(42, 91, 182, 365), FitnessRange.entries.map { it.days })
    }

    @Test
    fun anEmptyDatabaseHasNoCards() {
        val session = FitnessSession(FitnessRequest(today = "2026-12-10", zone = "UTC"))
        val screen = session.screen(null, imperial = false)
        assertTrue(!session.hasActivities && screen.noPmc)
        assertEquals("THREE_MONTHS", screen.range)
        assertNull(screen.pmc)
        assertNull(screen.acwr)
        assertNull(screen.intensity)
        assertNull(screen.zones)
        assertNull(screen.restingHr)
    }
}
