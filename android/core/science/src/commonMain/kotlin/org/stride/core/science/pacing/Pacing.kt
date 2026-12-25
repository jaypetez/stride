package org.stride.core.science.pacing

import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.min
import kotlinx.serialization.Serializable
import org.stride.core.science.heat.heatAdjustmentPct
import org.stride.core.science.heat.heatConditionsError
import org.stride.core.science.model.HeatAdjustment
import org.stride.core.science.util.gradeAdjustFactor
import org.stride.core.science.util.jsRound
import org.stride.core.science.util.toFixed

/*
 * Race-day pacing (RACE-015): a target time as per-km and per-mile splits, even or negative, adjusted for hills
 * (Minetti cost per 100 m step) and heat (which only ever slows the target). The time density along the course is
 * pace factor x grade cost, scaled to the target; whole seconds come from rounding the CUMULATIVE time, so both split
 * tables sum to the target exactly. Mirrors packages/core/src/science/pacing.ts (see it for the method).
 */

/** How the effort is spread. [wire] is the TS string. */
enum class PacingStrategy(val wire: String) {
    EVEN("even"),
    NEGATIVE("negative")
}

/** Negative split: the start's pace factor minus the finish's (3%: +1.5% .. -1.5%). */
const val NEGATIVE_SPLIT_SPREAD = 0.03

/** Course grades are measured over steps of this many metres (smooths GPS noise). */
const val PACING_GRADE_STEP_M = 100.0

/** Grades beyond +/-15% are clamped; keeps the Minetti factor monotonic. */
const val PACING_MAX_GRADE = 0.15
const val PACING_MIN_DISTANCE_M = 800.0
const val PACING_MAX_DISTANCE_M = 100_000.0
const val PACING_MIN_PACE_SEC_PER_KM = 120.0
const val PACING_MAX_PACE_SEC_PER_KM = 1200.0
const val PACING_MIN_ELEVATION_M = -500.0
const val PACING_MAX_ELEVATION_M = 9000.0

/** Most profile points accepted (a 1 Hz marathon GPX is ~15k points). */
const val PACING_MAX_PROFILE_POINTS = 50_000
private const val KM_M = 1000.0
private const val MILE_M = 1609.344
private const val EDGE_M = 1e-6

/** A point on the course: distance from the start and elevation, m. */
@Serializable
data class ElevationPoint(val distanceM: Double, val elevationM: Double)

/** Mirrors pacing.ts#PacingInput. [strategy] is a [PacingStrategy.wire] (null: even). */
@Serializable
data class PacingInput(
    val distanceM: Double,
    /** Target finish time before any heat adjustment, s. */
    val targetSec: Double,
    val strategy: String? = null,
    /** Course profile; its span is stretched to [distanceM]. */
    val profile: List<ElevationPoint>? = null,
    /** Race-day temperature and dew point, °C (both or neither). */
    val tempC: Double? = null,
    val dewPointC: Double? = null
)

/** One split; the times are whole seconds and sum to the plan's target. Mirrors pacing.ts#PacingSplit. */
@Serializable
data class PacingSplit(
    val index: Int,
    val startM: Double,
    val endM: Double,
    /** The last split may be partial. */
    val distanceM: Double,
    val timeSec: Double,
    val cumulativeSec: Double,
    val paceSecPerKm: Double,
    val paceSecPerMile: Double,
    val gradePct: Double,
    val gainM: Double,
    val lossM: Double
)

/** Mirrors pacing.ts#PacingPlan. */
@Serializable
data class PacingPlan(
    val distanceM: Double,
    val strategy: String,
    /** The requested target, s. */
    val baseTargetSec: Double,
    /** What the splits sum to: the target after the heat adjustment. */
    val targetSec: Double,
    val avgPaceSecPerKm: Double,
    val avgPaceSecPerMile: Double,
    val heat: HeatAdjustment? = null,
    /** Too hot to race hard: no splits, run by effort. */
    val notRecommended: Boolean,
    val hasProfile: Boolean,
    val totalGainM: Double,
    val totalLossM: Double,
    val firstHalfSec: Double,
    val secondHalfSec: Double,
    val km: List<PacingSplit>,
    val mile: List<PacingSplit>
)

private fun r1(x: Double) = toFixed(x, 1)

/** Why [input] can't be paced, or null when it can; the message is shown as is. Mirrors pacing.ts#pacingInputError. */
@Suppress("CyclomaticComplexMethod") // one branch per TS check, in its order
fun pacingInputError(input: PacingInput): String? {
    val pace = input.targetSec / (input.distanceM / KM_M)
    val temp = input.tempC
    val dew = input.dewPointC
    return when {
        !input.distanceM.isFinite() || input.distanceM !in PACING_MIN_DISTANCE_M..PACING_MAX_DISTANCE_M ->
            "Race distance must be between 800 m and 100 km."

        !input.targetSec.isFinite() || input.targetSec <= 0 -> "Target time must be a positive number of seconds."

        pace < PACING_MIN_PACE_SEC_PER_KM || pace > PACING_MAX_PACE_SEC_PER_KM -> "Target time gives a pace outside 2:00-20:00 per km."

        input.strategy != null && PacingStrategy.entries.none { it.wire == input.strategy } ->
            "Strategy must be one of: ${PacingStrategy.entries.joinToString(", ") { it.wire }}."

        (temp == null) != (dew == null) -> "Temperature and dew point must be given together."

        else -> (if (temp != null && dew != null) heatConditionsError(temp, dew) else null) ?: input.profile?.let(::profileError)
    }
}

/** Why a course profile is unusable, or null. Mirrors pacing.ts#profileError. */
fun profileError(profile: List<ElevationPoint>): String? {
    if (profile.size < 2) return "A course profile needs at least 2 points."
    if (profile.size > PACING_MAX_PROFILE_POINTS) return "A course profile can have at most $PACING_MAX_PROFILE_POINTS points."
    for (i in profile.indices) {
        val p = profile[i]
        val problem = when {
            !p.distanceM.isFinite() || p.distanceM < 0 -> "Course profile distances must be non-negative numbers."

            !p.elevationM.isFinite() || p.elevationM !in PACING_MIN_ELEVATION_M..PACING_MAX_ELEVATION_M ->
                "Course profile elevations must be between -500 and 9000 m."

            i > 0 && p.distanceM < profile[i - 1].distanceM -> "Course profile distances must not decrease."

            else -> null
        }
        if (problem != null) return problem
    }
    return if (profile.last().distanceM - profile.first().distanceM <= 0) "A course profile must cover some distance." else null
}

/** Elevation at race distance x on the profile stretched to [raceM]. Ask for ascending x: the cursor only moves on. */
private class ElevationCursor(private val profile: List<ElevationPoint>, private val raceM: Double) {
    private val first = profile.first().distanceM
    private val span = profile.last().distanceM - first
    private var j = 0

    fun at(x: Double): Double {
        val d = first + (x / raceM) * span
        while (j < profile.size - 2 && profile[j + 1].distanceM < d) j++
        val a = profile[j]
        val b = profile[j + 1]
        val run = b.distanceM - a.distanceM
        if (run <= 0) return b.elevationM
        val t = ((d - a.distanceM) / run).coerceIn(0.0, 1.0)
        return a.elevationM + t * (b.elevationM - a.elevationM)
    }
}

/** Sorted, de-duplicated cut points in [0, end]. */
private fun cutPoints(end: Double): List<Double> {
    val set = hashSetOf(0.0, end, end / 2)
    for (step in listOf(PACING_GRADE_STEP_M, KM_M, MILE_M)) {
        var k = 1
        while (k * step < end) {
            set.add(toFixed(k * step, 6))
            k++
        }
    }
    return set.sorted()
}

private class Piece(val endM: Double, val weight: Double, val elevStart: Double, val elevEnd: Double) {
    var timeSec = 0.0
    val rise get() = elevEnd - elevStart
}

private fun splitsOf(pieces: List<Piece>, unitM: Double, distanceM: Double, targetSec: Double): List<PacingSplit> {
    val out = mutableListOf<PacingSplit>()
    var cum = 0.0
    var prevCumSec = 0.0
    var i = 0
    var index = 1
    while ((index - 1) * unitM < distanceM - EDGE_M) {
        val startM = (index - 1) * unitM
        val endM = min(index * unitM, distanceM)
        val startCum = cum
        val elevStart = pieces[i].elevStart
        var elevEnd = elevStart
        var gain = 0.0
        var loss = 0.0
        while (i < pieces.size && pieces[i].endM <= endM + EDGE_M) {
            val p = pieces[i]
            cum += p.timeSec
            elevEnd = p.elevEnd
            if (p.rise > 0) gain += p.rise else loss -= p.rise
            i++
        }
        // Round the cumulative time, not each split, so the table sums exactly.
        val cumulativeSec = if (endM >= distanceM - EDGE_M) targetSec else jsRound(cum)
        val len = endM - startM
        val exact = cum - startCum
        out += PacingSplit(
            index = index,
            startM = toFixed(startM, 3),
            endM = toFixed(endM, 3),
            distanceM = toFixed(len, 3),
            timeSec = cumulativeSec - prevCumSec,
            cumulativeSec = cumulativeSec,
            paceSecPerKm = jsRound((exact / len) * KM_M),
            paceSecPerMile = jsRound((exact / len) * MILE_M),
            gradePct = r1(((elevEnd - elevStart) / len) * 100),
            gainM = r1(gain),
            lossM = r1(loss)
        )
        prevCumSec = cumulativeSec
        index++
    }
    return out
}

/** The Minetti cost of each fixed [PACING_GRADE_STEP_M] step, so a mile cut inside a step doesn't change the grade. */
private fun stepCosts(profile: List<ElevationPoint>, distanceM: Double, stepCount: Int): List<Double> {
    val cursor = ElevationCursor(profile, distanceM)
    var prev = cursor.at(0.0)
    return List(stepCount) { s ->
        val a = s * PACING_GRADE_STEP_M
        val b = min((s + 1) * PACING_GRADE_STEP_M, distanceM)
        val next = cursor.at(b)
        val grade = ((next - prev) / (b - a)).coerceIn(-PACING_MAX_GRADE, PACING_MAX_GRADE)
        prev = next
        gradeAdjustFactor(grade)
    }
}

/** Per-km and per-mile target splits. Throws [IllegalArgumentException] with [pacingInputError]'s message. Mirrors pacing.ts#pacingPlan. */
fun pacingPlan(input: PacingInput): PacingPlan {
    pacingInputError(input)?.let { throw IllegalArgumentException(it) }
    val distanceM = input.distanceM
    val profile = input.profile
    val strategy = input.strategy ?: PacingStrategy.EVEN.wire
    val heat = if (input.tempC != null && input.dewPointC != null) heatAdjustmentPct(input.tempC, input.dewPointC) else null
    val targetSec = jsRound(input.targetSec * (1 + (heat?.pct ?: 0.0) / 100))
    val empty = PacingPlan(
        distanceM = distanceM,
        strategy = strategy,
        baseTargetSec = input.targetSec,
        targetSec = targetSec,
        avgPaceSecPerKm = jsRound((targetSec / distanceM) * KM_M),
        avgPaceSecPerMile = jsRound((targetSec / distanceM) * MILE_M),
        heat = heat,
        notRecommended = heat?.notRecommended ?: false,
        hasProfile = profile != null,
        totalGainM = 0.0,
        totalLossM = 0.0,
        firstHalfSec = 0.0,
        secondHalfSec = 0.0,
        km = emptyList(),
        mile = emptyList()
    )
    if (empty.notRecommended) return empty

    val cursor = profile?.let { ElevationCursor(it, distanceM) }
    val stepCount = ceil(distanceM / PACING_GRADE_STEP_M - 1e-9).toInt()
    val costs = profile?.let { stepCosts(it, distanceM, stepCount) }
    val cuts = cutPoints(distanceM)
    var prevElev = cursor?.at(0.0) ?: 0.0
    val pieces = cuts.zipWithNext { a, b ->
        val mid = (a + b) / 2
        val step = min(stepCount - 1, floor(a / PACING_GRADE_STEP_M + 1e-9).toInt())
        val pace = if (strategy == PacingStrategy.NEGATIVE.wire) 1 + NEGATIVE_SPLIT_SPREAD * (0.5 - mid / distanceM) else 1.0
        val elevEnd = cursor?.at(b) ?: 0.0
        Piece(b, (b - a) * pace * (costs?.get(step) ?: 1.0), prevElev, elevEnd).also { prevElev = elevEnd }
    }
    val totalWeight = pieces.sumOf { it.weight }
    pieces.forEach { it.timeSec = (it.weight / totalWeight) * targetSec }
    val firstHalfSec = jsRound(pieces.filter { it.endM <= distanceM / 2 + EDGE_M }.sumOf { it.timeSec })
    return empty.copy(
        totalGainM = r1(pieces.sumOf { maxOf(it.rise, 0.0) }),
        totalLossM = r1(pieces.sumOf { maxOf(-it.rise, 0.0) }),
        firstHalfSec = firstHalfSec,
        secondHalfSec = targetSec - firstHalfSec,
        km = splitsOf(pieces, KM_M, distanceM, targetSec),
        mile = splitsOf(pieces, MILE_M, distanceM, targetSec)
    )
}

/**
 * A profile resampled every [stepM] metres of its own distance (plus its end), elevations to 2 dp: what pacing reads,
 * small enough to store. Throws [IllegalArgumentException] with [profileError]'s message. Mirrors pacing.ts#resampleProfile.
 */
fun resampleProfile(profile: List<ElevationPoint>, stepM: Double = PACING_GRADE_STEP_M): List<ElevationPoint> {
    profileError(profile)?.let { throw IllegalArgumentException(it) }
    require(stepM > 0) { "The step must be positive." }
    val span = profile.last().distanceM - profile.first().distanceM
    val cursor = ElevationCursor(profile, span)
    val out = mutableListOf<ElevationPoint>()
    var x = 0.0
    while (x < span - EDGE_M) {
        out += ElevationPoint(toFixed(x, 2), toFixed(cursor.at(x), 2))
        x += stepM
    }
    out += ElevationPoint(toFixed(span, 2), toFixed(cursor.at(span), 2))
    return out
}
