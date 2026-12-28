package org.stride.core.shared.today

import org.stride.core.science.util.DateKeys

/*
 * An answer that adds a hold counts at once, also when it cannot be saved. One that ends or eases a hold counts only once it
 * is saved: else the app would show a lifted stop until it is closed, and the stop again after that. Both apps ask here which
 * one an answer is.
 */

/** The days a hold is compared for: longer than any that ends by itself. */
private const val COMPARED_DAYS = 120

/** What is left of a day, from nothing at all to everything. */
private fun freedom(phase: CheckInPhase?): Int = phase?.ordinal ?: CheckInPhase.entries.size

/** Whether [next] leaves more of any day from [today] on than [before] does. */
private fun eases(today: String, before: (String) -> CheckInPhase?, next: (String) -> CheckInPhase?): Boolean =
    (0..COMPARED_DAYS).map { DateKeys.addDays(today, it) }.any { freedom(next(it)) > freedom(before(it)) }

private fun IllnessAnswers.phase(day: String): CheckInPhase? = if (unreadable) CheckInPhase.STOPPED else checkInHold(answer, day)?.phase

/** Whether [next] in place of this ends or eases a hold from [today] on: then it counts only once it is saved. */
fun IllnessAnswers.easedBy(next: IllnessAnswers, today: String): Boolean = eases(today, { phase(it) }, { next.phase(it) })

/** The same for pain. */
fun PainAnswers.easedBy(next: PainAnswers, today: String): Boolean =
    eases(today, { on(it, plan = null)?.phase }, { next.on(it, plan = null)?.phase })

/**
 * What counts from [today] on when [next] could not be saved in place of this: the part of it that adds a hold, and what was
 * kept for the part that would end or ease one.
 */
fun CheckInAnswers.withUnsaved(next: CheckInAnswers, today: String): CheckInAnswers {
    val illnessStays = illness.easedBy(next.illness, today)
    return CheckInAnswers(
        illness = if (illnessStays) illness else next.illness,
        pain = if (pain.easedBy(next.pain, today)) pain else next.pain,
        given = if (illnessStays) given else next.given,
        asked = if (illnessStays) asked else next.asked
    )
}
