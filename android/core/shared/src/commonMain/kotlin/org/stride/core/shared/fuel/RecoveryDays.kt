package org.stride.core.shared.fuel

import kotlin.math.floor
import kotlinx.serialization.Serializable
import org.stride.core.science.coach.DEFAULT_THRESHOLD_MPS
import org.stride.core.science.coach.IllnessKind
import org.stride.core.science.coach.makeSession
import org.stride.core.science.coach.thresholdFromSession
import org.stride.core.science.model.WorkoutSuggestion
import org.stride.core.science.model.WorkoutType
import org.stride.core.science.plan.RecoveryDay
import org.stride.core.science.plan.RecoverySignal
import org.stride.core.science.plan.easyInstead
import org.stride.core.science.util.DateKeys
import org.stride.core.shared.today.CheckInAnswer
import org.stride.core.shared.today.SickDays
import org.stride.core.shared.today.TodayAnswer
import org.stride.core.shared.today.TodayAnswerKind
import org.stride.core.shared.today.checkInHold

/*
 * One day of the recovery block for every surface: the check-ins the block is built from, and what the block leaves of
 * the suggested workout. The block itself is the engine's (`recoveryBlock`).
 */

/** Why the suggestion is what it is. These may reach a home screen, so they name no symptom. */
const val RECOVERY_REST = "Rest today: you are recovering from your race."
const val RECOVERY_EASY = "Short and easy: you are recovering from your race."

private const val SECONDS_PER_MINUTE = 60

/** Days the runner said it hurt, both included; [to] null while only the next answer ends it. */
@Serializable
data class PainDays(val from: String, val to: String?) {
    operator fun contains(date: String): Boolean = date >= from && (to == null || date <= to)
}

/**
 * One signal for each day after [raceDate] through [today] that an illness answer covers, that hurt ([pain]) or whose
 * readiness was low ([lowDays]). [illness] is the kept illness answer, also when its hold is over, [sick] the days of
 * those before it, and [illnessToday] what counts today: an answer that cannot be read is a stop. A deleted answer is not
 * given here, so it leaves no signal on any day.
 */
fun recoverySignals(
    raceDate: String,
    today: String,
    illness: CheckInAnswer? = null,
    illnessToday: IllnessKind = IllnessKind.NONE,
    pain: List<PainDays> = emptyList(),
    lowDays: Collection<String> = emptyList(),
    sick: List<SickDays> = emptyList()
): List<RecoverySignal> {
    val low = lowDays.toSet()
    return generateSequence(DateKeys.addDays(raceDate, 1)) { DateKeys.addDays(it, 1) }.takeWhile { it <= today }.map { day ->
        RecoverySignal(
            date = day,
            lowReadiness = day in low,
            pain = pain.any { day in it },
            illness = if (day == today) illnessToday else illness?.on(day) ?: sick.on(day)
        )
    }.filter { it.lowReadiness || it.pain || it.illness != IllnessKind.NONE }.toList()
}

/** The illness this answer reports on [day]: from the first day of the spell to the end of its hold; null outside it. */
private fun CheckInAnswer.on(day: String): IllnessKind? = symptom.takeIf { day >= since && checkInHold(this, day) != null }

/** An earlier sick day rests like any other. It is over, so it never counts as a stop, whatever it was. */
private fun List<SickDays>.on(day: String): IllnessKind = if (any { day in it }) IllnessKind.SYSTEMIC else IllnessKind.NONE

/** The block's [date]; null when the block does not cover it, or is over. */
fun RecoveryModel.dayOn(date: String): RecoveryDay? = block.days.firstOrNull { it.date == date }

/**
 * This block with today as [answer] has it, so its card never offers more than Today: the stricter of the two, after every
 * check-in. [held] is a pain stage on today, for a day without any suggestion to limit. Only today's entry changes: the
 * block keeps its length and its other days.
 */
fun RecoveryModel.asToday(answer: TodayAnswer, held: Boolean): RecoveryModel {
    val day = today?.takeIf { it.date == answer.date } ?: return this
    val left = when (answer.kind) {
        TodayAnswerKind.SUGGESTED -> floor((answer.session?.session?.targetDurationSec ?: 0.0) / SECONDS_PER_MINUTE).toInt()
        TodayAnswerKind.NONE, TodayAnswerKind.WAITING -> if (held) 0 else day.maxMinutes
        else -> 0
    }
    if (left >= day.maxMinutes) return this
    val now = day.copy(type = if (left > 0) day.type else WorkoutType.REST, maxMinutes = left)
    return copy(today = now, block = block.copy(days = block.days.map { if (it.date == now.date) now else it }))
}

/**
 * What this day of the block leaves of [next], the workout suggested from the training data alone: rest, or easy running
 * up to [RecoveryDay.maxMinutes]. The stricter of the two wins, so it never adds to [next]. Null without a suggestion on a
 * day for running: there is no pace to go on.
 */
fun RecoveryDay.leaves(next: WorkoutSuggestion?): WorkoutSuggestion? = when {
    next?.type == WorkoutType.REST -> next

    type == WorkoutType.REST || maxMinutes <= 0 ->
        makeSession(WorkoutType.REST, 0.0, next?.let(::thresholdFromSession) ?: DEFAULT_THRESHOLD_MPS, next?.date, RECOVERY_REST)

    next == null -> null

    next.type in EASY_TYPES && next.targetDurationSec?.let { it <= maxMinutes * SECONDS_PER_MINUTE } == true ->
        next.copy(rationale = RECOVERY_EASY)

    else -> easyInstead(next, RECOVERY_EASY, maxMinutes.toDouble())
}

private val EASY_TYPES = setOf(WorkoutType.EASY, WorkoutType.RECOVERY)
