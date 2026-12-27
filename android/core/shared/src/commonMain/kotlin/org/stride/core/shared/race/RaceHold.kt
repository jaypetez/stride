package org.stride.core.shared.race

import org.stride.core.science.coach.IllnessKind
import org.stride.core.science.model.PlanHold
import org.stride.core.science.model.PlanKind
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.plan.holdOn
import org.stride.core.science.util.DateKeys
import org.stride.core.shared.today.CheckInHold

/** The check-ins' holds seen from the goal race. The days are the check-ins' own; nothing is worked out again here. */
data class RaceHold(
    /** The illness hold, for the notice's words; null when only pain holds the race. */
    val hold: CheckInHold?,
    /** The last held day. */
    val until: String,
    /** Race day is one of the held days, the last included: no target is shown. */
    val coversRace: Boolean,
    /** A pain check-in shortens today further: the notice names no minutes. */
    val painToo: Boolean = false
)

/** The day of the plan's goal race (YYYY-MM-DD); null for a fitness build. */
fun TrainingPlan.raceDate(): String? =
    goal.date?.takeIf { it.isNotEmpty() && kind != PlanKind.BUILD }?.let(DateKeys::toDateKey)

object RaceHolds {
    /**
     * What an active illness [hold] and the [pain] stages (the kept answer's and those saved in the plan) mean on [today]
     * for a race on [raceDate] (YYYY-MM-DD). Any of them that reaches race day covers it, as on Today: a head cold on race
     * morning and an easy day for pain too. A fever that ends before the race is a notice. Null for everything else, once
     * the race is over, and for a heart warning sign, which stops the pages altogether.
     */
    fun of(
        hold: CheckInHold?,
        raceDate: String,
        today: String,
        pain: List<PlanHold> = emptyList(),
        painToo: Boolean = false
    ): RaceHold? {
        if (raceDate < today) return null
        val ill = hold?.until
        val sore = pain.maxOfOrNull { it.to }.takeIf { holdOn(pain, raceDate) != null }
        val covering = listOfNotNull(ill?.takeIf { raceDate <= it }, sore)
        return when {
            covering.isNotEmpty() -> RaceHold(hold?.takeIf { ill != null }, covering.max(), coversRace = true, painToo = painToo)
            ill != null && hold?.symptom == IllnessKind.SYSTEMIC -> RaceHold(hold, ill, coversRace = false, painToo = painToo)
            else -> null
        }
    }
}
