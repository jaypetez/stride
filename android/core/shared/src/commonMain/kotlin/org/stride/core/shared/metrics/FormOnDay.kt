package org.stride.core.shared.metrics

import org.stride.core.science.model.DailyLoad
import org.stride.core.science.model.LoadMethod
import org.stride.core.science.model.PmcPoint
import org.stride.core.science.pmc.PmcOptions
import org.stride.core.science.pmc.buildPmcSeries
import org.stride.core.science.util.DateKeys

/**
 * The PMC point (CTL, ATL, TSB) on [today], from the last stored daily-load row on or before it (#916).
 *
 * The stored series only reaches the day of the last recompute, so before the day's first sync the last row is an
 * older day's: its TSB is the day before's form and its CTL/ATL are not decayed. No load is known for the days since
 * (a sync would have recomputed them), so they are carried forward as rest days with core:science's
 * [buildPmcSeries], seeded with that row. A row already on [today] is returned as stored.
 */
fun formOnDay(date: String, ctl: Double, atl: Double, tsb: Double, today: String): PmcPoint {
    if (date >= today) return PmcPoint(date = date, ctl = ctl, atl = atl, tsb = tsb)
    val restDay = DailyLoad(date = DateKeys.addDays(date, 1), tss = 0.0, durationSec = 0.0, distanceM = 0.0, method = LoadMethod.RTSS)
    return buildPmcSeries(listOf(restDay), PmcOptions(seedCtl = ctl, seedAtl = atl, throughDate = today)).last()
}
