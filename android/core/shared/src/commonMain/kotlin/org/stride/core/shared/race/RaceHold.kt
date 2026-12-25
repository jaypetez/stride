package org.stride.core.shared.race

import org.stride.core.science.coach.IllnessKind
import org.stride.core.shared.today.CheckInHold

/** A fever hold seen from the goal race. The days are the check-in's own ([hold]); nothing is worked out again here. */
data class RaceHold(
    val hold: CheckInHold,
    /** The last held day ([CheckInHold.until]). */
    val until: String,
    /** Race day is one of the held days, the last included: no target is shown. */
    val coversRace: Boolean
)

object RaceHolds {
    /**
     * What an active fever [hold] means on [today] for a race on [raceDate] (YYYY-MM-DD); null once the race is over,
     * and for every other hold: a heart warning sign stops the pages altogether, and a head cold ends with the day.
     */
    fun of(hold: CheckInHold?, raceDate: String, today: String): RaceHold? {
        val until = hold?.until ?: return null
        if (hold.symptom != IllnessKind.SYSTEMIC || raceDate < today) return null
        return RaceHold(hold, until, coversRace = raceDate <= until)
    }
}
