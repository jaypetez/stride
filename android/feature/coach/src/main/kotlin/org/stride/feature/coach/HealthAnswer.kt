package org.stride.feature.coach

import org.stride.core.science.coach.IllnessKind
import org.stride.core.science.plan.TodayAdaptation

/** Said to the coach instead of why a check-in stopped or changed today. */
internal const val COACH_PAUSED = "Training is paused today. Open Today in Stride to see why."
internal const val COACH_EASED = "Stride made today easier than the plan. Open Today in Stride to see why."

/** What the illness rules say, in every wording they use. */
private val HEALTH_WORDS = Regex(
    """\b(ill|illness|sick|fever|symptoms?|symptom-free|cold|neck|chest|stomach|clinician|medical|pain|heart|dizz\w*|faint\w*)\b""",
    RegexOption.IGNORE_CASE
)

/**
 * Today without the runner's saved health answer (#1134): the coach's facts go to Anthropic, the answer stays on this
 * phone. The sessions stay as Today shows them, so the coach still explains the right day.
 */
internal fun TodayAdaptation.withoutHealthAnswer(): TodayAdaptation = when {
    halted -> copy(reasons = listOf(COACH_PAUSED))
    illness == IllnessKind.NONE -> this
    else -> copy(reasons = reasons.filterNot(HEALTH_WORDS::containsMatchIn) + COACH_EASED)
}
