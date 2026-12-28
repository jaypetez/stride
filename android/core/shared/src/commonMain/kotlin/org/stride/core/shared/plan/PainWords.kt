package org.stride.core.shared.plan

import org.stride.core.science.model.PlanDay
import org.stride.core.science.model.PlanHoldCause
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.model.WorkoutType
import org.stride.core.science.plan.EXTRA_LONG_RUNS_PAUSED
import org.stride.core.science.plan.EXTRA_LONG_RUN_LOW_WEEKS
import org.stride.core.science.plan.EXTRA_LONG_RUN_MISSED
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

/** The two dates that outlive a deleted answer (#1219), `TrainingPlan.longRunsNotUntil` and `AdaptationLog.easedUntil`. */
private const val WAIT_DATE = """"(?:longRunsNotUntil|easedUntil)"\s*:\s*"[^"]*"?"""
private val LONG_RUN_WAIT = Regex("""$WAIT_DATE\s*,\s*|,?\s*$WAIT_DATE""")

/** The raw text of a stored plan for a file the runner saves: no pain or illness wording or date, and holds without their cause. */
fun String.withoutPain(): String =
    withoutPainWords().withoutIllnessWords().withoutLongRunCause().replace(HOLD_CAUSE, "").replace(LONG_RUN_WAIT, "")

/** Said wherever a plan leaves the app, whatever took the longer long runs (#1219) out: the reason may be a health answer. */
const val LONG_RUNS_FOR_NOW = "Your long runs keep to the normal limits for now."

/** This text with one and the same reason for every long run that went back to the normal limits. Safe on stored JSON too. */
fun String.withoutLongRunCause(): String =
    listOf(EXTRA_LONG_RUNS_PAUSED, EXTRA_LONG_RUN_LOW_WEEKS, EXTRA_LONG_RUN_MISSED).fold(this) { t, why ->
        t.replace(why, LONG_RUNS_FOR_NOW)
    }

/** [String.withoutLongRunCause] for a plan's days and its last note. */
fun TrainingPlan.withoutLongRunCause(): TrainingPlan = copy(
    weeks = weeks.map { w ->
        w.copy(days = w.days.map { d -> d.copy(sessions = d.sessions.map { it.copy(rationale = it.rationale.withoutLongRunCause()) }) })
    },
    replanReason = replanReason?.withoutLongRunCause()
)

/** This log without why the longer long runs went, and without the last day an illness or pain held. */
fun AdaptationLog.withoutLongRunCause(): AdaptationLog = reworded { it.withoutLongRunCause() }.copy(easedUntil = null)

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
fun AdaptationLog.withoutPainWords(): AdaptationLog = reworded { it.withoutPainWords() }

private fun AdaptationLog.reworded(text: (String) -> String): AdaptationLog {
    fun AppliedAdaptation.reworded() =
        copy(reasons = reasons.map(text), changes = changes.map { it.copy(reason = text(it.reason)) })
    return copy(lastChange = lastChange?.reworded(), pending = pending.map(text), history = history.map { it.reworded() })
}
