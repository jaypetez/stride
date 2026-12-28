package org.stride.core.shared.coach

import org.stride.core.science.coach.IllnessKind
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.plan.TodayAdaptation
import org.stride.core.shared.plan.NEUTRAL_CHECK_IN
import org.stride.core.shared.plan.withoutLongRunCause

/** Said to the coach instead of why a check-in stopped or changed today. */
const val COACH_PAUSED = "Training is paused today. Open Today in Stride to see why."
const val COACH_EASED = "Stride made today easier than the plan. Open Today in Stride to see why."

/** What the illness rules say, in every wording they use. */
private val HEALTH_WORDS = Regex(
    """\b(ill|illness|sick|fever|symptoms?|symptom-free|cold|neck|chest|stomach|clinician|medical|pain|heart|dizz\w*|faint\w*)\b""",
    RegexOption.IGNORE_CASE
)

/** What a pain check-in leaves in the plan it eased. */
private val PAIN_WORDS = Regex("""\bpain\b""", RegexOption.IGNORE_CASE)

/** This plan without the note its last revision got from a pain check-in ("Knee pain check-in"), deleted since or not. */
fun TrainingPlan.withoutPainNote(): TrainingPlan {
    val note = replanReason?.withoutLongRunCause() ?: return this
    return copy(replanReason = note.takeUnless { it == NEUTRAL_CHECK_IN || PAIN_WORDS.containsMatchIn(it) })
}

/**
 * Today without the runner's health answers (#1134): the coach's facts go to Anthropic, the answer stays on this
 * phone. The sessions stay as Today shows them, so the coach still explains the right day.
 */
fun TodayAdaptation.withoutHealthAnswer(): TodayAdaptation {
    // The words for a longer long run that went name an illness and pain, whatever it was.
    val said = reasons.map { it.withoutLongRunCause() }
    return when {
        halted -> copy(reasons = listOf(COACH_PAUSED))
        illness == IllnessKind.NONE && said.none(PAIN_WORDS::containsMatchIn) -> copy(reasons = said)
        else -> copy(reasons = said.filterNot(HEALTH_WORDS::containsMatchIn) + COACH_EASED)
    }
}
