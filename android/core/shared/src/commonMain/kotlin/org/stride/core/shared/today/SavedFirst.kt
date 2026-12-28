package org.stride.core.shared.today

import org.stride.core.science.util.DateKeys

/*
 * An answer that adds a hold counts at once, also when it cannot be saved. One that ends or eases a hold counts only once it
 * is saved: else the app would show a lifted stop until it is closed, and the stop again after that. Both apps ask here which
 * one an answer is.
 */

/** The days a hold is compared for: longer than any that ends by itself. */
private const val COMPARED_DAYS = 120

/** What is left of a day, from nothing at all to everything: its [phase], then the [share] (over 0, at most 1) of each easy run. */
internal fun freedom(phase: CheckInPhase?, share: Double = 1.0): Double = (phase?.ordinal ?: CheckInPhase.entries.size) + share

/** Whether [next] leaves more of any day from [today] on than [before] does. */
private fun eases(today: String, before: (String) -> Double, next: (String) -> Double): Boolean =
    (0..COMPARED_DAYS).map { DateKeys.addDays(today, it) }.any { next(it) > before(it) }

private fun IllnessAnswers.freedom(day: String): Double =
    freedom(if (unreadable) CheckInPhase.STOPPED else checkInHold(answer, day)?.phase)

private fun PainAnswers.freedom(day: String): Double = on(day, plan = null).let { freedom(it?.phase, it?.shareLeft(null) ?: 1.0) }

/** Whether [next] in place of this ends or eases a hold from [today] on: then it counts only once it is saved. */
fun IllnessAnswers.easedBy(next: IllnessAnswers, today: String): Boolean = eases(today, { freedom(it) }, { next.freedom(it) })

/** The same for pain. */
fun PainAnswers.easedBy(next: PainAnswers, today: String): Boolean = eases(today, { freedom(it) }, { next.freedom(it) })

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
        asked = if (illnessStays) asked else next.asked?.notSaved()
    )
}
