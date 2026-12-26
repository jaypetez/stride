package org.stride.core.science.plan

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
 * - A gentle join: the first rebuilt days are eased to the ones already run (JoinEaser).
 *
 * Pure and deterministic.
 */

/** Engineering default: bound the validate-and-repair passes over the joined plan. */
const val REPLAN_REPAIR_PASSES = 4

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
    val before: TrainingPlan? = null
)

/** A training break a re-plan starts from (PLAN-033). Mirrors replan.ts#ReplanGap. */
@Serializable
data class ReplanGap(
    /** Whole days without training. */
    val days: Int,
    /** DRF4 ch. 9, Table 9.1 multiplier on the current VDOT (detrainingFactor), 0-1. */
    val vdotFactor: Double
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
    val repairs: List<GuardrailViolation>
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
private const val NO_RACE_RANK = 3

/** One way of re-planning: rebuild from week index `from`, keeping history. */
@Suppress("LongParameterList") // what one rebuild gives, named at its one call
private class Attempt(
    val plan: TrainingPlan,
    val validation: PlanValidation,
    val errors: List<GuardrailViolation>,
    val keptDays: List<String>,
    val regenerated: Set<String>,
    val repairs: List<GuardrailViolation>,
    val inputs: DanielsPlanInputs,
    /** 1-based number of the first rebuilt week. */
    val fromWeek: Int,
    /** [JoinEaser] for these days: a day put back after the rebuild meets the days already run too. */
    val join: (TrainingPlan) -> TrainingPlan,
    /** Errors left on kept days of later weeks (reported as warnings). */
    val historyFindings: Int
) {
    /** Prefer a clean result, then a valid one. One without the plan's race is never taken. */
    val rank: Int get() = if (errors.isNotEmpty()) {
        2
    } else if (historyFindings > 0) {
        1
    } else {
        0
    }
}

/**
 * Re-plan [plan] as of [opts].asOf: keep the history, rebuild the remaining weeks with the Daniels builder from the
 * athlete's real state, and validate the result. Throws [ReplanException] when the plan is over, does not end on
 * its race date, or cannot be made to validate.
 *
 * Two attempts, in order: rebuild from the current week, else rebuild from the next week and keep the current
 * week's remaining days as planned, re-checked (and repaired) against the real history. Mirrors replan.ts#replan.
 */
@Suppress("ThrowsCount") // one per error code, as in the TS function
fun replan(plan: TrainingPlan, progress: PlanProgress?, opts: ReplanOptions): ReplanResult {
    val asOf = DateKeys.toDateKey(opts.asOf)
    val weeks = plan.weeks.sortedBy { it.weekNumber }
    val c = max(0, weekIndexOf(plan, asOf))
    if (c >= weeks.size) {
        throw ReplanException(ReplanErrorCode.PLAN_FINISHED, "The plan is over: there are no weeks left to re-plan.")
    }
    val keeps = keepsDays(plan, opts, asOf)
    fun rank(a: Attempt) = if (hasRace(a.plan, asOf)) a.rank else NO_RACE_RANK
    // With nothing to rebuild for, the days of a corrected plan stay, re-checked: a finding about a day already done is
    // no reason to rebuild them.
    val enough = if (keeps) 1 else 0
    val attempts = mutableListOf<Attempt>()
    for (from in if (keeps) listOf(weeks.size, c, c + 1) else listOf(c, c + 1)) {
        if (attempts.any { rank(it) <= enough }) break
        try {
            attempts += attemptReplan(plan, weeks, progress, opts, asOf, c, from)
        } catch (e: ReplanException) {
            if (!keeps) throw e
        }
    }
    val chosen = attempts.minBy(::rank)
    return try {
        checked(plan, progress, opts, asOf, chosen)
    } catch (e: ReplanException) {
        when {
            // Nothing changed, so the plan as saved is no worse than it was: its findings are warnings.
            keeps -> checked(plan, progress, opts, asOf, attempts.first().asSaved(weeks))

            // The runs stay on their dates and none is added, so a share of a week that ends on another day is a warning too.
            onlyMoved(plan, opts, asOf) -> try {
                val kept = attemptReplan(plan, weeks, progress, opts, asOf, c, weeks.size)
                checked(plan, progress, opts, asOf, if (kept.errors.isEmpty()) kept else kept.asSaved(weeks))
            } catch (_: ReplanException) {
                throw e
            }

            else -> throw e
        }
    }
}

/** A plan never loses its race, whatever else would fit: true when [plan] has it, or has none still to come. */
private fun hasRace(plan: TrainingPlan, asOf: String): Boolean {
    val day = goalDateOf(plan) ?: return true
    return day < asOf || plan.weeks.any { w ->
        w.days.any { d -> planDayDate(plan, w, d) == day && d.sessions.any { it.type == WorkoutType.RACE } }
    }
}

/** The attempt that keeps every day, without its repairs: the days as they were saved. Mirrors replan.ts#asSaved. */
private fun Attempt.asSaved(weeks: List<PlanWeek>) = Attempt(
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
    fromWeek = fromWeek,
    join = join,
    historyFindings = historyFindings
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
    val limit = onlyEases(opts.before ?: plan, plan, opts, asOf)
    val limits = guardCtx(DisruptionOptions(asOf, opts.runs, opts.athleteContext?.experienceLevel), asOf)
    fun eased(most: DayLimit) =
        // Only a healthy athlete's plan is held to its days as they were: a run lost by that goes to another of them.
        easeHeldDays(
            joined?.plan ?: chosen.plan,
            limit.before,
            limit.held,
            progress,
            asOf,
            limits,
            most,
            refill = limit.most == DayLimit.PLANNED && !inPain(opts.before ?: plan, asOf),
            join = chosen.join
        ) ?: joined
    val kept = withinLimit(opts.before ?: plan, chosen.plan, joined, limit, asOf, ::eased)
    if (kept != null && !kept.validation.valid) {
        val errors = kept.validation.violations.filter { it.severity == ERROR }
        throw ReplanException(
            ReplanErrorCode.GUARDRAIL_FAILED,
            "The re-planned weeks do not pass the guardrails:\n" + errors.joinToString("\n") { "${it.rule}: ${it.message}" },
            errors
        )
    }
    val stayed = kept?.takeIf { limit.most == DayLimit.PLANNED }
        ?.let { stayedDays(opts.before ?: plan, chosen.plan, it.plan) }.orEmpty()
    val regenerated = chosen.regenerated - stayed
    val free = restNewDaysOff(kept?.plan ?: chosen.plan, opts.before ?: plan, progress, asOf, chosen.fromWeek, limits)
    return ReplanResult(
        plan = restGoneRuns(free, progress, asOf),
        progress = replanProgress(chosen.plan, progress, regenerated),
        validation = (kept?.validation ?: chosen.validation).copy(repaired = chosen.repairs.isNotEmpty()),
        inputs = chosen.inputs,
        replannedFrom = chosen.plan.replannedFrom ?: asOf,
        fromWeek = chosen.fromWeek,
        keptDays = (chosen.keptDays + stayed).sorted(),
        regeneratedDays = regenerated.sorted(),
        repairs = chosen.repairs
    )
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
    val next = restRuns(plan, progress, asOf, "Rest: you no longer run on this day of the week.") { _, date, w ->
        w.weekNumber < fromWeek && date > asOf && DateKeys.isoWeekday(date) in off
    }
    val fits = next == plan || acceptedFindings(next, progress, asOf, ctx, rebuiltFrom = before) != null
    return if (fits) next else plan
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

/** [joined], the plan [rebuilt] with its races and holds, [eased] to [limit] and, when that is not enough, to its strict form. */
@Suppress("LongParameterList") // the state of the rebuild, passed explicitly
private fun withinLimit(
    before: TrainingPlan,
    rebuilt: TrainingPlan,
    joined: Finalized?,
    limit: Limit,
    asOf: String,
    eased: (DayLimit) -> Finalized?
): Finalized? {
    val first = if (joined?.validation?.valid == false) joined else eased(limit.most)
    // A day that had to be cut is no longer the day as it was: it does not keep the old paces next to the new ones.
    val mixed = limit.most == DayLimit.PLANNED && first != null && mixesPaces(before, rebuilt, first.plan)
    val more = limit.close && asksMore(before, first?.plan ?: rebuilt, asOf)
    return if (mixed || more) eased(DayLimit.WORK) else first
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

private fun sessionsByDate(plan: TrainingPlan) = plan.weeks.flatMap { w -> w.days.map { planDayDate(plan, w, it) to it.sessions } }.toMap()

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
    val close: Boolean = false
)

/**
 * With no time left for a new taper a re-plan only ever eases the training: no day until the race gets more than [before],
 * the plan the athlete has, had on it, and no day after the race day it had anything hard. [next] is the plan with its new
 * goal. A plan whose race was brought forward is eased already, so a day that would get longer is run easy, as it is after a
 * break or for a runner who is held; any other plan keeps that day as it was. [before] itself when the race is far enough
 * away. Mirrors replan.ts#onlyEases.
 */
private fun onlyEases(before: TrainingPlan, next: TrainingPlan, opts: ReplanOptions, asOf: String): Limit {
    val held = opts.held
    val race = before.goal.date?.takeIf { it.isNotEmpty() && before.kind != PlanKind.BUILD }?.let(DateKeys::toDateKey)
    if (race == null || !raceIsClose(next.goal, asOf)) return Limit(before, held)
    val date = DateKeys.toDateKey(next.goal.date!!)
    val light = PlanHold(asOf, DateKeys.addDays(race, -1), PlanHoldKind.LIGHT, cause = PlanHoldCause.TIME_OFF)
    val after = if (date > race) listOf(HeldDays(race, DateKeys.addDays(date, -1))) else emptyList()
    return Limit(
        before = before.copy(holds = before.holds.orEmpty() + light),
        held = held + after,
        most = when {
            stillBuiltFor(before, asOf) != null -> DayLimit.LENGTH
            opts.gap != null || held.isNotEmpty() -> DayLimit.WORK
            else -> DayLimit.PLANNED
        },
        close = true
    )
}

/**
 * True when [plan] is the athlete's plan with its corrected race on another day, up to the one the plan was built for, and
 * still too close for a new taper. Its own days can stay then, with rest where it has none, when the rebuilt ones break a
 * limit. Mirrors replan.ts#onlyMoved.
 */
private fun onlyMoved(plan: TrainingPlan, opts: ReplanOptions, asOf: String): Boolean {
    val before = opts.before?.takeIf { it !== plan && opts.gap == null } ?: return false
    val built = stillBuiltFor(before, asOf) ?: return false
    return raceIsClose(plan.goal, asOf) && DateKeys.toDateKey(plan.goal.date!!) <= built &&
        before.goal.copy(date = null) == plan.goal.copy(date = null)
}

/** The rebuilt remainder of a season: [buildAthletePlan] over the weeks from [from]. */
private fun rebuildRemainder(
    plan: TrainingPlan,
    weeks: List<PlanWeek>,
    opts: ReplanOptions,
    inputs: DanielsPlanInputs,
    from: Int
): TrainingPlan {
    val remaining = weeks.size - from
    val fromStart = DateKeys.addDays(DateKeys.toDateKey(plan.startDate), from * 7)
    val build = plan.kind == PlanKind.BUILD
    // A build block is at least BUILD_MIN_WEEKS long; a shorter remainder takes the first weeks of one.
    val buildWeeks = if (build) max(BUILD_MIN_WEEKS, remaining) else remaining
    if (remaining <= 0) return plan.copy(startDate = fromStart, weeks = emptyList())
    return try {
        buildAthletePlan(
            inputs,
            AthletePlanParams(
                goal = plan.goal,
                startDate = fromStart,
                weeks = buildWeeks,
                asOf = plan.createdAt,
                planId = plan.id,
                entry = replanEntryOptions(weeks.take(from)),
                kind = if (build) PlanKind.BUILD else null,
                athleteContext = opts.athleteContext
            )
        ).result.plan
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

/** The shortest run the join leaves (min), just over the 10 min below which a run is rest. */
private const val JOIN_MIN_RUN_MIN = 11.0
private const val JOIN_PASSES = 3
private const val JOIN_LONG = "Eased: you ran long only days before."
private const val JOIN_LOAD = "Reduced: these 7 days stay close to what you have been running."

/**
 * Eases the first rebuilt days to the ones already run: no second long run within [REPLAN_LONG_GAP_DAYS] days, and no 7
 * days that hold both above [DANIELS_BUILDER_RAMP] times the most run in any 7 of the last [REPLAN_JOIN_LOOKBACK_DAYS]
 * days (or the builder's floor for a first week). A clearly lighter week becomes a recovery week. [rebuilt]
 * days give way first, then the [open] ones: days ahead kept as planned. Each only gets less. Mirrors
 * replan.ts#easeJoin.
 */
private class JoinEaser(
    private val plan: TrainingPlan,
    private val rebuilt: Set<String>,
    private val open: Set<String>,
    private val asOf: String,
    private val ran: Map<String, PlanProgressEntry>,
    runs: List<RecentRun>
) {
    private val days = LinkedHashMap<String, List<WorkoutSuggestion>>()
    private val runM = HashMap<String, Double>()

    init {
        for (w in plan.weeks) for (d in w.days) days[planDayDate(plan, w, d)] = d.sessions
        for (r in runs) runM[r.date] = (runM[r.date] ?: 0.0) + r.distanceM
    }

    private fun metres(ss: List<WorkoutSuggestion>) = ss.fold(0.0) { a, s ->
        a + if (isAdaptableRun(s)) (s.targetDistanceM ?: 0.0) else 0.0
    }

    private fun dayM(date: String) = if (date < asOf) runM[date] ?: 0.0 else metres(days[date].orEmpty())

    private fun sevenM(end: String) = (0 until WEEK_DAYS).fold(0.0) { a, k -> a + dayM(DateKeys.addDays(end, -k)) }

    fun ease(): TrainingPlan {
        val first = rebuilt.minOrNull() ?: return plan
        for (k in 0 until REPLAN_LONG_GAP_DAYS) easeLong(DateKeys.addDays(first, k))
        val most = (1..REPLAN_JOIN_LOOKBACK_DAYS).maxOf { sevenM(DateKeys.addDays(asOf, -it)) }
        val cap = max(DANIELS_BUILDER_RAMP * most, PLAN_MIN_START_WEEKLY_KM * 1000)
        // A pass more than once, because the runs held at the shortest size cut less than asked.
        val steps = if (most > 0) listOf(rebuilt, open) else emptyList()
        for (may in steps) {
            val from = may.min()
            val ends = (0 until DateKeys.daysBetween(from, first) + WEEK_DAYS).map { DateKeys.addDays(from, it) }
            repeat(JOIN_PASSES) { for (end in ends) easeWeek(end, cap, may) }
        }
        return plan.copy(
            weeks = plan.weeks.map { w ->
                val next = w.days.map { d -> d.copy(sessions = days[planDayDate(plan, w, d)] ?: d.sessions) }
                if (next == w.days) w else lighter(w, danielsWeekTotals(w.copy(days = next)))
            }
        )
    }

    private fun lighter(before: PlanWeek, eased: PlanWeek): PlanWeek {
        val cut = (eased.targetTss ?: 0.0) < (before.targetTss ?: 0.0) * (1 - DISRUPTION_RECOVERY_WEEK_CUT)
        return if (cut && before.phase != PlanPhase.TAPER) eased.copy(phase = PlanPhase.RECOVERY) else eased
    }

    private fun doneLong(date: String): Boolean = days[date].orEmpty().withIndex().any { (i, s) ->
        s.type == WorkoutType.LONG &&
            (date >= asOf || sessionKey(date, i) in ran || dayM(date) >= (s.targetDistanceM ?: Double.POSITIVE_INFINITY) / 2)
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

    /** Easy running goes first; when half of it is not enough, quality goes easy. */
    private fun easeWeek(end: String, cap: Double, may: Set<String>) {
        val over = sevenM(end) - cap
        if (over <= 0) return
        val mine = (WEEK_DAYS - 1 downTo 0).map { DateKeys.addDays(end, -it) }.filter { it in may }
        val flexM = mine.fold(0.0) { a, d -> a + metres(days[d].orEmpty().filterNot(::isPlannedQuality)) }
        val all = over > flexM / 2
        val f = max(0.0, 1 - over / (if (all) mine.fold(0.0) { a, d -> a + metres(days[d].orEmpty()) } else flexM))
        fun least(s: WorkoutSuggestion) = min(1.0, max(f, JOIN_MIN_RUN_MIN * 60 / max(1.0, s.targetDurationSec ?: 0.0)))
        for (d in mine) {
            days[d] = days[d].orEmpty().map { s ->
                when {
                    !isPlannedQuality(s) -> scaledSession(s, least(s), JOIN_LOAD)
                    all -> easyInstead(s, JOIN_LOAD, Double.POSITIVE_INFINITY, least(s))
                    else -> s
                }
            }
        }
    }
}

@Suppress("CyclomaticComplexMethod", "LongMethod", "LongParameterList") // mirrors the TS function step for step
private fun attemptReplan(
    plan: TrainingPlan,
    weeks: List<PlanWeek>,
    progress: PlanProgress?,
    opts: ReplanOptions,
    asOf: String,
    c: Int,
    from: Int
): Attempt {
    val start = DateKeys.toDateKey(plan.startDate)
    val total = weeks.size
    val remaining = total - from
    val fromStart = DateKeys.addDays(start, from * 7)

    val inputs = danielsPlanInputs(
        DanielsPlanInputsParams(
            profile = opts.profile,
            runs = opts.runs,
            asOf = asOf,
            currentVdot = gapVdot(opts.currentVdot, opts.gap),
            trainingVdot = opts.trainingVdot
        )
    )
    val rebuilt = rebuildRemainder(plan, weeks, opts, inputs, from)
    if (DateKeys.toDateKey(rebuilt.startDate) != fromStart) {
        throw ReplanException(
            ReplanErrorCode.MISALIGNED,
            "The plan's weeks do not end on its race date (${plan.goal.date ?: "none"}); make a new plan instead."
        )
    }

    val ran = ranKeys(plan, progress)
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
                    val week = fresh.copy(weekNumber = old.weekNumber, days = days)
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
        raceBuiltFor = stillBuiltFor(plan, asOf)
    )

    // The real history: every run before asOf (the spike walker keeps its 30 days).
    val realRuns = opts.runs
        .filter { it.distanceM > 0 && it.sportType in RUN_SPORTS && DateKeys.toDateKey(it.date) < asOf }
        .map { RecentRun(DateKeys.toDateKey(it.date), jsRound(it.distanceM)) }
        .sortedWith(compareBy<RecentRun> { it.date }.thenBy { it.distanceM })
    val athlete = opts.athleteContext
    val rebuiltDays = regenerated.filterTo(HashSet()) { it >= fromStart }
    fun join(p: TrainingPlan) = JoinEaser(p, rebuiltDays, regenerated, asOf, ran, realRuns).ease()
    joined = join(joined)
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
        for (wk in src.weeks) {
            for (d in wk.days) {
                val date = planDayDate(src, wk, d)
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
                if (changed) danielsWeekTotals(wk.copy(days = days)) else wk
            }
        )
    }

    /**
     * True when a finding is about kept history only, which no re-plan can change: anything in a past week, a
     * session finding on a kept day, or a long-run share whose longest run is on a kept day. [offset] maps a
     * slice's week numbers back to the joined plan's.
     */
    fun onHistory(v: GuardrailViolation, offset: Int): Boolean {
        val wi = (v.weekNumber ?: return false) - 1 + offset
        if (wi < c) return true
        val week = joined.weeks.getOrNull(wi) ?: return false
        val at = SESSION_FINDING.find(v.message)
        val day = when {
            at != null -> week.days.find { it.day == at.groupValues[1].toInt() }
            v.rule == RULE_LONG -> longestRunDay(week)
            else -> null
        }
        return day != null && planDayDate(joined, week, day) !in regenerated
    }

    fun actionable(vs: List<GuardrailViolation>, offset: Int) = vs.filter { it.severity == ERROR && !onHistory(it, offset) }

    fun check(): Check {
        val whole = validatePlan(joined, joinedCtx).violations
        val tail = validateDanielsPlan(slice(joined, from, real = false), tailCtx).violations
        val real = realHistoryErrors(validatePlan(slice(joined, c, real = true), viewCtx), seeded)
        return Check(whole, tail, actionable(whole, 0), actionable(tail, from), actionable(real, c))
    }

    val repairs = mutableListOf<GuardrailViolation>()
    var state = check()
    var pass = 0
    while (pass++ < REPLAN_REPAIR_PASSES && state.count > 0) {
        if (state.wholeErrors.isNotEmpty()) {
            val r = repairPlan(joined, joinedCtx)
            repairs += r.fixed
            joined = takeRegenerated(r.plan)
        }
        val tail = slice(joined, from, real = false)
        if (actionable(validateDanielsPlan(tail, tailCtx).violations, from).isNotEmpty()) {
            val r = repairPlan(tail, tailCtx)
            repairs += r.fixed
            joined = takeRegenerated(r.plan)
        }
        // The real view only owns spikes and the seeded ramp, so only those are repaired there: its realized week
        // is light by design (missed days are rest), and the week-shape repairs would shrink the rest of it.
        val view = slice(joined, c, real = true)
        val real = actionable(realHistoryErrors(validatePlan(view, viewCtx), seeded), c)
        if (real.any { it.rule == LoadRules.SINGLE_RUN_SPIKE }) {
            val r = repairDanielsLoad(view, viewCtx.load)
            repairs += r.fixed
            joined = takeRegenerated(r.plan)
        } else if (real.isNotEmpty()) {
            val r = repairPlan(view, viewCtx)
            repairs += r.fixed
            joined = takeRegenerated(r.plan)
        }
        // A repair may move distance to another day.
        joined = join(joined)
        state = check()
    }
    val errors = (state.wholeErrors + state.tailErrors + state.realErrors).distinctBy { "${it.rule}|${it.message}" }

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
        plan = joined,
        validation = validation,
        errors = errors,
        keptDays = keptDays,
        regenerated = regenerated,
        repairs = repairs,
        inputs = inputs,
        fromWeek = from + 1,
        join = ::join,
        historyFindings = state.whole.count { it.severity == ERROR && (it.weekNumber ?: 0) > c && onHistory(it, 0) }
    )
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
