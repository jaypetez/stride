package org.stride.core.shared.today

import org.stride.core.model.CheckInSymptom
import org.stride.core.science.coach.IllnessKind
import org.stride.core.science.coach.classifyIllness
import org.stride.core.science.model.PlanProgress
import org.stride.core.science.model.ReadinessLevel
import org.stride.core.science.plan.HeldDays
import org.stride.core.science.plan.TodayAdaptation
import org.stride.core.shared.plan.AdaptInputs
import org.stride.core.shared.plan.AdaptPlan
import org.stride.core.shared.plan.PlanAdapt
import org.stride.core.shared.plan.checkInNote

/** What the plan's rules read of an illness: the [note] the safety layer screens, and the kept [hold] it stands for. */
class IllnessSpell(val note: String?, val hold: CheckInHold? = null, val unreadable: Boolean = false)

/** The spell the kept check-in stands for, unless [given], a note, is worse. No note lifts a hold. */
fun CheckInHoldState.spell(given: String? = null): IllnessSpell = when {
    unreadable -> IllnessSpell(checkInNote(CheckInSymptom.CARDIAC), unreadable = true)
    hold == null || classifyIllness(given) == IllnessKind.CARDIAC -> IllnessSpell(given)
    else -> IllnessSpell(checkInNote(CheckInSymptom.valueOf(hold.symptom.name)), hold)
}

/** The days the kept check-ins hold that the saved plan does not know of: no rebuild adds running to them. */
fun CheckInHoldState.heldDays(today: String): List<HeldDays> =
    spell().let { PlanAdapt.heldDays(it.note, it.hold, today) } + pain?.unsavedDays.orEmpty()

/**
 * Today's adapted session of the [stored] plan (read-only), as web's `planToday` (`plan-disruption-view.ts`), with the kept
 * check-ins applied last: no later rule can put a hard session back. [ran] is [PlanDone.ran]; [pain], what pain leaves of
 * today, is asked only on a day of low readiness.
 */
inline fun adaptedToday(
    stored: AdaptPlan,
    inputs: AdaptInputs,
    spell: IllnessSpell,
    ran: PlanProgress?,
    today: String,
    nowIso: String,
    pain: () -> CheckInPhase?
): TodayAdaptation {
    val whole = ran?.wholeRaces(stored.plan)
    val view = PlanAdapt.view(stored, inputs, spell.note, today, nowIso, spell.hold)
        .inHold(spell.hold, whole)
        .let { if (spell.unreadable) it.copy(reasons = listOf(CHECK_IN_UNREADABLE)) else it }
    // On a day a pain stage leaves for easy running, low readiness shortens the run further.
    val low = inputs.readiness[view.date]?.level == ReadinessLevel.LOW
    return if (low && pain() == CheckInPhase.EASY) view.easedOnLowReadiness(stored.plan, whole) else view
}
