package org.stride.core.science.vdot

import kotlin.math.abs
import kotlin.math.floor
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import org.stride.core.science.heat.heatAdjustmentPct
import org.stride.core.science.util.jsRound
import org.stride.core.science.util.jsString
import org.stride.core.science.util.toFixedString

/*
 * Daniels adjustment tables (PLAN-002, Daniels' Running Formula 4th ed.): VDOT after a break (Table 9.1), load on
 * return (Table 9.2), easy days around races, altitude (Table 6.1) and VDOT normalised for conditions.
 * Mirrors packages/core/src/science/daniels-adjust.ts; constants carry the same citations there.
 */

const val DETRAINING_GRACE_DAYS = 5
const val DETRAINING_FLOOR = 0.8
const val DETRAINING_FLOOR_CROSS_TRAINING = 0.9

private fun wholeDays(days: Double, what: String): Int {
    require(days.isFinite() && days >= 0) { "$what must be a non-negative number of days." }
    return floor(days).toInt()
}

/**
 * Table 9.1 factor after [days] without running, in exact integer thousandths: `d <= 5 ? 1 : max(0.800, 1 - 0.003(d - 5))`,
 * or with [crossTraining] `max(0.900, floor3(1 - 0.0015(d - 5)))`. Mirrors daniels-adjust.ts#detrainingFactor.
 */
fun detrainingFactor(days: Double, crossTraining: Boolean = false): Double {
    val d = wholeDays(days, "Break length")
    if (d <= DETRAINING_GRACE_DAYS) return 1.0
    val over = d - DETRAINING_GRACE_DAYS
    if (crossTraining) {
        val thousandths = Math.floorDiv(10_000 - 15 * over, 10)
        return maxOf(DETRAINING_FLOOR_CROSS_TRAINING * 1000, thousandths.toDouble()) / 1000
    }
    val thousandths = 1000 - 3 * over
    return maxOf(DETRAINING_FLOOR * 1000, thousandths.toDouble()) / 1000
}

/** `vdot * preBreakKg / currentKg` (DRF4 Figure 9.2). Mirrors daniels-adjust.ts#weightAdjustedVdot. */
fun weightAdjustedVdot(vdot: Double, preBreakKg: Double, currentKg: Double): Double {
    for ((name, v) in listOf("VDOT" to vdot, "Pre-break weight" to preBreakKg, "Current weight" to currentKg)) {
        require(v.isFinite() && v > 0) { "$name must be a positive number." }
    }
    return (vdot * preBreakKg) / currentKg
}

const val RETURN_SHORT_BREAK_DAYS = 5
const val RETURN_HALVES_MAX_DAYS = 28
const val RETURN_THIRDS_MAX_DAYS = 56
const val RETURN_LONG_BLOCK_DAYS = 21
const val RETURN_ONE_THIRD = 1.0 / 3

/** Quality allowed in a return phase on top of E running. Mirrors daniels-adjust.ts#ReturnQuality. */
@Serializable
enum class ReturnQuality {
    @SerialName("strides")
    STRIDES,
    R,
    T
}

/** One Table 9.2 return phase. Mirrors daniels-adjust.ts#ReturnPhase. */
@Serializable
data class ReturnPhase(
    val startDay: Int,
    val days: Int,
    val loadFraction: Double,
    val weeklyKmCap: Double?,
    val weeklyKm: Double,
    val quality: List<ReturnQuality>
)

/** Mirrors daniels-adjust.ts#ReturnToRunPlan. */
@Serializable
data class ReturnToRunPlan(
    val breakDays: Int,
    val preBreakWeeklyKm: Double,
    val returnDays: Int,
    val phases: List<ReturnPhase>,
    val dailyLoadFractions: List<Double>
)

private data class ReturnSpec(
    val days: Int,
    val loadFraction: Double,
    val weeklyKmCap: Double? = null,
    val quality: List<ReturnQuality> = emptyList()
)

/** Table 9.2: the five 3-week blocks after more than 8 weeks off (caps 30/40/60/75/90 mi in km). */
private val RETURN_LONG_BLOCKS = listOf(
    ReturnSpec(RETURN_LONG_BLOCK_DAYS, RETURN_ONE_THIRD, 48.0),
    ReturnSpec(RETURN_LONG_BLOCK_DAYS, 0.5, 64.0),
    ReturnSpec(RETURN_LONG_BLOCK_DAYS, 0.7, 97.0, listOf(ReturnQuality.STRIDES)),
    ReturnSpec(RETURN_LONG_BLOCK_DAYS, 0.85, 121.0, listOf(ReturnQuality.STRIDES, ReturnQuality.R)),
    ReturnSpec(RETURN_LONG_BLOCK_DAYS, 1.0, 145.0, listOf(ReturnQuality.STRIDES, ReturnQuality.T, ReturnQuality.R))
)

/** The Table 9.2 return-to-running prescription. Mirrors daniels-adjust.ts#returnToRunPlan. */
fun returnToRunPlan(breakDays: Double, preBreakWeeklyKm: Double): ReturnToRunPlan {
    val d = wholeDays(breakDays, "Break length")
    require(preBreakWeeklyKm.isFinite() && preBreakWeeklyKm >= 0) { "Pre-break weekly distance must be a non-negative number of km." }
    val specs = when {
        d == 0 -> emptyList()

        d <= DETRAINING_GRACE_DAYS -> listOf(ReturnSpec(RETURN_SHORT_BREAK_DAYS, 1.0))

        d <= RETURN_HALVES_MAX_DAYS -> {
            val first = d / 2
            listOf(ReturnSpec(first, 0.5), ReturnSpec(d - first, 0.75))
        }

        d <= RETURN_THIRDS_MAX_DAYS -> {
            val a = d / 3
            val b = (d - a) / 2
            listOf(
                ReturnSpec(a, RETURN_ONE_THIRD),
                ReturnSpec(b, 0.5),
                ReturnSpec(d - a - b, 0.75, quality = listOf(ReturnQuality.STRIDES))
            )
        }

        else -> RETURN_LONG_BLOCKS
    }
    val phases = mutableListOf<ReturnPhase>()
    val daily = mutableListOf<Double>()
    var startDay = 1
    for (s in specs) {
        val load = s.loadFraction * preBreakWeeklyKm
        phases += ReturnPhase(startDay, s.days, s.loadFraction, s.weeklyKmCap, s.weeklyKmCap?.let { minOf(load, it) } ?: load, s.quality)
        repeat(s.days) { daily += s.loadFraction }
        startDay += s.days
    }
    return ReturnToRunPlan(d, preBreakWeeklyKm, daily.size, phases, daily)
}

const val RACE_RECOVERY_METERS_PER_EASY_DAY = 3000.0
const val EASY_DAYS_BEFORE_RACE = 2
const val EASY_DAYS_BEFORE_IMPORTANT_RACE = 3

/** `round(distanceM / 3000)` easy days after a race. Mirrors daniels-adjust.ts#easyDaysAfterRace. */
fun easyDaysAfterRace(distanceM: Double): Int {
    require(distanceM.isFinite() && distanceM >= 0) { "Race distance must be a non-negative number of metres." }
    return jsRound(distanceM / RACE_RECOVERY_METERS_PER_EASY_DAY).toInt()
}

/** Easy days before a race: 2 ordinary, 3 important. Mirrors daniels-adjust.ts#easyDaysBeforeRace. */
fun easyDaysBeforeRace(important: Boolean = false): Int = if (important) EASY_DAYS_BEFORE_IMPORTANT_RACE else EASY_DAYS_BEFORE_RACE

private data class AltitudeRow(val altitudeM: Double, val at5Sec: Double, val rateSecPerMin: Double)

/** Table 6.1 rows: seconds added to a 5-min sea-level race and the rate per race minute above 5 min. */
private val ALTITUDE_RACE_TABLE = listOf(
    AltitudeRow(1000.0, 1.5, 0.55),
    AltitudeRow(1500.0, 3.75, 1.75),
    AltitudeRow(2000.0, 6.0, 3.0),
    AltitudeRow(2250.0, 7.75, 3.55)
)

const val ALTITUDE_TABLE_MIN_RACE_MIN = 5.0
const val ALTITUDE_TABLE_MAX_RACE_MIN = 30.0
const val ALTITUDE_THRESHOLD_M = 750.0
const val ALTITUDE_NO_EFFECT_MAX_DISTANCE_M = 800.0
const val ALTITUDE_TABLE_MAX_M = 2250.0

/** Mirrors daniels-adjust.ts#AltitudeRaceAdjustment. */
@Serializable
data class AltitudeRaceAdjustment(
    val raceSec: Double,
    val altitudeM: Double,
    val addedSec: Double,
    val adjustedSec: Double,
    val outsideSource: Boolean,
    val extrapolated: Boolean
)

private fun rowAddedSec(row: AltitudeRow, tMin: Double): Double = if (tMin < ALTITUDE_TABLE_MIN_RACE_MIN) {
    (row.at5Sec * tMin) / ALTITUDE_TABLE_MIN_RACE_MIN
} else {
    row.at5Sec + row.rateSecPerMin * (tMin - ALTITUDE_TABLE_MIN_RACE_MIN)
}

/**
 * Seconds altitude adds to a race run in [raceSec] at sea level (Table 6.1, acclimatised; bilinear, 0 at or below
 * 750 m, clamped at 2250 m; races of 800 m or less unaffected). Mirrors daniels-adjust.ts#altitudeRaceAdjustmentSec.
 */
fun altitudeRaceAdjustmentSec(raceSec: Double, altitudeM: Double, distanceM: Double? = null): AltitudeRaceAdjustment {
    require(raceSec.isFinite() && raceSec > 0) { "Race time must be a positive number of seconds." }
    require(altitudeM.isFinite()) { "Altitude must be a number of metres." }
    val tMin = raceSec / 60
    val outsideSource = altitudeM > ALTITUDE_TABLE_MAX_M
    val extrapolated = tMin < ALTITUDE_TABLE_MIN_RACE_MIN || tMin > ALTITUDE_TABLE_MAX_RACE_MIN
    val short = distanceM != null && distanceM <= ALTITUDE_NO_EFFECT_MAX_DISTANCE_M
    if (short || altitudeM <= ALTITUDE_THRESHOLD_M) {
        return AltitudeRaceAdjustment(raceSec, altitudeM, 0.0, raceSec, outsideSource, extrapolated)
    }
    val alt = minOf(altitudeM, ALTITUDE_TABLE_MAX_M)
    val rows = ALTITUDE_RACE_TABLE
    val addedSec = if (alt <= rows[0].altitudeM) {
        val f = (alt - ALTITUDE_THRESHOLD_M) / (rows[0].altitudeM - ALTITUDE_THRESHOLD_M)
        f * rowAddedSec(rows[0], tMin)
    } else {
        var i = 1
        while (rows[i].altitudeM < alt) i++
        val lo = rows[i - 1]
        val hi = rows[i]
        val f = (alt - lo.altitudeM) / (hi.altitudeM - lo.altitudeM)
        val a = rowAddedSec(lo, tMin)
        a + f * (rowAddedSec(hi, tMin) - a)
    }
    return AltitudeRaceAdjustment(raceSec, altitudeM, addedSec, raceSec + addedSec, outsideSource, extrapolated)
}

const val ALTITUDE_TRAINING_REFERENCE_M = 2100.0
const val ALTITUDE_I_PACE_SEC_PER_KM = 3.5 * 2.5
const val ALTITUDE_T_PACE_SEC_PER_KM = 9.0

/** Training paces in s/km by Daniels intensity (L = long run); any subset. Mirrors daniels-adjust.ts#AltitudePaceInput. */
@Serializable
data class AltitudePaces(
    @SerialName("E") val e: Double? = null,
    @SerialName("L") val l: Double? = null,
    @SerialName("M") val m: Double? = null,
    @SerialName("T") val t: Double? = null,
    @SerialName("I") val i: Double? = null,
    @SerialName("R") val r: Double? = null
)

/** Seconds per km added to I and T. */
@Serializable
data class AltitudeAddedPace(@SerialName("I") val i: Double, @SerialName("T") val t: Double)

/** Mirrors daniels-adjust.ts#AltitudeTrainingPaces. */
@Serializable
data class AltitudeTrainingPaces(
    val altitudeM: Double,
    val scale: Double,
    val paces: AltitudePaces,
    val addedSecPerKm: AltitudeAddedPace,
    val outsideSource: Boolean
)

/**
 * Training paces at altitude (DRF4 ch. 6): I +8.75 and T +9 s/km at 2100 m and above, scaled linearly from 0 at 750 m;
 * E, L, M and R unchanged; only the given keys are returned. Mirrors daniels-adjust.ts#altitudeTrainingPaceAdjust.
 */
fun altitudeTrainingPaceAdjust(paces: AltitudePaces, altitudeM: Double): AltitudeTrainingPaces {
    require(altitudeM.isFinite()) { "Altitude must be a number of metres." }
    for ((k, v) in listOf("E" to paces.e, "L" to paces.l, "M" to paces.m, "T" to paces.t, "I" to paces.i, "R" to paces.r)) {
        require(v == null || (v.isFinite() && v > 0)) { "$k pace must be a positive number of s/km." }
    }
    val raw = (altitudeM - ALTITUDE_THRESHOLD_M) / (ALTITUDE_TRAINING_REFERENCE_M - ALTITUDE_THRESHOLD_M)
    val scale = minOf(1.0, maxOf(0.0, raw))
    val added = AltitudeAddedPace(i = ALTITUDE_I_PACE_SEC_PER_KM * scale, t = ALTITUDE_T_PACE_SEC_PER_KM * scale)
    val out = paces.copy(i = paces.i?.plus(added.i), t = paces.t?.plus(added.t))
    return AltitudeTrainingPaces(altitudeM, scale, out, added, altitudeM > ALTITUDE_TABLE_MAX_M)
}

/** Race distance assumed when normalising a VDOT without one (engineering default). */
const val NORMALIZE_DEFAULT_DISTANCE_M = 10_000.0

/** Mirrors daniels-adjust.ts#VdotConditions. */
@Serializable
data class VdotConditions(
    val altitudeM: Double? = null,
    val tempC: Double? = null,
    val dewPointC: Double? = null,
    val distanceM: Double? = null
)

/** Mirrors daniels-adjust.ts#VdotConditionAdjustment `kind`. */
@Serializable
enum class VdotConditionKind {
    @SerialName("altitude")
    ALTITUDE,

    @SerialName("heat")
    HEAT
}

/** Mirrors daniels-adjust.ts#VdotConditionAdjustment. [note] is part of the contract. */
@Serializable
data class VdotConditionAdjustment(
    val kind: VdotConditionKind,
    val applied: Boolean,
    val addedSec: Double,
    val outsideSource: Boolean,
    val extrapolated: Boolean,
    val note: String
)

/** Mirrors daniels-adjust.ts#NormalizedVdot. */
@Serializable
data class NormalizedVdot(val raw: Double, val normalized: Double, val adjustments: List<VdotConditionAdjustment>)

private const val FIXED_POINT_STEPS = 50
private const val FIXED_POINT_EPS = 1e-9

private fun altitudeAdjustment(raceSec: Double, altitudeM: Double, distanceM: Double): Pair<Double, VdotConditionAdjustment> {
    // Table 6.1 is indexed by the sea-level time; invert by fixed point.
    var guess = raceSec
    var adj = altitudeRaceAdjustmentSec(guess, altitudeM, distanceM)
    var steps = 0
    while (steps < FIXED_POINT_STEPS) {
        val next = raceSec - adj.addedSec
        if (abs(next - guess) < FIXED_POINT_EPS) break
        guess = next
        adj = altitudeRaceAdjustmentSec(guess, altitudeM, distanceM)
        steps++
    }
    val applied = adj.addedSec > 0
    val note = if (applied) {
        "Altitude ${jsString(altitudeM)} m added ${toFixedString(adj.addedSec, 1)} s (Daniels Table 6.1)."
    } else {
        "No altitude cost at ${jsString(altitudeM)} m for this race."
    }
    return (raceSec - adj.addedSec) to
        VdotConditionAdjustment(VdotConditionKind.ALTITUDE, applied, adj.addedSec, adj.outsideSource, adj.extrapolated, note)
}

private fun heatAdjustment(seaLevelSec: Double, tempC: Double, dewPointC: Double?): Pair<Double, VdotConditionAdjustment> {
    if (dewPointC == null) {
        val note = "Heat needs both temperature and dew point; not applied."
        return seaLevelSec to VdotConditionAdjustment(VdotConditionKind.HEAT, false, 0.0, false, false, note)
    }
    val heat = heatAdjustmentPct(tempC, dewPointC)
    val pct = heat.pct
    if (heat.notRecommended || pct == null) {
        val note = "Temperature + dew point ${jsString(heat.sumF)} °F is beyond the heat table; not applied."
        return seaLevelSec to VdotConditionAdjustment(VdotConditionKind.HEAT, false, 0.0, true, false, note)
    }
    val neutralSec = seaLevelSec / (1 + pct / 100)
    val note = if (pct > 0) {
        "Heat (${jsString(heat.sumF)} °F temperature + dew point) added ${jsString(pct)}%."
    } else {
        "No heat cost at ${jsString(heat.sumF)} °F temperature + dew point."
    }
    return neutralSec to VdotConditionAdjustment(VdotConditionKind.HEAT, pct > 0, seaLevelSec - neutralSec, false, false, note)
}

/**
 * A VDOT normalised to sea level and neutral weather next to the raw value: the race time is predicted from [raw] and
 * the distance, altitude (Table 6.1) and heat (temperature + dew point model) remove their added seconds, and the
 * VDOT of the faster time is `normalized`. Mirrors daniels-adjust.ts#normalizeVdotForConditions.
 */
fun normalizeVdotForConditions(raw: Double, conditions: VdotConditions = VdotConditions()): NormalizedVdot {
    require(raw.isFinite() && raw > 0) { "VDOT must be a positive number." }
    val distanceM = conditions.distanceM ?: NORMALIZE_DEFAULT_DISTANCE_M
    require(distanceM.isFinite() && distanceM > 0) { "Race distance must be a positive number of metres." }
    val raceSec = predictRaceTimeSec(raw, distanceM)
    val adjustments = mutableListOf<VdotConditionAdjustment>()
    var seaLevelSec = raceSec
    conditions.altitudeM?.let { altitude ->
        val (sec, adj) = altitudeAdjustment(raceSec, altitude, distanceM)
        seaLevelSec = sec
        adjustments += adj
    }
    conditions.tempC?.let { temp ->
        val (sec, adj) = heatAdjustment(seaLevelSec, temp, conditions.dewPointC)
        seaLevelSec = sec
        adjustments += adj
    }
    val changed = adjustments.any { it.applied }
    return NormalizedVdot(raw, if (changed) vdotFromEffort(distanceM, seaLevelSec) else raw, adjustments)
}
