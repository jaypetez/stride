package org.stride.core.science.calendar

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.TemporalAdjusters
import kotlin.math.floor
import kotlin.math.min
import kotlinx.serialization.Serializable
import org.stride.core.science.model.DailyLoad
import org.stride.core.science.util.DateKeys
import org.stride.core.science.util.jsRound
import org.stride.core.science.util.toFixed

/*
 * Training calendar (RACE-020): the daily-load heatmap grid and the run-day / active-week streaks.
 * Mirrors packages/core/src/science/calendar.ts; contracts/science-golden/calendar.json is the parity contract.
 * Dates are local YYYY-MM-DD keys and all arithmetic is calendar-day arithmetic (no time zone, no DST).
 */

/** Quantiles that split the window's active days into load levels 1..4. Mirrors calendar.ts#CALENDAR_QUANTILES. */
val CALENDAR_QUANTILES: List<Double> = listOf(0.25, 0.5, 0.75)

/** Default width: 53 Monday-start weeks. Mirrors calendar.ts#CALENDAR_DEFAULT_WEEKS. */
const val CALENDAR_DEFAULT_WEEKS = 53

/** Widest heatmap. Mirrors calendar.ts#CALENDAR_MAX_WEEKS. */
const val CALENDAR_MAX_WEEKS = 106

/** One day cell. [level] is 0 (no activity) or 1..4; [future] days are after the window's end. Mirrors calendar.ts#CalendarDay. */
@Serializable
data class CalendarDay(
    val date: String,
    val tss: Double,
    val distanceKm: Double,
    val durationSec: Double,
    val level: Int,
    val future: Boolean
)

/** One Monday-to-Sunday column. Mirrors calendar.ts#CalendarWeek. */
@Serializable
data class CalendarWeek(val weekStart: String, val days: List<CalendarDay>)

/** A month label above the column holding the 1st. Mirrors calendar.ts#CalendarMonthLabel. */
@Serializable
data class CalendarMonthLabel(val weekIndex: Int, val month: String)

/** Mirrors calendar.ts#CalendarHeatmap. */
@Serializable
data class CalendarHeatmap(
    val start: String?,
    val end: String?,
    val weeks: List<CalendarWeek>,
    val months: List<CalendarMonthLabel>,
    /** Upper edges (inclusive, 1 dp) of levels 1..3; empty with no active day. */
    val thresholds: List<Double>,
    val activeDays: Int,
    val totalTss: Double,
    val totalDistanceKm: Double,
    val totalDurationSec: Double,
    val maxTss: Double
)

/** Mirrors calendar.ts#CalendarHeatmapOptions. */
@Serializable
data class CalendarHeatmapOptions(val weeks: Double? = null, val throughDate: String? = null)

/** Mirrors calendar.ts#Streaks. */
@Serializable
data class Streaks(
    val asOf: String,
    val activeToday: Boolean,
    val currentDays: Int,
    val currentDaysStart: String?,
    val longestDays: Int,
    val longestDaysStart: String?,
    val longestDaysEnd: String?,
    val currentWeeks: Int,
    val currentWeeksStart: String?,
    val longestWeeks: Int,
    val longestWeeksStart: String?,
    val longestWeeksEnd: String?,
    val totalActiveDays: Int
)

/** Any activity at all that day. Mirrors calendar.ts#isActiveDay. */
fun isActiveDay(d: DailyLoad): Boolean = d.tss > 0 || d.durationSec > 0 || d.distanceM > 0

/** Monday on or before a day key. Mirrors charts.ts#weekStartOf. */
fun weekStartOf(dateKey: String): String =
    LocalDate.parse(DateKeys.toDateKey(dateKey)).with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)).toString()

/** R-7 quantile of an ascending list. Mirrors calendar.ts#quantileSorted. */
fun quantileSorted(sorted: List<Double>, p: Double): Double {
    if (sorted.isEmpty()) return 0.0
    val h = (sorted.size - 1) * p
    val lo = floor(h).toInt()
    val hi = min(lo + 1, sorted.size - 1)
    val a = sorted[lo]
    val b = sorted[hi]
    return a + (h - lo) * (b - a)
}

private class DayTotals(var tss: Double = 0.0, var distanceM: Double = 0.0, var durationSec: Double = 0.0)

/** Active days only, duplicate dates summed in input order. */
private fun totalsByDate(dailyLoads: List<DailyLoad>): Map<String, DayTotals> {
    val out = LinkedHashMap<String, DayTotals>()
    for (d in dailyLoads) {
        if (!isActiveDay(d)) continue
        val t = out.getOrPut(DateKeys.toDateKey(d.date)) { DayTotals() }
        t.tss += d.tss
        t.distanceM += d.distanceM
        t.durationSec += d.durationSec
    }
    return out
}

private fun levelOf(tss: Double, edges: List<Double>): Int = 1 + edges.count { tss > it }

private fun emptyHeatmap() = CalendarHeatmap(null, null, emptyList(), emptyList(), emptyList(), 0, 0.0, 0.0, 0.0, 0.0)

/**
 * The heatmap grid: `weeks` Monday-to-Sunday columns ending with the week of the last day, each active day bucketed
 * by the window's load quartiles (raw values; edges inclusive). Mirrors calendar.ts#calendarHeatmap.
 */
fun calendarHeatmap(dailyLoads: List<DailyLoad>, options: CalendarHeatmapOptions = CalendarHeatmapOptions()): CalendarHeatmap {
    val requested = floor(options.weeks ?: CALENDAR_DEFAULT_WEEKS.toDouble())
    val weekCount = if (requested.isNaN()) CALENDAR_DEFAULT_WEEKS else requested.coerceIn(1.0, CALENDAR_MAX_WEEKS.toDouble()).toInt()
    val byDate = totalsByDate(dailyLoads)
    val end = options.throughDate?.let(DateKeys::toDateKey) ?: byDate.keys.maxOrNull() ?: return emptyHeatmap()
    val start = DateKeys.addDays(weekStartOf(end), -7 * (weekCount - 1))
    val activeLoads = byDate.filterKeys { it in start..end }.values.map { it.tss }.sorted()
    val edges = if (activeLoads.isEmpty()) emptyList() else CALENDAR_QUANTILES.map { quantileSorted(activeLoads, it) }

    var totalTss = 0.0
    var totalDistanceM = 0.0
    var totalDurationSec = 0.0
    val months = mutableListOf<CalendarMonthLabel>()
    val weeks = (0 until weekCount).map { w ->
        val weekStart = DateKeys.addDays(start, 7 * w)
        var firstOfMonth: String? = null
        val days = (0 until 7).map { i ->
            val date = DateKeys.addDays(weekStart, i)
            if (date.endsWith("-01")) firstOfMonth = date.take(7)
            val future = date > end
            val t = if (future) null else byDate[date]
            if (t != null) {
                totalTss += t.tss
                totalDistanceM += t.distanceM
                totalDurationSec += t.durationSec
            }
            CalendarDay(
                date = date,
                tss = t?.let { toFixed(it.tss, 1) } ?: 0.0,
                distanceKm = t?.let { toFixed(it.distanceM / 1000, 1) } ?: 0.0,
                durationSec = t?.let { jsRound(it.durationSec) } ?: 0.0,
                level = t?.let { levelOf(it.tss, edges) } ?: 0,
                future = future
            )
        }
        firstOfMonth?.let { months += CalendarMonthLabel(w, it) }
        CalendarWeek(weekStart, days)
    }
    return CalendarHeatmap(
        start = start,
        end = end,
        weeks = weeks,
        months = months,
        thresholds = edges.map { toFixed(it, 1) },
        activeDays = activeLoads.size,
        totalTss = jsRound(totalTss),
        totalDistanceKm = toFixed(totalDistanceM / 1000, 1),
        totalDurationSec = jsRound(totalDurationSec),
        maxTss = if (activeLoads.isEmpty()) 0.0 else toFixed(activeLoads.last(), 1)
    )
}

private data class Run(val start: String, val end: String, val length: Int)

/** Runs of consecutive keys [step] days apart in an ascending, de-duplicated list. */
private fun runsOf(sortedKeys: List<String>, step: Int): List<Run> {
    val runs = mutableListOf<Run>()
    for (key in sortedKeys) {
        val last = runs.lastOrNull()
        if (last != null && DateKeys.daysBetween(last.end, key) == step) {
            runs[runs.lastIndex] = last.copy(end = key, length = last.length + 1)
        } else {
            runs += Run(key, key, 1)
        }
    }
    return runs
}

/** The longest run; on a tie the most recent wins. */
private fun longest(runs: List<Run>): Run? = runs.fold(null as Run?) { best, r -> if (best == null || r.length >= best.length) r else best }

/** The run that ends on [key] or on [key] - [step]. */
private fun currentRun(runs: List<Run>, key: String, step: Int): Run? {
    val last = runs.lastOrNull() ?: return null
    return if (last.end == key || last.end == DateKeys.addDays(key, -step)) last else null
}

/**
 * Day and week streaks as of a day: a day (week) breaks its streak only once it is over without activity; loads
 * after [asOf] are ignored. Mirrors calendar.ts#streaks.
 */
fun streaks(dailyLoads: List<DailyLoad>, asOf: String): Streaks {
    val today = DateKeys.toDateKey(asOf)
    val days = totalsByDate(dailyLoads).keys.filter { it <= today }.sorted()
    val weeks = days.map(::weekStartOf).distinct().sorted()
    val dayRuns = runsOf(days, 1)
    val weekRuns = runsOf(weeks, 7)
    val curDays = currentRun(dayRuns, today, 1)
    val curWeeks = currentRun(weekRuns, weekStartOf(today), 7)
    val bestDays = longest(dayRuns)
    val bestWeeks = longest(weekRuns)
    return Streaks(
        asOf = today,
        activeToday = days.lastOrNull() == today,
        currentDays = curDays?.length ?: 0,
        currentDaysStart = curDays?.start,
        longestDays = bestDays?.length ?: 0,
        longestDaysStart = bestDays?.start,
        longestDaysEnd = bestDays?.end,
        currentWeeks = curWeeks?.length ?: 0,
        currentWeeksStart = curWeeks?.start,
        longestWeeks = bestWeeks?.length ?: 0,
        longestWeeksStart = bestWeeks?.start,
        longestWeeksEnd = bestWeeks?.end,
        totalActiveDays = days.size
    )
}
