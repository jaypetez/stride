package org.stride.core.shared.metrics

import kotlinx.serialization.Serializable
import org.stride.core.science.model.DailyLoad
import org.stride.core.science.pmc.LoadSeries
import org.stride.core.science.util.DateKeys
import org.stride.core.science.util.jsToFixed

/*
 * Series the Progress charts draw beside the raw ones (RVP-014, RVP-042): the 7-day average of a noisy daily series, and
 * each week's load split into running and other sports. They describe stored numbers and feed no status, plan or limit.
 * Mirrors packages/core/src/metrics/trends.ts; contracts/science-golden/metric-trends.json pins both.
 */

/** Days averaged by the trend line: the same window the resting-HR and HRV statuses use. */
const val METRIC_TREND_DAYS = 7

/** Values the window needs; fewer say nothing about a trend. Engineering default. */
const val METRIC_TREND_MIN_VALUES = 3

/**
 * The trailing [METRIC_TREND_DAYS]-day mean at every point of a daily [series] (oldest first), 2 dp. Days without a value
 * are skipped, not read as zero; null where the window holds fewer than [METRIC_TREND_MIN_VALUES] values.
 */
fun metricTrend(series: List<MetricSeriesPoint>): List<MetricSeriesPoint> {
    var first = 0
    return series.mapIndexed { i, point ->
        val from = DateKeys.addDays(point.date, -(METRIC_TREND_DAYS - 1))
        while (series[first].date < from) first++
        val values = series.subList(first, i + 1).mapNotNull { it.value }
        val value = if (values.size < METRIC_TREND_MIN_VALUES) null else jsToFixed(values.sum() / values.size, 2) + 0.0
        MetricSeriesPoint(point.date, value)
    }
}

/** The load of the 7 days [from]..[to]: [total] is [running] plus [other]. */
@Serializable
data class WeekLoadSplit(val from: String, val to: String, val total: Double, val running: Double, val other: Double)

/**
 * Up to [weeks] 7-day windows ending on [asOf], oldest first, so the last one is never a part week (as the weekly-volume
 * tile). Windows before the first load are left out; empty without any load.
 */
fun weeklyLoadSplit(series: LoadSeries, asOf: String, weeks: Int): List<WeekLoadSplit> {
    val day = DateKeys.toDateKey(asOf)
    val first = series.total.firstOrNull { it.date <= day }?.date ?: return emptyList()
    fun sum(rows: List<DailyLoad>, days: ClosedRange<String>) = jsToFixed(rows.filter { it.date in days }.sumOf { it.tss }, 1)
    return (weeks - 1 downTo 0).map { DateKeys.addDays(day, -it * METRIC_WEEK_DAYS) }.filter { it >= first }.map { to ->
        val from = DateKeys.addDays(to, -(METRIC_WEEK_DAYS - 1))
        val total = sum(series.total, from..to)
        val running = sum(series.running, from..to)
        WeekLoadSplit(from, to, total, running, jsToFixed(total - running, 1))
    }
}
