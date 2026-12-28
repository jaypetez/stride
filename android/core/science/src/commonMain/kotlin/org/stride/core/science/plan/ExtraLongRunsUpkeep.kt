package org.stride.core.science.plan

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import org.stride.core.science.model.PlanDay
import org.stride.core.science.model.PlanProgress
import org.stride.core.science.model.PlanProgressEntry
import org.stride.core.science.model.PlanWeek
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.model.WorkoutSuggestion
import org.stride.core.science.model.WorkoutType
import org.stride.core.science.util.DateKeys
import org.stride.core.science.util.jsRound
import org.stride.core.science.util.toFixed
import org.stride.core.science.vdot.TrainingDay

/*
 * The longer marathon long runs (#1219) of a plan under way: they go when the runner was off, ill or in pain, or missed
 * the runs that lead up to them. Mirrors the same functions of packages/core/src/coach/disruptions.ts and replan.ts.
 */

/** Why a longer long run ahead goes back to the normal limits. Mirrors disruptions.ts#EXTRA_LONG_RUN_MISSED. */
const val EXTRA_LONG_RUN_MISSED = "Back to the normal limits: your last long runs were too short for a step to a longer one."

/** Why a longer long run ahead gets a little shorter. Mirrors disruptions.ts#EXTRA_LONG_RUN_TRIMMED. */
const val EXTRA_LONG_RUN_TRIMMED = "A little shorter, so the step from what you really ran lately stays small."

/** Why a longer long run ahead goes back to the normal limits: too little real running. */
const val EXTRA_LONG_RUN_LOW_WEEKS = "Back to the normal limits: you ran less in the last 4 weeks than a longer long run needs."

/** Margin under a share cap a fitted session aims for, as in fitPass. */
private const val FIT_MARGIN = 0.98
private const val METERS_PER_KM = 1000.0
private const val DAYS_PER_WEEK = 7

/** A plan without (some of) its longer long runs, and the new reason of each changed day. */
internal data class LessExtra(val plan: TrainingPlan, val reasons: Map<String, String>)

private fun metresOf(s: WorkoutSuggestion): Double = if (isAdaptableRun(s)) s.targetDistanceM ?: 0.0 else 0.0

/** The running of [days], metres. */
private fun metresOf(days: List<PlanDay>): Double =
    days.fold(0.0) { t, d -> t + d.sessions.fold(0.0) { a, s -> a + metresOf(s) / METERS_PER_KM } * METERS_PER_KM }

/** The longest run of the 30 days before [date]: as run before [asOf], as planned after. */
private fun longestBefore(plan: TrainingPlan, real: List<RecentRun>, asOf: String, date: String): Double {
    val from = DateKeys.addDays(date, -SINGLE_RUN_SPIKE_WINDOW_DAYS)
    val planned = plan.weeks.flatMap { w -> w.days.map { planDayDate(plan, w, it) to it } }
        .filter { (d, _) -> d >= asOf }
        .flatMap { (d, day) -> day.sessions.map { RecentRun(d, metresOf(it)) } }
    return (real + planned).filter { it.date >= from && it.date < date }.maxOfOrNull { it.distanceM } ?: 0.0
}

/** A marked week with its long run and its date. */
private class MarkedLongRun(val week: PlanWeek, val day: PlanDay, val date: String)

/** The marked weeks of [plan] with their long run, in order. */
private fun markedLongRuns(plan: TrainingPlan): List<MarkedLongRun> =
    weeksInOrder(plan).filter { isExtraLongRunWeek(plan, it) }.mapNotNull { w ->
        w.days.firstOrNull { d -> d.sessions.any { it.type == WorkoutType.LONG } }?.let { MarkedLongRun(w, it, planDayDate(plan, w, it)) }
    }

/** Whether the marked long run [long] was really missed: no run of its week came near it. */
private fun missedLongRun(plan: TrainingPlan, long: MarkedLongRun, real: List<RecentRun>): Boolean {
    val dates = long.week.days.map { planDayDate(plan, long.week, it) }.toSet()
    val did = real.filter { it.date in dates }.maxOfOrNull { it.distanceM } ?: 0.0
    return did < metresOf(listOf(long.day)) * EXTRA_LONG_RUN_MISSED_SHARE
}

/** The mean real week of the 4 weeks before [asOf], metres; [real] are the runs that count. Mirrors disruptions.ts#realWeekM. */
private fun realWeekM(real: List<RecentRun>, asOf: String): Double {
    val from = DateKeys.addDays(asOf, -EXTRA_LONG_RUN_HISTORY_WEEKS * DAYS_PER_WEEK)
    return real.filter { it.date >= from }.fold(0.0) { t, r -> t + r.distanceM } / EXTRA_LONG_RUN_HISTORY_WEEKS
}

/** Whether [weekM] a week is enough real running to keep the longer long runs. */
private fun enoughForLongRuns(weekM: Double) = weekM >= EXTRA_LONG_RUN_MIN_WEEKLY_KM * METERS_PER_KM * EXTRA_LONG_RUN_REAL_SHARE

/** The same for a re-plan, from every run of the runner. */
internal fun runsEnoughNow(runs: List<PlanHistoryRun>, asOf: String): Boolean =
    enoughForLongRuns(realWeekM(countedRuns(realRuns(runs, asOf), asOf), asOf))

/** Whether [missed] planned runs in [days] days off count as a break for the longer long runs. */
internal fun isLongRunBreak(missed: Int, days: Int): Boolean =
    missed >= EXTRA_LONG_RUN_BREAK_RUNS || days >= EXTRA_LONG_RUN_BREAK_DAYS

/** The breaks that count ([isLongRunBreak]) and ended on [since] or later, from the history alone. Mirrors disruptions.ts#breaksOf. */
internal fun breaksOf(
    plan: TrainingPlan,
    progress: PlanProgress?,
    runs: List<PlanHistoryRun>,
    asOf: String,
    since: String
): List<TrainingGap> {
    val loads = realRuns(runs, asOf).map { TrainingDay(it.date, 1.0) }
    return gapsSince(progress, loads, asOf, DateKeys.toDateKey(plan.startDate))
        .filter { isLongRunBreak(it.missedKeys.size, it.days) && it.lastDay.orEmpty() >= since }
}

/** What [fitExtraLongRuns] did, and the reason to give. */
internal data class FittedExtra(val less: LessExtra, val why: String)

/**
 * Holds the longer long runs still ahead to what the runner really did.
 *
 * - None stays less than [EXTRA_LONG_RUN_MIN_DAYS_OUT] days before the race.
 * - None stays up to the day the plan waits for ([TrainingPlan.longRunsNotUntil]), or 14 days after
 *   [EXTRA_LONG_RUN_BREAK_DAYS] days without a run. The runs of days off that are not over yet may still be on the watch: they
 *   count from [EXTRA_LONG_RUN_CHECK_DAYS] days before the next one, and take all away.
 * - A break ([isLongRunBreak]) since the last re-plan takes them away, also where nothing of it was saved.
 * - From [EXTRA_LONG_RUN_CHECK_DAYS] days before the next one, the real last 4 weeks must be enough ([enoughForLongRuns]).
 *   From the day before, the run is at most [EXTRA_LONG_RUN_FRACTION] of their mean week.
 * - A run more than 10% over what was really run is shortened to that and keeps its mark, and the ones after it are worked
 *   out from there. When the runner really missed the last marked run, or none ahead is still [EXTRA_LONG_RUN_KEEP_MIN_M]
 *   long, they go back to the normal limits.
 *
 * Only shortens. Mirrors disruptions.ts#fitExtraLongRuns.
 */
internal fun fitExtraLongRuns(plan: TrainingPlan, progress: PlanProgress?, asOf: String, runs: List<PlanHistoryRun>): FittedExtra {
    val far = dropLongRunsNearRace(plan, progress, asOf, runs)
    if (far.plan == plan) return fitFarLongRuns(plan, progress, asOf, runs)
    val (rest, why) = fitFarLongRuns(far.plan, progress, asOf, runs)
    return FittedExtra(
        LessExtra(rest.plan, far.reasons + rest.reasons),
        if (rest.plan == far.plan) EXTRA_LONG_RUN_NEAR_RACE else why
    )
}

/**
 * The longer long runs still ahead that are too near the race go back to the normal limits and lose their mark: the race
 * moved, or the plan is from before this rule. As [dropExtraLongRuns]. Mirrors disruptions.ts#dropLongRunsNearRace.
 */
internal fun dropLongRunsNearRace(
    plan: TrainingPlan,
    progress: PlanProgress?,
    asOf: String,
    runs: List<PlanHistoryRun> = emptyList()
): LessExtra {
    val race = plan.goal.date ?: plan.endDate
    val near = markedLongRuns(plan).any { it.date >= asOf && !isExtraLongRunDay(plan, it.week, it.day) }
    if (race == null || !near) return LessExtra(plan, emptyMap())
    val from = DateKeys.addDays(DateKeys.toDateKey(race), 1 - EXTRA_LONG_RUN_MIN_DAYS_OUT)
    // Without any run known there is nothing to measure.
    return dropExtraLongRuns(plan, progress, asOf, EXTRA_LONG_RUN_NEAR_RACE, runs.ifEmpty { null }, from)
}

/** [fitExtraLongRuns] without the rule about the race. */
private fun fitFarLongRuns(plan: TrainingPlan, progress: PlanProgress?, asOf: String, runs: List<PlanHistoryRun>): FittedExtra {
    val yesterday = DateKeys.addDays(asOf, -1)
    val real = realRuns(runs, asOf)
    val ongoing = lastDaysOff(real, yesterday) == yesterday
    val ran = ranEntries(plan, progress)
    val next = markedLongRuns(plan).firstOrNull { editable(it.date, it.day, asOf, ran) }
    if (ongoing && next != null && DateKeys.daysBetween(asOf, next.date) <= EXTRA_LONG_RUN_CHECK_DAYS) {
        return FittedExtra(dropExtraLongRuns(plan, progress, asOf, EXTRA_LONG_RUNS_PAUSED, runs), EXTRA_LONG_RUNS_PAUSED)
    }
    val daysOff = if (ongoing) null else waitAfterDaysOff(ExtraLongRunsHistory(real, yesterday))
    val until = listOfNotNull(plan.longRunsNotUntil?.let(DateKeys::toDateKey), daysOff).maxOrNull().orEmpty()
    val waited = if (until >= asOf) {
        dropExtraLongRuns(plan, progress, asOf, EXTRA_LONG_RUNS_PAUSED, runs, to = until)
    } else {
        LessExtra(plan, emptyMap())
    }
    // Without any run known there is nothing to measure.
    val fitted = if (runs.isEmpty()) null else fitToRuns(waited.plan, progress, asOf, runs)
    if (waited.plan == plan) return fitted ?: FittedExtra(waited, EXTRA_LONG_RUN_TRIMMED)
    val reasons = waited.reasons + fitted?.less?.reasons.orEmpty()
    return FittedExtra(LessExtra(fitted?.less?.plan ?: waited.plan, reasons), EXTRA_LONG_RUNS_PAUSED)
}

/** [fitExtraLongRuns] against the real runs. */
@Suppress("ReturnCount") // one early return per rule, as in TypeScript
private fun fitToRuns(plan: TrainingPlan, progress: PlanProgress?, asOf: String, runs: List<PlanHistoryRun>): FittedExtra {
    val kept = FittedExtra(LessExtra(plan, emptyMap()), EXTRA_LONG_RUN_TRIMMED)
    val marked = markedLongRuns(plan)
    val ran = ranEntries(plan, progress)
    val ahead = marked.filter { editable(it.date, it.day, asOf, ran) }
    val next = ahead.firstOrNull() ?: return kept
    fun drop(why: String, from: String = "") = FittedExtra(dropExtraLongRuns(plan, progress, asOf, why, runs, from), why)
    val near = DateKeys.daysBetween(asOf, next.date) <= EXTRA_LONG_RUN_CHECK_DAYS
    // The last days still change the mean, so it is taken as late as that.
    val close = DateKeys.daysBetween(asOf, next.date) <= EXTRA_LONG_RUN_SHARE_DAYS
    val breaks = breaksOf(plan, progress, runs, asOf, plan.replannedFrom?.let(DateKeys::toDateKey).orEmpty())
    if (breaks.any { near || !it.ongoing }) return drop(EXTRA_LONG_RUNS_PAUSED)

    val real = countedRuns(realRuns(runs, asOf), asOf)
    val last = marked.lastOrNull { it.date < asOf }
    val missed = last != null && missedLongRun(plan, last, real)
    // The run may still be on the watch.
    if (missed && !near && DateKeys.daysBetween(last!!.date, asOf) <= EXTRA_LONG_RUN_SYNC_DAYS) return kept
    val weekM = realWeekM(real, asOf)
    if (near && !enoughForLongRuns(weekM)) return drop(EXTRA_LONG_RUN_LOW_WEEKS)

    val (out, longestM) = trimmed(plan, ahead, weekM.takeIf { close } ?: Double.POSITIVE_INFINITY, real, asOf, ran)
    val first = out.reasons.keys.firstOrNull() ?: return kept
    if (longestM < EXTRA_LONG_RUN_KEEP_MIN_M || missed) return drop(EXTRA_LONG_RUN_MISSED, first)
    return FittedExtra(out, EXTRA_LONG_RUN_TRIMMED)
}

/**
 * [plan] with the marked runs [ahead] shortened to +10% over the longest before each, the first also to 40% of the
 * real mean week [weekM]; and the longest of them, metres.
 */
@Suppress("LongParameterList") // the state of one check
private fun trimmed(
    plan: TrainingPlan,
    ahead: List<MarkedLongRun>,
    weekM: Double,
    real: List<RecentRun>,
    asOf: String,
    ran: Map<String, PlanProgressEntry>
): Pair<LessExtra, Double> {
    val why = EXTRA_LONG_RUN_TRIMMED
    val reasons = LinkedHashMap<String, String>()
    var out = plan
    var longestM = 0.0
    for ((i, long) in ahead.withIndex()) {
        val longM = metresOf(listOf(long.day))
        val spikeM = singleRunLimitM(longestBefore(out, real, asOf, long.date))
        val limitM = if (i == 0) min(spikeM, weekM * EXTRA_LONG_RUN_FRACTION) else spikeM
        longestM = max(longestM, min(longM, limitM))
        if (longM <= limitM + CAP_TOLERANCE_M) continue
        val sessions = long.day.sessions.map {
            if (it.type == WorkoutType.LONG) capSessionDistance(it, limitM).copy(rationale = "$why $EXTRA_LONG_RUN_STOP") else it
        }
        reasons[long.date] = why
        out = applyEdits(out, mapOf(long.date to Edit(sessions, why)), asOf, ran)
    }
    return LessExtra(out, reasons) to longestM
}

/**
 * Takes the extra distance out of the longer long runs still ahead: each from the day [from] to [to] goes back to the normal
 * limits of its week and loses its mark. With [runs] it is also at most 10% longer than every run of the 30 days before it,
 * as really run and as still planned. Only shortens.
 * Mirrors disruptions.ts#dropExtraLongRuns.
 */
@Suppress("LongParameterList") // which runs, and why
internal fun dropExtraLongRuns(
    plan: TrainingPlan,
    progress: PlanProgress?,
    asOf: String,
    why: String = EXTRA_LONG_RUNS_PAUSED,
    runs: List<PlanHistoryRun>? = null,
    from: String = "",
    to: String = "9999-12-31"
): LessExtra {
    val ran = ranEntries(plan, progress)
    val real = realRuns(runs.orEmpty(), asOf)
    val reasons = LinkedHashMap<String, String>()
    var out = plan
    for (week in weeksInOrder(plan).filter { isExtraLongRunWeek(plan, it) }) {
        fun unmark(p: TrainingPlan) =
            p.copy(weeks = p.weeks.map { if (it.weekNumber == week.weekNumber) it.copy(extraLongRun = null) else it })
        // Its long run is gone already, held back by pain for one.
        val gone = week.days.none { d -> d.sessions.any { it.type == WorkoutType.LONG } }
        if (gone && week.days.any { planDayDate(plan, week, it) >= asOf }) out = unmark(out)
        val (day, date) = longAhead(plan, week, asOf, ran)?.takeIf { it.second in from..to } ?: continue
        val spikeM = if (runs == null) Double.POSITIVE_INFINITY else singleRunLimitM(longestBefore(out, real, asOf, date))
        val sessions = normalLong(week, day, spikeM, why)
        if (sessions != day.sessions) reasons[date] = why
        out = unmark(applyEdits(out, mapOf(date to Edit(sessions, why)), asOf, ran))
    }
    return LessExtra(out, reasons)
}

/** The day of [week] with its long run and the date, when that is still ahead. */
private fun longAhead(plan: TrainingPlan, week: PlanWeek, asOf: String, ran: Map<String, PlanProgressEntry>): Pair<PlanDay, String>? =
    week.days.map { it to planDayDate(plan, week, it) }
        .firstOrNull { (d, on) -> d.sessions.any { it.type == WorkoutType.LONG } && editable(on, d, asOf, ran) }

/** The sessions of [day] with the long run inside the normal limits of its [week] and at most [spikeM]. */
private fun normalLong(week: PlanWeek, day: PlanDay, spikeM: Double, why: String): List<WorkoutSuggestion> {
    val longM = metresOf(listOf(day))
    val weekM = metresOf(week.days)
    val normal = longRunLimits(weekM)
    // L' <= p * (W - L + L'), as in fitPass.
    val p = normal.maxM / max(1.0, weekM)
    val shareM = p * (weekM - longM) / (1 - p) * FIT_MARGIN
    return day.sessions.map { s ->
        val f = min(
            min(shareM / max(1.0, longM), spikeM * FIT_MARGIN / max(1.0, longM)),
            normal.maxSec / max(1.0, s.targetDurationSec ?: 0.0)
        )
        if (s.type == WorkoutType.LONG) scaledSession(s, f, why) else s
    }
}

/**
 * Holds the longer long runs to what was really run: a little shorter after runs a little short, and back to the normal
 * limits when the runner missed long runs, without a break the other rules see. Mirrors disruptions.ts#adaptForMissedLongRuns.
 */
fun adaptForMissedLongRuns(plan: TrainingPlan, progress: PlanProgress?, opts: DisruptionOptions): DisruptionResult {
    if (opts.runs.isEmpty()) return unchanged(plan)
    val asOf = DateKeys.toDateKey(opts.asOf)
    val (less, why) = fitExtraLongRuns(plan, progress, asOf, opts.runs)
    if (less.plan == plan) return unchanged(plan)
    return finish(plan, less.plan, progress, asOf, opts, listOf(why), less.reasons)
}

/** The longer long runs still ahead go back to the normal limits while the runner is ill or in pain, whatever they ran. */
fun adaptForPausedLongRuns(plan: TrainingPlan, progress: PlanProgress?, opts: DisruptionOptions): DisruptionResult =
    finish(plan, plan, progress, DateKeys.toDateKey(opts.asOf), opts, emptyList(), emptyMap(), backFrom = true)
        .takeIf { it.reasons.isNotEmpty() } ?: unchanged(plan)

/** What [againstRuns] finds: the planned day, what the normal limits would have given, and the run that did it, if any. */
private class LongRunAgainstRuns(val date: String, val normalM: Double, val nextWeekMaxKm: Double, val ran: RecentRun?) {
    /** The run as the normal limits would have had it, when it went over them. */
    fun asNormal(): List<RecentRun> = listOfNotNull(ran?.takeIf { it.distanceM > normalM }?.copy(distanceM = normalM))
}

/**
 * The longer long run of [week] against the real runs. The run that did it is any run of its day, else the longest of its week,
 * or of the day before or after it, when that is long enough to be it: runners move their long run by a day. While its day is
 * still ahead only the day before counts: a long quality run earlier in the week is not it. Null for a week without one. Mirrors
 * replan.ts#markedLongRun.
 */
private fun againstRuns(plan: TrainingPlan, week: PlanWeek, realRuns: List<RecentRun>, asOf: String): LongRunAgainstRuns? {
    if (!isExtraLongRunWeek(plan, week)) return null
    val long = week.days.firstOrNull { d -> d.sessions.any { it.type == WorkoutType.LONG } } ?: return null
    val planned = metresOf(week.days)
    val maxM = longRunLimits(planned).maxM
    val date = planDayDate(plan, week, long)
    val ownWeek = week.days.map { planDayDate(plan, week, it) }.toSet()
    val enoughM = min(maxM, metresOf(listOf(long)) * EXTRA_LONG_RUN_MISSED_SHARE)
    val near = realRuns.filter { it.distanceM >= enoughM }
        .filter { (date < asOf && it.date in ownWeek) || abs(DateKeys.daysBetween(date, it.date)) <= MATCH_WINDOW_DAYS }
        .maxByOrNull { it.distanceM }
    val onDay = realRuns.filter { it.date == date }.maxByOrNull { it.distanceM }
    val ran = onDay?.takeIf { near == null || it.distanceM >= enoughM } ?: near
    val nextWeekMaxKm = toFixed(planned / METERS_PER_KM * EXTRA_LONG_RUN_NEXT_WEEK_FRACTION, 1)
    return LongRunAgainstRuns(date, jsRound(maxM), nextWeekMaxKm, ran)
}

/**
 * The longer long runs of [plan] for the new plan that replaces it: those the runner has done, and those still ahead, which
 * count when they come before the new plan starts. The easier week after the last of them stays, and no other one comes beside
 * it. Null when the plan has none. Mirrors replan.ts#extraLongRunsReplaced.
 */
fun extraLongRunsReplaced(plan: TrainingPlan, runs: List<PlanHistoryRun>, asOf: String): ExtraLongRunsDone? {
    val real = realRuns(runs, asOf)
    val longs = plan.weeks.mapNotNull { againstRuns(plan, it, real, asOf) }
    val replaced = longs.filter { it.ran != null || it.date >= asOf }
        .map { ReplacedLongRun(it.ran?.date ?: it.date, it.ran != null, it.nextWeekMaxKm) }
        .sortedBy { it.date }
    return if (replaced.isEmpty()) null else ExtraLongRunsDone(longs.flatMap { it.asNormal() }, replaced = replaced)
}

/**
 * The longer long runs of [weeks] the runner has done, for the builder that rebuilds the weeks from index [from]: their size
 * within the normal limits, and the easier week after the last of them. That week also follows one that was no big share of its
 * week, or that is still ahead in a week that stays. Mirrors replan.ts#extraLongRunsDone.
 */
internal fun extraLongRunsDone(
    plan: TrainingPlan,
    weeks: List<PlanWeek>,
    from: Int,
    realRuns: List<RecentRun>,
    asOf: String
): ExtraLongRunsDone? {
    val normalM = mutableListOf<RecentRun>()
    var easierWeek: EasierWeek? = null
    for ((i, week) in weeks.withIndex()) {
        val long = againstRuns(plan, week, realRuns, asOf) ?: continue
        normalM += long.asNormal()
        val stays = i < from && long.date >= asOf
        if (i + 1 >= from && (long.ran != null || stays)) easierWeek = EasierWeek(i + 1 - from, long.nextWeekMaxKm)
    }
    return ExtraLongRunsDone(normalM, easierWeek).takeIf { normalM.isNotEmpty() || easierWeek != null }
}
