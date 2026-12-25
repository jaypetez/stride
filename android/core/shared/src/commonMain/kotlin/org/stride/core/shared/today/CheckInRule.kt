package org.stride.core.shared.today

import org.stride.core.science.coach.IllnessKind
import org.stride.core.science.model.WorkoutSuggestion
import org.stride.core.science.model.WorkoutType
import org.stride.core.science.plan.ILLNESS_ABOVE_NECK_MAX_MIN

private const val SECONDS_PER_MINUTE = 60

/**
 * True when [next], suggested from the training data alone, keeps to the rules `adaptForIllness` gives the plan for
 * this illness: nothing after a cardiac stop, no running below the neck, and only easy running up to
 * [ILLNESS_ABOVE_NECK_MAX_MIN] min above it. A rest day is fine for any other illness. The one copy both apps use
 * (#1126, #1129).
 */
fun IllnessKind.allows(next: WorkoutSuggestion): Boolean = when (this) {
    IllnessKind.NONE -> true

    IllnessKind.CARDIAC -> false

    IllnessKind.SYSTEMIC -> next.type == WorkoutType.REST

    IllnessKind.ABOVE_NECK -> when (next.type) {
        WorkoutType.REST -> true

        WorkoutType.EASY, WorkoutType.RECOVERY ->
            next.targetDurationSec?.let { it <= ILLNESS_ABOVE_NECK_MAX_MIN * SECONDS_PER_MINUTE } == true

        else -> false
    }
}
