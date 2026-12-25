package org.stride.core.shared.today

import org.stride.core.science.coach.IllnessKind
import org.stride.core.science.model.WorkoutSuggestion
import org.stride.core.science.model.WorkoutType
import org.stride.core.science.plan.ILLNESS_ABOVE_NECK_MAX_MIN
import org.stride.core.science.plan.easyInstead
import org.stride.core.science.plan.isPlannedQuality

private const val SECONDS_PER_MINUTE = 60

/**
 * True when [next], suggested from the training data alone, keeps to the rules `adaptForIllness` gives the plan for
 * this illness: nothing after a cardiac stop, no running below the neck, and only easy running up to
 * [ILLNESS_ABOVE_NECK_MAX_MIN] min above it. A rest day is fine for any other illness. The one copy both apps use
 * (#1126, #1129).
 *
 * [phase] is where a kept answer's hold stands today (#1134): after a fever's rest days come easy days, as in the plan.
 */
fun IllnessKind.allows(next: WorkoutSuggestion, phase: CheckInPhase? = null): Boolean = when (this) {
    IllnessKind.NONE -> true

    IllnessKind.CARDIAC -> false

    IllnessKind.SYSTEMIC ->
        next.type == WorkoutType.REST ||
            (phase == CheckInPhase.EASY && (next.type == WorkoutType.EASY || next.type == WorkoutType.RECOVERY))

    IllnessKind.ABOVE_NECK -> when (next.type) {
        WorkoutType.REST -> true

        WorkoutType.EASY, WorkoutType.RECOVERY ->
            next.targetDurationSec?.let { it <= ILLNESS_ABOVE_NECK_MAX_MIN * SECONDS_PER_MINUTE } == true

        else -> false
    }
}

/** Why a suggestion was eased. It may reach a home screen, so it names no symptom. Mirrors check-in-hold.ts#EASY_FOR_NOW. */
const val EASY_FOR_NOW = "Easy running only for now."

/**
 * [next] as this illness leaves it in [phase] of its hold: itself where the rule [allows] it, an easy run in its place on
 * a day for easy running, else null (nothing to suggest). Every surface that shows a suggestion uses it, so the card
 * "Easy running only" and the workout beside it agree. Mirrors check-in-hold.ts#suggestionInHold.
 */
fun IllnessKind.suggestionInHold(next: WorkoutSuggestion, phase: CheckInPhase? = null): WorkoutSuggestion? {
    val easyDay = this == IllnessKind.ABOVE_NECK || (this == IllnessKind.SYSTEMIC && phase == CheckInPhase.EASY)
    return when {
        allows(next, phase) && !(easyDay && isPlannedQuality(next)) -> next

        !easyDay -> null

        else -> {
            val maxMin = if (this == IllnessKind.ABOVE_NECK) ILLNESS_ABOVE_NECK_MAX_MIN else Double.POSITIVE_INFINITY
            easyInstead(next, EASY_FOR_NOW, maxMin).takeIf { it.type == WorkoutType.EASY || it.type == WorkoutType.REST }
        }
    }
}
