package org.stride.core.science.plan

import kotlin.math.abs
import kotlin.math.max
import org.stride.core.science.coach.carryPaceAnchors
import org.stride.core.science.coach.thresholdFromSession
import org.stride.core.science.model.GuardrailViolation
import org.stride.core.science.model.PlanDay
import org.stride.core.science.model.PlanHoldKind
import org.stride.core.science.model.PlanProgress
import org.stride.core.science.model.PlanProgressEntry
import org.stride.core.science.model.PlanWeek
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.model.WorkoutSuggestion
import org.stride.core.science.model.WorkoutType
import org.stride.core.science.util.DateKeys

/** Why a day keeps its run, now easy, when the rebuilt plan rests on it. */
internal const val OWN_DAY = "Easy running on a day you already had, no more than was planned for it."

/** Engineering default: a week of a sore or recovering runner gets a run back only while it has fewer running days than this. */
const val FEW_RUNS_PER_WEEK = 3

/** Engineering default: such a run is at most this long, as an easy run after an illness ([ILLNESS_SYSTEMIC_EASY_MAX_MIN]). */
const val FEW_RUNS_MAX_MIN = 45

private const val WEEK_DAYS = 7
private const val RULE_LONG = "long_run_cap"
private const val SEC_EPS = 0.01
private const val PACE_EPS = 1e-9

/** What rounding a session's distance can add to its minutes. */
private const val ROUNDING_MIN = 0.1

/** Engineering default: the days before a moved race whose runs an easy run after it is held to. */
private const val SHARE_LAST_DAYS = 14
private val EASY_RUNS = setOf(WorkoutType.EASY, WorkoutType.RECOVERY)

/**
 * True when a finding is only that a run still ahead is too big a share of its week, and that run is no longer than
 * [saved], the plan the athlete has, had it on that day: the share broke because other days became rest, not by more
 * running. From the race day of [saved] on there is no such day. There an easy run counts that is no longer than the longest
 * one of its last [SHARE_LAST_DAYS] days before the race. Mirrors disruptions.ts#shareOfLess.
 */
internal fun shareOfLess(
    saved: TrainingPlan,
    p: TrainingPlan,
    v: GuardrailViolation,
    asOf: String,
    ran: Map<String, PlanProgressEntry>
): Boolean {
    val week = p.weeks.find { it.weekNumber == v.weekNumber }
    if (week == null || (v.rule != RULE_LONG && v.rule != CapRules.LONG_CAP)) return false
    val at = findingDay(v.message)
    fun longest(d: PlanDay?) = d?.sessions.orEmpty().filter(::isAdaptableRun).maxOfOrNull { it.targetDurationSec ?: 0.0 } ?: 0.0
    val ahead = week.days
        .filter { (at == null || it.day == at) && editable(planDayDate(p, week, it), it, asOf, ran) }
        .maxByOrNull(::longest) ?: return false
    val date = planDayDate(p, week, ahead)
    val days = daysByDate(saved)
    val race = saved.goal.date?.let(DateKeys::toDateKey)
    if (race == null || date < race) return longest(ahead) <= longest(days[date]?.day) + SEC_EPS
    val easy = ahead.sessions.filter(::isAdaptableRun).all { it.type in EASY_RUNS && !hasHardWork(it) }
    return easy && longest(ahead) <= (1..SHARE_LAST_DAYS).maxOf { longest(days[DateKeys.addDays(race, -it)]?.day) } + SEC_EPS
}

/**
 * [limited], the rebuilt [plan] held to the days of [before], with the runs that took away put on other days the athlete had
 * a run on, earliest first. All of them are easy and no longer than they were, at the paces of the rebuilt week, which gets
 * no more runs, distance or load than the rebuild gave it. Only what finds no day in its own week goes to another one
 * ([moved]). No day in [easy], no day the athlete cannot run on, not the day before a race that comes earlier, and none once
 * the week has the running days the athlete asked for (the race is not one of them), or, when they did not change that number,
 * as many as it had. With [few] that is at most [FEW_RUNS_PER_WEEK], no run is longer than [FEW_RUNS_MAX_MIN] minutes, and a week
 * gets back what it had in [before], which the rebuild may have left out.
 * Mirrors disruptions.ts#withOwnDays.
 */
@Suppress("LongParameterList") // the plan's state, passed explicitly
internal class OwnDays(
    plan: TrainingPlan,
    private val limited: TrainingPlan,
    before: TrainingPlan,
    private val easy: List<HeldDays>,
    private val today: String,
    private val ran: Map<String, PlanProgressEntry>,
    private val few: Boolean = false
) {
    private val old = daysByDate(before)
    private val off = plan.goal.preferences?.unavailableDays.orEmpty()
    private val asked = plan.goal.preferences?.runDaysPerWeek ?: WEEK_DAYS
    private val same = asked == (before.goal.preferences?.runDaysPerWeek ?: WEEK_DAYS)
    private val race = DateKeys.toDateKey(plan.goal.date ?: plan.endDate ?: today)
    private val eve = DateKeys.addDays(race, -1).takeIf { race < DateKeys.toDateKey(before.goal.date ?: race) }
    private val edits = LinkedHashMap<String, Edit>()

    val moved: Boolean
    val plan: TrainingPlan

    init {
        fun paceIn(weeks: List<PlanWeek>) = weeks
            .flatMap { w -> w.days.filter { planDayDate(plan, w, it) >= today } }
            .flatMap { it.sessions }
            .firstOrNull(::isAdaptableRun)

        val race = plan.weeks.flatMap { w -> w.days.flatMap { it.sessions } }.find { it.type == WorkoutType.RACE }
        val any = if (few) paceIn(plan.weeks) ?: race else null
        val left = Amounts()
        for (week in plan.weeks) {
            val now = limited.weeks.first { it.weekNumber == week.weekNumber }
            val lost = Amounts().apply {
                add(if (few) week.days.mapNotNull { old[planDayDate(plan, week, it)]?.day } else week.days, 1)
                add(now.days, -1)
            }
            fill(now, lost, paceIn(listOf(week)) ?: any)
            if (!few) left.addWhatIsLeft(lost)
        }
        val pace = paceIn(plan.weeks)
        moved = limited.weeks.map { fill(it, left, pace) }.any { it }
        this.plan = applyEdits(limited, edits, today, ran)
    }

    /** The day the athlete had on [date], when a lost run may go there. */
    private fun own(date: String, day: PlanDay): PlanDay? {
        val was = old[date]?.day ?: return null
        val open = date !in edits && day.sessions.all { it.type == WorkoutType.REST } && editable(date, day, today, ran)
        val closed = easy.any { date in it.from..it.to } || date == eve || DateKeys.isoWeekday(date) in off
        val runs = was.sessions.any(::isAdaptableRun) && was.sessions.none { it.type == WorkoutType.RACE }
        return was.takeIf { open && !closed && runs }
    }

    /** [was] as easy running at [pace], within [share] of it; with [few] no longer than it took or [FEW_RUNS_MAX_MIN] minutes. */
    private fun shortEnough(was: PlanDay, pace: WorkoutSuggestion, share: Double): List<WorkoutSuggestion> {
        fun at(part: Double) = was.sessions.map { easyAtPaceOf(it, pace, part) }
        val run = at(share)
        // At slower paces the same distance takes longer than it did.
        val longest = minOf(FEW_RUNS_MAX_MIN - ROUNDING_MIN, minutes(was.sessions))
        return if (few) at(share * minOf(1.0, ratio(longest, minutes(run)))) else run
    }

    /** Puts what [lost] holds on the free days of [week], and takes it out of [lost]. */
    private fun fill(week: PlanWeek, lost: Amounts, pace: WorkoutSuggestion?): Boolean {
        var filled = false
        var running = week.days.count { planDayDate(limited, week, it) in edits || runsOf(listOf(it)) > 0 }
        val had = week.days.count { d -> old[planDayDate(limited, week, d)]?.day?.sessions.orEmpty().any(::isAdaptableRun) }
        val most = minOf(if (same) max(asked, had) else asked, if (few) FEW_RUNS_PER_WEEK else WEEK_DAYS)
        for ((date, day) in week.days.map { planDayDate(limited, week, it) to it }.sortedBy { it.first }) {
            val was = own(date, day).takeIf { running < most }
            if (pace != null && was != null && lost.runs > 0) {
                val back = shortEnough(was, pace, lost.share(was))
                if (back.any(::isAdaptableRun)) {
                    edits[date] = Edit(back, OWN_DAY)
                    lost.add(listOf(day.copy(sessions = back)), -1)
                    running++
                    filled = true
                }
            }
        }
        return filled
    }
}

/**
 * The days of a rebuilt [plan] close to the race with the [own] days in them, eased by [join] and within the guardrails. When
 * those would take a whole run away, a run no longer than in [before] keeps its share of so small a week instead. The last
 * step of disruptions.ts#easeHeldDays.
 */
@Suppress("LongParameterList") // the plan's state, passed explicitly
internal fun refilled(
    plan: TrainingPlan,
    own: OwnDays,
    before: TrainingPlan,
    progress: PlanProgress?,
    today: String,
    ctx: PlanGuardrailContext,
    join: (TrainingPlan) -> TrainingPlan
): Finalized {
    val full = join(own.plan)
    // A run that found a day in another week makes that week longer than the rebuild had it, not than it was.
    val base = if (own.moved) full else plan
    val strict = finalize(base, full, progress, today, ctx, known = plan)
    val kept = strict.plan.weeks.associate { it.weekNumber to runsOf(it.days) }
    if (strict.validation.valid && full.weeks.none { kept.getValue(it.weekNumber) < runsOf(it.days) }) return strict
    return finalize(base, full, progress, today, ctx, known = plan, saved = before).takeIf { it.validation.valid } ?: strict
}

/**
 * [eased], what [easeHeldDays] left of the rebuilt [plan] for a runner who is sore or was ill, with a few of the lost runs on
 * days of [before] that nothing holds any more: easy, short, and no longer than they were. Every other day stays as eased, or
 * gets shorter. Null when no run can go back within the guardrails. Mirrors disruptions.ts#keepFewRuns.
 */
@Suppress("LongParameterList") // the plan's state, passed explicitly
internal fun keepFewRuns(
    plan: TrainingPlan,
    eased: TrainingPlan,
    before: TrainingPlan,
    held: List<HeldDays>,
    progress: PlanProgress?,
    asOf: String,
    ctx: PlanGuardrailContext,
    join: (TrainingPlan) -> TrainingPlan
): Finalized? {
    val today = DateKeys.toDateKey(asOf)
    val easy = held + before.holds.orEmpty().filter { it.kind != PlanHoldKind.LIGHT }.map { it.asHeld(today) }
    val own = OwnDays(plan, eased, before, easy, today, ranEntries(plan, progress), few = true)
    val full = join(own.plan)
    val back = finalize(full, full, progress, today, ctx, known = plan, saved = before)
    fun runs(p: TrainingPlan) = p.weeks.sumOf { runsOf(it.days) }
    return back.takeIf { it.validation.valid && runs(it.plan) > runs(eased) }
}

/**
 * [now], a plan rebuilt close to the race for a healthy runner, with the running of [before] put back on its days until the
 * race: for a rebuild on other weekdays, where the smaller of the two on each day leaves less than either plan. All of it is
 * easy, no longer than it was and at the rebuilt paces, so no hard session comes back. A day that is hard in [now] stays as it
 * is, and so does a weekday the runner cannot run on. [join] eases the first days to the ones already run, and a run too big a
 * share of its week is cut to what that week holds. Null when no day goes back within the guardrails. The caller checks the
 * finished plan with [addsFindings]. Mirrors disruptions.ts#keepSavedDays.
 */
@Suppress("LongParameterList") // the plan's state, passed explicitly
internal fun keepSavedDays(
    now: TrainingPlan,
    before: TrainingPlan,
    progress: PlanProgress?,
    asOf: String,
    ctx: PlanGuardrailContext,
    join: (TrainingPlan) -> TrainingPlan
): Finalized? {
    val today = DateKeys.toDateKey(asOf)
    val ran = ranEntries(now, progress)
    val old = daysByDate(before)
    val off = now.goal.preferences?.unavailableDays.orEmpty()
    val race = DateKeys.toDateKey(now.goal.date ?: now.endDate ?: today)
    val ahead = daysByDate(now).filterKeys { it in today..race }.mapValues { it.value.day }
    // The race, or the last run before it, always has the paces of the rebuild.
    val pace = ahead.values.flatMap { it.sessions }.lastOrNull { isAdaptableRun(it) || it.type == WorkoutType.RACE } ?: return null
    fun own(date: String, day: PlanDay): List<WorkoutSuggestion>? {
        val was = old[date]?.day?.sessions.orEmpty()
        val hard = day.sessions.any { it.type == WorkoutType.RACE || hasHardWork(it) }
        val open = !hard && DateKeys.isoWeekday(date) !in off && editable(date, day, today, ran)
        return was.takeIf { open && it.any(::isAdaptableRun) && it.none { s -> s.type == WorkoutType.RACE } }
    }
    val edits = LinkedHashMap<String, Edit>()
    for ((date, day) in ahead) {
        own(date, day)?.let { was -> edits[date] = Edit(was.map { easyAtPaceOf(it, pace, 1.0) }, OWN_DAY) }
    }
    if (edits.isEmpty()) return null
    val full = join(applyEdits(now, edits, today, ran))
    return finalize(full, full, progress, today, ctx, known = now).takeIf { it.validation.valid }
}

/** True when [next] has a guardrail finding, an error or a warning, that [now] does not have. Mirrors disruptions.ts#addsFindings. */
internal fun addsFindings(now: TrainingPlan, next: TrainingPlan, ctx: PlanGuardrailContext): Boolean {
    fun found(p: TrainingPlan) = validatePlan(p, ctx).violations.map { it.severity to findingKey(it) }
    return !found(now).toSet().containsAll(found(next))
}

private fun minutes(sessions: List<WorkoutSuggestion>) = sessions.filter(::isAdaptableRun).sumOf(::minutesOf)

/** The number of runs, a race not counted. */
private fun runsOf(days: List<PlanDay>) = days.sumOf { it.sessions.count(::isAdaptableRun) }

private fun metres(day: PlanDay) = day.sessions.filter(::isAdaptableRun).sumOf { it.targetDistanceM ?: 0.0 }

private fun load(day: PlanDay) = day.sessions.filter(::isAdaptableRun).sumOf { it.targetTss ?: 0.0 }

/** The runs, distance and load of some days. */
private class Amounts {
    var runs = 0
        private set
    private var metres = 0.0
    private var load = 0.0

    /** How much of [day] fits in this. */
    fun share(day: PlanDay) = max(0.0, minOf(1.0, ratio(metres, metres(day)), ratio(load, load(day))))

    /** Adds the running of [days] ([sign] 1), or takes it off (-1). */
    fun add(days: List<PlanDay>, sign: Int) {
        runs += sign * runsOf(days)
        metres += sign * days.sumOf(::metres)
        load += sign * days.sumOf(::load)
    }

    fun addWhatIsLeft(lost: Amounts) {
        runs += max(0, lost.runs)
        metres += max(0.0, lost.metres)
        load += max(0.0, lost.load)
    }
}

/** [s] itself when it is an easy run at the fitness of [pace], else easy running at it within [share] of [s]. */
internal fun easyAtPaceOf(s: WorkoutSuggestion, pace: WorkoutSuggestion, share: Double): WorkoutSuggestion {
    val same = abs(thresholdFromSession(s) - thresholdFromSession(pace)) < PACE_EPS
    val asIs = same && share >= 1 && !hasHardWork(s)
    if (asIs || !isAdaptableRun(s)) return s
    return easyInstead(carryPaceAnchors(pace, s.copy(vdot = null, thresholdSpeedMps = null)), OWN_DAY, fraction = share)
}
