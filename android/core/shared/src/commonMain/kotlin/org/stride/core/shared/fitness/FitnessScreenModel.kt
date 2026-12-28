package org.stride.core.shared.fitness

import kotlinx.serialization.Serializable
import org.stride.core.model.DailyLoadPoint
import org.stride.core.science.model.RhrFlag

/*
 * What the iOS Fitness screen draws (IOS-044): every value, axis tick and formatted number of Android's Fitness cards
 * (feature:fitness FitnessScreen.kt and CalendarCard.kt), computed here so SwiftUI only lays them out (ADR 0012).
 * The wording stays in the app; numbers arrive as values for the charts and as text for the labels.
 */

/** PMC / ACWR time windows (Android `FitnessRange`). */
enum class FitnessRange(val days: Int) {
    SIX_WEEKS(42),
    THREE_MONTHS(91),
    SIX_MONTHS(182),
    ONE_YEAR(365);

    companion object {
        val DEFAULT = THREE_MONTHS

        /** The range named [name], else [DEFAULT]. */
        fun of(name: String?): FitnessRange = entries.firstOrNull { it.name == name } ?: DEFAULT
    }
}

@Serializable
data class FitnessRangeOption(val key: String, val days: Int)

@Serializable
data class PmcChartPoint(
    val date: String,
    val ctl: Double,
    val atl: Double,
    val tsb: Double,
    val ctlText: String,
    val atlText: String,
    val tsbText: String
)

/** Fitness, fatigue and form over the range. */
@Serializable
data class PmcCardModel(
    val days: Int,
    val points: List<PmcChartPoint>,
    val latestCtl: String?,
    val latestAtl: String?,
    val latestTsb: String?,
    /** The CTL change per week over the whole series ("+1.2"); null until it is a week long. */
    val ramp: String?,
    /** Four evenly spaced dates for the x axis. */
    val xLabels: List<String>,
    val yTicks: List<AxisTick>
)

@Serializable
data class AcwrChartPoint(val date: String, val acwr: Double?, val acwrText: String?, val spike: Boolean)

/** The acute:chronic workload ratio over the range, with its sweet spot and spike line. */
@Serializable
data class AcwrCardModel(
    val days: Int,
    val points: List<AcwrChartPoint>,
    val latest: String?,
    val spikeDays: Int,
    val sweetSpotMin: Double,
    val sweetSpotMax: Double,
    val spike: Double,
    val sweetSpotMinText: String,
    val sweetSpotMaxText: String,
    val spikeText: String,
    val xLabels: List<String>,
    val yTicks: List<AxisTick>
)

@Serializable
data class RestingHrChartPoint(val date: String, val bpm: Double?, val bpmText: String?)

/** Garmin resting HR over the readiness window with its baseline band (RACE-024). */
@Serializable
data class RestingHrCardModel(
    /** `normal`, `elevated` or `insufficient_data`. */
    val flag: String,
    /** Calendar days on the chart. */
    val days: Int,
    /** Days with a reading. */
    val readings: Int,
    val baseline: Double?,
    val baselineText: String?,
    val bandLow: Double?,
    val bandHigh: Double?,
    val latestText: String?,
    /** The engine's one-sentence explanation of [flag]. */
    val reason: String,
    val points: List<RestingHrChartPoint>,
    val xLabels: List<String>,
    val yTicks: List<AxisTick>
)

@Serializable
data class IntensityWeek(
    val weekStart: String,
    val easyPct: Double,
    val moderatePct: Double,
    val hardPct: Double,
    val easyText: String,
    val moderateText: String,
    val hardText: String
)

/** Weekly easy / moderate / hard running time against the 80/20 target. */
@Serializable
data class IntensityCardModel(
    val weeks: List<IntensityWeek>,
    val latestEasy: String,
    val latestModerate: String,
    val latestHard: String,
    val targetPct: Double,
    val targetText: String,
    /** Label every n-th week on the x axis. */
    val labelEvery: Int,
    val yTicks: List<AxisTick>
)

@Serializable
data class CalendarCell(val date: String, val level: Int, val future: Boolean)

@Serializable
data class CalendarColumn(val weekStart: String, val days: List<CalendarCell>)

/** A month label above the column ([weekIndex]) holding its 1st; [month] is `YYYY-MM`. */
@Serializable
data class CalendarMonth(val weekIndex: Int, val month: String)

/** The training calendar heatmap with its streaks (RACE-020). */
@Serializable
data class CalendarCardModel(
    val start: String?,
    val end: String?,
    val weeks: List<CalendarColumn>,
    val months: List<CalendarMonth>,
    val activeDays: Int,
    val currentDays: Int,
    val longestDays: Int,
    val currentWeeks: Int,
    val longestWeeks: Int
)

/** One zone row: [tag] ("Z1", "E"), the zone's name and its range as text. */
@Serializable
data class ZoneRowModel(
    val zone: Int,
    val tag: String,
    val name: String,
    val range: String,
    /** The range is open: read as "slower than [range]". */
    val openEnded: Boolean = false
)

@Serializable
data class ZonesCardModel(val hr: List<ZoneRowModel>, val paceUnit: String, val pace: List<ZoneRowModel>)

/** The whole Fitness screen for one range; null cards are not shown. */
@Serializable
data class FitnessScreenModel(
    val range: String,
    val ranges: List<FitnessRangeOption>,
    /** No daily series stored yet: the screen shows its empty or "calculating" state. */
    val noPmc: Boolean,
    val pmc: PmcCardModel?,
    val acwr: AcwrCardModel?,
    val restingHr: RestingHrCardModel?,
    val intensity: IntensityCardModel?,
    val calendar: CalendarCardModel?,
    val zones: ZonesCardModel?,
    /** VDOT progression and race estimates (IOS-045), between the intensity split and the calendar. */
    val vdot: VdotCardModel? = null
)

/** Builds the screen from [data] for [range], with paces in miles when [imperial]. */
fun fitnessScreen(data: FitnessData, range: FitnessRange, imperial: Boolean): FitnessScreenModel {
    val window = pmcWindow(data.pmc, range.days)
    return FitnessScreenModel(
        range = range.name,
        ranges = FitnessRange.entries.map { FitnessRangeOption(it.name, it.days) },
        noPmc = data.pmc.isEmpty(),
        pmc = if (data.pmc.isEmpty()) null else pmcCard(window, data.rampRatePerWeek),
        acwr = acwrCard(window),
        restingHr = data.restingHr?.let(::restingHrCard),
        intensity = intensityCard(data.weeklyZones),
        calendar = calendarCard(data),
        zones = zonesCard(data, imperial),
        vdot = vdotCard(data.vdot, imperial)
    )
}

private const val SPIKE_HEADROOM = 0.1
private const val PERCENT_MAX = 100.0
private const val PERCENT_STEP = 25.0
private const val INTENSITY_LABEL_ALL_MAX = 6
private const val MIN_PACE_SPEED = 0.05

private fun pmcCard(window: List<DailyLoadPoint>, ramp: Double?): PmcCardModel {
    val latest = window.lastOrNull()
    val values = window.flatMap { listOf(it.ctl, it.atl, it.tsb) } + 0.0
    return PmcCardModel(
        days = window.size,
        points = window.map {
            PmcChartPoint(
                it.date,
                it.ctl,
                it.atl,
                it.tsb,
                FitnessFormat.number(it.ctl, 0),
                FitnessFormat.number(it.atl, 0),
                FitnessFormat.signed(it.tsb)
            )
        },
        latestCtl = latest?.let { FitnessFormat.number(it.ctl, 0) },
        latestAtl = latest?.let { FitnessFormat.number(it.atl, 0) },
        latestTsb = latest?.let { FitnessFormat.signed(it.tsb) },
        ramp = ramp?.let { FitnessFormat.signed(it, 1) },
        xLabels = dateLabels(window.map { it.date }),
        yTicks = FitnessFormat.ticks(values.min(), values.max())
    )
}

private fun acwrCard(window: List<DailyLoadPoint>): AcwrCardModel? {
    val values = window.map { it.acwr?.takeIf(Double::isFinite) }
    val finite = values.filterNotNull()
    if (finite.isEmpty()) return null
    return AcwrCardModel(
        days = window.size,
        points = window.zip(values) { p, v ->
            AcwrChartPoint(p.date, v, v?.let { FitnessFormat.number(it, 2) }, v != null && v > ACWR_SPIKE)
        },
        latest = values.lastOrNull { it != null }?.let { FitnessFormat.number(it, 2) },
        spikeDays = finite.count { it > ACWR_SPIKE },
        sweetSpotMin = ACWR_SWEET_SPOT_MIN,
        sweetSpotMax = ACWR_SWEET_SPOT_MAX,
        spike = ACWR_SPIKE,
        sweetSpotMinText = FitnessFormat.number(ACWR_SWEET_SPOT_MIN, 1),
        sweetSpotMaxText = FitnessFormat.number(ACWR_SWEET_SPOT_MAX, 1),
        spikeText = FitnessFormat.number(ACWR_SPIKE, 1),
        xLabels = dateLabels(window.map { it.date }),
        yTicks = FitnessFormat.ticks(0.0, maxOf(finite.max(), ACWR_SPIKE + SPIKE_HEADROOM))
    )
}

private fun restingHrCard(rhr: RestingHrInsights): RestingHrCardModel {
    val trend = rhr.trend
    val chart = restingHrChartDays(rhr)
    val values = chart.mapNotNull { it.second } + listOfNotNull(trend.bandLow, trend.bandHigh, trend.baseline)
    return RestingHrCardModel(
        flag = when (trend.flag) {
            RhrFlag.NORMAL -> "normal"
            RhrFlag.ELEVATED -> "elevated"
            RhrFlag.INSUFFICIENT_DATA -> "insufficient_data"
        },
        days = chart.size,
        readings = rhr.days.size,
        baseline = trend.baseline,
        baselineText = trend.baseline?.let { FitnessFormat.number(it, 1) },
        bandLow = trend.bandLow,
        bandHigh = trend.bandHigh,
        latestText = trend.latest?.let { FitnessFormat.number(it, 0) },
        reason = trend.reason,
        points = chart.map { (date, bpm) -> RestingHrChartPoint(date, bpm, bpm?.let { FitnessFormat.number(it, 0) }) },
        xLabels = dateLabels(chart.map { it.first }),
        yTicks = if (values.isEmpty()) emptyList() else FitnessFormat.ticks(values.min(), values.max())
    )
}

private fun intensityCard(weeks: List<WeeklyZones>): IntensityCardModel? {
    val latest = weeks.lastOrNull()?.distribution ?: return null
    return IntensityCardModel(
        weeks = weeks.map { w ->
            val d = w.distribution
            IntensityWeek(
                w.weekStart,
                d.easyPct,
                d.moderatePct,
                d.hardPct,
                FitnessFormat.number(d.easyPct, 0),
                FitnessFormat.number(d.moderatePct, 0),
                FitnessFormat.number(d.hardPct, 0)
            )
        },
        latestEasy = FitnessFormat.number(latest.easyPct, 0),
        latestModerate = FitnessFormat.number(latest.moderatePct, 0),
        latestHard = FitnessFormat.number(latest.hardPct, 0),
        targetPct = POLARIZED_EASY_TARGET_PCT,
        targetText = FitnessFormat.number(POLARIZED_EASY_TARGET_PCT, 0),
        labelEvery = if (weeks.size > INTENSITY_LABEL_ALL_MAX) 2 else 1,
        yTicks = generateSequence(0.0) { it + PERCENT_STEP }.takeWhile { it <= PERCENT_MAX }
            .map { AxisTick(it, "${FitnessFormat.number(it, 0)}%") }
            .toList()
    )
}

private fun calendarCard(data: FitnessData): CalendarCardModel? {
    val heatmap = data.calendar
    if (heatmap.weeks.isEmpty()) return null
    val s = data.streaks
    return CalendarCardModel(
        start = heatmap.start,
        end = heatmap.end,
        weeks = heatmap.weeks.map { w ->
            CalendarColumn(w.weekStart, w.days.map { CalendarCell(it.date, it.level.coerceIn(0, MAX_LEVEL), it.future) })
        },
        months = heatmap.months.map { CalendarMonth(it.weekIndex, it.month) },
        activeDays = heatmap.activeDays,
        currentDays = s.currentDays,
        longestDays = s.longestDays,
        currentWeeks = s.currentWeeks,
        longestWeeks = s.longestWeeks
    )
}

private const val MAX_LEVEL = 4

private fun zonesCard(data: FitnessData, imperial: Boolean): ZonesCardModel? {
    if (data.hrZones.isEmpty() && data.paceZones.isEmpty()) return null
    return ZonesCardModel(
        hr = data.hrZones.map { z ->
            ZoneRowModel(z.zone, "Z${z.zone}", z.name, "${FitnessFormat.number(z.minBpm, 0)}–${FitnessFormat.number(z.maxBpm, 0)}")
        },
        paceUnit = FitnessFormat.paceUnit(imperial),
        pace = data.paceZones.map { z ->
            val fast = FitnessFormat.pace(z.maxSpeedMps, imperial)
            if (z.minSpeedMps <= MIN_PACE_SPEED) {
                ZoneRowModel(z.zone, z.label.name, z.name, fast, openEnded = true)
            } else {
                ZoneRowModel(z.zone, z.label.name, z.name, "${FitnessFormat.pace(z.minSpeedMps, imperial)}–$fast")
            }
        }
    )
}

/** Four evenly spaced dates (Android FitnessScreen `dateLabels`). */
private fun dateLabels(dates: List<String>): List<String> {
    if (dates.isEmpty()) return emptyList()
    val last = dates.lastIndex
    return listOf(0, last / 3, 2 * last / 3, last).distinct().map { dates[it] }
}
