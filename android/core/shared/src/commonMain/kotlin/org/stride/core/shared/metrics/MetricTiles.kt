package org.stride.core.shared.metrics

import kotlin.math.max
import kotlin.math.sqrt
import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import org.stride.core.model.FormBand
import org.stride.core.model.UnitSystem
import org.stride.core.science.calendar.streaks
import org.stride.core.science.calendar.weekStartOf
import org.stride.core.science.model.AcwrFlag
import org.stride.core.science.model.AcwrPoint
import org.stride.core.science.model.DailyLoad
import org.stride.core.science.model.PmcPoint
import org.stride.core.science.model.RhrFlag
import org.stride.core.science.model.WellnessDay
import org.stride.core.science.plan.MAX_WEEKLY_RAMP
import org.stride.core.science.pmc.AcwrOptions
import org.stride.core.science.pmc.PmcOptions
import org.stride.core.science.pmc.buildAcwrSeries
import org.stride.core.science.pmc.buildPmcSeries
import org.stride.core.science.pmc.ctlRampCap
import org.stride.core.science.pmc.rampRatePerWeek
import org.stride.core.science.util.DateKeys
import org.stride.core.science.util.jsMathRound
import org.stride.core.science.util.jsToFixed
import org.stride.core.science.vdot.VdotFreshness
import org.stride.core.science.vdot.VdotSource
import org.stride.core.science.vdot.danielsPaces
import org.stride.core.science.vdot.predictRaceTimeSec
import org.stride.core.science.wellness.RHR_BASELINE_DAYS
import org.stride.core.science.wellness.RHR_MIN_BASELINE_READINGS
import org.stride.core.science.wellness.RHR_RECENT_DAYS
import org.stride.core.science.wellness.dedupeWellness
import org.stride.core.science.wellness.restingHrTrend
import org.stride.core.shared.fitness.POLARIZED_EASY_TARGET_PCT
import org.stride.core.shared.today.formBand

/*
 * NAV-002: `metricTiles` (the Progress hub) and `metricDetail` (one metric's page), ported one to one from
 * packages/core/src/metrics/tiles.ts (NAV-001). Every number comes from an existing engine function (PMC, ACWR,
 * resting-HR trend, Daniels paces, VDOT race times, streaks) and every status from its existing thresholds; this file
 * only picks days, windows and rounding. Deterministic: same input + same `asOf` gives the same output, which
 * contracts/science-golden/metric-tiles.json pins on the JVM and the iOS simulator.
 */

/** One chart point. [value] is null on a day (or window) without data. */
@Serializable
data class MetricSeriesPoint(val date: String, val value: Double?)

/** Which way a change went. */
@Serializable
enum class MetricDirection {
    @SerialName("up")
    UP,

    @SerialName("down")
    DOWN,

    @SerialName("flat")
    FLAT
}

/**
 * The tile's change against [days] earlier. [from] and [to] are rounded as the value is, so a pace keeps its decimals; [delta]
 * is the difference of the two as they are printed in metric units. In miles a pace's is worked out again ([paceIn]).
 */
@Serializable
data class MetricChange(val days: Int, val from: Double, val to: Double, val delta: Double, val direction: MetricDirection)

/**
 * A pace's change as the runner reads it: the two paces as they are printed in [units], in whole seconds, and the difference
 * between those. So the line agrees with the paces beside it. Mirrors view.ts#paceChangeIn.
 */
fun MetricChange.paceIn(units: UnitSystem): MetricChange {
    fun printed(secPerKm: Double) = jsMathRound(if (units == UnitSystem.IMPERIAL) secPerKm * METRES_PER_MILE / METRES_PER_KM else secPerKm)
    val was = printed(from)
    val now = printed(to)
    return copy(from = was, to = now, delta = now - was, direction = directionOf(now - was))
}

private const val METRES_PER_MILE = 1609.344
private const val METRES_PER_KM = 1000.0

private fun directionOf(delta: Double): MetricDirection = when {
    delta > 0 -> MetricDirection.UP
    delta < 0 -> MetricDirection.DOWN
    else -> MetricDirection.FLAT
}

/** One Progress tile. With [emptyReason] set, value, status and change are null. */
@Serializable
data class MetricTile(
    val id: MetricId,
    val group: MetricGroup,
    val unit: MetricUnit,
    val value: Double?,
    /** One of the catalogue's `statusKeys`; null without a status (or when empty). */
    val statusKey: String?,
    /** The status's colour ([METRIC_STATUS_TONES]); `neutral` without a status. */
    val tone: MetricTone,
    val change: MetricChange?,
    val cadence: MetricCadence,
    /** 28 daily or 8 weekly points ending on `asOf`, oldest first; null before the first data. */
    val sparkline: List<MetricSeriesPoint>,
    val emptyReason: MetricEmptyReason?
)

/** The hub: every catalogue metric, in catalogue order. */
@Serializable
data class MetricTiles(val asOf: String, val tiles: List<MetricTile>)

/** One metric's detail page. */
@Serializable
data class MetricDetail(
    val id: MetricId,
    val range: MetricRange,
    val asOf: String,
    val cadence: MetricCadence,
    /** First day of the series; null when the metric has no data at all. */
    val from: String?,
    /** The range's points, oldest first (from the later of the range start and the first data). */
    val series: List<MetricSeriesPoint>,
    /** The tile, exactly as on the hub. */
    val headline: MetricTile,
    /** `<id>.<statusKey>` into [METRIC_EXPLANATIONS]; null when empty or without a status. */
    val explanationKey: String?,
    /** The numbers the explanation template reads, rounded for display. */
    val explanationValues: Map<String, Double>,
    /** [METRIC_METHODS] key for "How Stride works it out" (the metric id; NAV-004). */
    val methodKey: MetricId,
    /** The numbers the method template reads: engine constants, the same for everyone. */
    val methodValues: Map<String, Double>,
    /** Methods page anchor (`docs/science/daniels.md#<anchor>`); set for every metric. */
    val methodsAnchor: String?,
    val related: List<MetricId>
)

/** A metric's computed status: its key and the template's numbers. */
private class MetricStatus(val key: String?, val values: Map<String, Double>)

/** How one metric reads the input. Every function sees only days on or before `asOf`. */
private class MetricEngine(
    /** First day with data, or null. */
    val start: String?,
    /** The series point on a day (daily) or for the 7 days ending on it (weekly); unrounded. */
    val point: (String) -> Double?,
    /** The tile value as of a day; unrounded. */
    val value: (String) -> Double? = point,
    /** The number the change compares (the value, unless noted). */
    val trend: (String) -> Double? = value,
    val empty: () -> MetricEmptyReason?,
    val status: () -> MetricStatus
)

/** `Number(x.toFixed(decimals))`, with -0 read as 0 (as JSON.stringify prints it). */
private fun round(x: Double, decimals: Int): Double = jsToFixed(x, decimals) + 0.0

private fun r1(x: Double) = round(x, 1)

private fun r2(x: Double) = round(x, 2)

private fun mean(values: List<Double>): Double = if (values.isEmpty()) 0.0 else values.sum() / values.size

/** The template values, without the null ones, in insertion order. */
private fun defined(vararg values: Pair<String, Double?>): Map<String, Double> {
    val out = LinkedHashMap<String, Double>()
    for ((k, v) in values) if (v != null) out[k] = v
    return out
}

/** An engine enum's wire name (`"very_high"`, `"time_trial"`). */
private fun <T : Enum<T>> KSerializer<T>.wire(value: T): String = descriptor.getElementName(value.ordinal)

/** The `classifyForm` key of a TSB: the form bands (charts.ts FORM_BANDS) as core:shared's [formBand] reads them. */
private fun formKey(tsb: Double): String = when (formBand(tsb)) {
    FormBand.FRESH -> "fresh"
    FormBand.NEUTRAL -> "neutral"
    FormBand.PRODUCTIVE -> "optimal"
    FormBand.OVERREACHING -> "overreaching"
}

private class Reading(val date: String, val value: Double)

/** Shared, `asOf`-bounded views of the input, built once per call. */
private class Context(val input: MetricInput, asOfIso: String) {
    val asOf: String = DateKeys.toDateKey(asOfIso)
    val loads: List<DailyLoad> = input.dailyLoads.filter { DateKeys.toDateKey(it.date) <= asOf }.sortedBy { it.date }
    val loadStart: String? = loads.firstOrNull()?.date
    val pmcSeries: List<PmcPoint> = if (loads.isEmpty()) emptyList() else buildPmcSeries(loads, PmcOptions(throughDate = asOf))
    val pmc: Map<String, PmcPoint> = pmcSeries.associateBy { it.date }
    val acwr: Map<String, AcwrPoint> =
        if (loads.isEmpty()) emptyMap() else buildAcwrSeries(loads, AcwrOptions(throughDate = asOf)).associateBy { it.date }
    val wellness: List<WellnessDay> = dedupeWellness(input.wellness).filter { it.date <= asOf }
    val vdotSteps: List<MetricVdotStep> = input.vdotSteps
        .filter { DateKeys.toDateKey(it.date) <= asOf }
        .map { MetricVdotStep(DateKeys.toDateKey(it.date), it.vdot) }
        .sortedBy { it.date }
}

// --- form and load ---------------------------------------------------------

private fun pmcEngine(c: Context, pick: (PmcPoint) -> Double, status: () -> MetricStatus): MetricEngine = MetricEngine(
    start = c.loadStart,
    point = { day -> c.pmc[day]?.let(pick) },
    empty = { if (c.loadStart != null) null else MetricEmptyReason.NO_ACTIVITIES },
    status = status
)

private fun formEngine(c: Context) = pmcEngine(c, { it.tsb }) {
    val p = c.pmc.getValue(c.asOf)
    MetricStatus(formKey(p.tsb), defined("tsb" to r1(p.tsb), "ctl" to r1(p.ctl), "atl" to r1(p.atl)))
}

private fun fitnessEngine(c: Context) = pmcEngine(c, { it.ctl }) {
    val p = c.pmc.getValue(c.asOf)
    val ramp = rampRatePerWeek(c.pmcSeries, FITNESS_RAMP_WEEKS)
    val cap = ctlRampCap(c.input.experienceLevel)
    val key = when {
        ramp > cap -> "rampTooFast"
        ramp >= FITNESS_STEADY_PER_WEEK -> "building"
        ramp <= -FITNESS_STEADY_PER_WEEK -> "declining"
        else -> "steady"
    }
    MetricStatus(key, defined("ctl" to r1(p.ctl), "rampPerWeek" to r1(ramp), "rampCap" to cap))
}

private fun fatigueEngine(c: Context) = pmcEngine(c, { it.atl }) {
    val p = c.pmc.getValue(c.asOf)
    MetricStatus(if (p.atl > p.ctl) "aboveFitness" else "belowFitness", defined("atl" to r1(p.atl), "ctl" to r1(p.ctl)))
}

private fun loadRatioEngine(c: Context) = MetricEngine(
    start = c.loadStart,
    point = { day -> c.acwr[day]?.acwr },
    empty = { if (c.loadStart != null) null else MetricEmptyReason.NO_ACTIVITIES },
    status = {
        // The ACWR series' own flag: its bands (and warm-up) are not repeated here.
        val p = c.acwr.getValue(c.asOf)
        MetricStatus(
            AcwrFlag.serializer().wire(p.flag),
            defined("ratio" to r2(p.acwr), "acute" to r1(p.acuteLoad), "chronic" to r1(p.chronicLoad))
        )
    }
)

// --- body ------------------------------------------------------------------

/** The days with a reading of a field, oldest first. */
private fun readings(c: Context, field: (WellnessDay) -> Double?): List<Reading> =
    c.wellness.mapNotNull { d -> field(d)?.let { Reading(d.date, it) } }

/** Readings in `[day - days + 1, day]`. */
private fun windowOf(rows: List<Reading>, day: String, days: Int): List<Reading> {
    val from = DateKeys.addDays(day, -(days - 1))
    return rows.filter { it.date in from..day }
}

/**
 * A wellness metric: the series is each day's reading; the value is the latest reading in the resting-HR recent
 * window (`RHR_RECENT_DAYS`) ending on the day, the same "latest" the resting-HR trend reports.
 */
private fun wellnessEngine(c: Context, field: (WellnessDay) -> Double?, status: (List<Reading>) -> MetricStatus): MetricEngine {
    val rows = readings(c, field)
    val byDate = rows.associate { it.date to it.value }
    val latest = { day: String -> windowOf(rows, day, RHR_RECENT_DAYS).lastOrNull()?.value }
    return MetricEngine(
        start = rows.firstOrNull()?.date,
        point = { day -> byDate[day] },
        value = latest,
        empty = {
            when {
                rows.isEmpty() -> MetricEmptyReason.NO_READINGS
                latest(c.asOf) == null -> MetricEmptyReason.NO_RECENT_READINGS
                else -> null
            }
        },
        status = { status(rows) }
    )
}

private fun restingHrEngine(c: Context) = wellnessEngine(c, { it.restingHr }) {
    // The resting-HR trend's own flag and band: nothing is re-derived here.
    val t = restingHrTrend(c.wellness, c.asOf)
    MetricStatus(
        RhrFlag.serializer().wire(t.flag),
        defined(
            "latest" to t.latest,
            "mean7" to t.mean7,
            "baseline" to t.baseline,
            "bandLow" to t.bandLow,
            "bandHigh" to t.bandHigh,
            "baselineCount" to t.baselineCount.toDouble()
        )
    )
}

/**
 * HRV status, on the resting-HR trend's windows: the 7-day mean against the 30 days before it, `low` / `high`
 * outside `baseline ± max(sd, floor)`.
 */
private fun hrvEngine(c: Context) = wellnessEngine(c, { it.hrv }) { rows ->
    val recent = windowOf(rows, c.asOf, RHR_RECENT_DAYS)
    val base = windowOf(rows, DateKeys.addDays(c.asOf, -RHR_RECENT_DAYS), RHR_BASELINE_DAYS)
    val latest = recent.lastOrNull()?.value
    val mean7 = mean(recent.map { it.value })
    if (base.size < RHR_MIN_BASELINE_READINGS) {
        MetricStatus("insufficient_data", defined("latest" to latest, "mean7" to r1(mean7), "baselineCount" to base.size.toDouble()))
    } else {
        val baseline = mean(base.map { it.value })
        val sd = sqrt(mean(base.map { (it.value - baseline) * (it.value - baseline) }))
        val margin = HRV_NORMAL_BAND_SD * max(sd, HRV_SD_FLOOR_MS)
        val key = when {
            mean7 < baseline - margin -> "low"
            mean7 > baseline + margin -> "high"
            else -> "balanced"
        }
        MetricStatus(
            key,
            defined(
                "latest" to latest,
                "mean7" to r1(mean7),
                "baseline" to r1(baseline),
                "bandLow" to r1(baseline - margin),
                "bandHigh" to r1(baseline + margin),
                "baselineCount" to base.size.toDouble()
            )
        )
    }
}

/** Sleep status: the 7-day mean against [SLEEP_TARGET_HOURS]. */
private fun sleepEngine(c: Context) = wellnessEngine(c, { it.sleepHours }) { rows ->
    val recent = windowOf(rows, c.asOf, RHR_RECENT_DAYS)
    val mean7 = mean(recent.map { it.value })
    MetricStatus(
        if (mean7 >= SLEEP_TARGET_HOURS) "enough" else "short",
        defined("latest" to recent.last().value, "mean7" to r1(mean7), "target" to SLEEP_TARGET_HOURS)
    )
}

// --- performance -----------------------------------------------------------

/**
 * The VDOT on a day: the last step on or before it. The series starts at the later of the first step and the first
 * load, so a VDOT carried from before any recorded run does not stretch the chart back over empty years.
 */
private class VdotAt(private val c: Context) {
    val start: String? = c.vdotSteps.firstOrNull()?.date?.let { first ->
        if (c.loadStart != null && c.loadStart > first) c.loadStart else first
    }

    fun at(day: String): Double? {
        var v: Double? = null
        for (s in c.vdotSteps) {
            if (s.date > day) break
            v = s.vdot
        }
        return v
    }
}

private fun vdotEngine(c: Context): MetricEngine {
    val v = VdotAt(c)
    return MetricEngine(
        start = v.start,
        point = v::at,
        empty = { if (v.at(c.asOf) == null) MetricEmptyReason.NO_VDOT else null },
        status = {
            val now = c.input.vdotNow
            val vdot = v.at(c.asOf)!!
            if (now == null) {
                MetricStatus(null, defined("vdot" to r1(vdot)))
            } else {
                MetricStatus(
                    VdotFreshness.serializer().wire(now.freshness),
                    defined("vdot" to r1(vdot), "ageDays" to now.ageDays.toDouble())
                )
            }
        }
    )
}

/**
 * The race prediction: the value is the fused median (as on the predictions page); the series and the change use
 * the VDOT-equivalent time at each day's VDOT (`predictRaceTimeSec`, the VDOT history's right axis), since fused
 * predictions are not kept per day.
 */
private fun racePredictionEngine(c: Context): MetricEngine {
    val pred = c.input.prediction
    val v = VdotAt(c)
    val point = { day: String -> v.at(day)?.takeIf { pred != null }?.let { predictRaceTimeSec(it, pred!!.distanceM) } }
    return MetricEngine(
        start = v.start,
        point = point,
        value = { day -> if (pred != null && day == c.asOf) pred.medianSec else point(day) },
        trend = point,
        empty = { if (pred != null) null else MetricEmptyReason.NO_PREDICTION },
        status = {
            val p = pred!!
            MetricStatus(
                p.confidence,
                defined("distanceM" to p.distanceM, "medianSec" to p.medianSec, "lowSec" to p.lowSec, "highSec" to p.highSec)
            )
        }
    )
}

private fun trainingPacesEngine(c: Context): MetricEngine {
    val v = VdotAt(c)
    return MetricEngine(
        start = v.start,
        point = { day -> v.at(day)?.let { danielsPaces(it).threshold.secPerKm } },
        empty = { if (v.at(c.asOf) == null) MetricEmptyReason.NO_VDOT else null },
        status = {
            val vdot = v.at(c.asOf)!!
            val paces = danielsPaces(vdot)
            MetricStatus(
                c.input.vdotNow?.source?.let { VdotSource.serializer().wire(it) },
                defined(
                    "vdot" to r1(vdot),
                    "thresholdSecPerKm" to round(paces.threshold.secPerKm, PACE_DECIMALS),
                    "easyFastSecPerKm" to round(paces.easy.fast.secPerKm, PACE_DECIMALS),
                    "easySlowSecPerKm" to round(paces.easy.slow.secPerKm, PACE_DECIMALS)
                )
            )
        }
    )
}

// --- history ---------------------------------------------------------------

/** Loads in the 7 days ending on [day]. */
private fun weekLoads(c: Context, day: String): List<DailyLoad> {
    val from = DateKeys.addDays(day, -(METRIC_WEEK_DAYS - 1))
    return c.loads.filter { it.date in from..day }
}

/**
 * Distance in the 7 days ending on each point (rolling, so the latest point is never a part week). Status: the same
 * 7 days' load against the 7 before, with the guardrail's week-over-week cap (`MAX_WEEKLY_RAMP`). With
 * [MetricInput.runDays] the distance is the runs' alone.
 */
private fun weeklyVolumeEngine(c: Context): MetricEngine {
    val distances = c.input.runDays?.map { DateKeys.toDateKey(it.date) to it.distanceM }
        ?: c.loads.map { DateKeys.toDateKey(it.date) to it.distanceM }
    fun km(day: String): Double {
        val from = DateKeys.addDays(day, -(METRIC_WEEK_DAYS - 1))
        return distances.fold(0.0) { s, (date, metres) -> if (date in from..day) s + metres else s } / METERS_PER_KM
    }
    fun tss(day: String) = weekLoads(c, day).fold(0.0) { s, d -> s + d.tss }
    return MetricEngine(
        start = c.loadStart,
        point = ::km,
        empty = { if (c.loadStart != null) null else MetricEmptyReason.NO_ACTIVITIES },
        status = {
            val prevDay = DateKeys.addDays(c.asOf, -METRIC_WEEK_DAYS)
            val nowKm = km(c.asOf)
            val nowTss = tss(c.asOf)
            val prevKm = km(prevDay)
            val prevTss = tss(prevDay)
            val capPct = jsMathRound((MAX_WEEKLY_RAMP - 1) * PERCENT)
            if (nowKm == 0.0 && nowTss == 0.0) {
                MetricStatus("rest", defined("km" to 0.0, "capPct" to capPct))
            } else {
                val values = defined(
                    "km" to r1(nowKm),
                    "previousKm" to r1(prevKm),
                    "rampPct" to if (prevTss > 0) jsMathRound((nowTss / prevTss - 1) * PERCENT) else null,
                    "capPct" to capPct
                )
                MetricStatus(if (prevTss > 0 && nowTss > prevTss * MAX_WEEKLY_RAMP) "rampTooFast" else "normal", values)
            }
        }
    )
}

private class IntensitySplit(val easyPct: Double, val moderatePct: Double, val hardPct: Double)

/** Easy / moderate / hard share of the 7 days ending on [day] (`zoneDistribution`'s rounding); null without time. */
private fun intensitySplit(c: Context, day: String): IntensitySplit? {
    val from = DateKeys.addDays(day, -(METRIC_WEEK_DAYS - 1))
    var easy = 0.0
    var moderate = 0.0
    var hard = 0.0
    for (d in c.input.intensity) {
        val key = DateKeys.toDateKey(d.date)
        if (key < from || key > day) continue
        easy += d.easySec
        moderate += d.moderateSec
        hard += d.hardSec
    }
    val total = easy + moderate + hard
    if (total <= 0) return null
    fun pct(x: Double) = r1(PERCENT * x / total)
    return IntensitySplit(pct(easy), pct(moderate), pct(hard))
}

private fun intensityEngine(c: Context): MetricEngine {
    val days = c.input.intensity.map { DateKeys.toDateKey(it.date) }.filter { it <= c.asOf }.sorted()
    val at = { day: String -> intensitySplit(c, day)?.easyPct }
    return MetricEngine(
        start = days.firstOrNull(),
        point = at,
        empty = {
            when {
                days.isEmpty() -> MetricEmptyReason.NO_ACTIVITIES
                at(c.asOf) == null -> MetricEmptyReason.NO_RECENT_ACTIVITIES
                else -> null
            }
        },
        status = {
            val s = intensitySplit(c, c.asOf)!!
            // The 80/20 target the HR-zone chart uses.
            MetricStatus(
                if (s.easyPct >= POLARIZED_EASY_TARGET_PCT) "onTarget" else "tooHard",
                defined(
                    "easyPct" to s.easyPct,
                    "moderatePct" to s.moderatePct,
                    "hardPct" to s.hardPct,
                    "targetPct" to POLARIZED_EASY_TARGET_PCT
                )
            )
        }
    )
}

/** The current week streak (`streaks`): weeks in a row with an activity. */
private fun streakEngine(c: Context) = MetricEngine(
    start = c.loadStart,
    point = { day -> streaks(c.loads, day).currentWeeks.toDouble() },
    empty = { if (c.loadStart != null) null else MetricEmptyReason.NO_ACTIVITIES },
    status = {
        val s = streaks(c.loads, c.asOf)
        val thisWeek = weekStartOf(c.asOf)
        val start = s.currentWeeksStart
        val key = when {
            s.currentWeeks == 0 -> "none"
            start != null && DateKeys.addDays(start, METRIC_WEEK_DAYS * (s.currentWeeks - 1)) == thisWeek -> "active"
            else -> "atRisk"
        }
        MetricStatus(
            key,
            defined(
                "weeks" to s.currentWeeks.toDouble(),
                "days" to s.currentDays.toDouble(),
                "longestWeeks" to s.longestWeeks.toDouble(),
                "longestDays" to s.longestDays.toDouble(),
                "totalActiveDays" to s.totalActiveDays.toDouble()
            )
        )
    }
)

private const val METERS_PER_KM = 1000.0
private const val PERCENT = 100.0

private fun engineFor(id: MetricId, c: Context): MetricEngine = when (id) {
    MetricId.FORM -> formEngine(c)
    MetricId.FITNESS -> fitnessEngine(c)
    MetricId.FATIGUE -> fatigueEngine(c)
    MetricId.LOAD_RATIO -> loadRatioEngine(c)
    MetricId.RESTING_HR -> restingHrEngine(c)
    MetricId.HRV -> hrvEngine(c)
    MetricId.SLEEP -> sleepEngine(c)
    MetricId.VDOT -> vdotEngine(c)
    MetricId.RACE_PREDICTION -> racePredictionEngine(c)
    MetricId.TRAINING_PACES -> trainingPacesEngine(c)
    MetricId.WEEKLY_VOLUME -> weeklyVolumeEngine(c)
    MetricId.INTENSITY -> intensityEngine(c)
    MetricId.STREAK -> streakEngine(c)
}

// --- assembling tiles and details ------------------------------------------

/**
 * Decimals a pace keeps until it is printed. A pace is rounded once, after the change to the runner's unit, as the pace
 * ladder does: whole seconds per km turned into miles can be a second off it.
 */
private const val PACE_DECIMALS = 6

/** Decimals of a metric's value and its page's series. */
private val MetricDefinition.valueDecimals: Int get() = if (unit == MetricUnit.SEC_PER_KM) PACE_DECIMALS else decimals

/** A point rounded to [decimals], null before the metric's first data. */
private fun pointOf(e: MetricEngine, day: String, decimals: Int): MetricSeriesPoint {
    val v = if (e.start != null && day >= e.start) e.point(day) else null
    return MetricSeriesPoint(day, v?.let { round(it, decimals) })
}

/** The point days ending on [asOf], oldest first: daily, or 7 days apart. */
private fun pointDays(cadence: MetricCadence, from: String, asOf: String): List<String> {
    if (cadence == MetricCadence.DAILY) return if (from > asOf) emptyList() else DateKeys.eachDay(from, asOf)
    val out = ArrayDeque<String>()
    var day = asOf
    while (day >= from) {
        out.addFirst(day)
        day = DateKeys.addDays(day, -METRIC_WEEK_DAYS)
    }
    return out.toList()
}

private fun sparklineOf(def: MetricDefinition, e: MetricEngine, asOf: String): List<MetricSeriesPoint> {
    val span = if (def.cadence == MetricCadence.DAILY) {
        METRIC_SPARKLINE_DAILY_POINTS - 1
    } else {
        METRIC_WEEK_DAYS * (METRIC_SPARKLINE_WEEKLY_POINTS - 1)
    }
    return pointDays(def.cadence, DateKeys.addDays(asOf, -span), asOf).map { pointOf(e, it, def.decimals) }
}

private fun changeOf(def: MetricDefinition, e: MetricEngine, asOf: String): MetricChange? {
    val earlier = DateKeys.addDays(asOf, -def.changeDays)
    if (e.start == null || earlier < e.start) return null
    val toRaw = e.trend(asOf) ?: return null
    val fromRaw = e.trend(earlier) ?: return null
    val delta = round(round(toRaw, def.decimals) - round(fromRaw, def.decimals), def.decimals)
    return MetricChange(
        days = def.changeDays,
        from = round(fromRaw, def.valueDecimals),
        to = round(toRaw, def.valueDecimals),
        delta = delta,
        direction = directionOf(delta)
    )
}

private fun tileOf(def: MetricDefinition, e: MetricEngine, c: Context): MetricTile {
    val sparkline = sparklineOf(def, e, c.asOf)
    val emptyReason = e.empty()
    if (emptyReason != null) {
        return MetricTile(def.id, def.group, def.unit, null, null, MetricTone.NEUTRAL, null, def.cadence, sparkline, emptyReason)
    }
    val v = e.value(c.asOf)
    val statusKey = e.status().key
    return MetricTile(
        id = def.id,
        group = def.group,
        unit = def.unit,
        value = v?.let { round(it, def.valueDecimals) },
        statusKey = statusKey,
        tone = metricTone(def.id, statusKey),
        change = changeOf(def, e, c.asOf),
        cadence = def.cadence,
        sparkline = sparkline,
        emptyReason = null
    )
}

/** Every catalogue metric's tile as of [asOf] (YYYY-MM-DD or ISO), in catalogue order. Mirrors tiles.ts#metricTiles. */
fun metricTiles(input: MetricInput, asOf: String): MetricTiles {
    val c = Context(input, asOf)
    return MetricTiles(c.asOf, METRIC_CATALOGUE.map { tileOf(it, engineFor(it.id, c), c) })
}

/**
 * One metric's detail as of [asOf] over [range]: series, headline, explanation, Methods anchor, related ids.
 * Mirrors tiles.ts#metricDetail.
 */
fun metricDetail(id: MetricId, range: MetricRange, input: MetricInput, asOf: String): MetricDetail {
    val def = metricDefinition(id)
    val c = Context(input, asOf)
    val e = engineFor(id, c)
    val headline = tileOf(def, e, c)
    val from = e.start?.let { start ->
        val rangeStart = range.days?.let { DateKeys.addDays(c.asOf, -(it - 1)) } ?: start
        if (DateKeys.daysBetween(start, rangeStart) > 0) rangeStart else start
    }
    val series = from?.let { f -> pointDays(def.cadence, f, c.asOf).map { pointOf(e, it, def.valueDecimals) } }.orEmpty()
    val status = if (headline.emptyReason != null) null else e.status()
    return MetricDetail(
        id = id,
        range = range,
        asOf = c.asOf,
        cadence = def.cadence,
        from = series.firstOrNull()?.date,
        series = series,
        headline = headline,
        explanationKey = status?.key?.let { "${id.wire}.$it" },
        explanationValues = status?.values.orEmpty(),
        methodKey = id,
        methodValues = METRIC_METHOD_VALUES.getValue(id),
        methodsAnchor = def.methodsAnchor,
        related = def.related
    )
}

/** A detail's "How Stride works it out" sentence, its numbers filled in (NAV-004). Mirrors tiles.ts#metricMethodText. */
fun metricMethod(detail: MetricDetail): String = renderMetricText(METRIC_METHODS.getValue(detail.methodKey), detail.methodValues)
