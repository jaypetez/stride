package org.stride.core.shared.coach

import kotlinx.datetime.DatePeriod
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.minus
import kotlinx.serialization.Serializable
import org.stride.core.model.DailyLoadPoint
import org.stride.core.model.FormBand
import org.stride.core.model.SportType
import org.stride.core.science.model.DailyLoad
import org.stride.core.science.model.LoadMethod
import org.stride.core.science.pmc.AcwrOptions
import org.stride.core.science.pmc.buildAcwrSeries
import org.stride.core.shared.metrics.formOnDay

/*
 * The trend facts' inputs from stored rows (IOS-051): what Android's `InsightsRepository.today()` (core:data) reads for
 * the coach, as a pure function, so iOS builds the same [TrendInputs] from its GRDB store. Every number is computed
 * here; the app only reads rows and passes them in.
 */

/** Form band from TSB (GOAL.md §7): race-day form +5..+25, productive 0..−30, below −30 back off. */
fun formBand(tsb: Double): FormBand = when {
    tsb >= FRESH_MIN_TSB -> FormBand.FRESH
    tsb >= NEUTRAL_MIN_TSB -> FormBand.NEUTRAL
    tsb >= PRODUCTIVE_MIN_TSB -> FormBand.PRODUCTIVE
    else -> FormBand.OVERREACHING
}

const val FRESH_MIN_TSB = 5.0
const val NEUTRAL_MIN_TSB = -10.0
const val PRODUCTIVE_MIN_TSB = -30.0

/** One stored activity as the weekly totals read it: its local day, sport, distance, time and computed load. */
@Serializable
data class TrendActivity(
    /** YYYY-MM-DD in the activity's own zone (the store's `local_date`). */
    val localDate: String,
    val sport: SportType,
    val distanceM: Double,
    val durationSec: Double,
    val movingTimeSec: Double? = null,
    /** The engine's load for it, or null before metrics were computed. */
    val load: Double? = null
)

/** The stored rows the trend facts are built from: the daily load series and the activities of the last two weeks. */
@Serializable
data class TrendRequest(
    /** YYYY-MM-DD in the phone's zone. */
    val today: String,
    val dailyLoads: List<DailyLoadPoint> = emptyList(),
    val activities: List<TrendActivity> = emptyList()
)

/**
 * The fitness-trend inputs as Android's `InsightsRepository.today()` computes them: the latest PMC day on or before
 * today carried forward to today (#916), its form band, today's ACWR and flag from the daily loads, and the runs of this
 * and last calendar week (Monday to Sunday). Null when there is nothing to explain yet (no PMC day and no runs in
 * either week), as Android's coach facts source.
 */
fun trendInputs(request: TrendRequest): TrendInputs? {
    val today = LocalDate.parse(request.today)
    val series = request.dailyLoads.sortedBy { it.date }
    // Today's form, with the rest days since the last recompute carried forward (#916).
    val latest = series.lastOrNull { it.date <= request.today }?.let { row ->
        val p = formOnDay(row.date, row.ctl, row.atl, row.tsb, request.today)
        if (p.date == row.date) row else DailyLoadPoint(date = p.date, load = 0.0, ctl = p.ctl, atl = p.atl, tsb = p.tsb)
    }
    val loads = series.filter { it.load > 0 }
        .map { DailyLoad(date = it.date, tss = it.load, durationSec = 0.0, distanceM = 0.0, method = LoadMethod.RTSS) }
    val acwr = if (loads.isEmpty()) null else buildAcwrSeries(loads, AcwrOptions(throughDate = request.today)).lastOrNull()
    val weekStart = today.minus(DatePeriod(days = today.dayOfWeek.ordinal - DayOfWeek.MONDAY.ordinal))
    val lastWeekStart = weekStart.minus(DatePeriod(days = DAYS_PER_WEEK))

    fun volume(from: LocalDate, to: LocalDate): WeekTotals {
        val inWeek = request.activities.filter { a ->
            val d = LocalDate.parse(a.localDate)
            d >= from && d <= to && a.sport.isRun
        }
        return WeekTotals(
            distanceM = inWeek.sumOf { it.distanceM },
            durationSec = inWeek.sumOf { it.movingTimeSec ?: it.durationSec },
            load = inWeek.sumOf { it.load ?: 0.0 },
            runs = inWeek.size
        )
    }
    val thisWeek = volume(weekStart, today)
    val lastWeek = volume(lastWeekStart, weekStart.minus(DatePeriod(days = 1)))
    if (latest == null && thisWeek.runs == 0 && lastWeek.runs == 0) return null
    return TrendInputs(
        today = request.today,
        form = latest,
        band = latest?.let { formBand(it.tsb) },
        acwr = acwr?.acwr,
        acwrFlag = acwr?.flag,
        thisWeek = thisWeek,
        lastWeek = lastWeek
    )
}

private const val DAYS_PER_WEEK = 7
