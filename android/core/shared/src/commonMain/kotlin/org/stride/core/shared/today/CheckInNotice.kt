package org.stride.core.shared.today

import org.stride.core.model.CheckInOutcome
import org.stride.core.model.CheckInSymptom
import org.stride.core.science.coach.IllnessKind
import org.stride.core.science.coach.RedFlagInput
import org.stride.core.science.coach.classifyIllness
import org.stride.core.science.coach.detectRedFlags
import org.stride.core.science.model.RedFlagSeverity
import org.stride.core.science.plan.ILLNESS_ABOVE_NECK_MAX_MIN
import org.stride.core.science.plan.NO_RETURN_UNTIL_CLEARED
import org.stride.core.shared.plan.checkInNote

/** The rule an illness check-in puts on today, in plain words; null when it puts none. With a plan its own reasons say more. */
internal fun IllnessKind.rule(phase: CheckInPhase? = null): String? = when (this) {
    IllnessKind.NONE -> null
    IllnessKind.CARDIAC -> stopMessages().first()
    IllnessKind.SYSTEMIC -> if (phase == CheckInPhase.EASY) EASY_AFTER_FEVER else REST_WHILE_ILL
    IllnessKind.ABOVE_NECK -> "With a head cold, only easy running, up to $ILLNESS_ABOVE_NECK_MAX_MIN minutes."
}

private const val REST_WHILE_ILL =
    "No running while you are ill. Rest until the symptoms are gone, then start with easy running."
private const val EASY_AFTER_FEVER = "Only easy running for now, while you get over your illness."

private fun stopMessages(): List<String> =
    detectRedFlags(RedFlagInput(text = checkInNote(CheckInSymptom.CARDIAC)))
        .filter { it.severity == RedFlagSeverity.STOP }
        .map { it.message } + NO_RETURN_UNTIL_CLEARED

/** Today after a cardiac check-in when no plan's view says so: only the safety message. */
fun stoppedToday(date: String): TodayPlan =
    TodayPlan(date, emptyList(), emptyList(), deferredTitle = null, deferredTo = null, reasons = stopMessages(), halted = true)

/** Today when a saved check-in cannot be read: nothing to run until the runner answers again. */
fun unreadableToday(date: String): TodayPlan = stoppedToday(date).copy(reasons = listOf(CHECK_IN_UNREADABLE))

/** What the illness check-in in force, [symptom] in its [phase], leads to without a plan to change. */
fun checkInWithoutPlan(symptom: CheckInSymptom, phase: CheckInPhase? = null): CheckInOutcome {
    val illness = classifyIllness(checkInNote(symptom))
    return CheckInOutcome(
        symptom = symptom,
        halted = illness == IllnessKind.CARDIAC,
        reasons = if (illness == IllnessKind.CARDIAC) stopMessages() else listOfNotNull(illness.rule(phase)),
        changes = emptyList(),
        today = emptyList()
    )
}
