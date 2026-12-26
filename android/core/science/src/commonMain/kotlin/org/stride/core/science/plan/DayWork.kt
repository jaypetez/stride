package org.stride.core.science.plan

import org.stride.core.science.coach.thresholdFromSession
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.model.WorkoutSuggestion
import org.stride.core.science.model.WorkoutType
import org.stride.core.science.util.DateKeys
import org.stride.core.science.util.METERS_PER_KM
import org.stride.core.science.util.truthy

private const val SECONDS_PER_MINUTE = 60.0

/**
 * Any hard work, however little: a hard type, or M, T, I or R steps, which a long warm-up and cool-down can hide from
 * [isPlannedQuality]. A held day has none of it. Strides do not count, in an easy run they stay.
 * Mirrors disruptions.ts#hasHardWork.
 */
fun hasHardWork(s: WorkoutSuggestion): Boolean {
    if (!isAdaptableRun(s)) return false
    if (isPlannedQuality(s) || TYPE_LEVEL.getValue(s.type) > 0) return true
    val work = sessionWorkVolume(s.steps.orEmpty())
    return listOf(work.m, work.t, work.i, work.r).any { it.bouts > 0 }
}

internal fun minutesOf(s: WorkoutSuggestion): Double {
    s.targetDurationSec?.let { return it / SECONDS_PER_MINUTE }
    val d = s.targetDistanceM
    val p = s.targetPaceSecPerKm
    if (d.truthy() && p.truthy()) return d!! / METERS_PER_KM * p!! / SECONDS_PER_MINUTE
    return 0.0
}

internal fun ratio(cap: Double?, value: Double?): Double = if (cap == null || value == null || value <= 0) 1.0 else cap / value

/**
 * True when a day of [plan] from [asOf] on, before the race of [before], asks more of the legs than it did there.
 * Mirrors disruptions.ts#asksMore.
 */
internal fun asksMore(before: TrainingPlan, plan: TrainingPlan, asOf: String): Boolean {
    val old = daysByDate(before)
    val race = (before.goal.date ?: before.endDate)?.let(DateKeys::toDateKey)
    return daysByDate(plan).any { (date, at) ->
        val counts = date >= asOf && (race == null || date < race) && at.day.sessions.none { it.type == WorkoutType.RACE }
        counts && dayWork(at.day.sessions).zip(dayWork(old[date]?.day?.sessions.orEmpty())).any { (x, was) -> x > was + WORK_EPS }
    }
}

/** What a day asks of the legs: distance (m), time (min), load and how hard its hardest run is. Mirrors disruptions.ts#dayWork. */
private fun dayWork(sessions: List<WorkoutSuggestion>): List<Double> {
    val runs = sessions.filter(::isAdaptableRun)
    return listOf(
        runs.sumOf { it.targetDistanceM ?: 0.0 },
        runs.sumOf(::minutesOf),
        runs.sumOf { it.targetTss ?: 0.0 },
        runs.maxOfOrNull { maxOf(plannedIntensityLevel(it), if (hasHardWork(it)) 1 else 0) }?.toDouble() ?: 0.0
    )
}

/** What [easeHeldDays] holds a day to. Mirrors disruptions.ts#DayLimit. */
enum class DayLimit {
    /** No longer than it was. */
    LENGTH,

    /** No more of anything than it had: easy running when it would be. */
    WORK,

    /** No more of anything than it had: the day as it was when it would be, unless more than a light hold covers it. */
    PLANNED
}

/**
 * [sessions] of a re-planned day when they ask no more of the legs than [planned], the day as it was. Else that day itself
 * with [keep], unless it was built for faster paces than the rebuilt one, or easy running within it.
 * With [whole] a run that cutting would leave too short to be one is the planned run, easy and at the rebuilt paces.
 * Mirrors disruptions.ts#noMoreThanPlanned.
 */
internal fun noMoreThanPlanned(
    sessions: List<WorkoutSuggestion>,
    planned: List<WorkoutSuggestion>,
    keep: Boolean,
    whole: Boolean
): List<WorkoutSuggestion> {
    val now = dayWork(sessions)
    val was = dayWork(planned)
    fun fitness(ss: List<WorkoutSuggestion>) = ss.filter(::isAdaptableRun).maxOfOrNull(::thresholdFromSession) ?: 0.0
    return when {
        now.zip(was).all { (x, most) -> x <= most + WORK_EPS } -> sessions

        keep && fitness(planned) <= fitness(sessions) + WORK_EPS -> planned

        planned.none(::isAdaptableRun) -> sessions.map { restInstead(it, HELD_DAY) }

        else -> {
            val share = minOf(1.0, now.zip(was).take(LOADS).minOf { (x, most) -> ratio(most, x) })
            val cut = sessions.map { easyInstead(it, HELD_DAY, fraction = share) }
            val pace = sessions.first(::isAdaptableRun)
            planned.map { easyAtPaceOf(it, pace, 1.0) }.takeIf { run ->
                whole && cut.none(::isAdaptableRun) && dayWork(run).zip(was).all { (x, most) -> x <= most + WORK_EPS }
            } ?: cut
        }
    }
}

/** Tolerance for rounding between two versions of a day. */
private const val WORK_EPS = 1e-6

/** Distance, time and load: the first numbers of [dayWork]. */
private const val LOADS = 3
