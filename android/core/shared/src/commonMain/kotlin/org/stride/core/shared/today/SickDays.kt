package org.stride.core.shared.today

import kotlinx.serialization.Serializable
import org.stride.core.science.plan.RECOVERY_MAX_DAYS
import org.stride.core.science.util.DateKeys

/** Days an earlier illness check-in covered, both included (YYYY-MM-DD). Dates only, never what it was. */
@Serializable
data class SickDays(val from: String, val to: String) {
    operator fun contains(date: String): Boolean = date in from..to
}

/**
 * The sick days to keep once [last] is replaced by [next] on [today]: "I feel fine", a clinician's clearance and a newer
 * answer end a hold, but do not undo the days before. [today] itself is what the new answer says. A repeated answer has its
 * own days still. Kept as far back as a recovery block can reach, like the days of earlier pain answers.
 */
fun sickDaysAfter(earlier: List<SickDays>, last: CheckInAnswer?, next: CheckInAnswer?, today: String): List<SickDays> {
    val replaced = last?.takeIf { it.symptom != next?.symptom || it.since != next.since }
    val hold = replaced?.let { checkInHold(it, it.answeredOn) }
    val days = hold?.let {
        val yesterday = DateKeys.addDays(today, -1)
        SickDays(it.since, minOf(it.until ?: yesterday, yesterday))
    }
    return (earlier + listOfNotNull(days)).inReach(today)
}

/** These as far back from [today] as a recovery block can reach: what is older is not kept. */
fun List<SickDays>.inReach(today: String): List<SickDays> {
    val from = DateKeys.addDays(today, -2 * RECOVERY_MAX_DAYS)
    return filter { it.to >= from && it.from <= it.to }.map { it.copy(from = maxOf(it.from, from)) }.distinct()
}
