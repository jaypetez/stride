package org.stride.core.shared.metrics

import kotlin.math.exp
import kotlin.test.Test
import kotlin.test.assertEquals
import org.stride.core.science.model.DailyLoad
import org.stride.core.science.model.LoadMethod
import org.stride.core.science.model.PmcPoint
import org.stride.core.science.pmc.PmcOptions
import org.stride.core.science.pmc.buildPmcSeries

/** #916: today's form from a stored daily-load series that ends before today. */
class FormOnDayTest {
    @Test
    fun aRowOnTodayIsReturnedAsStored() {
        assertEquals(PmcPoint("2026-12-10", 50.0, 60.0, -8.0), formOnDay("2026-12-10", 50.0, 60.0, -8.0, "2026-12-10"))
    }

    @Test
    fun anOlderRowIsDecayedThroughTheRestDaysSince() {
        val p = formOnDay("2026-12-07", 50.0, 60.0, -3.0, "2026-12-10")
        assertEquals("2026-12-10", p.date)
        assertEquals(50.0 * exp(-3 / 42.0), p.ctl, 0.006)
        assertEquals(60.0 * exp(-3 / 7.0), p.atl, 0.006)
        // TSB is yesterday's CTL - ATL: it includes the last stored day's load, which the stored TSB does not.
        assertEquals(50.0 * exp(-2 / 42.0) - 60.0 * exp(-2 / 7.0), p.tsb, 0.006)
    }

    @Test
    fun matchesTheSeriesRebuiltThroughToday() {
        val loads = listOf(80.0, 0.0, 120.0, 60.0, 0.0, 150.0).mapIndexed { i, tss ->
            DailyLoad(date = "2026-12-0${i + 1}", tss = tss, durationSec = 0.0, distanceM = 0.0, method = LoadMethod.RTSS)
        }
        // Stored at the last recompute (2026-12-06); read on 2026-12-10 before any sync.
        val stored = buildPmcSeries(loads, PmcOptions(throughDate = "2026-12-06")).last()
        val rebuilt = buildPmcSeries(loads, PmcOptions(throughDate = "2026-12-10")).last()
        val carried = formOnDay(stored.date, stored.ctl, stored.atl, stored.tsb, "2026-12-10")
        assertEquals(rebuilt.date, carried.date)
        // The stored row is rounded to 2 dp; carrying it forward only shrinks that error.
        assertEquals(rebuilt.ctl, carried.ctl, 0.02)
        assertEquals(rebuilt.atl, carried.atl, 0.02)
        assertEquals(rebuilt.tsb, carried.tsb, 0.02)
    }
}
