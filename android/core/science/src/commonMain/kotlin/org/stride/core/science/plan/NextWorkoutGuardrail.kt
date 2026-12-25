package org.stride.core.science.plan

import org.stride.core.science.coach.QUALITY_TYPES
import org.stride.core.science.coach.carryPaceAnchors
import org.stride.core.science.coach.isHardOrLong
import org.stride.core.science.coach.makeSession
import org.stride.core.science.coach.thresholdFromSession
import org.stride.core.science.model.GuardrailViolation
import org.stride.core.science.model.HeatAdjustment
import org.stride.core.science.model.Readiness
import org.stride.core.science.model.WorkoutSuggestion
import org.stride.core.science.model.WorkoutType
import org.stride.core.science.util.jsString
import org.stride.core.science.wellness.isLowReadiness

/* Next-workout readiness guardrail (RACE-023/024). Mirrors packages/core/src/coach/guardrail.ts; messages are contract text. */

/** Wire name of a workout type as the TS messages print it ("interval", "cross_training"). */
private val WorkoutType.wire: String get() = name.lowercase()

/**
 * With LOW readiness (e.g. an elevated resting HR) no hard (quality) session and no long run is allowed.
 * Returns the violations (empty = allowed). Mirrors guardrail.ts#validateNextWorkout.
 */
fun validateNextWorkout(suggestion: WorkoutSuggestion, readiness: Readiness?): List<GuardrailViolation> {
    if (!isLowReadiness(readiness)) return emptyList()
    if (suggestion.type !in QUALITY_TYPES && suggestion.type != WorkoutType.LONG) return emptyList()
    return listOf(
        GuardrailViolation(
            rule = "readiness-low-no-hard",
            message = "Readiness is low (${readiness?.score}/100), so no ${suggestion.type.wire} session is allowed today.",
            severity = "error"
        )
    )
}

/**
 * Enforces [validateNextWorkout]: a disallowed suggestion becomes an easy 40-minute run at the athlete's own
 * threshold (recovered from the session, which keeps its pace anchors); an allowed one is returned unchanged.
 * Mirrors guardrail.ts#enforceNextWorkoutReadiness.
 */
fun enforceNextWorkoutReadiness(suggestion: WorkoutSuggestion, readiness: Readiness?): WorkoutSuggestion {
    if (validateNextWorkout(suggestion, readiness).isEmpty()) return suggestion
    val easy = makeSession(
        WorkoutType.EASY,
        40.0,
        thresholdFromSession(suggestion),
        date = suggestion.date,
        rationale = "Your readiness is low (${readiness?.score}/100), so today's ${suggestion.type.wire} session " +
            "was swapped for an easy run.",
        vdot = suggestion.vdot
    )
    return carryPaceAnchors(suggestion, easy)
}

/**
 * When it is too hot for hard running, no quality session, no long run and no pace target is allowed. Returns the
 * violations (empty = allowed); `applyHeatToWorkout` always yields an allowed session. Mirrors
 * guardrail.ts#validateNextWorkoutHeat.
 */
fun validateNextWorkoutHeat(suggestion: WorkoutSuggestion, heat: HeatAdjustment?): List<GuardrailViolation> {
    if (heat == null || !heat.notRecommended) return emptyList()
    val conditions = "Temperature + dew point is ${jsString(heat.sumF)}°F"
    return buildList {
        if (isHardOrLong(suggestion.type)) {
            add(
                GuardrailViolation(
                    rule = "heat-not-recommended-no-hard",
                    message = "$conditions, so no ${suggestion.type.wire} session is allowed today.",
                    severity = "error"
                )
            )
        }
        if (suggestion.targetPaceSecPerKm != null) {
            add(
                GuardrailViolation(
                    rule = "heat-not-recommended-no-pace",
                    message = "$conditions, so the session must be run by effort, not to a pace target.",
                    severity = "error"
                )
            )
        }
    }
}
