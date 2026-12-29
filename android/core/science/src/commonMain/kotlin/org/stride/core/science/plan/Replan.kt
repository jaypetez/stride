package org.stride.core.science.plan

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import org.stride.core.science.coach.makeSession
import org.stride.core.science.coach.resolveRaceDistanceM
import org.stride.core.science.coach.thresholdFromSession
import org.stride.core.science.model.AthleteProfile
import org.stride.core.science.model.DanielsPhase
import org.stride.core.science.model.GuardrailViolation
import org.stride.core.science.model.PlanDay
import org.stride.core.science.model.PlanHold
import org.stride.core.science.model.PlanHoldCause
import org.stride.core.science.model.PlanHoldKind
import org.stride.core.science.model.PlanKind
import org.stride.core.science.model.PlanMethodology
import org.stride.core.science.model.PlanPhase
import org.stride.core.science.model.PlanPreferences
import org.stride.core.science.model.PlanProgress
import org.stride.core.science.model.PlanProgressEntry
import org.stride.core.science.model.PlanSessionStatus
import org.stride.core.science.model.PlanValidation
import org.stride.core.science.model.PlanWeek
import org.stride.core.science.model.RaceGoal
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.model.WorkoutSuggestion
import org.stride.core.science.model.WorkoutType
import org.stride.core.science.util.DateKeys
import org.stride.core.science.util.jsRound
import org.stride.core.science.util.toFixed

/*
 * Re-plan the rest of a season from the athlete's current state without rewriting the past (PLAN-031). Mirrors
 * packages/core/src/coach/replan.ts (ported in PLAN-060).
 *
 * - Past is immutable: every day before asOf, and every later day with a completed or partial session, is kept as
 *   is, so its progress entries stay valid. Everything else from the current week on is regenerated.
 * - Start state from reality: the resolved current VDOT, the weekly km of the last 4 weeks and every run of the
 *   last 30 days, read by danielsPlanInputs.
 * - Season continuity: the remaining weeks keep the race date and are rebuilt by buildDanielsPlan over the weeks
 *   left, so allocateDanielsPhases and the taper run again. Missed load is never moved into later weeks.
 * - Guardrails: the joined plan passes validatePlan against the real runs, the rebuilt season passes
 *   validateDanielsPlan, and the remaining weeks pass the single-run spike rule (and, with a CTL seed, the ramp)
 *   against the real history. Repairs only ever touch regenerated days.
 * - A gentle join: the first rebuilt days are eased to the ones already run (JoinEaser): no second long run days later,
 *   and never more in 7 days than JoinLoad allows. Where that leaves no valid plan, an older plan keeps its weekdays
 *   (savedWeekdays); else the re-plan is refused.
 *
 * Pure and deterministic.
 */

/** Engineering default: bound the validate-and-repair passes over the joined plan. */
const val REPLAN_REPAIR_PASSES = 8

/** The longest replanReason kept (the schema cap). */
const val REPLAN_REASON_MAX = 500

private const val ERROR = "error"
private const val WARNING = "warning"
private const val RULE_RAMP = "ramp"
private const val RULE_LONG = "long_run_cap"
private const val TAPER_RULE_PREFIX = "daniels.taper"
private const val REALIZED_REST_THRESHOLD_MPS = 3.0

/** Session statuses that make a day history: the athlete ran it. */
private val RAN = setOf(PlanSessionStatus.COMPLETED, PlanSessionStatus.PARTIAL)

private val RUN_SPORTS = setOf("run", "trail_run", "treadmill_run")

/** A session finding names its day: "Week n day d: ...". */
private val SESSION_FINDING = Regex("""^Week \d+ day (\d)\b""")

/** Why a re-plan was refused. Mirrors replan.ts#ReplanErrorCode. */
@Serializable
enum class ReplanErrorCode {
    @SerialName("plan-finished")
    PLAN_FINISHED,

    @SerialName("misaligned")
    MISALIGNED,

    @SerialName("build-failed")
    BUILD_FAILED,

    @SerialName("guardrail-failed")
    GUARDRAIL_FAILED
}

/** A re-plan that cannot be made; [violations] is set for GUARDRAIL_FAILED. Mirrors replan.ts#ReplanError. */
class ReplanException(
    val code: ReplanErrorCode,
    message: String,
    val violations: List<GuardrailViolation> = emptyList()
) : IllegalStateException(message)

/** Mirrors replan.ts#ReplanOptions. */
data class ReplanOptions(
    /** The reference instant (ISO or YYYY-MM-DD): days before its date are history. */
    val asOf: String,
    /** The athlete's profile (the VDOT fallbacks of danielsPlanInputs). */
    val profile: AthleteProfile,
    /** Every real run the athlete has. */
    val runs: List<PlanHistoryRun>,
    /** Free-text reason, stored as replanReason. */
    val reason: String? = null,
    /** The resolved current VDOT (resolveCurrentVdot, PLAN-003). */
    val currentVdot: GivenVdot? = null,
    /** The training-estimate VDOT, for the resolver fallback. */
    val trainingVdot: Double? = null,
    /**
     * The athlete side of the guardrail context. seedCtl/seedAtl must be the fitness on the day before the current
     * week starts (see [replanWeekStart]); with them the remaining weeks get the CTL ramp cap over the real history.
     */
    val athleteContext: AthleteGuardrailContext? = null,
    /**
     * PLAN-033: a break the athlete is returning from. Its vdotFactor (DRF4 Table 9.1) multiplies [currentVdot] before
     * the rest is rebuilt; pass 1 when the resolver already applied it.
     */
    val gap: ReplanGap? = null,
    /**
     * Days a check-in holds: the rebuild gives none of them more than the plan had, and nothing hard. The holds saved in the
     * plan always count, without being passed here.
     */
    val held: List<HeldDays> = emptyList(),
    /**
     * The plan as the athlete has it, when the plan was regrouped for another race date: only its days say how much a held
     * day had. Null: the plan itself.
     */
    val before: TrainingPlan? = null,
    /** #1219: the last day an illness, an injury or pain stopped or eased, when the plan does not hold it (YYYY-MM-DD). */
    val easedUntil: String? = null,
    /** Take a lighter rebuild and cut no days (#1323): for a change after which the cut one would break the taper. */
    val uncut: Boolean = false
)

/** A training break a re-plan starts from (PLAN-033). Mirrors replan.ts#ReplanGap. */
@Serializable
data class ReplanGap(
    /** Whole days without training. */
    val days: Int,
    /** DRF4 ch. 9, Table 9.1 multiplier on the current VDOT (detrainingFactor), 0-1. */
    val vdotFactor: Double,
    /**
     * The break is over and this is the re-plan of a VDOT raise weeks later: only the join limit counts it. The runner is
     * well, so their days close to the race stay as for anyone else.
     */
    val raise: Boolean = false
)

/** The current VDOT after a break's Table 9.1 factor; unchanged without one. Mirrors replan.ts#gapVdot. */
internal fun gapVdot(v: GivenVdot?, gap: ReplanGap?): GivenVdot? {
    val vdot = v?.vdot ?: return v
    if (gap == null || !(gap.vdotFactor > 0) || gap.vdotFactor >= 1) return v
    return v.copy(vdot = toFixed(vdot * gap.vdotFactor, 1))
}

/** Mirrors replan.ts#ReplanResult. */
data class ReplanResult(
    /** The joined plan: kept history plus the regenerated remainder. */
    val plan: TrainingPlan,
    /** The progress for the joined plan: entries of kept days unchanged, regenerated keys dropped. */
    val progress: PlanProgress?,
    /** The joined plan's findings plus the rebuilt season's taper findings; findings on kept history are warnings. */
    val validation: PlanValidation,
    /** The builder inputs the remainder was built from. */
    val inputs: DanielsPlanInputs,
    /** The first day that may have been regenerated (YYYY-MM-DD). */
    val replannedFrom: String,
    /** 1-based number of the first week the builder rebuilt. */
    val fromWeek: Int,
    /** Dates of the days kept verbatim from the current week on. */
    val keptDays: List<String>,
    /** Dates of the regenerated days. */
    val regeneratedDays: List<String>,
    /** What the repair passes changed on regenerated days. */
    val repairs: List<GuardrailViolation>,
    /**
     * True when the rest could not be rebuilt and the saved plan is far too much for what the athlete has been running:
     * its days are eased, at their old paces.
     */
    val savedPlanEased: Boolean = false,
    /**
     * #1219: whether the rebuilt weeks have the longer long runs the runner asked for, and why not. Null without that wish,
     * and when the race is so close that the last of them is over.
     */
    val extraLongRuns: ExtraLongRuns? = null,
    /**
     * #1323: the plan as it would be without the cut of its first days, which held far more running than was run lately.
     * Null when nothing was cut for that. [trimmedDays] says which days it made lighter.
     */
    val untrimmed: TrainingPlan? = null
)

/** A plan day's date: its own, else the plan start plus its offset. Mirrors replan.ts#planDayDate. */
fun planDayDate(plan: TrainingPlan, week: PlanWeek, day: PlanDay): String =
    DateKeys.toDateKey(day.date ?: DateKeys.addDays(plan.startDate, (week.weekNumber - 1) * 7 + day.day - 1))

/** 0-based index of the week holding [date] (negative before the plan, >= weeks after it). */
private fun weekIndexOf(plan: TrainingPlan, date: String): Int =
    DateKeys.daysBetween(DateKeys.toDateKey(plan.startDate), date).floorDiv(7)

/** The first day of the week a re-plan as of [asOf] regenerates from. Mirrors replan.ts#replanWeekStart. */
fun replanWeekStart(plan: TrainingPlan, asOf: String): String {
    val idx = max(0, weekIndexOf(plan, DateKeys.toDateKey(asOf)))
    return DateKeys.addDays(DateKeys.toDateKey(plan.startDate), idx * 7)
}

/** Session keys with a completed or partial status (the athlete ran them). */
private fun ranKeys(plan: TrainingPlan, progress: PlanProgress?): Map<String, PlanProgressEntry> {
    if (progress == null || progress.planId != plan.id) return emptyMap()
    val out = LinkedHashMap<String, PlanProgressEntry>()
    for (e in progress.entries) if (e.status in RAN) out[e.key] = e
    return out
}

/** True when a day is history: before asOf, or holding a session the athlete ran. */
private fun isKeptDay(date: String, day: PlanDay, asOf: String, ran: Map<String, PlanProgressEntry>): Boolean =
    date < asOf || day.sessions.indices.any { sessionKey(date, it) in ran }

/**
 * Where a re-plan may start in DRF4 ch. 10's phases, from the weeks already behind the athlete: once phase II has
 * been reached phase I is not repeated, and once phase III has been reached the season goes on from III.
 * Mirrors replan.ts#replanEntryOptions.
 */
fun replanEntryOptions(pastWeeks: List<PlanWeek>): DanielsAllocationOptions {
    val phases = pastWeeks.mapNotNull { it.danielsPhase }.toSet()
    return when {
        DanielsPhase.III in phases || DanielsPhase.IV in phases -> DanielsAllocationOptions(startAtIII = true)
        DanielsPhase.II in phases -> DanielsAllocationOptions(skipPhaseI = true)
        else -> DanielsAllocationOptions()
    }
}

/**
 * A day as the athlete actually ran it, for the real-history checks: a run session shrinks to the matched
 * activity's distance (never grows), a session that was not run becomes rest. Only used for validation.
 */
private fun realizedDay(date: String, day: PlanDay, ran: Map<String, PlanProgressEntry>, threshold: Double): PlanDay {
    val sessions = mutableListOf<WorkoutSuggestion>()
    day.sessions.forEachIndexed { i, s ->
        if (s.type == WorkoutType.REST) {
            sessions += s
            return@forEachIndexed
        }
        val e = ran[sessionKey(date, i)] ?: return@forEachIndexed
        val planned = s.targetDistanceM ?: 0.0
        val actual = e.actualDistanceM
        if (actual == null || planned <= 0 || actual >= planned) {
            sessions += s
            return@forEachIndexed
        }
        val f = actual / planned
        sessions += s.copy(
            targetDistanceM = jsRound(actual),
            targetDurationSec = s.targetDurationSec?.let { jsRound(it * f) },
            targetTss = s.targetTss?.let { jsRound(it * f) },
            steps = null
        )
    }
    if (sessions.isEmpty()) sessions += makeSession(WorkoutType.REST, 0.0, threshold, date = date)
    return day.copy(sessions = sessions)
}

/** The day of a week's longest session by duration (rest and a race count as 0; the first wins ties), as long_run_cap reads it. */
private fun longestRunDay(week: PlanWeek): PlanDay? {
    var longestSec: Double? = null
    var longestDay: PlanDay? = null
    for (d in week.days) {
        for (s in d.sessions) {
            val sec = if (s.type == WorkoutType.REST || !isCappedSession(s)) 0.0 else (s.targetDurationSec ?: 0.0)
            if (longestSec == null || sec > longestSec) {
                longestSec = sec
                longestDay = d
            }
        }
    }
    return longestDay
}

/** Only the violations the real-history checks own: single-run spikes and the CTL ramp. */
private fun realHistoryErrors(v: PlanValidation, seeded: Boolean): List<GuardrailViolation> = v.violations.filter {
    it.severity == ERROR && (it.rule == LoadRules.SINGLE_RUN_SPIKE || (seeded && it.rule == RULE_RAMP))
}

/** The rank of an attempt that has lost the race: below every other. */
private const val NO_RACE_RANK = 4

/** One way of re-planning: rebuild from week index `from`, keeping history. */
@Suppress("LongParameterList") // the fields of the TS interface
private class Attempt(
    /** The try it came from. */
    val how: Try,
    val plan: TrainingPlan,
    val validation: PlanValidation,
    val errors: List<GuardrailViolation>,
    val keptDays: List<String>,
    val regenerated: Set<String>,
    val repairs: List<GuardrailViolation>,
    val inputs: DanielsPlanInputs,
    /** Eases the first days of a plan to the ones already run. */
    val join: (TrainingPlan) -> TrainingPlan,
    /** The jump left in the first days of a plan. */
    val jump: (TrainingPlan) -> List<GuardrailViolation>,
    /** What a plan asks too much of after the days as really run: a single-run spike, or the ramp. */
    val overHistory: (TrainingPlan) -> List<GuardrailViolation>,
    /** True when [join] made the rebuilt plan lighter. */
    val eased: Boolean,
    /** 1-based number of the first rebuilt week. */
    val fromWeek: Int,
    /** Errors left on kept days of later weeks (reported as warnings). */
    val historyFindings: Int,
    /** True when the repairs took all the running before the race out of the rebuilt days. */
    val emptied: Boolean,
    /** See [ReplanResult.extraLongRuns]. */
    val extraLongRuns: ExtraLongRuns? = null
) {
    /** See [ReplanResult.untrimmed]. */
    var untrimmed: TrainingPlan? = null

    /**
     * Prefer a clean result, then a valid one, then one the repairs left without a run. One without the plan's race is never
     * taken.
     */
    val rank: Int get() = when {
        errors.isNotEmpty() -> NO_RACE_RANK - 1
        emptied -> 2
        historyFindings > 0 -> 1
        else -> 0
    }
}

/**
 * One attempt to make: rebuild from week index [from] for [goal], with or without a [taper] cut to follow the join. [fit]:
 * also cut what the repairs leave just over a limit. [unchanged]: every day stays, because the plan and the athlete are as
 * they were. [trim]: the first days are cut to [REPLAN_HEAVY_OVER] of what was run lately (#1323).
 */
private data class Try(
    val from: Int,
    val goal: RaceGoal,
    val taper: Boolean,
    val fit: Boolean = false,
    val unchanged: Boolean = false,
    val trim: FirstDaysCut? = null
)

/** The attempts to rebuild [plan] from the week [c] or the next: as asked, with a smaller taper, for the [saved] goal. */
private fun rebuilds(plan: TrainingPlan, saved: RaceGoal?, c: Int): List<Try> =
    listOfNotNull(plan.goal to false, plan.goal to true, saved?.let { it to true })
        .flatMap { (goal, taper) -> listOf(Try(c, goal, taper), Try(c + 1, goal, taper)) }

/**
 * The goal with the weekdays an older plan was built on. Before #1162 a plan took a weekday as if its race were on a
 * Sunday, so its long run is on another day than asked. Moving it close to the race may leave no valid plan; then the
 * rest is built on the weekdays the athlete is running already, as when the re-plan is refused. Null for any other
 * plan, and when the athlete just changed the race day or the weekdays. Mirrors replan.ts#savedWeekdays.
 */
private fun savedWeekdays(before: TrainingPlan, plan: TrainingPlan, asOf: String): RaceGoal? {
    val date = plan.goal.date?.takeIf { plan.kind != PlanKind.BUILD } ?: return null
    if (before.goal.date != date || before.goal.preferences != plan.goal.preferences) return null
    val prefs = plan.goal.preferences ?: PlanPreferences()
    val race = DateKeys.isoWeekday(DateKeys.toDateKey(date))
    fun was(weekday: Int) = (weekday + race - 1) % WEEK_DAYS + 1
    val longs = plan.weeks.flatMap { w ->
        w.days.filter { d -> d.sessions.any { it.type == WorkoutType.LONG } }.map { planDayDate(plan, w, it) }
    }.filter { it >= asOf }.map { DateKeys.isoWeekday(it) }
    val was = was(prefs.longRunDay)
    if (longs.count { it == was } <= longs.count { it == prefs.longRunDay }) return null
    return plan.goal.copy(
        preferences = prefs.copy(
            longRunDay = was,
            qualityDays = prefs.qualityDays?.map(::was),
            unavailableDays = prefs.unavailableDays?.map(::was)
        )
    )
}

/**
 * Re-plan [plan] as of [opts].asOf: keep the history, rebuild the remaining weeks with the Daniels builder from the
 * athlete's real state, and validate the result. Throws [ReplanException] when the plan is over, does not end on
 * its race date, or cannot be made to validate.
 *
 * Two attempts, in order, and again with a smaller taper: rebuild from the current week, else rebuild from the next week
 * and keep the current week's remaining days as planned, re-checked (and repaired) against the real history. Mirrors replan.ts#replan.
 */
fun replan(plan: TrainingPlan, progress: PlanProgress?, opts: ReplanOptions): ReplanResult {
    val asOf = DateKeys.toDateKey(opts.asOf)
    // #1219: the longer long runs that cannot stay go first, also from the days that stay.
    val less = if (extraLongRunsPaused(plan, opts, asOf)) {
        dropExtraLongRuns(plan, progress, asOf)
    } else {
        dropLongRunsNearRace(plan, progress, asOf)
    }
    val normal = less.plan
    return replanFrom(normal, progress, opts.copy(before = opts.before?.let { if (it == plan) normal else it }), asOf)
}

/**
 * The last day without a longer long run (#1219): [EXTRA_LONG_RUN_WAIT_DAYS] days after the last day that a break, an illness,
 * an injury or pain stopped or eased. Null when there was none lately. A new plan waits as long after what [plan], the one it
 * replaces, knows of. Mirrors replan.ts#extraLongRunsNotUntil.
 */
fun extraLongRunsNotUntil(plan: TrainingPlan, progress: PlanProgress?, opts: ReplanOptions, asOf: String): String? {
    // The return from a long break is long, so the whole plan counts.
    val breaks = breaksOf(plan, progress, opts.runs, asOf, "").mapNotNull { heldAfterGap(it)?.to ?: it.lastDay }
    val holds = plan.holds.orEmpty().filter { it.cause == PlanHoldCause.PAIN || it.kind != PlanHoldKind.REST }.map { it.to }
    val last = (breaks + holds + opts.held.map { it.to } + listOfNotNull(opts.easedUntil)).maxOrNull()
    return listOfNotNull(
        last?.let { DateKeys.addDays(it, EXTRA_LONG_RUN_WAIT_DAYS) },
        waitAfterDaysOff(ExtraLongRunsHistory(realRuns(opts.runs, asOf), DateKeys.addDays(asOf, -1))),
        plan.longRunsNotUntil?.let(DateKeys::toDateKey)
    ).maxOrNull()
}

/**
 * The day of [extraLongRunsNotUntil] to keep in the plan while it is still ahead: for a plan that asks for them, and one that
 * was refused them while it waited, for the plan after it.
 */
private fun waitOf(plan: TrainingPlan, until: String?, asOf: String): String? =
    until?.takeIf { it >= asOf && (plan.goal.preferences?.extraLongRuns == true || plan.longRunsNotUntil != null) }

/** A plan an undo puts back, and why some longer long runs do not come back with it (empty when all do). */
data class RestoredPlan(val plan: TrainingPlan, val reasons: List<String> = emptyList())

/**
 * An undo puts [restored] back in place of [replaced]. That never brings a longer long run (#1219) back too soon or too long:
 * none stays up to [EXTRA_LONG_RUN_WAIT_DAYS] days after a break, an illness, an injury or pain that either plan, the history
 * or [opts] knows of, and the others keep their limits. Only shortens; [restored] itself for a plan without the option. Of
 * [opts] only the day, the runs, `held` and `easedUntil` count. Mirrors replan.ts#restoreLongRuns.
 */
fun restoreLongRuns(restored: TrainingPlan, replaced: TrainingPlan, progress: PlanProgress?, opts: ReplanOptions): RestoredPlan {
    val asks = restored.goal.preferences?.extraLongRuns == true
    if (!asks && restored.weeks.none { it.extraLongRun == true }) return RestoredPlan(restored)
    val asOf = DateKeys.toDateKey(opts.asOf)
    // Time off the undo takes back was planned, not run: a break shows in the runs.
    val pain = replaced.copy(holds = replaced.holds?.filter { it.cause != PlanHoldCause.TIME_OFF })
    val until = listOf(restored, pain).mapNotNull { extraLongRunsNotUntil(it, progress, opts, asOf) }.maxOrNull()
    val waits = waitOf(restored, until, asOf)?.let { restored.copy(longRunsNotUntil = it) } ?: restored
    val (less, why) = if (extraLongRunsPaused(restored, opts, asOf)) {
        FittedExtra(dropExtraLongRuns(waits, progress, asOf), EXTRA_LONG_RUNS_PAUSED)
    } else {
        fitExtraLongRuns(waits, progress, asOf, opts.runs)
    }
    if (less.plan == waits) return RestoredPlan(waits)
    val done = finalize(restored, less.plan, progress, asOf, guardCtx(DisruptionOptions(asOf, opts.runs), asOf))
    return RestoredPlan(done.plan, listOf(why).filter { less.reasons.isNotEmpty() })
}

/** Whether the runner is coming back from a break, an illness or pain, so no long run goes past the normal limits (#1219). */
private fun extraLongRunsPaused(plan: TrainingPlan, opts: ReplanOptions, asOf: String): Boolean =
    opts.gap?.raise == false || opts.held.isNotEmpty() ||
        plan.holds.orEmpty().any { it.to >= asOf && (it.cause == PlanHoldCause.PAIN || it.kind != PlanHoldKind.REST) }

@Suppress("ThrowsCount", "CyclomaticComplexMethod") // one throw per error code, and mirrors the TS function
private fun replanFrom(plan: TrainingPlan, progress: PlanProgress?, opts: ReplanOptions, asOf: String): ReplanResult {
    val weeks = plan.weeks.sortedBy { it.weekNumber }
    val c = max(0, weekIndexOf(plan, asOf))
    if (c >= weeks.size) {
        throw ReplanException(ReplanErrorCode.PLAN_FINISHED, "The plan is over: there are no weeks left to re-plan.")
    }
    val keeps = keepsDays(plan, opts, asOf)
    val tries = if (keeps) {
        listOf(Try(weeks.size, plan.goal, false, unchanged = true), Try(c, plan.goal, false), Try(c + 1, plan.goal, false))
    } else {
        rebuilds(plan, savedWeekdays(opts.before ?: plan, plan, asOf), c)
    }
    val now = replanState(plan, progress, opts, asOf, c)
    val (attempts, failed) = attempt(plan, weeks, opts, now, tries, keeps)
    val chosen = attempts.minByOrNull { it.rankFrom(asOf) }?.let { lighterWhenHeavy(it, attempts, plan, weeks, progress, opts, now) }
    val kept = if (keeps) attempts.first() else null
    val staysAsSaved = kept?.eased == false
    fun asSaved(days: Attempt) = checked(plan, progress, opts, asOf, days.asSaved(weeks))
    return try {
        when {
            chosen?.emptied != true -> null
            staysAsSaved -> asSaved(kept)
            else -> ownDays(plan, weeks, progress, opts, now, true)
        } ?: orLessRest(checked(plan, progress, opts, asOf, chosen ?: throw checkNotNull(failed)), plan, opts, asOf) {
            ownDays(plan, weeks, progress, opts, now, true)
        }
    } catch (e: ReplanException) {
        ownDays(plan, weeks, progress, opts, now, chosen?.emptied == true)
            ?: (if (staysAsSaved) null else easeSaved(plan, progress, opts, now, chosen?.plan))
                ?.let { it.copy(plan = restGoneRuns(it.plan, progress, asOf)) }
            // The plan as saved: its findings are warnings.
            ?: asSaved(kept ?: throw e)
    }
}

/** Engineering default: a healthy athlete whose race moves gets fewer days in a row without a run, when their own days allow it. */
private const val REPLAN_LONG_REST_DAYS = 7

/** The most days in a row without a run from [asOf] until the race (or the end) of [plan]. Mirrors replan.ts#longestRest. */
private fun longestRest(plan: TrainingPlan, asOf: String): Int {
    val end = DateKeys.toDateKey(plan.goal.date ?: plan.endDate ?: asOf)
    val days = sessionsByDate(plan)
    var row = 0
    var most = 0
    for (k in 0 until DateKeys.daysBetween(asOf, end)) {
        val runs = days[DateKeys.addDays(asOf, k)].orEmpty().any {
            it.type == WorkoutType.RACE || (isAdaptableRun(it) && (it.targetDistanceM ?: 0.0) >= REPLAN_GONE_RUN_M)
        }
        row = if (runs) 0 else row + 1
        most = max(most, row)
    }
    return most
}

/**
 * [done], or the plan with its [own] days when the limits of the days took the runs of the rebuild and left a healthy athlete
 * a week without one that they did not have.
 */
private fun orLessRest(
    done: ReplanResult,
    plan: TrainingPlan,
    opts: ReplanOptions,
    asOf: String,
    own: () -> ReplanResult?
): ReplanResult {
    val resting = longestRest(done.plan, asOf)
    val well = opts.held.isEmpty() && !inPain(plan, asOf)
    val rested = longestRest(opts.before ?: plan, asOf) >= REPLAN_LONG_REST_DAYS
    if (!well || rested || resting < REPLAN_LONG_REST_DAYS) return done
    return own()?.takeIf { longestRest(it.plan, asOf) < resting } ?: done
}

/**
 * [best], unless it is a clean try much heavier than what was run lately (#1323): then the same one with its first days cut,
 * or else the one of the [attempts] with the lightest first days that can be saved. Judged as it would be saved: time off
 * makes it lighter, and a run can go back on a day. Mirrors replan.ts's `notHeavy`.
 */
@Suppress("LongParameterList") // the state of the rebuild, passed explicitly
private fun lighterWhenHeavy(
    best: Attempt,
    attempts: List<Attempt>,
    plan: TrainingPlan,
    weeks: List<PlanWeek>,
    progress: PlanProgress?,
    opts: ReplanOptions,
    now: ReplanState
): Attempt {
    val asOf = now.asOf

    /** The plan as it would be saved, with its time off, held days and races; null when that is refused. */
    fun finished(a: Attempt): TrainingPlan? = try {
        checked(plan, progress, opts, asOf, a).plan
    } catch (_: ReplanException) {
        null
    }
    fun share(p: TrainingPlan) = heaviestShare(p, asOf, now.load)
    val full = if (best.rankFrom(asOf) == 0) finished(best) else null
    if (full == null || share(full) <= REPLAN_HEAVY_OVER + REPLAN_TRIM_TOLERANCE) return best

    fun cut(keepLong: Boolean) = trimmed(best, full, keepLong, plan, weeks, opts, now, ::finished)
    // With the long run as the longest of its week, or without that when a limit has no room for it.
    if (!opts.uncut) (cut(keepLong = true) ?: cut(keepLong = false))?.let { return it }
    var least = best to share(full)
    for (x in attempts.filter { it !== best && it.rankFrom(asOf) <= 1 }) {
        val its = finished(x)?.let(::share) ?: Double.POSITIVE_INFINITY
        if (its < least.second - REPLAN_LIGHTER_BY) least = x to its
    }
    return least.first
}

/**
 * [best], whose finished plan is [full], with its first days cut; null when that breaks a limit, weakens the taper, or leaves
 * them too heavy.
 */
@Suppress("LongParameterList") // the state of the rebuild, passed explicitly
private fun trimmed(
    best: Attempt,
    full: TrainingPlan,
    keepLong: Boolean,
    plan: TrainingPlan,
    weeks: List<PlanWeek>,
    opts: ReplanOptions,
    now: ReplanState,
    finished: (Attempt) -> TrainingPlan?
): Attempt? = try {
    val asOf = now.asOf
    val hold = mutableSetOf<String>()
    var less: Attempt
    var cut: TrainingPlan?
    do {
        val by = FirstDaysCut(sessionsByDate(full), hold.toSet(), keepLong)
        less = attemptReplan(plan, weeks, opts, now, best.how.copy(trim = by))
        cut = if (less.rankFrom(asOf) > 0) null else finished(less)
        // A repair that shortened a day may not be needed after the cut: that day then keeps to the length it had.
    } while (cut != null && hold.addAll(daysWithMore(full, cut, asOf)))
    val fits = cut != null && heaviestShare(cut, asOf, now.load) <= REPLAN_HEAVY_OVER + REPLAN_TRIM_TOLERANCE
    val safe = cut != null && daysWithMore(full, cut, asOf).isEmpty() && !weakensTaper(full, cut)
    // Only a rounding of the days: nothing to tell.
    less.takeIf { fits && safe }?.also { if (trimmedDays(cut!!, full).isNotEmpty()) it.untrimmed = full }
} catch (_: ReplanException) {
    null
}

private fun Attempt.rankFrom(asOf: String) = if (hasRace(plan, asOf)) rank else NO_RACE_RANK

/**
 * The attempts of [tries] up to the first that is good enough, and the first error of one that could not be made. Those that
 * also cut what the repairs leave just over a limit come last.
 */
@Suppress("LongParameterList") // the state of the rebuild, passed explicitly
private fun attempt(
    plan: TrainingPlan,
    weeks: List<PlanWeek>,
    opts: ReplanOptions,
    now: ReplanState,
    tries: List<Try>,
    keeps: Boolean
): Pair<List<Attempt>, ReplanException?> {
    var failed: ReplanException? = null
    val attempts = mutableListOf<Attempt>()
    fun make(fit: Boolean) {
        for ((i, next) in tries.withIndex()) {
            // With nothing to rebuild for, the days of a corrected plan stay, re-checked: a finding about a day already
            // done is no reason to rebuild them.
            if (attempts.any { it.rankFrom(now.asOf) <= (if (keeps || fit || i > 1) 1 else 0) }) break
            // A smaller taper only follows days that were eased.
            if (!next.taper || next.goal != plan.goal || attempts.any { it.eased }) {
                try {
                    attempts += attemptReplan(plan, weeks, opts, now, next.copy(fit = fit))
                } catch (e: ReplanException) {
                    failed = failed ?: e
                }
            }
        }
    }
    make(fit = false)
    // Nothing changed and the saved days are within the limit: they are no worse than they were.
    if (!keeps || attempts.first().eased) make(fit = true)
    return attempts to failed
}

/**
 * The plan with its own days, when only its race moved ([onlyMoved]); null when they do not pass either. The runs stay on
 * their dates and none is added, so a share of a week that ends on another day is a warning too.
 */
@Suppress("LongParameterList") // the state of the rebuild, passed explicitly
private fun ownDays(
    plan: TrainingPlan,
    weeks: List<PlanWeek>,
    progress: PlanProgress?,
    opts: ReplanOptions,
    now: ReplanState,
    emptied: Boolean
): ReplanResult? {
    if (!onlyMoved(plan, opts, now.asOf, emptied)) return null
    return try {
        val kept = attemptReplan(plan, weeks, opts, now, Try(weeks.size, plan.goal, false))
        checked(plan, progress, opts, now.asOf, if (kept.rank < 2) kept else kept.asSaved(kept.join(plan.copy(weeks = weeks)).weeks))
    } catch (_: ReplanException) {
        null
    }
}

/** What every attempt starts from: the athlete's real running and the limit it sets. Mirrors replan.ts#stateOf. */
private class ReplanState(
    val asOf: String,
    /** 0-based index of the current week. */
    val c: Int,
    val ran: Map<String, PlanProgressEntry>,
    /** Every run before [asOf] (the spike walker keeps its 30 days). */
    val realRuns: List<RecentRun>,
    val inputs: DanielsPlanInputs,
    val load: JoinLoad,
    val progress: PlanProgress?
)

private fun replanState(plan: TrainingPlan, progress: PlanProgress?, opts: ReplanOptions, asOf: String, c: Int): ReplanState {
    val ran = ranKeys(plan, progress)
    val realRuns = opts.runs
        .filter { it.distanceM > 0 && it.sportType in RUN_SPORTS && DateKeys.toDateKey(it.date) < asOf }
        .map { RecentRun(DateKeys.toDateKey(it.date), jsRound(it.distanceM)) }
        .sortedWith(compareBy<RecentRun> { it.date }.thenBy { it.distanceM })
    val inputs = danielsPlanInputs(
        DanielsPlanInputsParams(
            profile = opts.profile,
            runs = opts.runs,
            asOf = asOf,
            currentVdot = gapVdot(opts.currentVdot, opts.gap),
            trainingVdot = opts.trainingVdot
        )
    )
    return ReplanState(asOf, c, ran, realRuns, inputs, JoinLoad(plan, asOf, progress, realRuns, opts.gap != null), progress)
}

/**
 * The saved plan held to the limit of [JoinLoad], for when the rest cannot be rebuilt: refusing would leave a runner who
 * is coming back with more running than was refused. No 7 days of the first [REPLAN_JOIN_DAYS] x 2 days get more than the
 * limit or than [refused], the best attempt, had. Null when the saved plan is the lighter one, so that refusing is right,
 * and when the plan was changed for the re-plan ([ReplanOptions.before]): then the athlete keeps the plan they had.
 * Mirrors replan.ts#easeSaved.
 */
private fun easeSaved(
    plan: TrainingPlan,
    progress: PlanProgress?,
    opts: ReplanOptions,
    now: ReplanState,
    refused: TrainingPlan?
): ReplanResult? {
    val asOf = now.asOf
    if ((opts.before != null && opts.before !== plan) || !hasRace(plan, asOf)) return null
    val ahead = plan.weeks.flatMap { w -> w.days.map { planDayDate(plan, w, it) to it } }
    val open = ahead.filterNot { (date, d) -> isKeptDay(date, d, asOf, now.ran) }.map { it.first }.toSet()
    val load = refused?.let { now.load.atMost(sessionsByDate(it)) } ?: now.load
    fun join(p: TrainingPlan) = JoinEaser(p, open, open, asOf, now.ran, load).ease()
    val eased = join(plan)
    if (eased.weeks == plan.weeks) return null
    val ctx = guardCtx(DisruptionOptions(asOf, opts.runs, opts.athleteContext?.experienceLevel), asOf)
    val done = easeHeldDays(plan, plan, opts.held, progress, asOf, ctx, join = ::join) ?: finalize(plan, eased, progress, asOf, ctx)
    val replannedFrom = maxOf(asOf, DateKeys.toDateKey(plan.startDate))
    val reason = opts.reason?.trim()
    return ReplanResult(
        plan = done.plan.copy(
            revision = (plan.revision ?: 1) + 1,
            replannedFrom = replannedFrom,
            replanReason = reason?.takeIf { it.isNotEmpty() }?.take(REPLAN_REASON_MAX)
        ),
        progress = progress,
        validation = done.validation,
        inputs = now.inputs,
        replannedFrom = replannedFrom,
        fromWeek = plan.weeks.size + 1,
        keptDays = ahead.map { it.first }.filter { it >= replanWeekStart(plan, asOf) && it !in open }.sorted(),
        regeneratedDays = open.sorted(),
        repairs = emptyList(),
        savedPlanEased = true
    ).takeIf { done.validation.valid }
}

/** A plan never loses its race, whatever else would fit: true when [plan] has it, or has none still to come. */
private fun hasRace(plan: TrainingPlan, asOf: String): Boolean {
    val day = goalDateOf(plan) ?: return true
    return day < asOf || plan.weeks.any { w ->
        w.days.any { d -> planDayDate(plan, w, d) == day && d.sessions.any { it.type == WorkoutType.RACE } }
    }
}

/** True when [plan] has a run from [asOf] on, a race not counted. */
private fun runsAhead(plan: TrainingPlan, asOf: String) = plan.weeks.any { w ->
    w.days.any { d ->
        planDayDate(plan, w, d) >= asOf && d.sessions.any { isAdaptableRun(it) && (it.targetDistanceM ?: 0.0) >= REPLAN_GONE_RUN_M }
    }
}

/** The attempt that keeps every day, with [weeks], the days as they were saved, in place of its repaired ones. */
private fun Attempt.asSaved(weeks: List<PlanWeek>) = Attempt(
    how = how,
    plan = plan.copy(weeks = weeks),
    validation = validation.copy(
        valid = true,
        violations = validation.violations.map {
            if (it.severity == ERROR) it.copy(severity = WARNING, message = "${it.message} (as in the saved plan)") else it
        }
    ),
    errors = emptyList(),
    keptDays = keptDays,
    regenerated = regenerated,
    repairs = emptyList(),
    inputs = inputs,
    join = join,
    jump = jump,
    overHistory = overHistory,
    eased = eased,
    fromWeek = fromWeek,
    historyFindings = historyFindings,
    emptied = false,
    extraLongRuns = extraLongRuns
)

/** The result of [chosen], with the races, time off and holds of the plan. Throws when it is not safe. */
@Suppress("ThrowsCount") // one per error, as in the TS function
private fun checked(
    plan: TrainingPlan,
    progress: PlanProgress?,
    opts: ReplanOptions,
    asOf: String,
    chosen: Attempt
): ReplanResult {
    if (chosen.errors.isNotEmpty()) {
        throw ReplanException(
            ReplanErrorCode.GUARDRAIL_FAILED,
            "The re-planned weeks do not pass the guardrails:\n" + chosen.errors.joinToString("\n") { "${it.rule}: ${it.message}" },
            chosen.errors
        )
    }
    if (!hasRace(chosen.plan, asOf)) {
        throw ReplanException(ReplanErrorCode.BUILD_FAILED, "The remaining weeks have no room for the race.")
    }
    // Tune-up races, time off and pain holds outlive the rebuild (no-op without any).
    val joined = keepOnReplan(plan, chosen.plan, progress, asOf, opts)
    val before = opts.before ?: plan
    val limit = onlyEases(before, plan, progress, opts, asOf)
    val limits = guardCtx(DisruptionOptions(asOf, opts.runs, opts.athleteContext?.experienceLevel), asOf)
    val kept = withinLimit(before, chosen, joined, limit, progress, asOf, limits)
    val errors = kept?.let { k ->
        k.validation.violations.filter { it.severity == ERROR && !k.validation.valid } + chosen.jump(k.plan)
    }.orEmpty()
    if (errors.isNotEmpty()) {
        throw ReplanException(
            ReplanErrorCode.GUARDRAIL_FAILED,
            "The re-planned weeks do not pass the guardrails:\n" + errors.joinToString("\n") { "${it.rule}: ${it.message}" },
            errors
        )
    }
    val stayed = kept?.takeIf { limit.most == DayLimit.PLANNED }
        ?.let { stayedDays(before, chosen.plan, it.plan) }.orEmpty()
    val regenerated = chosen.regenerated - stayed
    val last = finished(kept?.plan ?: chosen.plan, before, progress, asOf, chosen, limits)
    return ReplanResult(
        plan = last.plan,
        progress = replanProgress(chosen.plan, progress, regenerated),
        validation = (last.validation ?: kept?.validation ?: chosen.validation).copy(repaired = chosen.repairs.isNotEmpty()),
        inputs = chosen.inputs,
        replannedFrom = chosen.plan.replannedFrom ?: asOf,
        fromWeek = chosen.fromWeek,
        keptDays = (chosen.keptDays + stayed).sorted(),
        regeneratedDays = regenerated.sorted(),
        repairs = chosen.repairs,
        extraLongRuns = chosen.extraLongRuns,
        untrimmed = chosen.untrimmed
    )
}

/** A finished plan. [validation] is that of the plan with the rest days after a long run, null when none changed. */
private class Finished(val plan: TrainingPlan, val validation: PlanValidation?)

/** The last steps on [plan]. They can rest a day, and so change what the week's findings are. */
@Suppress("LongParameterList") // the state of the rebuild, passed explicitly
private fun finished(
    plan: TrainingPlan,
    before: TrainingPlan,
    progress: PlanProgress?,
    asOf: String,
    chosen: Attempt,
    ctx: PlanGuardrailContext
): Finished {
    val free = restNewDaysOff(plan, before, progress, asOf, chosen.fromWeek, ctx)
    val rested = restAfterLongRun(free, before, progress, asOf, ctx, chosen.overHistory)
    return Finished(restOwnDays(restGoneRuns(rested.plan, progress, asOf), progress, asOf), rested.validation)
}

/** Engineering default: the days after a long run on which a rest day of the saved plan stays one (#1314). */
const val REPLAN_REST_AFTER_LONG_DAYS = 7

/**
 * The day of the last long run of [plan] that was run, on that day or one near it, up to [asOf]. Mirrors
 * replan.ts#lastLongRunDone.
 */
private fun lastLongRunDone(plan: TrainingPlan, progress: PlanProgress?, runs: List<RecentRun>, asOf: String): String? {
    val ran = ranKeys(plan, progress)
    val done = metresRunByDay(plan, progress, runs)
    fun dayOf(date: String, i: Int, s: WorkoutSuggestion): String? {
        val key = sessionKey(date, i)
        if (key in ran) return done.doneElsewhere[key] ?: date
        // Not matched to its session: the longest run of its day or the days beside it, when that is long enough.
        val near = (-MATCH_WINDOW_DAYS..MATCH_WINDOW_DAYS).map { DateKeys.addDays(date, it) }.maxBy { done.byDay[it] ?: 0.0 }
        return near.takeIf { (done.byDay[it] ?: 0.0) >= (s.targetDistanceM ?: Double.POSITIVE_INFINITY) / 2 }
    }
    return sessionsByDate(plan)
        .flatMap { (date, ss) -> ss.mapIndexedNotNull { i, s -> if (s.type == WorkoutType.LONG) dayOf(date, i, s) else null } }
        .filter { it <= asOf }
        .maxOrNull()
}

/**
 * True when [next] runs on other days than [goal]: another number of them, long-run day or days off. Mirrors
 * replan.ts#choseOtherDays.
 */
private fun choseOtherDays(goal: RaceGoal, next: RaceGoal): Boolean {
    fun days(g: RaceGoal) = (g.preferences ?: PlanPreferences())
        .let { Triple(it.runDaysPerWeek, it.longRunDay, it.unavailableDays.orEmpty().sorted()) }
    return days(goal) != days(next)
}

/**
 * Engineering default: a run on a rest day of the saved plan goes when, with it, some 7 days that hold it have more than this
 * many times the most run in any 7 of the last [REPLAN_REST_LOOKBACK_DAYS] days (#1314). A choice, not a measured limit: the
 * common rule of thumb of 10% more in a week.
 */
const val REPLAN_REST_OVER = 1.1

/** Engineering default: the days whose biggest 7 days [REPLAN_REST_OVER] is held against, four weeks. */
const val REPLAN_REST_LOOKBACK_DAYS = 28

/** Engineering default: in this many days before the race no rest day is forced; the taper is as it was built (#1314). */
const val REPLAN_REST_BEFORE_RACE_DAYS = 7

/** Why a run stays on a day the saved plan had rest. Mirrors replan.ts#RunStays. */
internal enum class RunStays {
    /** The race is close. */
    RACE_WEEK,

    /** It is the long run of its week. */
    LONG_RUN,

    /** No 7 days are too heavy with it. */
    NOT_HEAVY,

    /** The plan without it breaks a limit. */
    LIMIT,

    /** The plan without it has [REPLAN_LONG_REST_DAYS] days in a row without a run. */
    WEEK_WITHOUT_RUN,

    /** The plan without it has less in another week. */
    OTHER_WEEK
}

/** A plan with one more rest day, or why the run of that day has to stay. */
internal class RestedDay(val plan: TrainingPlan, val validation: PlanValidation?, val stays: RunStays?)

/**
 * True when some 7 days that hold [day] are over [REPLAN_REST_OVER] times what was run lately. Mirrors
 * replan.ts#heavyAround.
 */
private fun heavyAround(plan: TrainingPlan, day: String, progress: PlanProgress?, asOf: String, runs: List<RecentRun>): Boolean {
    val done = metresRunByDay(plan, progress, runs)
    val ahead = sessionsByDate(plan)

    /** A session of today or tomorrow that was run yesterday is not still ahead. */
    fun left(date: String) = ahead[date].orEmpty()
        .filterIndexed { i, s -> isAdaptableRun(s) && sessionKey(date, i) !in done.doneElsewhere }
    fun dayM(date: String): Double =
        if (date < asOf) done.byDay[date] ?: 0.0 else left(date).sumOf { it.targetDistanceM ?: 0.0 }

    /** The metres of the 7 days up to [last]. */
    fun sevenM(last: String) = (0..6).sumOf { dayM(DateKeys.addDays(last, -it)) }
    val most = (1..REPLAN_REST_LOOKBACK_DAYS).maxOf { sevenM(DateKeys.addDays(asOf, -it)) }
    return (0..6).any { sevenM(DateKeys.addDays(day, it)) > REPLAN_REST_OVER * most }
}

/**
 * True when every week of [plan] but that of [day] has all its running in [next], from [asOf] on. Mirrors
 * replan.ts#sparesOtherWeeks.
 */
private fun sparesOtherWeeks(plan: TrainingPlan, next: TrainingPlan, day: String, asOf: String): Boolean {
    val now = sessionsByDate(next)
    fun keeps(s: WorkoutSuggestion, after: WorkoutSuggestion?): Boolean {
        val m = s.targetDistanceM ?: 0.0
        if (!isAdaptableRun(s) || m < REPLAN_GONE_RUN_M) return true
        return after?.type == s.type && (after.targetDistanceM ?: 0.0) >= m - SAME_RUN_M
    }
    return plan.weeks.all { w ->
        val dates = w.days.map { planDayDate(plan, w, it) }
        day in dates || w.days.zip(dates).filter { (_, date) -> date >= asOf }.all { (d, date) ->
            d.sessions.withIndex().all { (n, s) -> keeps(s, now[date]?.getOrNull(n)) }
        }
    }
}

/**
 * [plan] with rest on [day], when its run makes some 7 days too heavy: its running goes nowhere else, and other runs of its
 * week may get shorter or go. [RestedDay.stays] says why the run has to stay instead; null when [day] has no run to rest.
 * Mirrors replan.ts#restOneDay.
 */
@Suppress("LongParameterList") // the state of the rebuild, passed explicitly
internal fun restOneDay(
    plan: TrainingPlan,
    day: String,
    progress: PlanProgress?,
    asOf: String,
    ctx: PlanGuardrailContext,
    overHistory: (TrainingPlan) -> List<GuardrailViolation> = { emptyList() }
): RestedDay? {
    val why = "Rest: your plan had a rest day here, after your long run."
    val rested = restRuns(plan, progress, asOf, why) { _, date, _ -> date == day }
    if (rested == plan) return null
    val race = plan.goal.date?.takeIf { it.isNotEmpty() }?.let { DateKeys.daysBetween(day, DateKeys.toDateKey(it)) }
    val early = when {
        race != null && race in 0..REPLAN_REST_BEFORE_RACE_DAYS -> RunStays.RACE_WEEK
        sessionsByDate(plan)[day].orEmpty().any { it.type == WorkoutType.LONG } -> RunStays.LONG_RUN
        !heavyAround(plan, day, progress, asOf, ctx.recentRuns.orEmpty()) -> RunStays.NOT_HEAVY
        else -> null
    }
    if (early != null) return RestedDay(plan, null, early)
    val done = finalize(plan, rested, progress, asOf, ctx)
    val resting = longestRest(done.plan, asOf)
    val stays = when {
        !done.validation.valid || overHistory(done.plan).size > overHistory(plan).size -> RunStays.LIMIT
        resting >= REPLAN_LONG_REST_DAYS && resting > longestRest(plan, asOf) -> RunStays.WEEK_WITHOUT_RUN
        sparesOtherWeeks(plan, done.plan, day, asOf) -> null
        else -> RunStays.OTHER_WEEK
    }
    return RestedDay(done.plan, done.validation, stays)
}

/**
 * [plan] with the rest days of [before], the plan the athlete had, in the [REPLAN_REST_AFTER_LONG_DAYS] days after the long
 * run they did last (#1314): a rebuilt week lies on other days and could take them. Only a day that makes some 7 days too
 * heavy goes back to rest, and not when [restOneDay] says its run has to stay. None does when the athlete chose other days.
 * Mirrors replan.ts#restAfterLongRun.
 */
@Suppress("LongParameterList") // the state of the rebuild, passed explicitly
private fun restAfterLongRun(
    plan: TrainingPlan,
    before: TrainingPlan,
    progress: PlanProgress?,
    asOf: String,
    ctx: PlanGuardrailContext,
    overHistory: (TrainingPlan) -> List<GuardrailViolation>
): Finished {
    val none = Finished(plan, null)
    if (choseOtherDays(before.goal, plan.goal)) return none
    val last = lastLongRunDone(before, progress, ctx.recentRuns.orEmpty(), asOf) ?: return none
    val was = sessionsByDate(before)
    fun rests(day: String) = day >= asOf && was[day]?.none { isAdaptableRun(it) || it.type == WorkoutType.RACE } == true
    val days = (1..REPLAN_REST_AFTER_LONG_DAYS).map { DateKeys.addDays(last, it) }.filter(::rests)
    return days.fold(none) { done, day ->
        val next = restOneDay(done.plan, day, progress, asOf, ctx, overHistory)
        if (next == null || next.stays != null) done else Finished(next.plan, next.validation)
    }
}

/** [plan] with rest in place of the runs ahead that [which] picks, none on a day already run. Mirrors replan.ts#restRuns. */
private fun restRuns(
    plan: TrainingPlan,
    progress: PlanProgress?,
    asOf: String,
    why: String,
    which: (WorkoutSuggestion, String, PlanWeek) -> Boolean
): TrainingPlan {
    val ran = ranKeys(plan, progress)
    fun rest(s: WorkoutSuggestion, date: String) =
        makeSession(WorkoutType.REST, 0.0, thresholdFromSession(s), date = date, rationale = why)
    val weeks = plan.weeks.map { w ->
        val days = w.days.map { d ->
            val date = planDayDate(plan, w, d)
            fun goes(s: WorkoutSuggestion) = isAdaptableRun(s) && which(s, date, w)
            val kept = d.sessions.none(::goes) || isKeptDay(date, d, asOf, ran)
            if (kept) d else d.copy(sessions = d.sessions.map { if (goes(it)) rest(it, date) else it })
        }
        if (days == w.days) w else danielsWeekTotals(w.copy(days = days))
    }
    return plan.copy(weeks = weeks)
}

/**
 * [plan] without the runs ahead on a weekday the athlete just took off. When only the weeks from [fromWeek] on could be rebuilt,
 * this week still has them. Today's own run stays, and so do a race, a weekday that was off before (the athlete put that run
 * there) and all of them when the week without them breaks a limit. Mirrors replan.ts#restNewDaysOff.
 */
@Suppress("LongParameterList") // the state of the rebuild, passed explicitly
private fun restNewDaysOff(
    plan: TrainingPlan,
    before: TrainingPlan,
    progress: PlanProgress?,
    asOf: String,
    fromWeek: Int,
    ctx: PlanGuardrailContext
): TrainingPlan {
    val was = before.goal.preferences?.unavailableDays.orEmpty()
    val off = plan.goal.preferences?.unavailableDays.orEmpty() - was.toSet()
    val rested = restRuns(plan, progress, asOf, "Rest: you no longer run on this day of the week.") { _, date, w ->
        w.weekNumber < fromWeek && date > asOf && DateKeys.isoWeekday(date) in off
    }
    if (rested == plan) return plan
    val next = easeAfterLongRuns(rested, asOf, ranKeys(rested, progress))
    val fits = acceptedFindings(next, progress, asOf, ctx, rebuiltFrom = before) != null
    return if (fits) next else plan
}

/** True when this rests [asOf] for severe pain: only that rests [PAIN_STOP_DAYS]. Mirrors replan.ts#stopsRunning. */
fun PlanHold.stopsRunning(asOf: String): Boolean = asOf in from..to && kind == PlanHoldKind.REST &&
    cause == PlanHoldCause.PAIN && DateKeys.daysBetween(from, to) >= PAIN_STOP_DAYS - 1

/** The lost runs a re-plan close to the race puts back on other days the athlete had a run on. */
private enum class Refill { NONE, FEW, ALL }

/**
 * Which lost runs a re-plan close to the race may put back. None while fever or severe pain stops running. A runner who is
 * sore or was ill gets a few back when they changed the plan themself: re-planning it as it is only ever eases it. Mirrors
 * replan.ts#refillOf.
 */
private fun refillOf(before: TrainingPlan, plan: TrainingPlan, held: List<HeldDays>, asOf: String): Refill {
    val stopped = held.any { it.stop } || before.holds.orEmpty().any { it.stopsRunning(asOf) }
    return when {
        held.isEmpty() && !inPain(before, asOf) -> Refill.ALL
        stopped || plan === before -> Refill.NONE
        else -> Refill.FEW
    }
}

/** True when [plan] holds days for pain, from [asOf] on, by more than leaving out the hard work. Mirrors replan.ts#inPain. */
private fun inPain(plan: TrainingPlan, asOf: String): Boolean =
    plan.holds.orEmpty().any { it.cause == PlanHoldCause.PAIN && it.kind != PlanHoldKind.LIGHT && it.to >= asOf }

/**
 * Engineering default: a run ahead of less than this is a rest day. A long run that has what is left of its week to itself is
 * always over its share of it, so the repair cuts it until a few metres are left, or less (#1201).
 */
const val REPLAN_GONE_RUN_M = 100.0

/**
 * [plan] with rest in place of the runs that were cut to nothing. It is the last step, on the plan already chosen and checked:
 * resting them sooner changes which rebuild passes, and so other days. Mirrors replan.ts#restGoneRuns.
 */
private fun restGoneRuns(plan: TrainingPlan, progress: PlanProgress?, asOf: String): TrainingPlan =
    restRuns(plan, progress, asOf, "Rest: this week has too little running left for a long run.") { s, _, _ ->
        s.targetDistanceM?.let { it < REPLAN_GONE_RUN_M } == true
    }

/** [plan] without the reason of an easy run on the days ahead that a later step cut to rest (#1216). Mirrors replan.ts#restOwnDays. */
private fun restOwnDays(plan: TrainingPlan, progress: PlanProgress?, asOf: String): TrainingPlan {
    val ran = ranKeys(plan, progress)
    fun wrong(s: WorkoutSuggestion) = s.type == WorkoutType.REST && s.rationale == OWN_DAY
    fun reasoned(s: WorkoutSuggestion) = if (wrong(s)) s.copy(rationale = "Rest: no run fits on this day so close to the race.") else s
    val weeks = plan.weeks.map { w ->
        w.copy(
            days = w.days.map { d ->
                val stays = d.sessions.none(::wrong) || isKeptDay(planDayDate(plan, w, d), d, asOf, ran)
                if (stays) d else d.copy(sessions = d.sessions.map(::reasoned))
            }
        )
    }
    return plan.copy(weeks = weeks)
}

/** [joined], the plan [chosen] with its races and holds, eased to [limit] and, when that is not enough, to its strict form. */
@Suppress("LongParameterList") // the state of the rebuild, passed explicitly
private fun withinLimit(
    before: TrainingPlan,
    chosen: Attempt,
    joined: Finalized?,
    limit: Limit,
    progress: PlanProgress?,
    asOf: String,
    ctx: PlanGuardrailContext
): Finalized? {
    // A run the athlete loses to the limit of its day goes to another of their days.
    val refill = limit.refill == Refill.ALL
    fun easedTo(most: DayLimit, fill: Boolean): Finalized? {
        val plan = joined?.plan ?: chosen.plan
        return easeHeldDays(plan, limit.before, limit.held, progress, asOf, ctx, most, fill, chosen.join) ?: joined
    }

    fun eased(most: DayLimit): Finalized? {
        val full = easedTo(most, refill)
        // No run goes back where the first days have no room for it.
        return if (refill && full != null && chosen.jump(full.plan).isNotEmpty()) easedTo(most, false) else full
    }
    val first = if (joined?.validation?.valid == false) joined else eased(limit.most)
    // A day that had to be cut is no longer the day as it was: it does not keep the old paces next to the new ones.
    val mixed = limit.most == DayLimit.PLANNED && first != null && mixesPaces(before, chosen.plan, first.plan)
    val more = limit.close && asksMore(before, first?.plan ?: chosen.plan, asOf)
    val kept = if (mixed || more) eased(DayLimit.WORK) else first
    return withRunsBack(before, chosen, kept, joined?.plan ?: chosen.plan, limit, progress, asOf, ctx) ?: kept
}

/** [kept] with the runs [limit] lets go back; null when none does. */
@Suppress("LongParameterList") // the state of the rebuild, passed explicitly
private fun withRunsBack(
    before: TrainingPlan,
    chosen: Attempt,
    kept: Finalized?,
    rebuilt: TrainingPlan,
    limit: Limit,
    progress: PlanProgress?,
    asOf: String,
    ctx: PlanGuardrailContext
): Finalized? = when (limit.refill) {
    Refill.NONE -> null
    Refill.FEW -> kept?.let { withFewRuns(it, rebuilt, chosen, limit, progress, asOf, ctx) }
    Refill.ALL -> if (limit.savedDays) withSavedDays(kept, rebuilt, before, chosen, progress, asOf, ctx) else null
}

/**
 * Engineering default: a healthy runner's plan rebuilt close to the race with less than this share of the running it had on the
 * days the runner can still run, gets that back as easy running (#1214).
 */
const val LIGHT_REPLAN_SHARE = 0.75

/** The running of [plan] from [asOf] on (m), the race and the weekdays in [off] not counted. */
private fun metresAhead(plan: TrainingPlan, asOf: String, off: List<Int>): Double = sessionsByDate(plan)
    .filterKeys { it >= asOf && DateKeys.isoWeekday(it) !in off }.values.flatten()
    .filter(::isAdaptableRun).sumOf { it.targetDistanceM ?: 0.0 }

/**
 * True when [next] asks for less running than [goal]: an earlier or shorter race, a slower time or fewer running days.
 * Mirrors replan.ts#asksForLess.
 */
private fun asksForLess(goal: RaceGoal, next: RaceGoal): Boolean {
    fun days(g: RaceGoal) = (g.preferences ?: PlanPreferences()).runDaysPerWeek
    fun date(g: RaceGoal) = g.date?.let(DateKeys::toDateKey).orEmpty()
    return days(next) < days(goal) ||
        date(next) < date(goal) ||
        resolveRaceDistanceM(next) < resolveRaceDistanceM(goal) ||
        (next.goalTimeSec ?: 0.0) > (goal.goalTimeSec ?: 0.0)
}

/**
 * [kept], or [rebuilt] when nothing had to be held, with the easy running of the saved days back when it is far lighter than
 * they were, see [keepSavedDays]; null when it is not, when the runner asked for less, or when the days do not fit.
 */
@Suppress("LongParameterList") // the state of the rebuild, passed explicitly
private fun withSavedDays(
    kept: Finalized?,
    rebuilt: TrainingPlan,
    before: TrainingPlan,
    chosen: Attempt,
    progress: PlanProgress?,
    asOf: String,
    ctx: PlanGuardrailContext
): Finalized? {
    val passes = kept == null || (kept.validation.valid && chosen.jump(kept.plan).isEmpty())
    val now = kept?.plan ?: rebuilt
    fun running(p: TrainingPlan) = metresAhead(p, asOf, rebuilt.goal.preferences?.unavailableDays.orEmpty())
    val light = running(now) < LIGHT_REPLAN_SHARE * running(before)
    if (!passes || !light || asksForLess(before.goal, rebuilt.goal)) return null
    fun finish(p: TrainingPlan) = finished(p, before, progress, asOf, chosen, ctx).plan
    return keepSavedDays(now, before, progress, asOf, ctx, chosen.join)?.takeIf {
        running(it.plan) > running(now) && chosen.jump(it.plan).isEmpty() && chosen.overHistory(it.plan).isEmpty() &&
            !asksMore(before, it.plan, asOf) && !mixesPaces(before, chosen.plan, it.plan) &&
            !addsFindings(finish(now), finish(it.plan), ctx)
    }
}

/** [kept] with a few of the runs a sore or recovering runner lost, see [keepFewRuns]; null when none can go back. */
@Suppress("LongParameterList") // the state of the rebuild, passed explicitly
private fun withFewRuns(
    kept: Finalized,
    rebuilt: TrainingPlan,
    chosen: Attempt,
    limit: Limit,
    progress: PlanProgress?,
    asOf: String,
    ctx: PlanGuardrailContext
): Finalized? {
    if (!kept.validation.valid || chosen.jump(kept.plan).isNotEmpty()) return null
    val back = keepFewRuns(rebuilt, kept.plan, limit.before, limit.held, progress, asOf, ctx, chosen.join)
    return back?.takeIf { chosen.jump(it.plan).isEmpty() }
}

/** The dates [rebuilt] had another day for, that are in [plan] as they were in [before]. Mirrors replan.ts#stayedDays. */
private fun stayedDays(before: TrainingPlan, rebuilt: TrainingPlan, plan: TrainingPlan): Set<String> {
    val was = sessionsByDate(before)
    val built = sessionsByDate(rebuilt)
    return sessionsByDate(plan).filter { (date, day) -> day == was[date] && day != built[date] }.keys
}

/**
 * True when a day of [plan] that is neither as in [before] nor as [rebuilt] made it has another VDOT than there.
 * Mirrors replan.ts#mixesPaces.
 */
private fun mixesPaces(before: TrainingPlan, rebuilt: TrainingPlan, plan: TrainingPlan): Boolean {
    val was = sessionsByDate(before)
    val built = sessionsByDate(rebuilt)
    return sessionsByDate(plan).any { (date, day) ->
        day != was[date] && day.withIndex().any { (i, s) -> s.vdot != null && s.vdot != (built[date]?.getOrNull(i)?.vdot ?: s.vdot) }
    }
}

/** True when nothing a re-plan of a corrected [plan] builds from has changed. Mirrors keepsDays in replan.ts#replan. */
private fun keepsDays(plan: TrainingPlan, opts: ReplanOptions, asOf: String): Boolean {
    val vdot = opts.currentVdot?.vdot
    val asked = (opts.before != null && opts.before !== plan) || opts.gap != null || opts.held.isNotEmpty()
    return !asked && (vdot == null || vdot == planTrainingVdot(plan, asOf)) && stillBuiltFor(plan, asOf) != null
}

/** True when the race of [goal] is too close for a new taper. */
private fun raceIsClose(goal: RaceGoal, asOf: String): Boolean {
    val date = goal.date?.takeIf { it.isNotEmpty() } ?: return false
    return DateKeys.daysBetween(asOf, DateKeys.toDateKey(date)) < newRaceMinDays(resolveRaceDistanceM(goal))
}

/**
 * The race day the training was built for, once it is re-planned as of [asOf]. With less time than a taper needs, a
 * re-plan cannot build for the race date it has, so the earlier one stays; with enough time there is nothing to keep.
 * Mirrors replan.ts#stillBuiltFor.
 */
private fun stillBuiltFor(plan: TrainingPlan, asOf: String): String? = plan.raceBuiltFor?.takeIf {
    it.isNotEmpty() && plan.kind != PlanKind.BUILD && raceIsClose(plan.goal, asOf)
}

/** What a rebuild is held to: [before] and [held] as easeHeldDays reads them. */
private class Limit(
    val before: TrainingPlan,
    val held: List<HeldDays>,
    val most: DayLimit = DayLimit.LENGTH,
    /** The race is too close for a new taper. */
    val close: Boolean = false,
    /** The lost runs that go to other days. */
    val refill: Refill = Refill.NONE,
    /** The saved days may get their running back, see [withSavedDays]. */
    val savedDays: Boolean = false
)

/**
 * With no time left for a new taper a re-plan only ever eases the training: no day until the race gets more than [before],
 * the plan the athlete has, had on it, and no day after the race day it had anything hard. [next] is the plan with its new
 * goal. A plan whose race was brought forward is eased already, so a day that would get longer is run easy, as it is after a
 * break or for a runner who is held; any other plan keeps that day as it was. [before] itself when the race is far enough
 * away. Mirrors replan.ts#onlyEases.
 */
private fun onlyEases(before: TrainingPlan, next: TrainingPlan, progress: PlanProgress?, opts: ReplanOptions, asOf: String): Limit {
    val held = opts.held
    // A raise that comes after a break is no return from it.
    val returning = opts.gap?.raise == false
    val race = before.goal.date?.takeIf { it.isNotEmpty() && before.kind != PlanKind.BUILD }?.let(DateKeys::toDateKey)
    if (race == null || !raceIsClose(next.goal, asOf)) return Limit(before, held)
    val date = DateKeys.toDateKey(next.goal.date!!)
    val refill = if (returning) Refill.NONE else refillOf(before, next, held, asOf)
    val light = PlanHold(asOf, DateKeys.addDays(race, -1), PlanHoldKind.LIGHT, cause = PlanHoldCause.TIME_OFF)
    val after = if (date > race) listOf(HeldDays(race, DateKeys.addDays(date, -1), stop = false)) else emptyList()
    return Limit(
        before = before.copy(holds = before.holds.orEmpty() + light),
        held = held + after,
        most = when {
            stillBuiltFor(before, asOf) != null -> DayLimit.LENGTH
            returning || held.isNotEmpty() -> DayLimit.WORK
            else -> DayLimit.PLANNED
        },
        close = true,
        refill = refill,
        savedDays = refill == Refill.ALL && !onReturnFromBreak(before, progress, opts.runs, asOf)
    )
}

/**
 * True when [plan] is the athlete's plan with its corrected race on another day, up to the one the plan was built for, and
 * still too close for a new taper. Its own days can stay then, with rest where it has none, when the rebuilt ones break a
 * limit. Any later day will do when the rebuilt plan has no run left, or none for a week ([emptied]). Mirrors replan.ts#onlyMoved.
 */
private fun onlyMoved(plan: TrainingPlan, opts: ReplanOptions, asOf: String, emptied: Boolean): Boolean {
    val before = opts.before?.takeIf { it !== plan && opts.gap == null } ?: return false
    val built = stillBuiltFor(before, asOf)
    val inTime = emptied || (built != null && DateKeys.toDateKey(plan.goal.date!!) <= built)
    return inTime && raceIsClose(plan.goal, asOf) &&
        before.goal.copy(date = null) == plan.goal.copy(date = null)
}

/** The rebuilt remainder of a season: [buildAthletePlan] over the weeks from [from]. */
@Suppress("LongParameterList") // the state of one attempt
private fun rebuildRemainder(
    plan: TrainingPlan,
    weeks: List<PlanWeek>,
    opts: ReplanOptions,
    inputs: DanielsPlanInputs,
    from: Int,
    goal: RaceGoal,
    now: ReplanState
): Pair<TrainingPlan, ExtraLongRuns?> {
    val load = now.load
    val remaining = weeks.size - from
    val fromStart = DateKeys.addDays(DateKeys.toDateKey(plan.startDate), from * 7)
    val build = plan.kind == PlanKind.BUILD
    // A build block is at least BUILD_MIN_WEEKS long; a shorter remainder takes the first weeks of one.
    val buildWeeks = if (build) max(BUILD_MIN_WEEKS, remaining) else remaining
    if (remaining <= 0) return plan.copy(startDate = fromStart, weeks = emptyList()) to null
    // Coming back from missed training, the weeks climb from the join's limit to the plan's own level.
    val weekMaxKm = List(buildWeeks) { i ->
        toFixed(load.limit(maxOf(DateKeys.toDateKey(opts.asOf), DateKeys.addDays(fromStart, i * 7))) / 1000, 1)
    }
    val kept = weeks.drop(max(0, weekIndexOf(plan, now.asOf))).any { isExtraLongRunWeek(plan, it) }
    val params = AthletePlanParams(
        goal = goal,
        startDate = fromStart,
        weeks = buildWeeks,
        asOf = plan.createdAt,
        planId = plan.id,
        entry = replanEntryOptions(weeks.take(from)),
        kind = if (build) PlanKind.BUILD else null,
        athleteContext = opts.athleteContext,
        weekMaxKm = weekMaxKm.takeIf { km -> km.any { it < inputs.recentWeeklyKm } },
        underWay = true,
        extraLongRunsKept = kept.takeIf { it },
        extraLongRunsEnough = if (kept) runsEnoughNow(opts.runs, now.asOf) else null,
        extraLongRunsHistory = ExtraLongRunsHistory(realRuns(opts.runs, now.asOf), DateKeys.addDays(now.asOf, -1)),
        extraLongRunsNotUntil = extraLongRunsNotUntil(plan, now.progress, opts, now.asOf),
        extraLongRunsPaused = extraLongRunsPaused(plan, opts, now.asOf).takeIf { it },
        extraLongRunsDone = extraLongRunsDone(plan, weeks, from, now.realRuns, now.asOf)
    )
    return try {
        // Too little running for the builder: build its smallest weeks, which the join then eases.
        val climbing = params.weekMaxKm?.let { runCatching { buildAthletePlan(inputs, params) }.getOrNull() }
        (climbing ?: buildAthletePlan(inputs, params.copy(weekMaxKm = null))).result.let { it.plan to it.extraLongRuns }
    } catch (e: IllegalArgumentException) {
        throw ReplanException(ReplanErrorCode.BUILD_FAILED, "The remaining weeks could not be built: ${e.message}")
    } catch (e: IllegalStateException) {
        throw ReplanException(ReplanErrorCode.BUILD_FAILED, "The remaining weeks could not be built: ${e.message}")
    }
}

/** The three guardrail views of one re-plan and their actionable errors. */
private class Check(
    val whole: List<GuardrailViolation>,
    val tail: List<GuardrailViolation>,
    val wholeErrors: List<GuardrailViolation>,
    val tailErrors: List<GuardrailViolation>,
    val realErrors: List<GuardrailViolation>
) {
    val count: Int get() = wholeErrors.size + tailErrors.size + realErrors.size
}

/** Engineering default: a rebuilt long run this soon after a long run already done becomes easy. */
const val REPLAN_LONG_GAP_DAYS = 4

/** Engineering default: the days before the re-plan whose biggest 7 days the join is held against. */
const val REPLAN_JOIN_LOOKBACK_DAYS = 42
private const val WEEK_DAYS = 7

/** Engineering default: a biggest 7 days of the last 14 under this share of the last 42 days' is a break. */
const val REPLAN_BREAK_SHARE = 0.75

/** Engineering default: the days from the re-plan on in which no 7 days pass the join's limit. After them it climbs. */
const val REPLAN_JOIN_DAYS = 14

/** The last days of the 7-day windows that lie in the last 14 days. */
private const val JOIN_RECENT_ENDS = 8

/**
 * Engineering default: a clean rebuild whose heaviest 7 days are over this share of what was run lately is cut in its first
 * days, or gives way to a lighter one (#1323).
 */
const val REPLAN_HEAVY_OVER = 1.2

/** Rounding of the runs cut to [REPLAN_HEAVY_OVER]. */
private const val REPLAN_TRIM_TOLERANCE = 0.005

/** Engineering default: a rebuild is lighter than another when that share is lower by more than this. */
const val REPLAN_LIGHTER_BY = 0.02

/** The shortest run the join leaves (min), just over the 10 min below which a run is rest. */
private const val JOIN_MIN_RUN_MIN = 11.0

/**
 * At most this many passes over the first days: each cuts a part of what is over, for the runs already at the shortest
 * size cannot give theirs.
 */
private const val JOIN_PASSES = 12

/** Tries to bring a rebuilt plan just under the limits it fails. */
private const val FIT_PASSES = 3

/** Engineering default: cutting a rebuilt plan to its limits leaves every week at least this share of its running. */
const val REPLAN_FIT_SHARE = 0.75

/** Rounding of a few runs. */
private const val JOIN_TOLERANCE_M = 100.0

/** The taper is cut by this much more than its limits ask, so rounding never undoes it. */
private const val JOIN_TAPER_MARGIN = 0.02
private const val JOIN_LONG = "Eased: you ran long only days before."
private const val JOIN_TAPER = "Reduced: the taper follows a lighter week."
private const val TRIM = "Reduced: these days stay close to what you have been running."
private const val JOIN_LOAD = "Reduced: these 7 days stay close to what you have been running."

private fun metres(ss: List<WorkoutSuggestion>) = ss.fold(0.0) { a, s ->
    a + if (isAdaptableRun(s)) (s.targetDistanceM ?: 0.0) else 0.0
}

/** The sessions of a plan by date. */
private fun sessionsByDate(plan: TrainingPlan): Map<String, List<WorkoutSuggestion>> =
    plan.weeks.flatMap { w -> w.days.map { planDayDate(plan, w, it) to it.sessions } }.toMap()

/** Rounding between the distance of a run and the one saved with the session it did. */
private const val SAME_RUN_M = 1.0

/** What was run on each day (m), and the keys of the sessions done on another day than planned, with that day. */
internal class MetresRun(val byDay: Map<String, Double>, val doneElsewhere: Map<String, String>)

/** A session of a plan that was run: [doneM] is the distance of its run, when known. */
private class DoneSession(val key: String, val date: String, val doneM: Double?, val plannedM: Double)

/**
 * What was run on each day (m), for [JoinLoad]. Every run counts once, on the day it was run. The progress of a session is
 * saved under its planned day, so one done a day early or late is not counted there as well ([MetresRun.doneElsewhere]). A
 * session without its run in [runs] counts as its progress says; one marked done by hand, as planned.
 * Mirrors replan.ts#metresRunByDay.
 */
internal fun metresRunByDay(plan: TrainingPlan, progress: PlanProgress?, runs: List<RecentRun>): MetresRun {
    val ran = ranKeys(plan, progress)
    val sessions = sessionsByDate(plan).flatMap { (date, ss) ->
        ss.mapIndexedNotNull { i, s ->
            val key = sessionKey(date, i)
            ran[key]?.takeIf { isAdaptableRun(s) }?.let { DoneSession(key, date, it.actualDistanceM, s.targetDistanceM ?: 0.0) }
        }
    }
    val byDay = HashMap<String, Double>()
    for (r in runs) byDay[r.date] = (byDay[r.date] ?: 0.0) + r.distanceM
    val daysWithRun = byDay.keys.toSet()
    val free = runs.toMutableList()

    /** Takes the run that did [s], at most [days] from its day, so no other session has it too. */
    fun take(s: DoneSession, days: Int): RecentRun? {
        val doneM = s.doneM ?: return null
        val at = free.indexOfFirst {
            abs(DateKeys.daysBetween(s.date, it.date)) <= days && abs(it.distanceM - doneM) <= SAME_RUN_M
        }
        return if (at < 0) null else free.removeAt(at)
    }
    for (s in sessions) take(s, 0)
    val doneElsewhere = HashMap<String, String>()
    for (s in sessions) {
        if (s.date in daysWithRun) continue
        val run = take(s, MATCH_WINDOW_DAYS)
        if (run != null) {
            doneElsewhere[s.key] = run.date
        } else {
            byDay[s.date] = (byDay[s.date] ?: 0.0) + (s.doneM ?: s.plannedM)
        }
    }
    return MetresRun(byDay, doneElsewhere)
}

/**
 * The running of any 7 days (m), past days as run, and the most the 7 days across the join may hold:
 * [DANIELS_BUILDER_RAMP] times the most run in any 7 of the last [REPLAN_JOIN_LOOKBACK_DAYS] days, or the builder's own
 * floor for a first week when that is more. After a break ([gap], or [REPLAN_BREAK_SHARE]) only the last 14 days
 * count, and never more than was run before it. [limit] is that most for the 7 days that end on a date: the same for the
 * first [REPLAN_JOIN_DAYS] days, then [DANIELS_BUILDER_RAMP] times more every week. Mirrors replan.ts#joinLoad.
 */
private class JoinLoad private constructor(
    private val asOf: String,
    private val done: MetresRun,
    private val gap: Boolean,
    /** No 7 days pass these either: the plan a re-plan was refused for. */
    private val most: Map<String, List<WorkoutSuggestion>>?
) {
    constructor(plan: TrainingPlan, asOf: String, progress: PlanProgress?, runs: List<RecentRun>, gap: Boolean) :
        this(asOf, metresRunByDay(plan, progress, runs), gap, null)

    fun atMost(most: Map<String, List<WorkoutSuggestion>>) = JoinLoad(asOf, done, gap, most)

    private val cap: Double = run {
        fun most(ends: Int) = (1..ends).maxOf { sevenM(emptyMap(), DateKeys.addDays(asOf, -it)) }
        val before = most(REPLAN_JOIN_LOOKBACK_DAYS)
        val recent = most(JOIN_RECENT_ENDS)
        val floor = PLAN_MIN_START_WEEKLY_KM * 1000.0
        if (gap || recent < REPLAN_BREAK_SHARE * before) {
            min(max(DANIELS_BUILDER_RAMP * recent, floor), if (before > 0) before else floor)
        } else {
            max(DANIELS_BUILDER_RAMP * before, floor)
        }
    }

    fun limit(end: String): Double {
        var limit = cap
        var k = REPLAN_JOIN_DAYS
        while (k <= DateKeys.daysBetween(asOf, end)) {
            limit *= DANIELS_BUILDER_RAMP
            k += WEEK_DAYS
        }
        return if (most == null) limit else min(limit, sevenM(most, end))
    }

    fun dayM(days: Map<String, List<WorkoutSuggestion>>, date: String) =
        if (date < asOf) done.byDay[date] ?: 0.0 else metres(left(days, date))

    /** A session of today or tomorrow that was run yesterday is not still ahead. */
    private fun left(days: Map<String, List<WorkoutSuggestion>>, date: String) =
        days[date].orEmpty().filterIndexed { i, _ -> sessionKey(date, i) !in done.doneElsewhere }

    fun sevenM(days: Map<String, List<WorkoutSuggestion>>, end: String) =
        (0 until WEEK_DAYS).fold(0.0) { a, k -> a + dayM(days, DateKeys.addDays(end, -k)) }
}

/**
 * The last days of the 7-day windows held against [JoinLoad], from the first day that may change: every window across
 * the join, those of the first [REPLAN_JOIN_DAYS] days, and those of as many days after them. Mirrors replan.ts#joinEnds.
 */
private fun joinEnds(may: Set<String>, rebuilt: Set<String>, asOf: String): List<String> {
    val first = rebuilt.minOrNull() ?: return emptyList()
    val from = may.minOrNull() ?: return emptyList()
    val last = max(DateKeys.daysBetween(from, first) + WEEK_DAYS, DateKeys.daysBetween(from, asOf) + 2 * REPLAN_JOIN_DAYS)
    return (0 until last).map { DateKeys.addDays(from, it) }
}

/**
 * The first 7 days that still hold more than allowed, which refuses the rebuilt plan. Not when the days already done pass
 * the limit on their own, and not when [saved], the plan the athlete keeps then, holds at least as much.
 * Mirrors replan.ts#joinJump.
 */
private fun joinJump(
    plan: TrainingPlan,
    may: Set<String>,
    ends: List<String>,
    saved: TrainingPlan,
    load: JoinLoad
): List<GuardrailViolation> {
    val days = sessionsByDate(plan)
    val kept = days.filterKeys { it !in may }
    val old = sessionsByDate(saved)
    val end = ends.find {
        load.sevenM(kept, it) <= load.limit(it) &&
            load.sevenM(days, it) > max(load.limit(it), load.sevenM(old, it)) + JOIN_TOLERANCE_M
    } ?: return emptyList()
    fun km(m: Double) = toFixed(m / 1000, 1)
    val message = "The 7 days to $end would hold ${km(load.sevenM(days, end))} km; " +
        "at most ${km(load.limit(end))} km fits what was run before."
    return listOf(GuardrailViolation(rule = RULE_RAMP, message = message, severity = ERROR))
}

/**
 * Eases the first rebuilt days to the ones already run: no second long run within [REPLAN_LONG_GAP_DAYS] days, and no 7
 * days that hold both past the limit of [JoinLoad]. A clearly lighter week becomes a recovery week. Every [open]
 * day may give way: the [rebuilt] ones and the days ahead kept as planned. Each only gets less. Mirrors replan.ts#easeJoin.
 */
private class JoinEaser(
    private val plan: TrainingPlan,
    private val rebuilt: Set<String>,
    private val open: Set<String>,
    private val asOf: String,
    private val ran: Map<String, PlanProgressEntry>,
    private val load: JoinLoad
) {
    private val days = sessionsByDate(plan).toMutableMap()

    fun ease(): TrainingPlan {
        val first = rebuilt.minOrNull() ?: return plan
        for (k in 0 until REPLAN_LONG_GAP_DAYS) easeLong(DateKeys.addDays(first, k))
        // A pass more than once, because the runs held at the shortest size cut less than asked.
        val ends = joinEnds(open, rebuilt, asOf)
        var pass = 0
        // A pass that finds nothing over the limit changes nothing, and nor would the next.
        while (pass++ < JOIN_PASSES && ends.count(::easeWeek) > 0) Unit
        return withDays(plan, days)
    }

    private fun doneLong(date: String): Boolean = days[date].orEmpty().withIndex().any { (i, s) ->
        s.type == WorkoutType.LONG &&
            (date >= asOf || sessionKey(date, i) in ran || load.dayM(days, date) >= (s.targetDistanceM ?: Double.POSITIVE_INFINITY) / 2)
    }

    private fun easeLong(date: String) {
        val ss = days[date]
        if (ss == null || date !in rebuilt || ss.none { it.type == WorkoutType.LONG }) return
        val near = (1..REPLAN_LONG_GAP_DAYS).map { DateKeys.addDays(date, -it) }
        if (near.none { it !in rebuilt && doneLong(it) }) return
        val easy = plan.weeks.find { w -> w.days.any { planDayDate(plan, w, it) == date } }
            ?.days.orEmpty().flatMap { it.sessions }.filter { it.type == WorkoutType.EASY }
        val mean = if (easy.isEmpty()) {
            Double.POSITIVE_INFINITY
        } else {
            easy.fold(0.0) { a, s -> a + (s.targetDurationSec ?: 0.0) } / easy.size / 60
        }
        days[date] = ss.map { if (it.type == WorkoutType.LONG) easyInstead(it, JOIN_LONG, mean) else it }
    }

    /**
     * Easy running goes first; when half of it is not enough, quality goes easy. A long run no longer than the rest is easy.
     * False when the 7 days are within the limit.
     */
    private fun easeWeek(end: String): Boolean {
        val over = load.sevenM(days, end) - load.limit(end)
        if (over <= 0) return false
        val mine = (WEEK_DAYS - 1 downTo 0).map { DateKeys.addDays(end, -it) }.filter { it in open }
        val flexM = mine.fold(0.0) { a, d -> a + metres(days[d].orEmpty().filterNot(::isPlannedQuality)) }
        val all = over > flexM / 2
        val f = max(0.0, 1 - over / (if (all) mine.fold(0.0) { a, d -> a + metres(days[d].orEmpty()) } else flexM))
        fun least(s: WorkoutSuggestion) = min(1.0, max(f, JOIN_MIN_RUN_MIN * 60 / max(1.0, s.targetDurationSec ?: 0.0)))
        fun secs(s: WorkoutSuggestion) = (s.targetDurationSec ?: 0.0) * least(s)
        // When all of them are easy, a long run no longer than the others is an easy one too.
        val runs = mine.flatMap { days[it].orEmpty() }.filter(::isAdaptableRun)
        val others = if (all || runs.none(::isPlannedQuality)) runs.filter { it.type != WorkoutType.LONG } else emptyList()
        val notLong = others.fold(JOIN_MIN_RUN_MIN * 60) { a, s -> max(a, secs(s)) }
        for (d in mine) {
            days[d] = days[d].orEmpty().map { s ->
                val short = s.type == WorkoutType.LONG && secs(s) <= notLong
                when {
                    short || (all && isPlannedQuality(s)) -> easyInstead(s, JOIN_LOAD, Double.POSITIVE_INFINITY, least(s))
                    isPlannedQuality(s) -> s
                    else -> scaledSession(s, least(s), JOIN_LOAD)
                }
            }
        }
        return true
    }
}

/**
 * [plan] with the sessions of [days]. A week cut by [DISRUPTION_RECOVERY_WEEK_CUT] becomes a recovery week, so the next one
 * ramps from the last full week. Mirrors replan.ts#withDays.
 */
private fun withDays(plan: TrainingPlan, days: Map<String, List<WorkoutSuggestion>>): TrainingPlan {
    fun lighter(before: PlanWeek, eased: PlanWeek): PlanWeek {
        val cut = (eased.targetTss ?: 0.0) < (before.targetTss ?: 0.0) * (1 - DISRUPTION_RECOVERY_WEEK_CUT)
        return if (cut && before.phase != PlanPhase.TAPER) eased.copy(phase = PlanPhase.RECOVERY) else eased
    }
    return plan.copy(
        weeks = plan.weeks.map { w ->
            val next = w.days.map { d -> d.copy(sessions = days[planDayDate(plan, w, d)] ?: d.sessions) }
            if (next == w.days) w else lighter(w, danielsWeekTotals(w.copy(days = next)))
        }
    )
}

/**
 * The most running of any 7 days of [plan] that end in the [REPLAN_JOIN_DAYS] days from [asOf], as a share of the most run in
 * any 7 of the last [REPLAN_REST_LOOKBACK_DAYS] days. Mirrors replan.ts#heaviestShare.
 */
private fun heaviestShare(plan: TrainingPlan, asOf: String, load: JoinLoad): Double {
    val days = sessionsByDate(plan)
    val ahead = (0 until REPLAN_JOIN_DAYS).maxOf { load.sevenM(days, DateKeys.addDays(asOf, it)) }
    val ran = (1..REPLAN_REST_LOOKBACK_DAYS).maxOf { load.sevenM(days, DateKeys.addDays(asOf, -it)) }
    // The smallest first week a plan may have is not heavy, however little was run (after a break, say).
    return ahead / max(ran, PLAN_MIN_START_WEEKLY_KM * 1000.0 / REPLAN_HEAVY_OVER)
}

/** The days from [asOf] on that are longer or harder in [after] than in [before]. Mirrors replan.ts#daysWithMore. */
private fun daysWithMore(before: TrainingPlan, after: TrainingPlan, asOf: String): List<String> {
    val was = sessionsByDate(before)

    // Both rounded: hence the 1 and the 10 seconds.
    fun load(ss: List<WorkoutSuggestion>) = ss.filter(::isAdaptableRun).sumOf { it.targetTss ?: 0.0 }
    fun hardSec(ss: List<WorkoutSuggestion>) =
        ss.filter(::isAdaptableRun).map { sessionWorkVolume(it.steps.orEmpty()) }
            .sumOf { v -> listOf(v.m, v.t, v.i, v.r).sumOf { it.durationSec } }
    return sessionsByDate(after).filterKeys { it >= asOf }.filter { (date, ss) ->
        val old = was[date].orEmpty()
        val more = metres(ss) > metres(old) + JOIN_TOLERANCE_M || load(ss) > load(old) + 1 || hardSec(ss) > hardSec(old) + 10
        more || (ss.any(::isPlannedQuality) && old.none(::isPlannedQuality))
    }.keys.toList()
}

/**
 * True when [after] has a finding about its taper that [before] has not. The taper is measured against the weeks before it,
 * so with less running there it may no longer step down. Mirrors replan.ts#weakensTaper.
 */
internal fun weakensTaper(before: TrainingPlan, after: TrainingPlan): Boolean {
    fun findings(p: TrainingPlan) = validateDanielsTaper(p).map { it.rule to it.weekNumber }
    return (findings(after) - findings(before).toSet()).isNotEmpty()
}

/** What a plan with a [ReplanResult.untrimmed] one tells the runner (#1323). Mirrors replan.ts#TRIMMED_NOTE. */
const val TRIMMED_NOTE = "Your first days are held close to what you have been running."

/** The days of [plan] made lighter than in [untrimmed], to stay close to what was run lately. Mirrors replan.ts#trimmedDays. */
fun trimmedDays(plan: TrainingPlan, untrimmed: TrainingPlan?): List<String> {
    val was = sessionsByDate(untrimmed ?: return emptyList())
    return sessionsByDate(plan).filter { (date, ss) ->
        val old = was[date].orEmpty()
        val easier = old.any(::isPlannedQuality) && ss.none(::isPlannedQuality)
        easier || metres(old) - metres(ss) > JOIN_TOLERANCE_M
    }.keys.toList()
}

/**
 * [untrimmed] for [next], a plan made from the [rebuilt] plan by a later step: a day that step changed is as in [next], so
 * only the days still as the cut left them count as cut. Null when there are none. Mirrors replan.ts#untrimmedFor.
 */
internal fun untrimmedFor(next: TrainingPlan, rebuilt: TrainingPlan, untrimmed: TrainingPlan?): TrainingPlan? {
    if (untrimmed == null) return null
    val was = sessionsByDate(rebuilt)
    val last = sessionsByDate(next)
    val weeks = untrimmed.weeks.map { w ->
        w.copy(
            days = w.days.map { d ->
                val date = planDayDate(untrimmed, w, d)
                if (was[date] == last[date]) d else d.copy(sessions = last[date] ?: d.sessions)
            }
        )
    }
    return untrimmed.copy(weeks = weeks).takeIf { trimmedDays(next, it).isNotEmpty() }
}

/**
 * What the cut of the first days goes by: the days of the plan as it would be saved without it, those kept as there, and
 * whether the easy runs of its week get no longer than a long run that is cut.
 */
private class FirstDaysCut(val full: Map<String, List<WorkoutSuggestion>>, val hold: Set<String>, val keepLong: Boolean)

/**
 * [plan] with its first days cut (#1323): no 7 days that end in the first [REPLAN_JOIN_DAYS] hold more than [REPLAN_HEAVY_OVER]
 * times the most run in any 7 of the last [REPLAN_REST_LOOKBACK_DAYS] days. Only [open] days are cut:
 *
 * 1. Easy runs get shorter, down to [E_RUN_MIN_SEC], then the long run, down to the longest of them.
 * 2. When that is not enough it starts again, with quality as easy running.
 * 3. Then runs become rest, the shortest first and the long run after all others.
 *
 * With [FirstDaysCut.keepLong] a long run that is cut stays the longest of its week: the easy runs ahead in it get no longer. A
 * later repair can still leave a run shorter than [E_RUN_MIN_SEC]. Nothing moves to another day. The days in
 * [FirstDaysCut.hold] get the sessions they have in [FirstDaysCut.full]. A race there, or a day that has less there, counts as
 * it is there. Days that hold too much by themselves cannot be mended, so nothing is cut for them.
 * Mirrors replan.ts#trimFirstDays.
 */
private class FirstDaysTrimmer(
    private val plan: TrainingPlan,
    private val by: FirstDaysCut,
    private val open: Set<String>,
    private val asOf: String,
    private val load: JoinLoad
) {
    private val days = sessionsByDate(plan).toMutableMap()
    private val races = mutableSetOf<String>()
    private val cut = mutableMapOf<String, List<WorkoutSuggestion>>()
    private val weekOf = plan.weeks.flatMap { w ->
        val dates = w.days.map { planDayDate(plan, w, it) }
        dates.map { it to dates }
    }.toMap()
    private val most = max(
        REPLAN_HEAVY_OVER * (1..REPLAN_REST_LOOKBACK_DAYS).maxOf { load.sevenM(emptyMap(), DateKeys.addDays(asOf, -it)) },
        PLAN_MIN_START_WEEKLY_KM * 1000.0
    )

    init {
        for (date in (0 until REPLAN_JOIN_DAYS).map { DateKeys.addDays(asOf, it) }.filter { it in days && it in open }) {
            val sessions = by.full[date] ?: continue
            if (sessions.any { it.type == WorkoutType.RACE }) races += date
            if (date in races || metres(sessions) < metres(days.getValue(date))) days[date] = sessions
        }
        for (date in by.hold.filter { it in open }) {
            val sessions = by.full[date].orEmpty()
            if (sessions.isNotEmpty() && sessions.none { it.type == WorkoutType.RACE }) put(date, sessions)
        }
    }

    fun trim(): TrainingPlan {
        for (k in 0 until REPLAN_JOIN_DAYS) trimWeek(DateKeys.addDays(asOf, k))
        if (by.keepLong) {
            for (w in plan.weeks) keepLongest(w.days.map { planDayDate(plan, w, it) }.filter { it >= asOf })
        }
        return if (cut.isEmpty()) plan else withDays(plan, cut)
    }

    private fun plainSec(at: Map<String, List<WorkoutSuggestion>>, date: String) =
        at[date].orEmpty().filter { isEasy(it) || isLong(it) }.maxOfOrNull(::secs) ?: 0.0

    /** The easy runs of [dates], the days ahead of a week, get no longer than its cut long run when none of them was longer. */
    private fun keepLongest(dates: List<String>) {
        val long = dates.find { by.full[it].orEmpty().any(::isLong) }
        if (long == null || dates.none { DateKeys.daysBetween(asOf, it) < REPLAN_JOIN_DAYS }) return
        val was = plainSec(by.full, long)
        val now = plainSec(days, long)
        // Lengths are rounded: hence the 10 seconds.
        val lost = now > 0 && now < was - 10
        if (!lost || dates.any { it != long && plainSec(by.full, it) > was + 10 }) return

        fun over(s: WorkoutSuggestion) = isEasy(s) && secs(s) > now
        for (d in dates.filter { it != long && it in open && it !in races }) {
            val sessions = days[d].orEmpty()
            if (sessions.any(::over)) put(d, sessions.map { if (over(it)) scaledSession(it, now / secs(it), TRIM) else it })
        }
    }

    private fun secs(s: WorkoutSuggestion) = s.targetDurationSec ?: 0.0

    private fun isEasy(s: WorkoutSuggestion) = isAdaptableRun(s) && s.type != WorkoutType.LONG && !isPlannedQuality(s)

    private fun isLong(s: WorkoutSuggestion) = s.type == WorkoutType.LONG && !isPlannedQuality(s)

    private fun runs(mine: List<String>) = mine.flatMap { days[it].orEmpty() }.filter(::isAdaptableRun)

    private fun put(date: String, sessions: List<WorkoutSuggestion>) {
        days[date] = sessions
        cut[date] = sessions
    }

    private fun edit(mine: List<String>, f: (WorkoutSuggestion, String) -> WorkoutSuggestion) {
        for (d in mine) {
            val old = days[d].orEmpty()
            val next = old.map { if (isAdaptableRun(it)) f(it, d) else it }
            if (next.indices.any { next[it] !== old[it] }) put(d, next)
        }
    }

    /** The longest long run (s) of the week of [date]; no limit without one. */
    private fun longSec(date: String) = weekOf[date].orEmpty().flatMap { days[it].orEmpty() }
        .filter { it.type == WorkoutType.LONG }.maxOfOrNull(::secs) ?: Double.POSITIVE_INFINITY

    private fun trimWeek(end: String) {
        val week = (WEEK_DAYS - 1 downTo 0).map { DateKeys.addDays(end, -it) }
        val mine = week.filter { it >= asOf && it in open && it !in races }
        val fixed = week.filter { it !in mine }.fold(0.0) { t, d -> t + load.dayM(days, d) }
        fun over() = load.sevenM(days, end) - most
        fun still() = over() > JOIN_TOLERANCE_M
        if (!still() || fixed > most) return

        val start = mine.associateWith { days[it].orEmpty() }
        shortenAll(mine, ::over)
        if (still() && runs(mine).any(::isPlannedQuality)) {
            for ((d, sessions) in start) put(d, sessions)
            // A run made easy is no longer than the long run of its week.
            val longMin = mine.associateWith { longSec(it) / 60 }
            edit(mine) { s, d -> if (isPlannedQuality(s)) easyInstead(s, TRIM, longMin.getValue(d)) else s }
            shortenAll(mine, ::over)
        }
        var left = runs(mine).size
        while (left-- > 0 && still()) {
            val least = runs(mine).let { all -> all.filterNot(::isLong).ifEmpty { all } }.minBy { metres(listOf(it)) }
            edit(mine) { s, _ ->
                if (s === least) {
                    makeSession(WorkoutType.REST, 0.0, thresholdFromSession(s), date = s.date, rationale = TRIM)
                } else {
                    s
                }
            }
        }
    }

    /** The easy runs of [mine] first, then the long run down to the longest of them. */
    private fun shortenAll(mine: List<String>, over: () -> Double) {
        shorten(mine, over(), E_RUN_MIN_SEC, ::isEasy)
        if (over() <= JOIN_TOLERANCE_M) return
        shorten(mine, over(), runs(mine).filter(::isEasy).fold(E_RUN_MIN_SEC) { a, s -> max(a, secs(s)) }, ::isLong)
    }

    /** Shortens the runs of [only] on the days of [mine] alike by [over] m in all, none under [leastSec]. */
    private fun shorten(mine: List<String>, over: Double, leastSec: Double, only: (WorkoutSuggestion) -> Boolean) {
        fun spare(s: WorkoutSuggestion) = max(0.0, 1 - leastSec / max(1.0, secs(s)))
        val room = runs(mine).filter(only).fold(0.0) { t, s -> t + metres(listOf(s)) * spare(s) }
        val part = min(1.0, over / max(1.0, room))
        if (part > 0) edit(mine) { s, _ -> if (only(s)) scaledSession(s, 1 - spare(s) * part, TRIM) else s }
    }
}

/**
 * The taper of [season] cut to follow a week eased by [JoinEaser]: its easy and long runs shrink by one factor until
 * the taper steps down from that week and cuts at least [TAPER_GUARDRAIL_MIN_MEAN_CUT]. When half of them is not
 * enough, quality goes easy and shrinks too. Mirrors replan.ts#easeTaper.
 */
private fun easeTaper(season: TrainingPlan): TrainingPlan {
    // Nothing was rebuilt after the last week.
    if (season.weeks.isEmpty()) return season
    val distance = RaceDistanceOrMetres.Metres(resolveRaceDistanceM(season.goal))
    val t = taperSummaryOf(season.weeks, TaperSummaryOptions(distance, season.weeks.size))
    val first = t.weeks.firstOrNull()
    val pre = t.preTaperKm
    if (first == null || pre == null) return season
    val inTaper = t.weeks.map { it.weekNumber }.toSet()
    fun runKm(all: Boolean, weeks: Set<Int>) = season.weeks.filter { it.weekNumber in weeks }
        .flatMap { w -> w.days.flatMap { it.sessions } }
        .filter { isAdaptableRun(it) && (all || !isPlannedQuality(it)) }
        .fold(0.0) { a, s -> a + (s.targetDistanceM ?: 0.0) / 1000 }
    val total = t.weeks.fold(0.0) { a, w -> a + w.volumeKm }
    val most = t.referenceKm * (t.weeks.size - TAPER_GUARDRAIL_MIN_MEAN_CUT * t.lengthDays / WEEK_DAYS)
    fun cutOf(all: Boolean) = max(
        (total - most) / max(1.0, runKm(all, inTaper)),
        (first.volumeKm - pre) / max(1.0, runKm(all, setOf(first.weekNumber)))
    )
    val all = cutOf(false) > 0.5
    val cut = cutOf(all)
    if (cut <= 0) return season
    val f = 1 - cut - JOIN_TAPER_MARGIN
    fun shorter(s: WorkoutSuggestion): WorkoutSuggestion {
        val share = max(f, JOIN_MIN_RUN_MIN * 60 / max(1.0, s.targetDurationSec ?: 0.0))
        return when {
            !isPlannedQuality(s) -> scaledSession(s, share, JOIN_TAPER)
            all -> easyInstead(s, JOIN_TAPER, Double.POSITIVE_INFINITY, min(1.0, share))
            else -> s
        }
    }
    return season.copy(
        weeks = season.weeks.map { w ->
            if (w.weekNumber in inTaper) w.copy(days = w.days.map { d -> d.copy(sessions = d.sessions.map(::shorter)) }) else w
        }
    )
}

@Suppress("CyclomaticComplexMethod", "LongMethod") // mirrors the TS function step for step
private fun attemptReplan(
    plan: TrainingPlan,
    weeks: List<PlanWeek>,
    opts: ReplanOptions,
    now: ReplanState,
    next: Try
): Attempt {
    val asOf = now.asOf
    val c = now.c
    val ran = now.ran
    val realRuns = now.realRuns
    val load = now.load
    val (from, goal, taper) = next
    val start = DateKeys.toDateKey(plan.startDate)
    val total = weeks.size
    val remaining = total - from
    val fromStart = DateKeys.addDays(start, from * 7)

    val (rebuilt, extraLongRuns) = rebuildRemainder(plan, weeks, opts, now.inputs, from, goal, now)
    if (DateKeys.toDateKey(rebuilt.startDate) != fromStart) {
        throw ReplanException(
            ReplanErrorCode.MISALIGNED,
            "The plan's weeks do not end on its race date (${plan.goal.date ?: "none"}); make a new plan instead."
        )
    }

    val keptDays = mutableListOf<String>()
    val regenerated = LinkedHashSet<String>()
    val newWeeks = rebuilt.weeks.sortedBy { it.weekNumber }

    val joinedWeeks = weeks.mapIndexed { w, old ->
        when {
            w < c -> old

            w < from -> {
                // The current week when rebuilding from the next one: its remaining days stay as planned but are
                // re-checked (and may be repaired) like new ones.
                for (d in old.days) {
                    val date = planDayDate(plan, old, d)
                    if (isKeptDay(date, d, asOf, ran)) keptDays += date else regenerated += date
                }
                old
            }

            else -> {
                val fresh = newWeeks[w - from]
                val byDate = LinkedHashMap<String, PlanDay>()
                var anyKept = false
                var anyNew = false
                for (d in old.days) {
                    val date = planDayDate(plan, old, d)
                    if (isKeptDay(date, d, asOf, ran)) {
                        byDate[date] = d
                        keptDays += date
                        anyKept = true
                    }
                }
                for (d in fresh.days) {
                    val date = planDayDate(rebuilt, fresh, d)
                    if (date in byDate) continue
                    byDate[date] = d
                    regenerated += date
                    anyNew = true
                }
                if (!anyNew) {
                    old
                } else {
                    val days = byDate.entries.sortedBy { it.key }.map { it.value }
                    // #1219: a longer long run already done keeps its week's mark.
                    val longKept = old.days.any { d ->
                        d.sessions.any { it.type == WorkoutType.LONG } && planDayDate(plan, old, d) in keptDays
                    }
                    val mark = if (longKept) old.extraLongRun else fresh.extraLongRun
                    val week = fresh.copy(weekNumber = old.weekNumber, days = days, extraLongRun = mark)
                    if (anyKept) danielsWeekTotals(week) else week
                }
            }
        }
    }

    val reason = opts.reason?.trim()
    var joined = plan.copy(
        methodology = PlanMethodology.DANIELS,
        endDate = DateKeys.addDays(start, total * 7 - 1),
        summary = if (remaining > 0) rebuilt.summary else plan.summary,
        revision = (plan.revision ?: 1) + 1,
        replannedFrom = if (asOf < start) start else asOf,
        replanReason = reason?.takeIf { it.isNotEmpty() }?.take(REPLAN_REASON_MAX),
        weeks = joinedWeeks,
        raceBuiltFor = stillBuiltFor(plan, asOf),
        longRunsNotUntil = waitOf(plan, extraLongRunsNotUntil(plan, now.progress, opts, asOf), asOf)
    )

    val athlete = opts.athleteContext
    // With every day ahead kept as planned, those are the ones to hold to the limit. Not when nothing changed.
    val built = regenerated.filterTo(HashSet()) { it >= fromStart }
    val rebuiltDays: Set<String> = if (built.isNotEmpty() || next.unchanged) built else regenerated
    // (1) The joined plan as stored, against the real runs: validatePlan's rules.
    val joinedCtx = PlanGuardrailContext(recentRuns = realRuns, experienceLevel = athlete?.experienceLevel)
    // (2) The weeks from `from` as stored: the rebuilt season, taper included.
    val tailCtx = PlanGuardrailContext(recentRuns = realRuns)
    // (3) The weeks from the current one with past days as actually run: the spike rule and, when seeded, the ramp.
    val seeded = athlete?.seedCtl != null
    val viewCtx = PlanGuardrailContext(
        seedCtl = athlete?.seedCtl,
        seedAtl = athlete?.seedAtl,
        experienceLevel = athlete?.experienceLevel,
        recentRuns = realRuns
    )

    val builtByDate = HashMap<String, PlanDay>()
    for (wk in newWeeks) for (d in wk.days) builtByDate[planDayDate(rebuilt, wk, d)] = d

    /**
     * The weeks from [at] as their own plan. `real`: past days as actually run. Otherwise (`season`): kept days
     * replaced by the rebuilt plan's own days, i.e. the rebuilt season with its repairs (the taper check).
     */
    fun slice(p: TrainingPlan, at: Int, real: Boolean): TrainingPlan {
        val ws = p.weeks.sortedBy { it.weekNumber }.drop(at)
        return p.copy(
            startDate = DateKeys.addDays(start, at * 7),
            weeks = ws.mapIndexed { i, wk ->
                val days = wk.days.map { d ->
                    val date = planDayDate(p, wk, d)
                    when {
                        date in regenerated -> d.copy(date = date)

                        !real -> (builtByDate[date] ?: d).copy(date = date)

                        date >= asOf -> d.copy(date = date)

                        else -> {
                            val threshold = d.sessions.map(::thresholdFromSession).firstOrNull { it > 0 } ?: REALIZED_REST_THRESHOLD_MPS
                            realizedDay(date, d, ran, threshold).copy(date = date)
                        }
                    }
                }
                danielsWeekTotals(wk.copy(weekNumber = i + 1, days = days))
            }
        )
    }

    /** Copy the regenerated days of [src] (the joined plan or a slice of it) into `joined`. */
    fun takeRegenerated(src: TrainingPlan): TrainingPlan {
        val byDate = HashMap<String, PlanDay>()
        val marked = HashSet<String>()
        for (wk in src.weeks) {
            for (d in wk.days) {
                val date = planDayDate(src, wk, d)
                if (wk.extraLongRun == true) marked += date
                if (date in regenerated) byDate[date] = d
            }
        }
        val current = joined
        return current.copy(
            weeks = current.weeks.map { wk ->
                var changed = false
                val days = wk.days.map { d ->
                    val next = byDate[planDayDate(current, wk, d)]
                    if (next == null) {
                        d
                    } else {
                        val withDate = if (d.date == null) next else next.copy(date = d.date)
                        if (withDate == d) {
                            d
                        } else {
                            changed = true
                            withDate
                        }
                    }
                }
                // A repair can take a longer long run back to the normal limits (#1219): its mark goes with it.
                val dates = wk.days.map { planDayDate(current, wk, it) }
                val unmarked = wk.extraLongRun == true && dates.any { it in byDate } && dates.none { it in marked }
                val next = if (changed) danielsWeekTotals(wk.copy(days = days)) else wk
                if (unmarked) next.copy(extraLongRun = null) else next
            }
        )
    }

    /**
     * True when a finding is about kept history only, which no re-plan can change: anything in a past week, a week
     * after a longer long run whose days already over are too much alone, a session finding on a kept day, or a
     * long-run share whose longest run is on a kept day. [offset] maps a slice's week numbers back to the joined plan's.
     */
    fun onHistory(v: GuardrailViolation, offset: Int): Boolean {
        val wi = (v.weekNumber ?: return false) - 1 + offset
        if (wi < c) return true
        val week = joined.weeks.getOrNull(wi) ?: return false
        val at = SESSION_FINDING.find(v.message)
        val day = when {
            at != null -> week.days.find { it.day == at.groupValues[1].toInt() }

            // A long run already done must not hide one still ahead: the plan could not be saved.
            v.rule == RULE_LONG -> longestRunDay(week)?.takeUnless { longRunAhead(joined, week.weekNumber, asOf, ran) }

            else -> null
        }
        fun done(d: PlanDay) = !editable(planDayDate(joined, week, d), d, asOf, ran)
        return (day != null && planDayDate(joined, week, day) !in regenerated) ||
            (v.rule == CapRules.LONG_RECOVERY && recoveryWeekOver(joined, week, ::done))
    }

    fun actionable(vs: List<GuardrailViolation>, offset: Int) = vs.filter { it.severity == ERROR && !onHistory(it, offset) }

    fun overHistory(p: TrainingPlan) =
        actionable(realHistoryErrors(validatePlan(slice(p, c, real = true), viewCtx), seeded), c)

    fun check(): Check {
        val whole = validatePlan(joined, joinedCtx).violations
        val tail = validateDanielsPlan(slice(joined, from, real = false), tailCtx).violations
        return Check(whole, tail, actionable(whole, 0), actionable(tail, from), overHistory(joined))
    }

    val ends = joinEnds(regenerated, rebuiltDays, asOf)
    // A week whose days already over are too much alone gets no more running than it had, from no step (#1219).
    joined = noMoreInFullWeeks(joined, opts.before ?: plan, asOf, ran)
    val first = joined
    fun join(p: TrainingPlan): TrainingPlan {
        val eased = JoinEaser(noMoreInFullWeeks(p, first, asOf, ran), rebuiltDays, regenerated, asOf, ran, load).ease()
        return next.trim?.let { FirstDaysTrimmer(eased, it, regenerated, asOf, load).trim() } ?: eased
    }
    fun jump(p: TrainingPlan) = joinJump(p, regenerated, ends, opts.before ?: plan, load)
    val hadRuns = runsAhead(joined, asOf)
    var eased = false
    fun ease() {
        val before = joined
        joined = join(joined)
        eased = eased || joined != before
        if (taper) joined = takeRegenerated(easeTaper(slice(joined, from, real = false)))
        // The week after a longer long run stays the easier one (#1219).
        val current = joined
        joined = takeRegenerated(easeWeeksAfterLongRuns(current) { w, d -> planDayDate(current, w, d) in regenerated }.plan)
    }

    val repairs = mutableListOf<GuardrailViolation>()

    /** The days of [p] that are rebuilt. */
    fun freeIn(p: TrainingPlan) = { w: PlanWeek, d: PlanDay -> planDayDate(p, w, d) in regenerated }
    ease()
    var state = check()
    var pass = 0
    var moved = true
    while (moved && pass++ < REPLAN_REPAIR_PASSES && state.count > 0) {
        val was = joined
        if (state.wholeErrors.isNotEmpty()) {
            val r = repairPlan(joined, joinedCtx, freeIn(joined))
            repairs += r.fixed
            joined = takeRegenerated(r.plan)
        }
        val tail = slice(joined, from, real = false)
        if (actionable(validateDanielsPlan(tail, tailCtx).violations, from).isNotEmpty()) {
            val r = repairPlan(tail, tailCtx, freeIn(tail))
            repairs += r.fixed
            joined = takeRegenerated(r.plan)
        }
        // The real view only owns spikes and the seeded ramp, so only those are repaired there: its realized week
        // is light by design (missed days are rest), and the week-shape repairs would shrink the rest of it.
        val view = slice(joined, c, real = true)
        val real = actionable(realHistoryErrors(validatePlan(view, viewCtx), seeded), c)
        if (real.any { it.rule == LoadRules.SINGLE_RUN_SPIKE }) {
            val r = repairDanielsLoad(view, viewCtx.load, free = freeIn(view))
            repairs += r.fixed
            joined = takeRegenerated(r.plan)
        } else if (real.isNotEmpty()) {
            val r = repairPlan(view, viewCtx, freeIn(view))
            repairs += r.fixed
            joined = takeRegenerated(r.plan)
        }
        // A repair may move distance to another day.
        ease()
        // Nothing left to repair: another pass would do the same.
        moved = joined != was
        if (moved) state = check()
    }
    // The repairs aim at a limit itself, and easing can tip a week back over it. These aim just under it.
    val repaired = joined to state
    repeat(if (next.fit) FIT_PASSES else 0) {
        if (state.wholeErrors.isNotEmpty() || state.tailErrors.isNotEmpty()) {
            joined = takeRegenerated(fitPass(joined, state.wholeErrors, asOf, ran, joinedCtx))
            joined = takeRegenerated(fitPass(slice(joined, from, real = false), state.tailErrors, asOf, ran, tailCtx))
            ease()
            state = check()
        }
    }
    // It is there for a small excess: one ramp finding after another could leave almost no running.
    if (tooLight(repaired.first, joined)) {
        joined = repaired.first
        state = repaired.second
    }
    val errors = (state.wholeErrors + state.tailErrors + state.realErrors + jump(joined)).distinctBy { "${it.rule}|${it.message}" }

    // The reported validation: the joined plan's findings plus the rebuilt season's taper; findings on kept history
    // are kept as warnings.
    fun asReported(v: GuardrailViolation, offset: Int): GuardrailViolation =
        if (v.severity == ERROR && onHistory(v, offset)) {
            v.copy(severity = WARNING, message = "${v.message} (kept history, not re-planned)")
        } else {
            v
        }
    val validation = PlanValidation(
        valid = errors.isEmpty(),
        violations = state.whole.map { asReported(it, 0) } +
            state.tail.filter { it.rule.startsWith(TAPER_RULE_PREFIX) }.map { asReported(it, from) },
        repaired = false
    )
    return Attempt(
        how = next,
        plan = joined,
        validation = validation,
        errors = errors,
        keptDays = keptDays,
        regenerated = regenerated,
        repairs = repairs,
        inputs = now.inputs,
        join = ::join,
        jump = ::jump,
        overHistory = ::overHistory,
        eased = eased,
        fromWeek = from + 1,
        historyFindings = state.whole.count { it.severity == ERROR && (it.weekNumber ?: 0) > c && onHistory(it, 0) },
        emptied = hadRuns && !runsAhead(joined, asOf),
        extraLongRuns = extraLongRuns?.takeIf { it.refusal != ExtraLongRunRefusal.RACE_TOO_CLOSE }
    )
}

/** True when a week of [after] holds less than [REPLAN_FIT_SHARE] of its running in [before]. Mirrors replan.ts#tooLight. */
private fun tooLight(before: TrainingPlan, after: TrainingPlan): Boolean {
    val km = plannedWeekLoads(after).associate { it.weekNumber to it.km }
    return plannedWeekLoads(before).any { (km[it.weekNumber] ?: 0.0) < it.km * REPLAN_FIT_SHARE }
}

/**
 * The progress of a re-planned plan: entries and overrides of kept days stay as they are; those keyed to a
 * regenerated day are dropped (they described a session that no longer exists). Mirrors replan.ts#replanProgress.
 */
fun replanProgress(plan: TrainingPlan, progress: PlanProgress?, regenerated: Set<String>): PlanProgress? {
    if (progress == null || progress.planId != plan.id) return progress
    fun keep(key: String) = key.take(10) !in regenerated
    return progress.copy(
        entries = progress.entries.filter { keep(it.key) },
        overrides = progress.overrides.filter { keep(it.key) }
    )
}
