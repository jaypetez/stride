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
internal fun IllnessKind.rule(): String? = when (this) {
    IllnessKind.NONE -> null
    IllnessKind.CARDIAC -> stopMessages().first()
    IllnessKind.SYSTEMIC -> "No running while you are ill. Rest until the symptoms are gone, then start with easy running."
    IllnessKind.ABOVE_NECK -> "With a head cold, only easy running, up to $ILLNESS_ABOVE_NECK_MAX_MIN minutes."
}

private fun stopMessages(): List<String> =
    detectRedFlags(RedFlagInput(text = checkInNote(CheckInSymptom.CARDIAC)))
        .filter { it.severity == RedFlagSeverity.STOP }
        .map { it.message } + NO_RETURN_UNTIL_CLEARED

/** Today after a cardiac check-in when no plan's view says so: only the safety message. */
fun stoppedToday(date: String): TodayPlan =
    TodayPlan(date, emptyList(), emptyList(), deferredTitle = null, deferredTo = null, reasons = stopMessages(), halted = true)

/** What an illness check-in leads to without a plan to change. */
fun checkInWithoutPlan(symptom: CheckInSymptom): CheckInOutcome {
    val illness = classifyIllness(checkInNote(symptom))
    return CheckInOutcome(
        symptom = symptom,
        halted = illness == IllnessKind.CARDIAC,
        reasons = if (illness == IllnessKind.CARDIAC) stopMessages() else listOfNotNull(illness.rule()),
        changes = emptyList(),
        today = emptyList()
    )
}
