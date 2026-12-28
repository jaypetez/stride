package org.stride.core.shared.plan

import org.stride.core.science.model.PlanDay
import org.stride.core.science.model.PlanHoldCause
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.model.WorkoutType
import org.stride.core.science.plan.PainArea
import org.stride.core.shared.today.EASY_FOR_NOW
import org.stride.core.shared.today.NO_RUNNING_FOR_NOW

/** What a pain check-in is called where the pain itself has no place: in an export, and once the answer is deleted. */
const val NEUTRAL_CHECK_IN = "Check-in"

/** The note core:science leaves on a plan it eased ("Knee pain check-in"). */
private val PAIN_NOTE = Regex(
    PainArea.entries.joinToString("|", """\b(?:(?:""", """)\s+)?pain check-in\b""") { it.name.lowercase() },
    RegexOption.IGNORE_CASE
)

/** Its reasons for the days it eases: "Rest because of the pain you reported.", "Easy running only while you come back from pain." */
private val PAIN_REST = Regex("""[^".\s][^".]*\bthe pain you reported\b[^".]*\.?""")
private val PAIN_RETURN = Regex("""[^".\s][^".]*\bback from pain\b[^".]*\.?""")

/** This text with every pain wording of the engine made neutral. Safe on stored JSON too: it never touches a quote. */
fun String.withoutPainWords(): String =
    replace(PAIN_NOTE, NEUTRAL_CHECK_IN).replace(PAIN_REST, NO_RUNNING_FOR_NOW).replace(PAIN_RETURN, EASY_FOR_NOW)

private val HOLD_CAUSE = Regex(""",?\s*"cause"\s*:\s*"(?:pain|time_off)"|,?\s*"unnamed"\s*:\s*true""")

/** The raw text of a stored plan for a file the runner saves: no pain or illness wording, and holds without their cause. */
fun String.withoutPain(): String = withoutPainWords().withoutIllnessWords().replace(HOLD_CAUSE, "")

/** Why a raise waits while an illness is reported. The log goes into the export and outlives the answer, so not the reason. */
internal const val WAITS_FOR_NOW = "VDOT waits for now."

/** What earlier versions wrote there. */
private const val WAITS_WHILE_ILL = "VDOT waits until you are well."

/** This text without the one sentence a log ever had about an illness. Safe on stored JSON too. */
fun String.withoutIllnessWords(): String = replace(WAITS_WHILE_ILL, WAITS_FOR_NOW)

/** This log without the mention of an illness that earlier versions left in it. */
fun AdaptationLog.withoutIllnessWords(): AdaptationLog = copy(pending = pending.map { it.withoutIllnessWords() })

/** This plan with the same days and holds, saying what is left of a day eased for pain and not why. */
fun TrainingPlan.withoutPainWords(): TrainingPlan {
    fun PlanDay.neutral(): PlanDay = copy(
        sessions = sessions.map { s ->
            val eased = PAIN_REST.containsMatchIn(s.rationale) || PAIN_RETURN.containsMatchIn(s.rationale)
            if (eased) s.copy(rationale = if (s.type == WorkoutType.REST) NO_RUNNING_FOR_NOW else EASY_FOR_NOW) else s
        }
    )
    return copy(
        weeks = weeks.map { w -> w.copy(days = w.days.map { it.neutral() }) },
        replanReason = replanReason?.withoutPainWords()
    )
}

/**
 * [withoutPainWords] for a stored plan whose pain answer is deleted. The holds are marked too: they keep every day as
 * it was, but neither a screen nor a later re-plan names their cause again.
 */
fun TrainingPlan.withPainForgotten(): TrainingPlan = withoutPainWords().copy(
    holds = holds?.map { if (it.cause == PlanHoldCause.PAIN) it.copy(unnamed = true) else it }
)

/** This log without what a pain check-in was about. */
fun AdaptationLog.withoutPainWords(): AdaptationLog = copy(
    lastChange = lastChange?.withoutPainWords(),
    pending = pending.map { it.withoutPainWords() },
    history = history.map { it.withoutPainWords() }
)

private fun AppliedAdaptation.withoutPainWords(): AppliedAdaptation = copy(
    reasons = reasons.map { it.withoutPainWords() },
    changes = changes.map { it.copy(reason = it.reason.withoutPainWords()) }
)
