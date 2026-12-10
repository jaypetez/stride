package org.stride.core.data.plan

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import java.time.temporal.TemporalAdjusters
import org.stride.core.science.coach.resolveRaceDistanceM
import org.stride.core.science.model.AthleteProfile
import org.stride.core.science.model.GuardrailViolation
import org.stride.core.science.model.PlanKind
import org.stride.core.science.model.PlanPreferences
import org.stride.core.science.model.RaceDistance
import org.stride.core.science.model.RaceGoal
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.plan.AthleteGuardrailContext
import org.stride.core.science.plan.AthletePlanParams
import org.stride.core.science.plan.BUILD_MAX_WEEKS
import org.stride.core.science.plan.BUILD_MIN_WEEKS
import org.stride.core.science.plan.DanielsPlanInputsParams
import org.stride.core.science.plan.FitnessSeed
import org.stride.core.science.plan.PlanGuardrailContext
import org.stride.core.science.plan.PlanHistoryRun
import org.stride.core.science.plan.PlanSkeletonParams
import org.stride.core.science.plan.buildAthletePlan
import org.stride.core.science.plan.buildPlanSkeleton
import org.stride.core.science.plan.danielsPlanInputs
import org.stride.core.science.plan.repairPlan
import org.stride.core.science.plan.validatePlan

const val MIN_PLAN_WEEKS = 4
const val MAX_PLAN_WEEKS = 24

/** The build-plan length the form starts at (MVP-026). */
const val DEFAULT_BUILD_WEEKS = 8

/**
 * What the plan form collects (MVP-018). A [PlanKind.RACE] plan needs a [raceDate]; a [PlanKind.BUILD] plan
 * (MVP-026, no race) ignores the race fields and lasts [weeks] ([BUILD_MIN_WEEKS]..[BUILD_MAX_WEEKS]).
 * [preferences] (PLAN-050) are the run days and long-run day the Daniels builder lays the week out with; null uses its
 * defaults (5 run days, long run on Sunday).
 */
data class PlanRequest(
    val distance: RaceDistance,
    val raceDate: LocalDate?,
    val goalTimeSec: Double? = null,
    val kind: PlanKind = PlanKind.RACE,
    val weeks: Int = DEFAULT_BUILD_WEEKS,
    val preferences: PlanPreferences? = null
) {
    companion object {
        /** A no-race "build my fitness" request of [weeks] weeks. */
        fun build(weeks: Int, preferences: PlanPreferences? = null): PlanRequest =
            PlanRequest(RaceDistance.TEN_K, raceDate = null, kind = PlanKind.BUILD, weeks = weeks, preferences = preferences)
    }
}

sealed interface PlanResult {
    /**
     * Passed validatePlan with [context], possibly after repairPlan applied [repairs]. [seed] is the recent training
     * (MVP-025), null when there were fewer than 3 recent runs. [context] is the guardrail context the plan was
     * validated with: the athlete's CTL ramp plus, for a Daniels plan, the single-run spike baseline (PLAN-013). It is
     * what [PlanRepository] stores next to the plan.
     */
    data class Created(
        val plan: TrainingPlan,
        val repairs: List<GuardrailViolation>,
        val seed: FitnessSeed? = null,
        val context: PlanGuardrailContext = PlanGuardrailContext()
    ) : PlanResult

    /** Still violates the guardrails after repair; nothing is saved. */
    data class Rejected(val violations: List<GuardrailViolation>) : PlanResult

    /** The request itself is unusable (e.g. the race is before the plan could start). */
    data class Invalid(val message: String) : PlanResult
}

/** Plans start on the Monday after [today] (a Monday also moves to the next one). */
fun planStartDate(today: LocalDate): LocalDate = today.with(TemporalAdjusters.next(DayOfWeek.MONDAY))

/**
 * The earliest race date: the Sunday that ends the first plan week. Plans end ON race day
 * (core:science aligns the last week to it), so the race needs at least one full week after [planStartDate].
 */
fun earliestRaceDate(today: LocalDate): LocalDate = planStartDate(today).plusDays(6)

/**
 * Whole weeks from [start] through the race week, clamped to [MIN_PLAN_WEEKS]..[MAX_PLAN_WEEKS]. This is the
 * REQUESTED length: core:science shrinks it to the whole weeks that fit before the race.
 */
fun planWeeks(start: LocalDate, raceDate: LocalDate): Int =
    (ChronoUnit.DAYS.between(start, raceDate) / 7 + 1).toInt().coerceIn(MIN_PLAN_WEEKS, MAX_PLAN_WEEKS)

/** Race distance in metres for a request (core:science's mapping). */
fun raceDistanceM(distance: RaceDistance): Double = resolveRaceDistanceM(RaceGoal(distance = distance))

/**
 * Builds a plan with core:science's Daniels builder (PLAN-049, mirroring the TS cutover in PLAN-026): Daniels phases
 * (or the marathon 2Q programme), structured steps and the athlete's VDOT on every session, `methodology = daniels`.
 * Its inputs come from [danielsPlanInputs] as of [today]: the profile VDOT and the [seed]'s training VDOT (else the
 * threshold speed), the last 4 weeks of [runs] and their 30-day single-run spike baseline. The goal time sets the
 * race-day pace and a marathon's goal VDOT. The builder validates and repairs with the CTL ramp of [ctx] plus the
 * spike baseline; the returned [PlanResult.Created.context] is what the plan passes [validatePlan] with.
 *
 * The plan is aligned to the race: its last week ends on race day with a race session, so for a race that is not on
 * a Sunday the first week starts a few days after the Monday from [planStartDate].
 *
 * A [PlanKind.BUILD] request (MVP-026) needs no race date: it starts on [planStartDate], lasts [PlanRequest.weeks]
 * (4..16, else [PlanResult.Invalid]) and runs phases I, II and III-lite with no taper and no race session.
 *
 * The deprecated skeleton ([generateLegacyPlan]) is only a fallback, if the builder ever throws.
 */
fun generatePlan(
    request: PlanRequest,
    profile: AthleteProfile,
    today: LocalDate,
    ctx: PlanGuardrailContext,
    planId: String,
    createdAt: String,
    seed: FitnessSeed? = null,
    runs: List<PlanHistoryRun> = emptyList()
): PlanResult {
    requestProblem(request, today)?.let { return PlanResult.Invalid(it) }
    val start = planStartDate(today)
    val raceDate = request.raceDate
    val build = request.kind == PlanKind.BUILD || raceDate == null
    val inputs = danielsPlanInputs(
        DanielsPlanInputsParams(profile = profile, runs = runs, asOf = today.toString(), trainingVdot = seed?.vdot)
    )
    val (goal, weeks) = if (request.kind == PlanKind.BUILD || raceDate == null) {
        RaceGoal(distance = request.distance, preferences = request.preferences) to request.weeks
    } else {
        RaceGoal(
            distance = request.distance,
            date = raceDate.toString(),
            goalTimeSec = request.goalTimeSec,
            preferences = request.preferences
        ) to planWeeks(start, raceDate)
    }
    val params = AthletePlanParams(
        goal = goal,
        startDate = start.toString(),
        weeks = weeks,
        asOf = createdAt,
        planId = planId,
        kind = if (build) PlanKind.BUILD else null,
        athleteContext = AthleteGuardrailContext(
            seedCtl = ctx.seedCtl,
            seedAtl = ctx.seedAtl,
            experienceLevel = ctx.experienceLevel ?: profile.experienceLevel
        )
    )
    val built = try {
        buildAthletePlan(inputs, params)
    } catch (e: IllegalArgumentException) {
        null
    } catch (e: IllegalStateException) {
        null
    } ?: return generateLegacyPlan(request, profile, today, ctx, planId, createdAt, seed)
    val result = built.result
    return PlanResult.Created(result.plan, result.repairs, seed, result.guardrailContext)
}

/**
 * The legacy skeleton path (MVP-018/025/026), superseded by the Daniels builder: kept as the fallback of [generatePlan]
 * and for plans stored before
 * the Daniels cutover. Validates and repairs once; only a plan that passes [validatePlan] with [ctx] is returned.
 */
fun generateLegacyPlan(
    request: PlanRequest,
    profile: AthleteProfile,
    today: LocalDate,
    ctx: PlanGuardrailContext,
    planId: String,
    createdAt: String,
    seed: FitnessSeed? = null
): PlanResult {
    requestProblem(request, today)?.let { return PlanResult.Invalid(it) }
    val start = planStartDate(today)
    val raceDate = request.raceDate
    val params = if (request.kind == PlanKind.BUILD || raceDate == null) {
        PlanSkeletonParams(
            profile = profile,
            goal = RaceGoal(distance = request.distance),
            weeks = request.weeks,
            startDate = start.toString(),
            planId = planId,
            createdAt = createdAt,
            seed = seed,
            kind = PlanKind.BUILD
        )
    } else {
        PlanSkeletonParams(
            profile = profile,
            goal = RaceGoal(distance = request.distance, date = raceDate.toString(), goalTimeSec = request.goalTimeSec),
            weeks = planWeeks(start, raceDate),
            startDate = start.toString(),
            planId = planId,
            createdAt = createdAt,
            seed = seed
        )
    }
    val skeleton = buildPlanSkeleton(params)
    if (validatePlan(skeleton, ctx).valid) return PlanResult.Created(skeleton, emptyList(), seed, ctx)
    val repaired = repairPlan(skeleton, ctx)
    val check = validatePlan(repaired.plan, ctx)
    return if (check.valid) PlanResult.Created(repaired.plan, repaired.fixed, seed, ctx) else PlanResult.Rejected(check.violations)
}

/** Why [request] cannot become a plan as of [today], or null when it can. */
private fun requestProblem(request: PlanRequest, today: LocalDate): String? {
    val earliest = earliestRaceDate(today)
    val raceDate = request.raceDate
    return when {
        request.kind == PlanKind.BUILD -> if (request.weeks in BUILD_MIN_WEEKS..BUILD_MAX_WEEKS) {
            null
        } else {
            "A fitness build lasts $BUILD_MIN_WEEKS to $BUILD_MAX_WEEKS weeks."
        }

        raceDate == null || raceDate.isBefore(earliest) ->
            "Pick a race date on or after $earliest, so the plan has at least one full week."

        request.goalTimeSec != null && request.goalTimeSec <= 0 -> "Goal time must be positive."

        else -> null
    }
}
