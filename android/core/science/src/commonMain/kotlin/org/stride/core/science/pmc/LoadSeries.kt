package org.stride.core.science.pmc

import kotlinx.serialization.Serializable
import org.stride.core.science.model.AcwrPoint
import org.stride.core.science.model.DailyLoad
import org.stride.core.science.model.LoadMethod
import org.stride.core.science.model.SportType
import org.stride.core.science.util.DateKeys
import org.stride.core.science.util.toFixed
import org.stride.core.science.util.toFixedString

/*
 * Two load series side by side: total load (every sport) and running load (runs only). Total load drives fatigue and
 * readiness; running load drives the limits on running, because legs adapt to running by running. No sport is converted
 * into another. Mirrors packages/core/src/science/load-series.ts (docs/science/daniels.md#load-series).
 */

/** The sports whose load counts as running load. */
val RUNNING_LOAD_SPORTS: Set<SportType> = setOf(SportType.RUN, SportType.TRAIL_RUN, SportType.TREADMILL_RUN)

const val TOTAL_LOAD_TEXT =
    "Total load counts every activity: runs, rides, swims, walks and gym work. It shows how tired training has made you."

const val RUNNING_LOAD_TEXT =
    "Running load counts only your runs. Your running limits use it, because a bike ride does not prepare your legs for more running."

/** One activity's stored load with its sport. [date] is its local day key. */
@Serializable
data class SportLoad(
    val id: String,
    val date: String,
    val sportType: SportType,
    val tss: Double,
    val durationSec: Double,
    val distanceM: Double,
    val method: LoadMethod
)

/** [total]: every sport (fatigue, form, readiness). [running]: runs only (the running ramp and load ratio). */
@Serializable
data class LoadSeries(val total: List<DailyLoad>, val running: List<DailyLoad>)

private fun sumByDay(rows: List<SportLoad>): List<DailyLoad> = rows.groupBy { it.date }.map { (date, day) ->
    DailyLoad(
        date = date,
        tss = day.fold(0.0) { a, r -> a + r.tss },
        durationSec = day.fold(0.0) { a, r -> a + r.durationSec },
        distanceM = day.fold(0.0) { a, r -> a + r.distanceM },
        // The first of the strongest, as pmc.ts#strongerLoadMethod keeps.
        method = day.map { it.method }.reduce { a, b -> if (b.rank > a.rank) b else a },
        activityIds = day.map { it.id }
    )
}.sortedBy { it.date }

/** Both series from loads that are already computed. Mirrors load-series.ts#splitLoads. */
fun splitLoads(rows: List<SportLoad>): LoadSeries = LoadSeries(
    total = sumByDay(rows),
    running = sumByDay(rows.filter { it.sportType in RUNNING_LOAD_SPORTS })
)

/**
 * What the two series say as of [asOf]: the last 7 days of each; [fatigue] and [form] from total load; [runningFitness],
 * [runningFatigue] and [runningRatio] from running load (the running limits' inputs).
 */
@Serializable
data class LoadOverview(
    val asOf: String,
    val total7: Double,
    val running7: Double,
    val other7: Double,
    val fatigue: Double? = null,
    val form: Double? = null,
    val runningFitness: Double? = null,
    val runningFatigue: Double? = null,
    val runningRatio: AcwrPoint? = null,
    val sentence: String
)

/** Mirrors load-series.ts#loadOverview. */
fun loadOverview(series: LoadSeries, asOf: String): LoadOverview {
    val day = DateKeys.toDateKey(asOf)
    val from = DateKeys.addDays(day, -6)
    fun last7(rows: List<DailyLoad>) = toFixed(rows.filter { it.date in from..day }.fold(0.0) { a, r -> a + r.tss }, 1)
    fun upTo(rows: List<DailyLoad>) = rows.filter { it.date <= day }
    val options = PmcOptions(throughDate = day)
    val total = buildPmcSeries(upTo(series.total), options).lastOrNull()
    val running = buildPmcSeries(upTo(series.running), options).lastOrNull()
    val total7 = last7(series.total)
    val running7 = last7(series.running)
    val other7 = toFixed(total7 - running7, 1)
    val sum = toFixedString(total7, 0)
    return LoadOverview(
        asOf = day,
        total7 = total7,
        running7 = running7,
        other7 = other7,
        fatigue = total?.atl,
        form = total?.tsb,
        runningFitness = running?.ctl,
        runningFatigue = running?.atl,
        runningRatio = buildAcwrSeries(upTo(series.running), AcwrOptions(throughDate = day)).lastOrNull(),
        sentence = when {
            total7 <= 0 -> "No training load in the last 7 days."

            other7 <= 0 -> "All of your last 7 days' load of $sum came from running."

            else -> "Your last 7 days add up to $sum load: ${toFixedString(running7, 0)} from running and " +
                "${toFixedString(other7, 0)} from other sports."
        }
    )
}
