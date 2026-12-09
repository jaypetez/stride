package org.stride.core.science.vdot

import kotlin.math.ceil
import kotlinx.serialization.Serializable
import org.stride.core.science.util.jsRound

/*
 * Jack Daniels' training paces from VDOT (PLAN-001), pinned to Daniels' Running Formula 4th ed. ch. 5, Table 5.2
 * (VDOT 30-85) and Table 5.3 (marathon pace below VDOT 30). Mirrors packages/core/src/science/daniels.ts.
 */

/** Lowest VDOT the tables cover (Table 5.3 starts here). */
const val DANIELS_MIN_VDOT = 20.0

/** Highest VDOT Table 5.2 covers. */
const val DANIELS_MAX_VDOT = 85.0

private const val METERS_PER_MILE = 1609.344
private const val MARATHON_M = 42_195.0
private const val T_FRACTION = 0.88
private const val I_KM_FRACTION = 0.975
private const val I_400_FRACTION = 0.98
private const val E_SLOW_FRACTION = 0.63

/** Low-VDOT M correction in s/km; 0 from VDOT 46. */
private val M_OFFSET = listOf(
    30.0 to 11.0,
    31.0 to 11.0,
    32.0 to 9.0,
    33.0 to 8.0,
    34.0 to 7.0,
    35.0 to 6.0,
    36.0 to 5.0,
    37.0 to 5.0,
    38.0 to 4.0,
    39.0 to 4.0,
    40.0 to 2.5,
    41.0 to 2.0,
    42.0 to 2.0,
    43.0 to 1.4,
    44.0 to 1.3,
    45.0 to 0.9,
    46.0 to 0.0
)

/** Table 5.3 marathon pace (s/km) below VDOT 30: 20 -> 9:34, 25 -> 8:10. */
private val M_TABLE_5_3 = listOf(20.0 to 574.0, 25.0 to 490.0)

/** R pace is I-per-400 minus this many seconds per 400 m. */
private val R_OFFSET = listOf(47.0 to 8.0, 48.0 to 7.0, 49.0 to 7.0, 50.0 to 6.0)

/** First VDOT at which the book prints each split (null below). Mirrors daniels.ts#DANIELS_SPLIT_FROM_VDOT. */
object DanielsSplitFromVdot {
    const val I1000 = 37.0
    const val I1200 = 46.0
    const val I_MILE = 66.0
    const val R400 = 34.0
    const val R600 = 56.0
    const val R800 = 77.0
}

/** One pace in the three units the tables print. Mirrors daniels.ts#PaceSet. */
@Serializable
data class PaceSet(val secPerKm: Double, val secPerMile: Double, val secPer400: Double)

/** Easy range: [fast] is the quick end, [slow] the gentle end. */
@Serializable
data class EasyPaces(val fast: PaceSet, val slow: PaceSet)

/** T splits, whole seconds. */
@Serializable
data class ThresholdSplits(val m400: Int, val m1000: Int, val mile: Int)

/** I splits, whole seconds; null where the bout limit blanks them. */
@Serializable
data class IntervalSplits(val m400: Int, val m1000: Int?, val m1200: Int?, val mile: Int?)

/** R splits, whole seconds; null where the bout limit blanks them. */
@Serializable
data class RepetitionSplits(val m200: Int, val m300: Int, val m400: Int?, val m600: Int?, val m800: Int?)

/** Mirrors daniels.ts#DanielsSplits. */
@Serializable
data class DanielsSplits(val threshold: ThresholdSplits, val interval: IntervalSplits, val repetition: RepetitionSplits)

/** Mirrors daniels.ts#DanielsPaces. [vdot] is clamped to 20-85; [outOfTable] says it was. */
@Serializable
data class DanielsPaces(
    val vdot: Double,
    val outOfTable: Boolean,
    val easy: EasyPaces,
    val marathon: PaceSet,
    val threshold: PaceSet,
    val interval: PaceSet,
    val repetition: PaceSet,
    val splits: DanielsSplits
)

/** Velocity (m/min) whose Daniels-Gilbert oxygen cost is [vo2]. Mirrors daniels.ts#velocityAtVo2. */
fun velocityAtVo2(vo2: Double): Double = velocityAtPercentVo2(vo2, 1.0)

/** Linear interpolation over sorted anchors, holding the end values. Mirrors daniels.ts#interpolate (same float order). */
private fun interpolateAnchors(anchors: List<Pair<Double, Double>>, x: Double): Double {
    val first = anchors.first()
    val last = anchors.last()
    if (x <= first.first) return first.second
    if (x >= last.first) return last.second
    for (i in 1 until anchors.size) {
        val (x1, y1) = anchors[i]
        val (x0, y0) = anchors[i - 1]
        if (x <= x1) return y0 + ((y1 - y0) * (x - x0)) / (x1 - x0)
    }
    return last.second
}

/** Whole seconds, halves down (Table 5.2 prints R 87/2 as 43). */
private fun roundHalfDown(x: Double): Int = ceil(x - 0.5).toInt()

private fun fromSecPerKm(secPerKm: Double) = PaceSet(secPerKm, (secPerKm * METERS_PER_MILE) / 1000, secPerKm * 0.4)

private fun secPerKmAt(vdot: Double, fraction: Double): Double = 60_000 / velocityAtVo2(fraction * vdot)

private fun predictedMarathonSecPerKm(vdot: Double): Double = predictRaceTimeSec(vdot, MARATHON_M) / (MARATHON_M / 1000)

private fun marathonSecPerKm(vdot: Double): Double {
    if (vdot >= 30) return predictedMarathonSecPerKm(vdot) + interpolateAnchors(M_OFFSET, vdot)
    val at30 = predictedMarathonSecPerKm(30.0) + interpolateAnchors(M_OFFSET, 30.0)
    return interpolateAnchors(M_TABLE_5_3 + (30.0 to at30), vdot)
}

private fun easySlowFraction(vdot: Double): Double = E_SLOW_FRACTION + 0.0012 * minOf(5.0, maxOf(0.0, 35 - vdot))

private fun Double.roundInt(): Int = jsRound(this).toInt()

/**
 * Daniels E/M/T/I/R training paces and rep splits for a VDOT (Table 5.2; Table 5.3 for M below 30). VDOT outside
 * 20-85 is clamped and flagged `outOfTable`. Throws [IllegalArgumentException] on NaN. Mirrors daniels.ts#danielsPaces.
 */
fun danielsPaces(vdot: Double): DanielsPaces {
    require(!vdot.isNaN()) { "danielsPaces: VDOT is NaN" }
    val v = minOf(DANIELS_MAX_VDOT, maxOf(DANIELS_MIN_VDOT, vdot))
    val easyFast = secPerKmAt(v, 0.717 + 0.00028 * v)
    val easySlow = secPerKmAt(v, easySlowFraction(v))
    val threshold = secPerKmAt(v, T_FRACTION)
    val intervalKm = secPerKmAt(v, I_KM_FRACTION)
    val interval400 = secPerKmAt(v, I_400_FRACTION) * 0.4
    val rep400 = interval400 - interpolateAnchors(R_OFFSET, v)
    val r400 = rep400.roundInt()
    fun from(minVdot: Double, value: Int): Int? = if (v >= minVdot) value else null
    return DanielsPaces(
        vdot = v,
        outOfTable = v != vdot,
        easy = EasyPaces(fromSecPerKm(easyFast), fromSecPerKm(easySlow)),
        marathon = fromSecPerKm(marathonSecPerKm(v)),
        threshold = fromSecPerKm(threshold),
        interval = fromSecPerKm(intervalKm).copy(secPer400 = interval400),
        repetition = fromSecPerKm(rep400 * 2.5),
        splits = DanielsSplits(
            threshold = ThresholdSplits(
                m400 = (threshold * 0.4).roundInt(),
                m1000 = threshold.roundInt(),
                mile = ((threshold * METERS_PER_MILE) / 1000).roundInt()
            ),
            interval = IntervalSplits(
                m400 = interval400.roundInt(),
                m1000 = from(DanielsSplitFromVdot.I1000, intervalKm.roundInt()),
                // The book's 1200 tracks the 400 rep pace, not the per-km pace.
                m1200 = from(DanielsSplitFromVdot.I1200, (interval400 * 3).roundInt()),
                mile = from(DanielsSplitFromVdot.I_MILE, ((intervalKm * METERS_PER_MILE) / 1000).roundInt())
            ),
            repetition = RepetitionSplits(
                m200 = roundHalfDown(r400 / 2.0),
                m300 = roundHalfDown(r400 * 0.75),
                m400 = from(DanielsSplitFromVdot.R400, r400),
                m600 = from(DanielsSplitFromVdot.R600, roundHalfDown(r400 * 1.5)),
                m800 = from(DanielsSplitFromVdot.R800, r400 * 2)
            )
        )
    )
}
