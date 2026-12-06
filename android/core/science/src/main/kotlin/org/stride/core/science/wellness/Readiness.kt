package org.stride.core.science.wellness

import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt
import org.stride.core.science.model.AcwrFlag
import org.stride.core.science.model.Readiness
import org.stride.core.science.model.ReadinessLevel
import org.stride.core.science.model.RhrFlag
import org.stride.core.science.model.RhrTrend
import org.stride.core.science.model.WellnessDay
import org.stride.core.science.util.DateKeys
import org.stride.core.science.util.jsString
import org.stride.core.science.util.mean
import org.stride.core.science.util.toFixed

/* Resting-HR trend and readiness (RACE-023/024). Mirrors packages/core/src/science/readiness.ts; reasons are contract text. */

/** The recent window: the 7 days ending on the reference day. */
const val RHR_RECENT_DAYS = 7

/** The baseline window: the 30 days before the recent window. */
const val RHR_BASELINE_DAYS = 30

/** A baseline needs at least this many readings to be trusted. */
const val RHR_MIN_BASELINE_READINGS = 5

/** Elevated when a reading is more than this many bpm above the baseline... */
const val RHR_ELEVATED_BPM = 5.0

/** ...or more than this many baseline standard deviations above it (whichever is lower). */
const val RHR_ELEVATED_SD = 2.0

/** Floor for the baseline SD in the 2-SD rule, so a very steady baseline does not flag a 1-bpm wobble. */
const val RHR_SD_FLOOR = 1.5

private fun r1(x: Double): Double = toFixed(x, 1)

/** One reading per day: the LAST entry for a date in input order wins, sorted by date. Mirrors readiness.ts#dedupeWellness. */
fun dedupeWellness(days: List<WellnessDay>): List<WellnessDay> {
    val byDate = LinkedHashMap<String, WellnessDay>()
    for (d in days) {
        val key = DateKeys.toDateKey(d.date)
        byDate.remove(key)
        byDate[key] = d.copy(date = key)
    }
    return byDate.values.sortedBy { it.date }
}

/** The baseline + recent windows ending on [asOf] (37 days), deduped and sorted: what a chart draws. Mirrors readiness.ts#wellnessWindow. */
fun wellnessWindow(days: List<WellnessDay>, asOf: String): List<WellnessDay> {
    val end = DateKeys.toDateKey(asOf)
    val start = DateKeys.addDays(end, -(RHR_RECENT_DAYS + RHR_BASELINE_DAYS - 1))
    return dedupeWellness(days).filter { it.date in start..end }
}

/**
 * Resting-HR trend as of [asOf]. The recent window is `asOf-6 .. asOf`, the baseline the 30 days before it.
 * Normal band = `baseline ± min(5, 2 × max(sd, 1.5))`; `elevated` when the latest reading or the 7-day mean is
 * above its top; `insufficient_data` with no recent reading or fewer than 5 baseline readings. Comparisons use
 * unrounded values; reported numbers are rounded to 1 dp. Mirrors readiness.ts#restingHrTrend.
 */
fun restingHrTrend(days: List<WellnessDay>, asOf: String): RhrTrend {
    val end = DateKeys.toDateKey(asOf)
    val recentStart = DateKeys.addDays(end, -(RHR_RECENT_DAYS - 1))
    val baselineEnd = DateKeys.addDays(recentStart, -1)
    val baselineStart = DateKeys.addDays(baselineEnd, -(RHR_BASELINE_DAYS - 1))
    val series = dedupeWellness(days)
    val recent = series.filter { it.date in recentStart..end }
    val base = series.filter { it.date in baselineStart..baselineEnd }

    val last = recent.lastOrNull()
    val latest = last?.restingHr
    val mean7 = if (recent.isEmpty()) null else mean(recent.map { it.restingHr })
    val baseline = if (base.isEmpty()) null else mean(base.map { it.restingHr })
    val sd = baseline?.let { b -> sqrt(mean(base.map { (it.restingHr - b) * (it.restingHr - b) })) }
    val margin = sd?.let { min(RHR_ELEVATED_BPM, RHR_ELEVATED_SD * max(it, RHR_SD_FLOOR)) }
    val out = trendNumbers(end, last, mean7, baseline, sd, margin, recent.size, base.size)
    return judgeTrend(out, latest, mean7, baseline, margin)
}

/** The reported (1 dp) numbers of a trend; the flag and reason are filled in by [judgeTrend]. */
@Suppress("LongParameterList")
private fun trendNumbers(
    end: String,
    last: WellnessDay?,
    mean7: Double?,
    baseline: Double?,
    sd: Double?,
    margin: Double?,
    recentCount: Int,
    baselineCount: Int
): RhrTrend {
    val latest = last?.restingHr
    return RhrTrend(
        asOf = end,
        flag = RhrFlag.INSUFFICIENT_DATA,
        reason = "",
        latest = latest,
        latestDate = last?.date,
        mean7 = mean7?.let(::r1),
        baseline = baseline?.let(::r1),
        sd = sd?.let(::r1),
        latestDelta = if (latest != null && baseline != null) r1(latest - baseline) else null,
        mean7Delta = if (mean7 != null && baseline != null) r1(mean7 - baseline) else null,
        bandLow = if (baseline != null && margin != null) r1(baseline - margin) else null,
        bandHigh = if (baseline != null && margin != null) r1(baseline + margin) else null,
        recentCount = recentCount,
        baselineCount = baselineCount
    )
}

/** Flag + reason from the unrounded values (the TS comparisons), worded with the rounded numbers in [out]. */
@Suppress("ReturnCount") // One return per verdict, as in the TS source.
private fun judgeTrend(out: RhrTrend, latest: Double?, mean7: Double?, baseline: Double?, margin: Double?): RhrTrend {
    if (latest == null || mean7 == null) {
        return out.copy(reason = "No resting-HR reading in the last $RHR_RECENT_DAYS days, so the trend can't be judged.")
    }
    val n = out.baselineCount
    if (baseline == null || margin == null || n < RHR_MIN_BASELINE_READINGS) {
        val plural = if (n == 1) "" else "s"
        return out.copy(
            reason = "Only $n resting-HR reading$plural in the $RHR_BASELINE_DAYS-day baseline " +
                "(needs $RHR_MIN_BASELINE_READINGS), so the trend can't be judged yet."
        )
    }

    val limit = baseline + margin
    val why = "a possible sign of illness, poor recovery or overreaching"
    val baselineText = jsString(out.baseline!!)
    if (latest > limit) {
        return out.copy(
            flag = RhrFlag.ELEVATED,
            reason = "Resting HR ${jsString(latest)} bpm is ${jsString(out.latestDelta!!)} bpm above your " +
                "$RHR_BASELINE_DAYS-day baseline of $baselineText bpm, $why."
        )
    }
    if (mean7 > limit) {
        return out.copy(
            flag = RhrFlag.ELEVATED,
            reason = "Your $RHR_RECENT_DAYS-day mean resting HR of ${jsString(out.mean7!!)} bpm is ${jsString(out.mean7Delta!!)} bpm " +
                "above your $RHR_BASELINE_DAYS-day baseline of $baselineText bpm, $why."
        )
    }
    return out.copy(
        flag = RhrFlag.NORMAL,
        reason = "Resting HR ${jsString(latest)} bpm is within your normal range ($RHR_BASELINE_DAYS-day baseline " +
            "$baselineText bpm, $RHR_RECENT_DAYS-day mean ${jsString(out.mean7!!)} bpm)."
    )
}

/** Score used when there is not enough resting-HR data: neutral, never a downgrade. */
const val READINESS_NEUTRAL_SCORE = 50

/** At or above: high. */
const val READINESS_HIGH_MIN = 75

/** At or above (and below high): moderate. Below: low, which forbids hard sessions. */
const val READINESS_MODERATE_MIN = 60

/** Points taken off for an elevated resting HR (alone it makes readiness low). */
const val READINESS_RHR_ELEVATED_PENALTY = 45

/** Form (TSB) penalties: `minimum TSB to penalty`, checked in order. */
private val TSB_PENALTIES = listOf(-10.0 to 0, -20.0 to 10, -30.0 to 20)

/** TSB below the last band above. */
private const val TSB_DEEP_PENALTY = 35

private fun acwrPenalty(flag: AcwrFlag): Int = when (flag) {
    AcwrFlag.HIGH -> 15
    AcwrFlag.VERY_HIGH -> 30
    AcwrFlag.OK, AcwrFlag.LOW -> 0
}

private fun tsbPenalty(tsb: Double): Int = TSB_PENALTIES.firstOrNull { (minTsb, _) -> tsb >= minTsb }?.second ?: TSB_DEEP_PENALTY

private fun levelFor(score: Int): ReadinessLevel = when {
    score >= READINESS_HIGH_MIN -> ReadinessLevel.HIGH
    score >= READINESS_MODERATE_MIN -> ReadinessLevel.MODERATE
    else -> ReadinessLevel.LOW
}

/**
 * Readiness to train today, 0-100: `clamp(100 - rhrPenalty - tsbPenalty - acwrPenalty, 0, 100)` with
 * resting HR elevated 45; TSB >= -10: 0, >= -20: 10, >= -30: 20, below: 35 (no TSB: 0); ACWR high 15,
 * very high 30. Level high >= 75, moderate >= 60, else low. An `insufficient_data` trend gives a neutral 50,
 * level unknown. Reasons are plain sentences, resting HR first. Mirrors readiness.ts#readiness.
 */
fun readiness(rhr: RhrTrend, tsb: Double? = null, acwrFlag: AcwrFlag? = null): Readiness {
    if (rhr.flag == RhrFlag.INSUFFICIENT_DATA) {
        return Readiness(
            score = READINESS_NEUTRAL_SCORE,
            level = ReadinessLevel.UNKNOWN,
            reasons = listOf(
                rhr.reason,
                "Readiness stays neutral until there are enough resting-HR readings; log one each morning."
            ),
            insufficientData = true
        )
    }
    val reasons = mutableListOf(rhr.reason)
    var penalty = if (rhr.flag == RhrFlag.ELEVATED) READINESS_RHR_ELEVATED_PENALTY else 0

    if (tsb == null) {
        reasons += "No training-load data yet, so form is not part of the score."
    } else {
        val p = tsbPenalty(tsb)
        penalty += p
        val t = jsString(tsb)
        reasons += when (p) {
            0 -> "Form (TSB $t) is fresh enough for quality work."
            TSB_DEEP_PENALTY -> "Form (TSB $t) shows deep accumulated fatigue."
            else -> "Form (TSB $t) shows accumulated fatigue."
        }
    }

    when (acwrFlag) {
        AcwrFlag.HIGH, AcwrFlag.VERY_HIGH -> {
            penalty += acwrPenalty(acwrFlag)
            reasons += if (acwrFlag == AcwrFlag.VERY_HIGH) {
                "Your recent workload is spiking well above your usual (ACWR very high)."
            } else {
                "Your recent workload is above your usual (ACWR high)."
            }
        }

        AcwrFlag.OK, AcwrFlag.LOW -> reasons += "Your recent workload is in line with your usual (ACWR not elevated)."

        null -> Unit
    }

    val score = (100 - penalty).coerceIn(0, 100)
    return Readiness(score = score, level = levelFor(score), reasons = reasons, insufficientData = false)
}

/** True when readiness forbids a hard (quality) session today. Mirrors readiness.ts#isLowReadiness. */
fun isLowReadiness(r: Readiness?): Boolean = r?.level == ReadinessLevel.LOW
