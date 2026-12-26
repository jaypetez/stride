package org.stride.core.science.plan

import kotlinx.serialization.Serializable
import org.stride.core.science.model.RepeatStep
import org.stride.core.science.model.SimpleStep
import org.stride.core.science.model.StepIntensity
import org.stride.core.science.model.StepKind
import org.stride.core.science.model.Units
import org.stride.core.science.model.WorkoutStep
import org.stride.core.science.model.WorkoutSuggestion
import org.stride.core.science.util.jsRound
import org.stride.core.science.util.jsString
import org.stride.core.science.util.toFixed
import org.stride.core.science.util.truthy

/*
 * Structured workout steps (PLAN-010): flattening, totals, Daniels notation and Daniels points.
 * Mirrors packages/core/src/coach/steps.ts.
 */

private const val METERS_PER_MILE = 1609.344

/** Every step intensity, in a fixed order (the keys of `byIntensity`). Mirrors steps.ts#STEP_INTENSITIES. */
val STEP_INTENSITIES: List<StepIntensity> = StepIntensity.entries

/**
 * Daniels points per minute per step intensity (DRF4 Figure 4.5: E 0.2, M 0.4, T 0.6, I 1.0, R 1.5; jog scored as E;
 * walk and rest 0). Mirrors steps.ts#STEP_POINTS_PER_MIN.
 */
val STEP_POINTS_PER_MIN: Map<StepIntensity, Double> = mapOf(
    StepIntensity.E to 0.2,
    StepIntensity.M to 0.4,
    StepIntensity.T to 0.6,
    StepIntensity.I to 1.0,
    StepIntensity.R to 1.5,
    StepIntensity.JOG to 0.2,
    StepIntensity.WALK to 0.0,
    StepIntensity.REST to 0.0
)

/** Expands repeat blocks into their leaf steps, in order. Mirrors steps.ts#flattenSteps. */
fun flattenSteps(steps: List<WorkoutStep>): List<SimpleStep> = steps.flatMap { step ->
    when (step) {
        is RepeatStep -> List(step.repeat) { step.steps }.flatten()
        is SimpleStep -> listOf(step)
    }
}

/** Distance and time of one leaf step, whole metres/seconds. Mirrors steps.ts#StepAmount. */
@Serializable
data class StepAmount(val distanceM: Double, val durationSec: Double)

/**
 * One leaf step's distance and time: a given value as-is (rounded), the missing one from the pace-band midpoint, else 0.
 * Mirrors steps.ts#stepAmount.
 */
fun stepAmount(step: SimpleStep): StepAmount {
    val mid = step.paceRange?.let { (it.fastSecPerKm + it.slowSecPerKm) / 2 }?.takeIf { it.truthy() }
    val distanceM = step.distanceM ?: if (step.durationSec != null && mid != null) (step.durationSec * 1000) / mid else 0.0
    val durationSec = step.durationSec ?: if (step.distanceM != null && mid != null) (step.distanceM * mid) / 1000 else 0.0
    return StepAmount(jsRound(distanceM), jsRound(durationSec))
}

/** Session totals, overall and per intensity (every intensity present). Mirrors steps.ts#SessionTotals. */
@Serializable
data class SessionTotals(val distanceM: Double, val durationSec: Double, val byIntensity: Map<StepIntensity, StepAmount>)

/** Sums a session's steps (see [stepAmount]). Mirrors steps.ts#sessionTotals. */
fun sessionTotals(steps: List<WorkoutStep>): SessionTotals {
    val dist = STEP_INTENSITIES.associateWith { 0.0 }.toMutableMap()
    val dur = STEP_INTENSITIES.associateWith { 0.0 }.toMutableMap()
    var distanceM = 0.0
    var durationSec = 0.0
    for (step in flattenSteps(steps)) {
        val a = stepAmount(step)
        dist[step.intensity] = dist.getValue(step.intensity) + a.distanceM
        dur[step.intensity] = dur.getValue(step.intensity) + a.durationSec
        distanceM += a.distanceM
        durationSec += a.durationSec
    }
    return SessionTotals(distanceM, durationSec, STEP_INTENSITIES.associateWith { StepAmount(dist.getValue(it), dur.getValue(it)) })
}

/** Daniels points: per-intensity minutes x [STEP_POINTS_PER_MIN], 1 dp. Mirrors steps.ts#danielsPoints. */
fun danielsPoints(steps: List<WorkoutStep>): Double {
    val byIntensity = sessionTotals(steps).byIntensity
    var points = 0.0
    for (i in STEP_INTENSITIES) points += (byIntensity.getValue(i).durationSec / 60) * STEP_POINTS_PER_MIN.getValue(i)
    return toFixed(points, 1)
}

private fun StepIntensity.label(): String = when (this) {
    StepIntensity.JOG -> "jg"
    StepIntensity.WALK -> "walk"
    StepIntensity.REST -> "rest"
    else -> name
}

/** A number with at most 2 decimals and no trailing zeros. */
private fun trim(n: Double): String = jsString(toFixed(n, 2))

private fun formatDistance(m: Double, units: Units): String = if (units == Units.IMPERIAL) {
    // Stored distances are whole metres: a mile is 1609 m (#1166).
    if (jsRound(m) >= jsRound(METERS_PER_MILE)) "${trim(m / METERS_PER_MILE)} mi" else "${jsString(jsRound(m))} m"
} else {
    if (m >= 1000) "${trim(m / 1000)} km" else "${jsString(jsRound(m))} m"
}

private fun formatDuration(sec: Double): String {
    val s = jsRound(sec).toLong()
    if (s < 60) return "$s s"
    val min = s.floorDiv(60L)
    val rem = s.mod(60L)
    return if (rem == 0L) "$min min" else "$min:${rem.toString().padStart(2, '0')} min"
}

private fun describeLeaf(step: SimpleStep, units: Units): String {
    val amount = step.distanceM?.let { formatDistance(it, units) } ?: formatDuration(step.durationSec ?: 0.0)
    return "$amount ${step.intensity.label()}"
}

private data class Part(val text: String, val recovery: Boolean)

/** A recovery part attaches with " w/", anything else with " + ". */
private fun joinParts(parts: List<Part>): String = parts.mapIndexed { i, p ->
    when {
        i == 0 -> p.text
        p.recovery -> " w/${p.text}"
        else -> " + ${p.text}"
    }
}.joinToString("")

/**
 * Daniels notation for a session, e.g. "2 km E + 5 × 1 km I w/3 min jg + 2 km E". A repeat is "N × inner", the inner
 * parenthesised unless it is one step, optionally followed by its recovery. Mirrors steps.ts#describeSteps.
 */
fun describeSteps(steps: List<WorkoutStep>, units: Units = Units.METRIC): String = joinParts(
    steps.map { step ->
        when (step) {
            is SimpleStep -> Part(describeLeaf(step, units), step.kind == StepKind.RECOVERY)

            is RepeatStep -> {
                val inner = step.steps.map { Part(describeLeaf(it, units), it.kind == StepKind.RECOVERY) }
                val simple = inner.size == 1 || (inner.size == 2 && inner[1].recovery)
                val body = joinParts(inner)
                Part("${step.repeat} × ${if (simple) body else "($body)"}", recovery = false)
            }
        }
    }
)

/** Attaches [steps] and sets the distance/duration targets to their [sessionTotals]. Mirrors steps.ts#withSteps. */
fun withSteps(session: WorkoutSuggestion, steps: List<WorkoutStep>): WorkoutSuggestion {
    val totals = sessionTotals(steps)
    return session.copy(steps = steps.toList(), targetDistanceM = totals.distanceM, targetDurationSec = totals.durationSec)
}
