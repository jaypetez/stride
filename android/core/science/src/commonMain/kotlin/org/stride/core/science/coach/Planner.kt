package org.stride.core.science.coach

import kotlin.math.sqrt
import org.stride.core.science.anchors.resolveThresholdSpeed
import org.stride.core.science.heat.HEAT_NOT_RECOMMENDED_ABOVE_F
import org.stride.core.science.model.AcwrFlag
import org.stride.core.science.model.AthleteProfile
import org.stride.core.science.model.CoachContext
import org.stride.core.science.model.HeatAdjustment
import org.stride.core.science.model.IntensityLabel
import org.stride.core.science.model.PlanDay
import org.stride.core.science.model.PlanPhase
import org.stride.core.science.model.RaceDistance
import org.stride.core.science.model.RaceGoal
import org.stride.core.science.model.Readiness
import org.stride.core.science.model.RecentActivity
import org.stride.core.science.model.RepeatStep
import org.stride.core.science.model.SimpleStep
import org.stride.core.science.model.SportType
import org.stride.core.science.model.StepPaceRange
import org.stride.core.science.model.WorkoutHeat
import org.stride.core.science.model.WorkoutStep
import org.stride.core.science.model.WorkoutSuggestion
import org.stride.core.science.model.WorkoutType
import org.stride.core.science.plan.GAP_CARRY_ON_MAX_DAYS
import org.stride.core.science.plan.GAP_RESUME_EASY_DAYS
import org.stride.core.science.plan.withSteps
import org.stride.core.science.util.DateKeys
import org.stride.core.science.util.jsRound
import org.stride.core.science.util.jsString
import org.stride.core.science.util.mpsToSecPerKm
import org.stride.core.science.util.toFixed
import org.stride.core.science.util.truthy
import org.stride.core.science.vdot.danielsPaces
import org.stride.core.science.vdot.thresholdSpeedFromVdot
import org.stride.core.science.wellness.isLowReadiness

/* Deterministic session maker and next-workout suggestion. Mirrors packages/core/src/coach/planner.ts. */

/** Threshold speed used when the athlete has no anchors (~5:33/km). */
const val DEFAULT_THRESHOLD_MPS = 3.0

/** Race distance in metres (custom falls back to 10 km). Mirrors planner.ts#resolveRaceDistanceM. */
fun resolveRaceDistanceM(goal: RaceGoal): Double = when (goal.distance) {
    RaceDistance.FIVE_K -> 5000.0
    RaceDistance.TEN_K -> 10_000.0
    RaceDistance.HALF -> 21_097.0
    RaceDistance.MARATHON -> 42_195.0
    RaceDistance.CUSTOM -> goal.customDistanceM ?: 10_000.0
}

/** Profile threshold, else from VDOT, else [DEFAULT_THRESHOLD_MPS]. Mirrors planner.ts#thresholdOf. */
internal fun thresholdOf(profile: AthleteProfile): Double = resolveThresholdSpeed(profile)
    ?: if (profile.vdot.truthy()) thresholdSpeedFromVdot(profile.vdot!!) else DEFAULT_THRESHOLD_MPS

private data class Intensity(val overallIf: Double, val paceIf: Double, val hrZone: Int, val label: IntensityLabel?)

private val INTENSITY = mapOf(
    WorkoutType.EASY to Intensity(0.68, 0.75, 2, IntensityLabel.E),
    WorkoutType.LONG to Intensity(0.7, 0.72, 2, IntensityLabel.E),
    WorkoutType.RECOVERY to Intensity(0.6, 0.65, 1, IntensityLabel.E),
    WorkoutType.TEMPO to Intensity(0.85, 0.9, 3, IntensityLabel.M),
    WorkoutType.THRESHOLD to Intensity(0.88, 0.97, 4, IntensityLabel.T),
    WorkoutType.INTERVAL to Intensity(0.92, 1.02, 5, IntensityLabel.I),
    WorkoutType.REPETITION to Intensity(0.95, 1.1, 5, IntensityLabel.R),
    WorkoutType.RACE to Intensity(1.0, 1.0, 5, IntensityLabel.T),
    WorkoutType.REST to Intensity(0.0, 0.0, 1, null),
    WorkoutType.CROSS_TRAINING to Intensity(0.5, 0.0, 1, null)
)

/** Session types that count as "hard" (quality) days for the 48 h rule. Mirrors planner.ts#QUALITY_TYPES. */
val QUALITY_TYPES: Set<WorkoutType> =
    setOf(WorkoutType.TEMPO, WorkoutType.THRESHOLD, WorkoutType.INTERVAL, WorkoutType.REPETITION, WorkoutType.RACE)

private val TITLES = mapOf(
    WorkoutType.EASY to "Easy run",
    WorkoutType.LONG to "Long run",
    WorkoutType.RECOVERY to "Recovery run",
    WorkoutType.TEMPO to "Tempo run",
    WorkoutType.THRESHOLD to "Threshold session",
    WorkoutType.INTERVAL to "Interval session",
    WorkoutType.REPETITION to "Repetition / strides",
    WorkoutType.RACE to "Race",
    WorkoutType.REST to "Rest day",
    WorkoutType.CROSS_TRAINING to "Cross-training"
)

/**
 * Where a Daniels plan paces its easy, long and recovery runs inside `danielsPaces(vdot).easy`, as a fraction from
 * the fast end (0) to the slow end (1): the slow end (PLAN-028). Mirrors planner.ts#E_RUN_PACE_POINT.
 */
const val E_RUN_PACE_POINT = 1.0

/** Seconds per km at [point] of the E range at [vdot] (0 fast end, 1 slow end), unrounded. Mirrors planner.ts#eRangeSecPerKm. */
fun eRangeSecPerKm(vdot: Double, point: Double): Double {
    val e = danielsPaces(vdot).easy
    return e.fast.secPerKm + point * (e.slow.secPerKm - e.fast.secPerKm)
}

/** Session types paced from the E range in a Daniels plan. Mirrors planner.ts#E_RUN_TYPES. */
private val E_RUN_TYPES = setOf(WorkoutType.EASY, WorkoutType.LONG, WorkoutType.RECOVERY)

/**
 * Builds one session. durationSec = round(min x 60); targetTss = IF^2 x hours x 100 to 0 dp (overall IF);
 * pace = round(1000 / (threshold x pace IF)) s/km and distance = round(speed x durationSec), both computed only
 * when speed > 0 (pace omitted and distance 0 otherwise). An easy, long or recovery session given a [vdot] > 0 (a
 * Daniels plan's anchor, PLAN-028) runs at [E_RUN_PACE_POINT] of `danielsPaces(vdot).easy` instead.
 * REST sessions carry no pace/zone/label.
 * Mirrors packages/core/src/coach/planner.ts#makeSession (TS `opts` are the named trailing parameters).
 */
fun makeSession(
    type: WorkoutType,
    durationMin: Double,
    thresholdSpeedMps: Double,
    date: String? = null,
    rationale: String? = null,
    description: String? = null,
    vdot: Double? = null
): WorkoutSuggestion {
    val it = INTENSITY.getValue(type)
    if (type == WorkoutType.REST) {
        return WorkoutSuggestion(
            type = type,
            title = TITLES.getValue(WorkoutType.REST),
            description = description ?: "Full rest. Recovery is when adaptation happens.",
            date = date,
            targetDurationSec = 0.0,
            targetTss = 0.0,
            rationale = rationale ?: "Rest days let fitness consolidate and reduce injury risk."
        )
    }
    val speed = if (vdot != null && vdot > 0 && type in E_RUN_TYPES) {
        1000 / eRangeSecPerKm(vdot, E_RUN_PACE_POINT)
    } else {
        thresholdSpeedMps * it.paceIf
    }
    val durationSec = jsRound(durationMin * 60)
    val tss = toFixed(it.overallIf * it.overallIf * (durationMin / 60) * 100, 0)
    val pace = if (speed > 0) jsRound(mpsToSecPerKm(speed)) else null
    val hasPace = pace != null && pace.isFinite()
    return WorkoutSuggestion(
        type = type,
        label = it.label,
        title = "${TITLES.getValue(type)} (${jsString(jsRound(durationMin))} min)",
        description = description ?: describeType(type, durationMin),
        date = date,
        targetDistanceM = if (hasPace) jsRound(speed * durationSec) else 0.0,
        targetDurationSec = durationSec,
        targetPaceSecPerKm = if (hasPace) pace else null,
        targetHrZone = it.hrZone,
        targetTss = tss,
        rationale = rationale ?: defaultRationale(type)
    )
}

/**
 * The athlete's threshold speed for a session: an explicit `thresholdSpeedMps` > 0 wins, then `vdot` > 0 (via
 * [thresholdSpeedFromVdot]) (PLAN-010); a legacy session inverts pace IF on its target pace; else
 * [DEFAULT_THRESHOLD_MPS]. Mirrors planner.ts#thresholdFromSession.
 */
fun thresholdFromSession(session: WorkoutSuggestion): Double {
    session.thresholdSpeedMps?.takeIf { it > 0 }?.let { return it }
    session.vdot?.takeIf { it > 0 }?.let { return thresholdSpeedFromVdot(it) }
    val paceIf = INTENSITY.getValue(session.type).paceIf
    val pace = session.targetPaceSecPerKm
    return if (pace.truthy() && paceIf > 0) 1000 / pace!! / paceIf else DEFAULT_THRESHOLD_MPS
}

/**
 * Copies [from]'s explicit pace anchors (`vdot`, `thresholdSpeedMps`, PLAN-010) onto [to], a session re-derived from
 * it; absent anchors are not added, so legacy sessions are unchanged. Mirrors planner.ts#carryPaceAnchors.
 */
fun carryPaceAnchors(from: WorkoutSuggestion, to: WorkoutSuggestion): WorkoutSuggestion = to.copy(
    vdot = from.vdot ?: to.vdot,
    thresholdSpeedMps = from.thresholdSpeedMps ?: to.thresholdSpeedMps
)

/**
 * Rebuilds [session] at a new duration, keeping date, rationale and pace anchors but not its steps (REST unchanged).
 * Mirrors planner.ts#rescaleSession.
 */
fun rescaleSession(session: WorkoutSuggestion, durationMin: Double): WorkoutSuggestion {
    if (session.type == WorkoutType.REST) return session
    return carryPaceAnchors(
        session,
        makeSession(
            session.type,
            durationMin,
            thresholdFromSession(session),
            date = session.date,
            rationale = session.rationale,
            vdot = session.vdot
        )
    )
}

/** Length of the easy run that replaces a hard session when it is too hot. Mirrors planner.ts#HEAT_EASY_FALLBACK_MIN. */
const val HEAT_EASY_FALLBACK_MIN = 30.0

/**
 * A week's planned running distance in metres, the one rule every week total (targetDistanceKm) uses (PLAN-029): every
 * session's targetDistanceM except rest and cross-training, the race included. Mirrors planner.ts#weekDistanceM.
 */
fun weekDistanceM(days: List<PlanDay>): Double {
    var m = 0.0
    for (d in days) {
        for (s in d.sessions) {
            if (s.type != WorkoutType.REST && s.type != WorkoutType.CROSS_TRAINING) m += s.targetDistanceM ?: 0.0
        }
    }
    return m
}

/** Session types that count as "hard running" for the heat rule. Mirrors planner.ts#isHardOrLong. */
fun isHardOrLong(type: WorkoutType): Boolean = type in QUALITY_TYPES || type == WorkoutType.LONG

private val WorkoutType.wire: String get() = name.lowercase()

/**
 * Applies today's heat adjustment to a next-workout suggestion (RACE-022). No conditions: unchanged. Rest and
 * cross-training only record it. `notRecommended`: a hard or long session becomes an easy
 * [HEAT_EASY_FALLBACK_MIN]-minute run (anchors carried), and pace, distance and steps are dropped (run by effort).
 * Otherwise the pace slows by `pct` (`round(pace * (1 + pct/100))`); structured steps slow their bands the same way and
 * the targets become the step totals, else the distance is re-derived from the duration. Mirrors
 * planner.ts#applyHeatToWorkout.
 */
@Suppress("ReturnCount")
fun applyHeatToWorkout(suggestion: WorkoutSuggestion, heat: HeatAdjustment?): WorkoutSuggestion {
    if (heat == null) return suggestion
    if (suggestion.type == WorkoutType.REST || suggestion.type == WorkoutType.CROSS_TRAINING) {
        return suggestion.copy(heat = WorkoutHeat.of(heat))
    }
    if (heat.notRecommended) {
        val base = if (isHardOrLong(suggestion.type)) {
            val rationale = "Temperature + dew point is ${jsString(heat.sumF)}°F " +
                "(above ${jsString(HEAT_NOT_RECOMMENDED_ABOVE_F)}°F), so hard running is not recommended: " +
                "today's ${suggestion.type.wire} session was swapped for a short easy run by effort."
            val easy = makeSession(
                WorkoutType.EASY,
                HEAT_EASY_FALLBACK_MIN,
                thresholdFromSession(suggestion),
                date = suggestion.date,
                rationale = rationale
            )
            carryPaceAnchors(suggestion, easy)
        } else {
            suggestion
        }
        // Run by effort: no pace, no distance and no paced structure.
        return base.copy(
            targetPaceSecPerKm = null,
            targetDistanceM = null,
            steps = null,
            description = "${base.description} Too hot for pace targets today: run by effort (HR zone), stay cool and hydrate.",
            heat = WorkoutHeat.of(heat, base.targetPaceSecPerKm)
        )
    }
    val pct = heat.pct ?: 0.0
    val basePace = suggestion.targetPaceSecPerKm
    if (basePace == null || basePace <= 0) return suggestion.copy(heat = WorkoutHeat.of(heat))
    val pace = jsRound(basePace * (1 + pct / 100))
    val out = suggestion.copy(targetPaceSecPerKm = pace, heat = WorkoutHeat.of(heat, basePace))
    val steps = suggestion.steps
    return when {
        steps != null -> withSteps(out, heatAdjustSteps(steps, pct))
        suggestion.targetDurationSec != null -> out.copy(targetDistanceM = jsRound((suggestion.targetDurationSec * 1000) / pace))
        else -> out
    }
}

/** Slows each step's pace band by [pct] (`round(x * (1 + pct/100))`). Mirrors planner.ts#heatAdjustSteps. */
private fun heatAdjustSteps(steps: List<WorkoutStep>, pct: Double): List<WorkoutStep> {
    fun slow(s: SimpleStep): SimpleStep = s.paceRange?.let { r ->
        s.copy(
            paceRange = StepPaceRange(
                fastSecPerKm = jsRound(r.fastSecPerKm * (1 + pct / 100)),
                slowSecPerKm = jsRound(r.slowSecPerKm * (1 + pct / 100))
            )
        )
    } ?: s
    return steps.map { step ->
        when (step) {
            is RepeatStep -> step.copy(steps = step.steps.map(::slow))
            is SimpleStep -> slow(step)
        }
    }
}

private fun describeType(type: WorkoutType, durationMin: Double): String {
    val m = jsString(jsRound(durationMin))
    return when (type) {
        WorkoutType.EASY -> "$m min at a conversational, aerobic pace."

        WorkoutType.LONG -> "$m min steady long run to build aerobic durability."

        WorkoutType.RECOVERY -> "$m min very easy to promote recovery."

        WorkoutType.TEMPO -> "Warm up, then a sustained comfortably-hard tempo block, then cool down (~$m min total)."

        WorkoutType.THRESHOLD ->
            "Warm up, then threshold intervals (e.g. 3-4 × 8 min at T pace, 90s jog), then cool down (~$m min total)."

        WorkoutType.INTERVAL ->
            "Warm up, then VO2max intervals (e.g. 5-6 × 3 min hard, equal jog recovery), then cool down (~$m min total)."

        WorkoutType.REPETITION -> "Warm up, then short fast reps / strides for economy (e.g. 8-10 × 30s), then cool down."

        else -> "$m min session."
    }
}

private fun defaultRationale(type: WorkoutType): String = if (type in QUALITY_TYPES) {
    "Targeted intensity to drive the specific adaptation for this phase; keep the hard parts controlled."
} else {
    "Most weekly volume should be easy (the ~80/20 principle) to build aerobic fitness while staying fresh."
}

/** `Number(n.toFixed(0))` rendered the way a JS template literal prints it. */
private fun roundText(n: Double): String = jsString(toFixed(n, 0))

/** With low readiness, a score below this gets a recovery run instead of an easy one. Mirrors planner.ts. */
const val LOW_READINESS_RECOVERY_BELOW = 40

/** Low readiness: recovery 30 min below [LOW_READINESS_RECOVERY_BELOW], else easy 40 min; null otherwise. */
private fun lowReadinessSession(ready: Readiness?, threshold: Double): WorkoutSuggestion? {
    if (ready == null || !isLowReadiness(ready)) return null
    val veryLow = ready.score < LOW_READINESS_RECOVERY_BELOW
    val first = ready.reasons.firstOrNull() ?: "recovery signals are poor."
    return makeSession(
        if (veryLow) WorkoutType.RECOVERY else WorkoutType.EASY,
        if (veryLow) 30.0 else 40.0,
        threshold,
        rationale = "Your readiness is low (${ready.score}/100): $first Keep today ${if (veryLow) "very easy" else "easy"} " +
            "and save intensity for when your body has caught up."
    )
}

private fun impliedIntensity(tss: Double, durationSec: Double): Double {
    val hours = durationSec / 3600
    if (hours <= 0) return 0.0
    return sqrt(tss / (hours * 100))
}

/** A hard run blocks quality on its own day and the next: ~48 h, as the plan guardrail spaces hard days. */
const val HARD_RUN_SPACING_DAYS = 2

/** A run with at least this long in the hard zone was hard. Low on purpose: heart rate lags short intervals. */
const val HARD_RUN_MIN_SEC = 300

/** Below this TSB the readiness reasons say "accumulated fatigue", so the rationale does not say "fresh". */
private const val FRESH_WORDS_MIN_TSB = -10

/** A run at least this far is a long run: no quality on its day or the next, however easy it was. */
const val RECENT_LONG_RUN_MIN_KM = 14

private val RUN_SPORTS = setOf(SportType.RUN, SportType.TRAIL_RUN, SportType.TREADMILL_RUN)

/** A long run, not a ride of the same distance. */
private fun wasLong(a: RecentActivity): Boolean = a.sportType in RUN_SPORTS && a.distanceKm >= RECENT_LONG_RUN_MIN_KM

/** Hard by its time in the hard zone (heart rate, else pace); by its average load when that is not known. */
private fun wasHard(run: RecentActivity): Boolean =
    run.hardSec?.let { it >= HARD_RUN_MIN_SEC } ?: (impliedIntensity(run.tss, run.durationSec) > 0.82)

/**
 * Days off before the comeback [today] belongs to, by the plan's break rule (PLAN-033): more than
 * [GAP_CARRY_ON_MAX_DAYS] days without training, then [GAP_RESUME_EASY_DAYS] easy-only days. 0 when today is not one of
 * those days. [dates] are local days, newest first. Mirrors planner.ts#comebackAfterDaysOff.
 */
private fun comebackAfterDaysOff(dates: List<String>, today: String): Int =
    (0 until GAP_RESUME_EASY_DAYS).firstNotNullOfOrNull { back ->
        val day = DateKeys.addDays(today, -back)
        val before = if (back > 0 && day !in dates) null else dates.firstOrNull { it < day }
        before?.let { DateKeys.daysBetween(it, day) - 1 }?.takeIf { it > GAP_CARRY_ON_MAX_DAYS }
    } ?: 0

/** An easy run while a hard or long run of today or yesterday settles, else null. */
private fun spacingSession(context: CoachContext, today: String, threshold: Double): WorkoutSuggestion? {
    // Any run in the window, not only the last: an easy jog after the intervals does not undo them.
    fun isRecent(a: RecentActivity) = DateKeys.daysBetween(a.date, today) < HARD_RUN_SPACING_DAYS
    val lastHard = context.recentActivities.indexOfFirst { isRecent(it) && wasHard(it) }
    val why = when {
        lastHard == 0 -> "Your last session was hard, so keep ~48h between quality days"

        lastHard > 0 -> "You ran hard in the last two days, so keep ~48h between quality days"

        context.recentActivities.any { isRecent(it) && wasLong(it) } ->
            "You ran long in the last two days, so let that settle before quality work"

        else -> return null
    }
    return makeSession(
        WorkoutType.EASY,
        45.0,
        threshold,
        rationale = "$why: an easy run aids recovery and preserves the 80/20 balance."
    )
}

/**
 * Next session from the coach context, first match wins:
 * 1. ACWR very high or TSB < -25 -> recovery 30 min (back off);
 * 1b. low readiness (RACE-023) -> recovery 30 min below [LOW_READINESS_RECOVERY_BELOW], else easy 40 min;
 * 2. a hard run ([HARD_RUN_MIN_SEC] in the hard zone) or a long one ([RECENT_LONG_RUN_MIN_KM]) today or yesterday -> easy 45 min (~48 h between quality days);
 * 2b. first days back after a break (PLAN-033's rule) -> easy 45 min;
 * 3. hard share < 18% and TSB > -12 -> threshold 50 min (interval in the peak phase);
 * 4. no run >= 14 km in recentActivities and TSB > -10 -> long 80 min;
 * 5. otherwise easy 50 min.
 * Missing fitness/ACWR/distribution count as TSB 0, flag OK, hard 0%.
 * Mirrors packages/core/src/coach/planner.ts#proposeNextWorkout.
 */
@Suppress("ReturnCount") // One return per rule; the rule order IS the algorithm.
fun proposeNextWorkout(context: CoachContext, profile: AthleteProfile): WorkoutSuggestion {
    val threshold = thresholdOf(profile)
    val tsb = context.fitness?.tsb ?: 0.0
    val acwrFlag = context.acwr?.flag ?: AcwrFlag.OK
    val hardPct = context.weeklyDistribution?.hardPct ?: 0.0
    // Local days on both sides: a UTC "today" can be a day ahead and hide yesterday's hard run.
    val today = DateKeys.toDateKey(context.today ?: context.generatedAt)

    val hasRecentLong = context.recentActivities.any(::wasLong)

    if (acwrFlag == AcwrFlag.VERY_HIGH || tsb < -25) {
        return makeSession(
            WorkoutType.RECOVERY,
            30.0,
            threshold,
            rationale = "Your form (TSB ${roundText(tsb)}) and workload signals say back off — " +
                "an easy recovery run keeps things ticking without adding fatigue."
        )
    }
    // RACE-023: low readiness (e.g. an elevated resting HR) never gets a hard or long session.
    lowReadinessSession(context.readiness, threshold)?.let { return it }
    spacingSession(context, today, threshold)?.let { return it }
    val daysOff = comebackAfterDaysOff(context.recentActivities.map { it.date }, today)
    if (daysOff > 0) {
        return makeSession(
            WorkoutType.EASY,
            45.0,
            threshold,
            rationale = "You are coming back after $daysOff days off: keep the first $GAP_RESUME_EASY_DAYS days easy " +
                "before any quality or long run."
        )
    }
    if (hardPct < 18 && tsb > -12) {
        val form = if (tsb >= FRESH_WORDS_MIN_TSB) {
            "You're reasonably fresh (TSB ${roundText(tsb)})"
        } else {
            "You carry some fatigue (TSB ${roundText(tsb)}), not enough to rule out quality,"
        }
        val type = if (context.planPhase == PlanPhase.PEAK) WorkoutType.INTERVAL else WorkoutType.THRESHOLD
        val name = if (type == WorkoutType.INTERVAL) "interval" else "threshold"
        return makeSession(
            type,
            50.0,
            threshold,
            rationale = "$form and only ${roundText(hardPct)}% of this week has been hard — " +
                "a $name session nudges you toward the ~20% quality target."
        )
    }
    if (!hasRecentLong && tsb > -10) {
        return makeSession(
            WorkoutType.LONG,
            80.0,
            threshold,
            rationale = "No long run in the last week — a steady long run develops aerobic durability, " +
                "the backbone of distance fitness."
        )
    }
    return makeSession(
        WorkoutType.EASY,
        50.0,
        threshold,
        rationale = "An easy aerobic run fits your current form (TSB ${roundText(tsb)}) and keeps the week's " +
            "intensity distribution balanced."
    )
}
