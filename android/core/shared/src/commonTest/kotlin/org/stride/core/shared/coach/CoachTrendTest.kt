package org.stride.core.shared.coach

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import org.stride.core.model.DailyLoadPoint
import org.stride.core.model.FormBand
import org.stride.core.model.SportType
import org.stride.core.science.model.DailyLoad
import org.stride.core.science.model.LoadMethod
import org.stride.core.science.pmc.AcwrOptions
import org.stride.core.science.pmc.buildAcwrSeries
import org.stride.core.shared.metrics.formOnDay

/** The trend inputs from stored rows (IOS-051), as Android's `InsightsRepository.today()` reads them. */
class CoachTrendTest {
    /** A Wednesday: this week is Mon 2 to Wed 4 November, last week Mon 26 October to Sun 1 November. */
    private val today = "2026-11-04"

    private val series = listOf(
        DailyLoadPoint(date = "2026-11-05", load = 70.0, ctl = 41.0, atl = 50.0, tsb = -9.0),
        DailyLoadPoint(date = "2026-10-30", load = 50.0, ctl = 38.0, atl = 40.0, tsb = -2.0),
        DailyLoadPoint(date = "2026-11-03", load = 60.0, ctl = 40.0, atl = 52.5, tsb = -12.5, acwr = 1.2)
    )

    private val activities = listOf(
        TrendActivity("2026-11-02", SportType.RUN, 10_000.0, 3_000.0, movingTimeSec = 2_900.0, load = 60.0),
        TrendActivity("2026-11-03", SportType.CYCLE, 20_000.0, 3_600.0, load = 40.0),
        TrendActivity("2026-11-04", SportType.TRAIL_RUN, 5_000.0, 1_800.0, load = 30.0),
        TrendActivity("2026-11-01", SportType.RUN, 8_000.0, 2_400.0),
        TrendActivity("2026-10-26", SportType.TREADMILL_RUN, 6_000.0, 1_900.0, movingTimeSec = 1_800.0, load = 35.0),
        TrendActivity("2026-10-25", SportType.RUN, 12_000.0, 4_000.0, load = 80.0),
        TrendActivity("2026-11-05", SportType.RUN, 9_000.0, 2_800.0, load = 55.0)
    )

    @Test
    fun buildsTheLatestDayAcwrAndCalendarWeeks() {
        val inputs = assertNotNull(trendInputs(TrendRequest(today, series, activities)))
        assertEquals(today, inputs.today)
        // The latest PMC day on or before today, not the future one, carried through today's rest day (#916).
        val form = formOnDay("2026-11-03", 40.0, 52.5, -12.5, today)
        assertEquals(DailyLoadPoint(date = today, load = 0.0, ctl = form.ctl, atl = form.atl, tsb = form.tsb), inputs.form)
        assertEquals(-12.5, form.tsb)
        assertEquals(FormBand.PRODUCTIVE, inputs.band)
        // Runs only, Monday to today; moving time when known.
        assertEquals(WeekTotals(distanceM = 15_000.0, durationSec = 4_700.0, load = 90.0, runs = 2), inputs.thisWeek)
        // Monday to Sunday of last week; a run without metrics counts with no load.
        assertEquals(WeekTotals(distanceM = 14_000.0, durationSec = 4_200.0, load = 35.0, runs = 2), inputs.lastWeek)
        // ACWR as Android computes it: core:science's series over the days with load, through today.
        val loads = series.sortedBy { it.date }.map { DailyLoad(it.date, it.load, 0.0, 0.0, LoadMethod.RTSS) }
        val expected = buildAcwrSeries(loads, AcwrOptions(throughDate = today)).last()
        assertEquals(expected.acwr, inputs.acwr)
        assertEquals(expected.flag, inputs.acwrFlag)
    }

    @Test
    fun nothingToExplainWithoutLoadOrRuns() {
        assertNull(trendInputs(TrendRequest(today)))
        // Only rides, and only runs outside the two weeks: still nothing.
        val other = listOf(activities[1], activities[5], activities[6])
        assertNull(trendInputs(TrendRequest(today, activities = other)))
    }

    @Test
    fun runsWithoutLoadStillMakeATrend() {
        val inputs = assertNotNull(trendInputs(TrendRequest(today, activities = listOf(activities[3]))))
        assertNull(inputs.form)
        assertNull(inputs.band)
        assertNull(inputs.acwr)
        assertEquals(1, inputs.lastWeek.runs)
        assertEquals(0, inputs.thisWeek.runs)
    }

    @Test
    fun onMondayLastWeekIsTheWeekBefore() {
        val inputs = assertNotNull(trendInputs(TrendRequest("2026-11-02", activities = activities)))
        assertEquals(1, inputs.thisWeek.runs)
        assertEquals(2, inputs.lastWeek.runs)
    }

    @Test
    fun formBandBoundaries() {
        assertEquals(FormBand.FRESH, formBand(FRESH_MIN_TSB))
        assertEquals(FormBand.NEUTRAL, formBand(4.9))
        assertEquals(FormBand.NEUTRAL, formBand(NEUTRAL_MIN_TSB))
        assertEquals(FormBand.PRODUCTIVE, formBand(-10.1))
        assertEquals(FormBand.PRODUCTIVE, formBand(PRODUCTIVE_MIN_TSB))
        assertEquals(FormBand.OVERREACHING, formBand(-30.1))
    }
}
