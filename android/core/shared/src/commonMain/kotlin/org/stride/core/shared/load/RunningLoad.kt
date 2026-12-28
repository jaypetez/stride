package org.stride.core.shared.load

import kotlinx.datetime.TimeZone
import org.stride.core.model.Activity
import org.stride.core.model.LoadMethod
import org.stride.core.science.model.DailyLoad
import org.stride.core.science.model.LoadMethod as ScienceLoadMethod
import org.stride.core.science.pmc.PmcOptions
import org.stride.core.science.pmc.SportLoad
import org.stride.core.science.pmc.buildPmcSeries
import org.stride.core.science.pmc.splitLoads
import org.stride.core.shared.metrics.localDate
import org.stride.core.shared.metrics.toScience
import org.stride.core.shared.plan.AdaptLoadRow

/**
 * The running-only twin of the stored daily series: load, fitness (CTL), fatigue (ATL) and form of the runs alone,
 * through [today]. It seeds the limits on running (the plan's ramp cap), which a ride or a walk must not raise; the
 * stored series stays total load. Empty without runs.
 */
fun runningLoadRows(loads: List<SportLoad>, today: String): List<AdaptLoadRow> {
    val running = splitLoads(loads).running.filter { it.date <= today }
    val byDate = running.associateBy(DailyLoad::date)
    return buildPmcSeries(running, PmcOptions(throughDate = today))
        .map { AdaptLoadRow(it.date, byDate[it.date]?.tss ?: 0.0, it.ctl, it.atl, it.tsb) }
}

/** This activity's stored [load] with its sport: what total and running load are split from. */
fun Activity.sportLoad(load: Double, method: LoadMethod, zone: TimeZone): SportLoad = SportLoad(
    id = id.toString(),
    date = localDate(zone),
    sportType = sport.toScience(),
    tss = load,
    durationSec = movingTimeSec ?: durationSec,
    distanceM = distanceM,
    method = when (method) {
        LoadMethod.RTSS -> ScienceLoadMethod.RTSS
        LoadMethod.TRIMP -> ScienceLoadMethod.TRIMP
        LoadMethod.DURATION -> ScienceLoadMethod.DURATION
    }
)
