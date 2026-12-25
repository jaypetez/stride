package org.stride.core.shared.today

import kotlinx.datetime.LocalDate
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import org.stride.core.science.coach.IllnessKind
import org.stride.core.science.plan.ILLNESS_ABOVE_NECK_CLEAR_DAYS
import org.stride.core.science.plan.ILLNESS_MIN_EASY_DAYS
import org.stride.core.science.plan.ILLNESS_SYSTEMIC_CLEAR_DAYS
import org.stride.core.science.util.DateKeys

/*
 * How long an illness check-in holds (#1134, #1135), the twin of packages/core/src/coach/check-in-hold.ts. The answer
 * belongs to the runner, never to a plan: a new plan, a re-plan or an undo changes nothing.
 */

/** The check-in to keep. Mirrors check-in-hold.ts#CheckInAnswer. Dates are local days (YYYY-MM-DD). */
@Serializable
data class CheckInAnswer(
    val symptom: IllnessKind,
    /** The last day it was reported. */
    val answeredOn: String,
    /** The first day of this spell: a repeated answer keeps it. */
    val since: String
)

/** What a hold leaves of a day. */
@Serializable
enum class CheckInPhase {
    /** No training at all. */
    @SerialName("stopped")
    STOPPED,

    /** No running. */
    @SerialName("rest")
    REST,

    /** Easy running only. */
    @SerialName("easy")
    EASY
}

/** What ends a hold. */
@Serializable
enum class CheckInEnd {
    /** Only the runner's confirmation that a clinician has cleared them. */
    @SerialName("clinician_clearance")
    CLINICIAN_CLEARANCE,

    /** The end of the day [CheckInHold.until]. */
    @SerialName("date")
    DATE
}

/** An active hold. Mirrors check-in-hold.ts#CheckInHold. */
@Serializable
data class CheckInHold(
    val symptom: IllnessKind,
    val since: String,
    val answeredOn: String,
    val phase: CheckInPhase,
    /** The last day without running; null when it has none, or no date ends it. */
    val restUntil: String?,
    /** The last day of the hold; null when only clearance ends it. */
    val until: String?,
    val ends: CheckInEnd
)

/** Said instead of today's session when a saved answer cannot be read: the app asks again and never just carries on. */
const val CHECK_IN_UNREADABLE = "Stride could not read your last health check-in, so training is paused. Check in again before you train."

private val DATE = Regex("""\d{4}-\d{2}-\d{2}""")

/** [date] itself, or an [IllegalArgumentException]: a date that cannot be read must never count as "no hold". */
private fun checked(date: String): String {
    require(DATE.matches(date)) { "A check-in date must be a real YYYY-MM-DD date." }
    return LocalDate.parse(date).toString()
}

/**
 * The hold [answer] puts on [today]; null when there is none, it is over, or a clinician [cleared] the runner. A date
 * before the answer (the clock or the time zone moved back) counts as the day of the answer. Mirrors
 * check-in-hold.ts#checkInHold.
 */
fun checkInHold(answer: CheckInAnswer?, today: String, cleared: Boolean = false): CheckInHold? {
    if (answer == null) return null
    val day = checked(today)
    val answeredOn = checked(answer.answeredOn)
    val since = checked(answer.since)
    val base = CheckInHold(answer.symptom, since, answeredOn, CheckInPhase.STOPPED, null, null, CheckInEnd.CLINICIAN_CLEARANCE)
    return when (answer.symptom) {
        IllnessKind.NONE -> null

        IllnessKind.CARDIAC -> base.takeIf { !cleared }

        IllnessKind.ABOVE_NECK -> {
            val until = DateKeys.addDays(answeredOn, ILLNESS_ABOVE_NECK_CLEAR_DAYS - 1)
            base.copy(phase = CheckInPhase.EASY, until = until, ends = CheckInEnd.DATE).takeIf { day <= until }
        }

        IllnessKind.SYSTEMIC -> {
            val restUntil = DateKeys.addDays(answeredOn, ILLNESS_SYSTEMIC_CLEAR_DAYS - 1)
            val until = DateKeys.addDays(restUntil, maxOf(ILLNESS_MIN_EASY_DAYS, DateKeys.daysBetween(since, answeredOn)))
            val phase = if (day <= restUntil) CheckInPhase.REST else CheckInPhase.EASY
            base.copy(phase = phase, restUntil = restUntil, until = until, ends = CheckInEnd.DATE).takeIf { day <= until }
        }
    }
}

/**
 * The answer to keep once the runner reports [symptom] on [today]. A milder answer never shortens a cardiac or a fever
 * hold, a worse one replaces a milder one, and "I feel fine" ends a head cold. Mirrors check-in-hold.ts#recordCheckIn.
 */
fun recordCheckIn(previous: CheckInAnswer?, symptom: IllnessKind, today: String): CheckInAnswer? {
    val day = checked(today)
    val active = previous?.takeIf { checkInHold(it, day) != null }
    val milder = when (active?.symptom) {
        IllnessKind.CARDIAC -> symptom != IllnessKind.CARDIAC
        IllnessKind.SYSTEMIC -> symptom == IllnessKind.ABOVE_NECK || symptom == IllnessKind.NONE
        else -> false
    }
    return when {
        milder -> active

        symptom == IllnessKind.NONE -> null

        else -> {
            val since = active?.takeIf { it.symptom == symptom && it.since <= day }?.since ?: day
            CheckInAnswer(symptom, answeredOn = day, since = since)
        }
    }
}
