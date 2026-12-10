package org.stride.core.science.vdot

import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sqrt
import kotlinx.serialization.Serializable
import org.stride.core.science.model.DailyLoad
import org.stride.core.science.util.DateKeys
import org.stride.core.science.util.jsRound
import org.stride.core.science.util.toFixed

/*
 * Marathon realism (PLAN-005): a per-runner Riegel exponent (Blythe & Kiraly 2016), the Vickers & Vertosick 2016
 * models, Tanda 2011, log-time inverse-variance fusion and the marathon training pace PLAN-024 trains at.
 * Mirrors packages/core/src/science/marathon.ts.
 */

/** The marathon, metres. */
const val MARATHON_DISTANCE_M = 42_195.0
private const val METERS_PER_MILE = 1609.344

const val INDIVIDUAL_RIEGEL_PRIOR = 1.08
const val INDIVIDUAL_RIEGEL_PRIOR_WEIGHT = 2
const val INDIVIDUAL_RIEGEL_MIN = 1.02
const val INDIVIDUAL_RIEGEL_MAX = 1.2
const val INDIVIDUAL_RIEGEL_WINDOW_DAYS = 183

const val VICKERS_M1_EXPONENT = 1.07
const val VICKERS_M1_INTERCEPT = 0.16018617
const val VICKERS_M1_SPEED_COEF = 0.83076202
const val VICKERS_M1_MILEAGE_COEF = 0.06423826
const val VICKERS_M2_INTERCEPT = 1.4510756
const val VICKERS_M2_EXPONENT_COEF = -0.23797948
const val VICKERS_M2_MILEAGE_COEF = -0.01410023

const val TANDA_A = 17.1
const val TANDA_B = 140.0
const val TANDA_C = -0.0053
const val TANDA_D = 0.55
const val TANDA_MIN_WEEKLY_KM = 30.0
const val TANDA_MAX_WEEKLY_KM = 150.0
const val TANDA_MIN_RESULT_SEC = 2.0 * 3600 + 45 * 60
const val TANDA_MAX_RESULT_SEC = 3.0 * 3600 + 40 * 60

/** Training window Tanda averages over (8 weeks). Tanda 2011. */
const val TANDA_WINDOW_DAYS = 56

/** Relative SD of a Riegel/VDOT scale within 2x the source distance. Engineering default (PLAN-005). */
const val FUSION_SD_NEAR_RACE = 0.03

/** Relative SD of a Riegel/VDOT scale beyond 2x the source distance. Engineering default (PLAN-005). */
const val FUSION_SD_FAR_RIEGEL = 0.06

/** Relative SD of a Vickers model. Engineering default (PLAN-005). */
const val FUSION_SD_VICKERS = 0.065

/** Relative SD of Tanda inside its calibration range. Engineering default (PLAN-005). */
const val FUSION_SD_TANDA = 0.03

/** Added relative SD per month of source-race age. Engineering default (PLAN-005). */
const val FUSION_SD_PER_MONTH = 0.005

/** Extra relative SD for a first marathon or under [FUSION_LOW_VOLUME_KM] km/week. Engineering default (PLAN-005). */
const val FUSION_SD_INEXPERIENCE = 0.02
const val FUSION_CORRELATION = 0.5
const val FUSION_SD_FLOOR = 0.025
private const val DAYS_PER_MONTH = 30.44

/** Under this weekly km the marathon is low volume (the fusion's inexperience line; PLAN-024's low tier). */
const val FUSION_LOW_VOLUME_KM = 40.0
const val FUSION_COVERAGE = 0.8
const val FUSION_Z = 1.28

/** Below this weekly km, M pace is never faster than the Vickers pace. */
const val MARATHON_PACE_VOLUME_KM = 80.0

/** A maximal effort: metres, seconds, optional YYYY-MM-DD. Mirrors marathon.ts#MaximalEffort. */
@Serializable
data class MaximalEffort(val distanceM: Double, val timeSec: Double, val date: String? = null)

/** Mirrors marathon.ts#IndividualExponent. */
@Serializable
data class IndividualExponent(val exponent: Double, val rawExponent: Double, val n: Int)

/**
 * Per-runner Riegel exponent from >= 2 maximal efforts at distinct distances within 183 days of [asOfDate]: the
 * least-squares slope of ln t on ln d, clamped to 1.02-1.20, shrunk toward 1.08. Mirrors marathon.ts.
 */
fun individualRiegelExponent(efforts: List<MaximalEffort>, asOfDate: String? = null): IndividualExponent? {
    val asOf = asOfDate?.takeIf { it.isNotEmpty() }?.let { DateKeys.toDateKey(it) }
    val from = asOf?.let { DateKeys.addDays(it, -INDIVIDUAL_RIEGEL_WINDOW_DAYS) }
    val used = efforts.filter { e ->
        e.distanceM > 0 && e.timeSec > 0 &&
            (e.date.isNullOrEmpty() || asOf == null || from == null || (e.date >= from && e.date <= asOf))
    }
    if (used.map { jsRound(it.distanceM) }.toSet().size < 2) return null
    val xs = used.map { ln(it.distanceM) }
    val ys = used.map { ln(it.timeSec) }
    val n = used.size
    val mx = xs.sum() / n
    val my = ys.sum() / n
    var sxy = 0.0
    var sxx = 0.0
    for (i in 0 until n) {
        sxy += (xs[i] - mx) * (ys[i] - my)
        sxx += (xs[i] - mx).pow(2)
    }
    val k = min(INDIVIDUAL_RIEGEL_MAX, max(INDIVIDUAL_RIEGEL_MIN, sxy / sxx))
    val exponent = (n * k + INDIVIDUAL_RIEGEL_PRIOR_WEIGHT * INDIVIDUAL_RIEGEL_PRIOR) / (n + INDIVIDUAL_RIEGEL_PRIOR_WEIGHT)
    return IndividualExponent(exponent, k, n)
}

/** Miles per week from km per week. */
fun milesPerWeek(weeklyKm: Double): Double = weeklyKm * 1000 / METERS_PER_MILE

/** Vickers model 1 (one race + mileage), seconds; 0 for invalid input. Mirrors marathon.ts#vickersModel1. */
fun vickersModel1(raceDistanceM: Double, raceTimeSec: Double, weeklyMiles: Double): Double {
    if (raceDistanceM <= 0 || raceTimeSec <= 0 || weeklyMiles < 0) return 0.0
    val vR = MARATHON_DISTANCE_M / (raceTimeSec * (MARATHON_DISTANCE_M / raceDistanceM).pow(VICKERS_M1_EXPONENT))
    val v = VICKERS_M1_INTERCEPT + VICKERS_M1_SPEED_COEF * vR + VICKERS_M1_MILEAGE_COEF * (weeklyMiles / 10)
    return if (v > 0) MARATHON_DISTANCE_M / v else 0.0
}

/** Vickers model 2 (two races + mileage), seconds; 0 when the races share a distance. Mirrors marathon.ts#vickersModel2. */
@Suppress("ComplexCondition") // the TS input guard
fun vickersModel2(a: MaximalEffort, b: MaximalEffort, weeklyMiles: Double): Double {
    if (a.distanceM <= 0 || b.distanceM <= 0 || a.timeSec <= 0 || b.timeSec <= 0) return 0.0
    if (jsRound(a.distanceM) == jsRound(b.distanceM) || weeklyMiles < 0) return 0.0
    val (r1, r2) = if (a.distanceM < b.distanceM) a to b else b to a
    val k = ln(r2.timeSec / r1.timeSec) / ln(r2.distanceM / r1.distanceM)
    val kM = VICKERS_M2_INTERCEPT + VICKERS_M2_EXPONENT_COEF * k + VICKERS_M2_MILEAGE_COEF * (weeklyMiles / 10)
    return r2.timeSec * (MARATHON_DISTANCE_M / r2.distanceM).pow(kM)
}

/** Tanda 2011 marathon time, seconds; null outside its calibration range. Mirrors marathon.ts#tandaMarathon. */
fun tandaMarathon(weeklyKm: Double, paceSecPerKm: Double): Double? {
    if (!(weeklyKm >= TANDA_MIN_WEEKLY_KM && weeklyKm <= TANDA_MAX_WEEKLY_KM)) return null
    if (!(paceSecPerKm > 0)) return null
    val pm = TANDA_A + TANDA_B * exp(TANDA_C * weeklyKm) + TANDA_D * paceSecPerKm
    val t = pm * (MARATHON_DISTANCE_M / 1000)
    return if (t >= TANDA_MIN_RESULT_SEC && t <= TANDA_MAX_RESULT_SEC) t else null
}

/** Mean weekly km and pace over the Tanda window. Mirrors marathon.ts#TrainingVolume. */
@Serializable
data class TrainingVolume(val weeklyKm: Double, val paceSecPerKm: Double?, val from: String, val to: String)

/**
 * Mean weekly km and mean pace over the [TANDA_WINDOW_DAYS] days ending [asOfDate] (inclusive), from the daily-load
 * series; null when no daily load falls in the window. Mirrors marathon.ts#trainingVolume.
 */
fun trainingVolume(dailyLoads: List<DailyLoad>, asOfDate: String): TrainingVolume? {
    val to = DateKeys.toDateKey(asOfDate)
    val from = DateKeys.addDays(to, -(TANDA_WINDOW_DAYS - 1))
    var distanceM = 0.0
    var durationSec = 0.0
    var days = 0
    for (d in dailyLoads) {
        if (d.date < from || d.date > to) continue
        days++
        distanceM += d.distanceM
        durationSec += d.durationSec
    }
    if (days == 0) return null
    val weeks = (DateKeys.daysBetween(from, to) + 1) / 7.0
    return TrainingVolume(
        weeklyKm = distanceM / 1000 / weeks,
        paceSecPerKm = if (distanceM > 0) durationSec / (distanceM / 1000) else null,
        from = from,
        to = to
    )
}

/** Log-time SD added for a source [ageDays] old: 0.5% per month. Mirrors marathon.ts#ageSd. */
fun ageSd(ageDays: Int?): Double = if (ageDays != null && ageDays > 0) FUSION_SD_PER_MONTH * ageDays / DAYS_PER_MONTH else 0.0

/** Mirrors marathon.ts#FusionInput. */
@Serializable
data class FusionInput(val timeSec: Double, val relSd: Double)

/** Mirrors marathon.ts#FusedRange. */
@Serializable
data class FusedRange(val medianSec: Double, val lowSec: Double, val highSec: Double, val coverage: Double, val sigma: Double)

/** Log-time inverse-variance fusion with pairwise correlation; null with no valid input. Mirrors marathon.ts#fusePredictions. */
fun fusePredictions(inputs: List<FusionInput>, extraSd: Double? = null, correlation: Double? = null): FusedRange? {
    val xs = inputs.filter { it.timeSec > 0 && it.relSd > 0 }
    if (xs.isEmpty()) return null
    val rho = correlation ?: FUSION_CORRELATION
    val w = xs.map { 1 / it.relSd.pow(2) }
    val sw = w.sum()
    val mu = xs.indices.sumOf { w[it] * ln(xs[it].timeSec) } / sw
    var v = 0.0
    for (i in xs.indices) {
        for (j in xs.indices) v += w[i] * w[j] * (if (i == j) 1.0 else rho) * xs[i].relSd * xs[j].relSd
    }
    val sigma = max(FUSION_SD_FLOOR, sqrt(v) / sw) + (extraSd ?: 0.0)
    return FusedRange(
        medianSec = jsRound(exp(mu)),
        lowSec = jsRound(exp(mu - FUSION_Z * sigma)),
        highSec = jsRound(exp(mu + FUSION_Z * sigma)),
        coverage = FUSION_COVERAGE,
        sigma = toFixed(sigma, 4)
    )
}

/**
 * Marathon training pace (s/km): under 80 km/week with a Vickers time, max(Daniels M, Vickers pace); else Daniels M.
 * Mirrors marathon.ts#marathonTrainingPaceSecPerKm.
 */
@Suppress("ComplexCondition") // the TS `!vickersMarathonSec` truthiness test
fun marathonTrainingPaceSecPerKm(vdot: Double, weeklyKm: Double? = null, vickersMarathonSec: Double? = null): Double {
    val danielsM = danielsPaces(vdot).marathon.secPerKm
    if (weeklyKm == null || weeklyKm >= MARATHON_PACE_VOLUME_KM || vickersMarathonSec == null || vickersMarathonSec == 0.0 ||
        vickersMarathonSec.isNaN()
    ) {
        return danielsM
    }
    return max(danielsM, vickersMarathonSec / (MARATHON_DISTANCE_M / 1000))
}
