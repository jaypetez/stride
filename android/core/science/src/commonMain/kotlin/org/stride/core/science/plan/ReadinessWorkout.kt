package org.stride.core.science.plan

import kotlin.math.floor
import kotlin.math.min
import org.stride.core.science.coach.IllnessKind
import org.stride.core.science.coach.QUALITY_TYPES
import org.stride.core.science.coach.carryPaceAnchors
import org.stride.core.science.coach.makeSession
import org.stride.core.science.coach.thresholdFromSession
import org.stride.core.science.model.WorkoutSuggestion
import org.stride.core.science.model.WorkoutType
import org.stride.core.science.wellness.ReadinessV2
import org.stride.core.science.wellness.ReadinessVerdict
import org.stride.core.science.wellness.restingHrRaised

/**
 * Engineering default: with a raised resting HR the suggested run is a recovery run of at most this many minutes, the
 * shortest run readiness v1 gave for a raised resting HR.
 */
const val READINESS_RECOVERY_MAX_MIN = 30.0

/**
 * Readiness v2 applied to one suggested workout: keep it or ease it, never more. On an `ease` day a hard or long session
 * becomes easy running of at most 40 minutes (and never longer than it was); an easy one is cut to 40 minutes. With a
 * raised resting HR the run is a recovery run of at most [READINESS_RECOVERY_MAX_MIN] minutes. With a
 * fever or a cardiac symptom it becomes rest. Any other verdict returns [suggestion] itself. Mirrors
 * packages/core/src/coach/readiness-workout.ts#easeWorkout.
 */
fun easeWorkout(suggestion: WorkoutSuggestion, readiness: ReadinessV2?, illness: IllnessKind = IllnessKind.NONE): WorkoutSuggestion {
    if (readiness?.verdict != ReadinessVerdict.EASE || suggestion.type == WorkoutType.REST) return suggestion
    val why = listOfNotNull(readiness.headline, readiness.reasons.firstOrNull()).filter { it.isNotEmpty() }.joinToString(" ")
    val threshold = thresholdFromSession(suggestion)
    if (illness == IllnessKind.SYSTEMIC || illness == IllnessKind.CARDIAC) {
        return makeSession(WorkoutType.REST, 0.0, threshold, date = suggestion.date, rationale = why)
    }
    val minutes = (suggestion.targetDurationSec ?: (READINESS_EASY_MAX_MIN * 60)) / 60
    val hard = suggestion.type in QUALITY_TYPES || suggestion.type == WorkoutType.LONG
    val raised = restingHrRaised(readiness.signals)
    val most = if (raised) READINESS_RECOVERY_MAX_MIN else READINESS_EASY_MAX_MIN
    if (!hard && minutes <= most) return suggestion
    val run = if (raised) WorkoutType.RECOVERY else WorkoutType.EASY
    val type = if (hard || suggestion.type == WorkoutType.EASY) run else suggestion.type
    fun build(min: Double) = makeSession(type, min, threshold, date = suggestion.date, rationale = why, vdot = suggestion.vdot)
    val capped = min(minutes, most)
    val eased = build(capped)
    // Easy pace can be quicker than long-run pace: cut the time so the distance never grows.
    val before = suggestion.targetDistanceM ?: 0.0
    val after = eased.targetDistanceM ?: 0.0
    val fits = before <= 0 || after <= before
    return carryPaceAnchors(suggestion, if (fits) eased else build(floor(capped * before / after)))
}
