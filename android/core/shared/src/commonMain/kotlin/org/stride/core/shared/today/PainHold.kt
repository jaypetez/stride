package org.stride.core.shared.today

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import org.stride.core.science.coach.RedFlagInput
import org.stride.core.science.coach.detectRedFlags
import org.stride.core.science.coach.makeSession
import org.stride.core.science.coach.shouldHalt
import org.stride.core.science.coach.thresholdFromSession
import org.stride.core.science.model.PlanHold
import org.stride.core.science.model.PlanHoldKind
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.model.WorkoutSuggestion
import org.stride.core.science.model.WorkoutType
import org.stride.core.science.plan.PainReport
import org.stride.core.science.plan.easyInstead
import org.stride.core.science.plan.hasHardWork
import org.stride.core.science.plan.holdOn
import org.stride.core.science.plan.plainDate

/*
 * A pain answer the runner has not turned into a changed plan yet. The stages are the engine's own (`painHolds`), counted
 * from the day of the answer; nothing here adds a rule, a number or a day to them.
 */

/** The kept pain answer as the app's own card says it. */
@Serializable
data class PainHold(
    val phase: CheckInPhase,
    /** The day it was given. */
    val answeredOn: String,
    /** The last day without running; null when it has none, or no date ends it. */
    val restUntil: String?,
    /** The last day of the stages back; null when only a new answer ends it. */
    val until: String?,
    /** The day to ask again. */
    val recheckOn: String?,
    /** That day has come. Nothing is lifted by it: the stages go on until the runner answers. */
    val recheckDue: Boolean,
    /** The saved plan already has these days eased. */
    val inPlan: Boolean,
    /** The eased plan can be saved. */
    val canApply: Boolean,
    /** The answer asks for a doctor or physiotherapist now. */
    val seeSomeone: Boolean = false
)

/** What deleting the saved answers does to today: said before the runner confirms it. */
@Serializable
data class DeletedAnswers(
    val today: AfterDeleting,
    /** The pain answer still keeps strength sessions away. */
    val strengthReturns: Boolean
)

@Serializable
enum class AfterDeleting {
    /** Nothing in force, or the saved plan has the easier days itself. */
    @SerialName("same_runs")
    SAME_RUNS,

    /** Nothing in force, but the easier days after a race were counted with the answers, and are counted again. */
    @SerialName("recovery_changes")
    RECOVERY_CHANGES,

    /** The saved plan again, without the rest or easier days. */
    @SerialName("saved_plan")
    SAVED_PLAN,

    /** The cardiac stop is no answer to delete: only a clinician's clearance ends it. */
    @SerialName("still_stopped")
    STILL_STOPPED,

    /** An answer that cannot be read stays, and asks for a new one. */
    @SerialName("still_unreadable")
    STILL_UNREADABLE
}

/** What a red flag in a pain note is. */
enum class PainRedFlag {
    /** The heart, breathing or fainting: the illness check-in's own stop, which only a clinician's clearance ends. */
    CARDIAC,

    /** Any other: it stops training until the runner answers again. Today that is "severe pain" alone. */
    OTHER
}

/** The words that make "severe pain" a stop by itself; without them the rest of the note is screened as it stands. */
private val SEVERE = Regex("""severe\s+(?=pains?\b)""", RegexOption.IGNORE_CASE)

/** The red flag in this report's note, as the safety layer screens it; null without one. */
fun PainReport.redFlag(): PainRedFlag? = redFlagIn(note.orEmpty())

/** The same for any [text] the runner wrote about themselves. */
fun redFlagIn(text: String): PainRedFlag? {
    fun stops(words: String) = shouldHalt(detectRedFlags(RedFlagInput(text = words)))
    return when {
        !stops(text) -> null
        stops(text.replace(SEVERE, "")) -> PainRedFlag.CARDIAC
        else -> PainRedFlag.OTHER
    }
}

/** Said instead of today's session when the saved pain answer cannot be read. */
const val PAIN_UNREADABLE = "Stride could not read your last answer, so training is paused. Check in again before you train."

/**
 * Why today is held, on a day after the answer: its own advice speaks of "today" and "tomorrow". What it says about
 * seeing someone ([seeSomeone]: the answer asked for that now) goes on being said.
 */
fun PlanHold.painWords(seeSomeone: Boolean): String {
    val rests = kind == PlanHoldKind.REST
    val what = if (rests) {
        "No running until the end of ${plainDate(to)}, because you said something hurts. Then check in again."
    } else {
        "Easy running only until ${plainDate(to)}, while you come back from pain. Stop if it gets worse."
    }
    return when {
        !seeSomeone -> what
        rests -> "$what See a doctor or physiotherapist before you run again."
        else -> "$what Run only when walking does not hurt, and see a doctor or physiotherapist if you have not yet."
    }
}

/**
 * What this stage still takes off a run of [saved] on [date], as a share of it. A day the saved plan already shortened (an
 * earlier answer, time off) is not shortened by that much again, as when the engine writes the stage into the plan.
 */
fun PlanHold.shareLeft(saved: TrainingPlan?, date: String): Double = minOf(1.0, (share ?: 1.0) / (holdOn(saved?.holds, date)?.share ?: 1.0))

/**
 * [s] as easy running at [share] of its length. An easy run that keeps its whole length stays exactly as planned, as in the
 * engine's own holds: building it again would round it a few seconds shorter, and saving the eased plan would give those back.
 * A race cannot be run easy: it loses its targets instead.
 */
internal fun easedByPain(s: WorkoutSuggestion, reason: String, share: Double): WorkoutSuggestion {
    if (s.type == WorkoutType.RACE) return raceInPain(s)
    val changes = share < 1 || hasHardWork(s) || s.type == WorkoutType.LONG
    return if (changes) easyInstead(s, reason, fraction = share) else s
}

/** [s] on a day of this stage: what the plan's own holds do to it. A race loses its targets on any of them. */
internal fun PlanHold.leaves(s: WorkoutSuggestion, left: Double = share ?: 1.0): WorkoutSuggestion = when {
    kind != PlanHoldKind.REST -> easedByPain(s, EASY_FOR_NOW, left)
    s.type == WorkoutType.REST || s.type == WorkoutType.CROSS_TRAINING -> s
    s.type == WorkoutType.RACE -> raceInPain(s)
    else -> makeSession(WorkoutType.REST, 0.0, thresholdFromSession(s), date = s.date, rationale = NO_RUNNING_FOR_NOW)
}
