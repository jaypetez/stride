package org.stride.core.shared.today

import kotlinx.datetime.TimeZone
import org.stride.core.model.Activity
import org.stride.core.science.model.PlanProgress
import org.stride.core.science.util.DateKeys
import org.stride.core.shared.fuel.PainDays
import org.stride.core.shared.plan.CHECK_IN_DAYS
import org.stride.core.shared.plan.NotJudged
import org.stride.core.shared.plan.PlanDayLog
import org.stride.core.shared.plan.forgottenIn
import org.stride.core.shared.plan.unmarked
import org.stride.core.shared.plan.without
import org.stride.core.shared.plan.withoutVerdict

/**
 * The days before [today] that what is kept of the check-ins held, stopped or eased: the days of an illness, those it hurt, and
 * the stages of a pain answer. A review of a past week holds no session of such a day against the runner. A day is only here
 * while its answer, or its dates, are kept: `PlanDayLog.forgottenDays` says which weeks are too old for that.
 */
fun CheckInAnswers.heldBefore(today: String): Set<String> {
    val yesterday = DateKeys.addDays(today, -1)
    // As its days would be kept once another answer replaces it.
    val ill = sickDaysAfter(illness.sick, illness.answer, next = null, today).map { PainDays(it.from, it.to) }
    val given = pain.answer
    val sore = pain.days + given?.hurt.orEmpty() + given?.stages.orEmpty().map { PainDays(it.from, it.to) } +
        // A warning sign stops training until the next answer.
        listOfNotNull(given?.takeIf { it.halted }?.let { PainDays(it.date, null) })
    return (ill + sore).flatMapTo(mutableSetOf()) { span ->
        generateSequence(span.from) { DateKeys.addDays(it, 1) }.takeWhile { it <= minOf(span.to ?: yesterday, yesterday) }
    }
}

/**
 * The [log] with the days before [today] these answers held: to be saved before a pain answer given [today] takes their place.
 * "Nothing hurts" and a new answer keep only the days it hurt, not the rest and easy days that followed. [today]
 * itself is left to what the runner sees once the answer is given ([noted]).
 */
fun CheckInAnswers.heldInto(log: PlanDayLog, today: String): PlanDayLog {
    val oldest = DateKeys.addDays(today, -CHECK_IN_DAYS)
    val held = heldBefore(today).filter { it >= oldest }
    return if (log.excused.containsAll(held)) log else log.begunOn(today).copy(excused = log.excused + held)
}

/** What these answers and the [log] hold against nobody, with the runs of [activities] on those days. */
fun CheckInAnswers.notJudged(log: PlanDayLog, today: String, activities: List<Activity>, zone: TimeZone): NotJudged =
    NotJudged.of(log.excused + heldBefore(today), today, activities, zone)

/** [progress] for showing, without a verdict on what is [notJudged] and on the weeks the [log] no longer tells of. */
fun CheckInAnswers.fair(
    progress: PlanProgress,
    log: PlanDayLog,
    today: String,
    activities: List<Activity>,
    zone: TimeZone
): PlanProgress = progress.withoutVerdict(notJudged(log, today, activities, zone)).unmarked(log.forgottenIn(progress, today))

/** [progress] for the runs list: a run on a day that is [notJudged] has no mark, and one of a week long ago none against it. */
fun CheckInAnswers.forRuns(
    progress: PlanProgress,
    log: PlanDayLog,
    today: String,
    activities: List<Activity>,
    zone: TimeZone
): PlanProgress = progress.without(notJudged(log, today, activities, zone)).unmarked(log.forgottenIn(progress, today))
