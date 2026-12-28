package org.stride.core.science.plan

import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import org.stride.core.science.coach.makeSession
import org.stride.core.science.coach.resolveRaceDistanceM
import org.stride.core.science.coach.weekDistanceM
import org.stride.core.science.model.DanielsPhase
import org.stride.core.science.model.ExperienceLevel
import org.stride.core.science.model.GuardrailViolation
import org.stride.core.science.model.IntensityLabel
import org.stride.core.science.model.PlanDay
import org.stride.core.science.model.PlanKind
import org.stride.core.science.model.PlanMethodology
import org.stride.core.science.model.PlanPhase
import org.stride.core.science.model.PlanPreferences
import org.stride.core.science.model.PlanValidation
import org.stride.core.science.model.PlanWeek
import org.stride.core.science.model.RaceDistance
import org.stride.core.science.model.RaceGoal
import org.stride.core.science.model.RepeatStep
import org.stride.core.science.model.SimpleStep
import org.stride.core.science.model.StepIntensity
import org.stride.core.science.model.StepKind
import org.stride.core.science.model.StepPaceRange
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.model.Units
import org.stride.core.science.model.WorkoutStep
import org.stride.core.science.model.WorkoutSuggestion
import org.stride.core.science.model.WorkoutType
import org.stride.core.science.util.DateKeys
import org.stride.core.science.util.jsRound
import org.stride.core.science.util.jsString
import org.stride.core.science.util.toFixed
import org.stride.core.science.vdot.FUSION_LOW_VOLUME_KM
import org.stride.core.science.vdot.MARATHON_PACE_VOLUME_KM
import org.stride.core.science.vdot.MaximalEffort
import org.stride.core.science.vdot.danielsPaces
import org.stride.core.science.vdot.easyDaysAfterRace
import org.stride.core.science.vdot.marathonTrainingPaceSecPerKm
import org.stride.core.science.vdot.milesPerWeek
import org.stride.core.science.vdot.thresholdSpeedFromVdot
import org.stride.core.science.vdot.vdotFromEffort
import org.stride.core.science.vdot.vickersModel1

/*
 * The Daniels season builder (PLAN-023) for 5k, 10k and half marathon, the marathon 2Q programme (PLAN-024) and the
 * no-race build block (MVP-026): phases (allocateDanielsPhases), hold-then-step weekly km, week templates filled from
 * the workout library by phase emphasis, the long run and E days sized under Daniels' caps and the spike rule, the
 * taper and race week, then validatePlan + validateDanielsTaper and repairPlan. Distance-first, pure and
 * deterministic. Mirrors packages/core/src/coach/daniels-plan.ts; focus lines and summaries are contract text.
 */

/** Engineering default: without a chosen peak the season may build to 30% above the current weekly distance. */
const val DANIELS_DEFAULT_PEAK_FACTOR = 1.3

/** Engineering default: without a 30-day longest run, assume it was this share of the weekly distance. */
const val DEFAULT_LONGEST_RUN_SHARE = 0.25

/** Engineering default: each loading week's TSS stays within this ratio of the previous loading week. */
const val DANIELS_BUILDER_RAMP = 1.3

/** Half marathon long run: never over 24 km (DRF4 ch. 15; Fokkema 2020). */
const val HALF_LONG_RUN_MAX_M = 24_000.0

/** Engineering default: metres every planned run stays under its limit. */
const val BUILDER_MARGIN_M = 5.0

/** Engineering default: a quality session's E warm-up and cool-down may shrink to this share. */
const val Q_EASY_MIN_FRACTION = 0.4
private const val RAMP_ITERS = 6

/** A week keeps at least this many runs when it can. */
const val MIN_WEEK_RUNS = 3

/** Engineering default: the longest session stays under this share of the week's minutes. */
const val LONGEST_SESSION_TIME_SHARE = 0.44

/** Engineering default: quality sessions take at most this share of the week's planned distance. */
const val Q_MAX_WEEK_SHARE = 0.5
private const val SIZE_PASSES = 10
private const val PAD_MIN_M = 200.0

/** A quality-session family the builder fills a Q slot with; H = I by time (DRF4 Table 4.3). */
@Serializable
enum class DanielsQFamily(val library: DanielsWorkoutFamily) {
    M(DanielsWorkoutFamily.M),
    T(DanielsWorkoutFamily.T),
    I(DanielsWorkoutFamily.I),
    H(DanielsWorkoutFamily.I),
    R(DanielsWorkoutFamily.R)
}

/** What the long-run (L) slot holds: the long run, an M session or the marathon's T-L-T. */
@Serializable
enum class LongRole {
    @SerialName("long")
    LONG,
    M,
    TLT
}

/** The athlete side of the guardrail context (PLAN-026): seed CTL/ATL and experience. */
@Serializable
data class AthleteGuardrailContext(
    val seedCtl: Double? = null,
    val seedAtl: Double? = null,
    val experienceLevel: ExperienceLevel? = null
)

/** Mirrors daniels-plan.ts#DanielsPlanParams. */
@Serializable
data class DanielsPlanParams(
    val goal: RaceGoal,
    val preferences: PlanPreferences? = null,
    val vdot: Double,
    val recentWeeklyKm: Double,
    val longestRecentRunM: Double? = null,
    val recentRuns: List<RecentRun>? = null,
    val startDate: String,
    val weeks: Int,
    val asOf: String,
    val planId: String,
    val kind: PlanKind? = null,
    val peakKm: Double? = null,
    val entry: DanielsAllocationOptions? = null,
    val importance: RaceImportance? = null,
    val longRunTargetM: Double? = null,
    val longRuns30k: Double? = null,
    val recentRace: MaximalEffort? = null,
    val athleteContext: AthleteGuardrailContext? = null,
    /**
     * The most km of each week from the first on, for a runner coming back after missed training: the weeks climb to the
     * plan's own level instead of starting at it. A week past the end of the list has no such limit.
     */
    val weekMaxKm: List<Double>? = null,
    /**
     * Marathon (#1219): this is the rest of a plan under way, so the option for longer long runs does not ask for a new
     * plan's longest recent run.
     */
    val underWay: Boolean? = null,
    /** #1219: the real runs the option is judged by; without them the numbers given above are taken as they are. */
    val extraLongRunsHistory: ExtraLongRunsHistory? = null,
    /** #1219: a plan that has the option: whether the runner really runs enough of it. */
    val extraLongRunsEnough: Boolean? = null,
    /** #1219: no longer long run up to this day (YYYY-MM-DD), so soon after a break, an illness or pain. */
    val extraLongRunsNotUntil: String? = null,
    /** #1219: the plan has longer long runs already; it keeps them from [EXTRA_LONG_RUN_KEEP_MIN_M] on. */
    val extraLongRunsKept: Boolean? = null,
    /** #1219: the runner is coming back from a break, an illness or pain, so no longer long runs now. */
    val extraLongRunsPaused: Boolean? = null,
    /** #1219: the longer long runs of this plan, or of the one it replaces, the runner has done already. */
    val extraLongRunsDone: ExtraLongRunsDone? = null
)

/**
 * Longer long runs (#1219) already done, or still ahead in a week that stays, in a plan whose rest is rebuilt.
 * Mirrors daniels-plan.ts#ExtraLongRunsDone.
 */
@Serializable
data class ExtraLongRunsDone(
    /** What the normal limits would have given on those days: the other runs are measured by it. */
    val normalM: List<RecentRun>,
    /** The week after the last of them stays easier. */
    val easierWeek: EasierWeek? = null,
    /** For a new plan instead of [easierWeek]: the ones of the plan it replaces, oldest first. */
    val replaced: List<ReplacedLongRun>? = null
)

/** A longer long run (#1219) of a plan that a new one replaces: the day it was run, or its planned day while it is still ahead. */
@Serializable
data class ReplacedLongRun(
    val date: String,
    val done: Boolean,
    /** The most the week after it may hold. */
    val nextWeekMaxKm: Double
)

/** What [afterReplacedLongRun] keeps: the easier week, and the last day without another longer long run. */
internal data class AfterLongRun(val easierWeek: EasierWeek?, val notUntil: String)

/**
 * What a new plan from [startDate] keeps of the last longer long run (#1219) before it, run or still to come.
 * Mirrors daniels-plan.ts#afterReplacedLongRun.
 */
internal fun afterReplacedLongRun(done: ExtraLongRunsDone?, startDate: String): AfterLongRun? {
    val last = done?.replaced?.lastOrNull { it.done || it.date < startDate } ?: return null
    val index = DateKeys.daysBetween(startDate, DateKeys.addDays(last.date, 7)).floorDiv(7)
    return AfterLongRun(
        EasierWeek(index, last.nextWeekMaxKm).takeIf { index >= 0 },
        DateKeys.addDays(last.date, EXTRA_LONG_RUN_APART_DAYS)
    )
}

/** At most [maxKm] in the rebuilt week [index], counted from 0. */
@Serializable
data class EasierWeek(val index: Int, val maxKm: Double)

/** One 30 km run of a marathon plan. */
@Serializable
data class MarathonLongRun(val weekNumber: Int, val weeksToRace: Int, val distanceM: Double)

/** What the marathon builder decided and found (PLAN-024). Mirrors daniels-plan.ts#MarathonPlanInfo. */
@Serializable
data class MarathonPlanInfo(
    val currentVdot: Double,
    val goalVdot: Double,
    val trainingVdot: List<Double>,
    val mPaceSecPerKm: List<Double>,
    val vickersMarathonSec: Double? = null,
    val baseWeeks: Int,
    val twoQWeeks: Int,
    val longRunTargetM: Double,
    val longRuns30k: List<MarathonLongRun>,
    val longestFinalWeeksM: Double,
    val readinessWarning: String? = null,
    val volumeTier: MarathonVolumeTier,
    val advisories: List<String>,
    val postRaceEasyDays: Int
)

/** Mirrors daniels-plan.ts#DanielsPlanResult. */
data class DanielsPlanResult(
    val plan: TrainingPlan,
    val guardrailContext: PlanGuardrailContext,
    val repairs: List<GuardrailViolation>,
    val validation: PlanValidation,
    val marathon: MarathonPlanInfo? = null,
    /** #1219: what became of the runner's wish for longer long runs; null without one. */
    val extraLongRuns: ExtraLongRuns? = null,
    /** The plan as built, before [repairPlan] changed it; null when it did not have to. */
    val unrepaired: TrainingPlan? = null
)

/** The builder could not make the plan validate. Mirrors the TS `Error` buildDanielsPlan throws. */
class DanielsPlanException(message: String, val rules: List<String> = emptyList()) : IllegalStateException(message)

/**
 * [validatePlan] plus, for a race plan, [validateDanielsTaper] (kept outside validatePlan: repairPlan has no taper
 * repair). Mirrors daniels-plan.ts#validateDanielsPlan.
 */
fun validateDanielsPlan(plan: TrainingPlan, ctx: PlanGuardrailContext = PlanGuardrailContext()): PlanValidation {
    val base = validatePlan(plan, ctx)
    val taper = if (plan.kind == PlanKind.BUILD) emptyList() else validateDanielsTaper(plan)
    val violations = base.violations + taper
    return PlanValidation(valid = violations.none { it.severity == "error" }, violations = violations, repaired = false)
}

/** The Q families for a week, Q1 first, and the L slot's role. Mirrors daniels-plan.ts#WeekEmphasis. */
@Serializable
data class WeekEmphasis(val q: List<DanielsQFamily>, val long: LongRole)

/**
 * Phase emphasis for a week (DRF4 ch. 13 for 5k/10k, ch. 15 for the half). [phaseWeek] is 1-based within the phase;
 * [rotationWeek] is 1-based over the season's phase II-IV weeks. Mirrors daniels-plan.ts#weekEmphasis.
 */
@Suppress("ReturnCount") // one return per phase, as in the TS source
fun weekEmphasis(cls: TaperDistance, phase: DanielsPhase, phaseWeek: Int, rotationWeek: Int, build: Boolean = false): WeekEmphasis {
    if (phase == DanielsPhase.I) return WeekEmphasis(emptyList(), LongRole.LONG)
    if (cls == TaperDistance.HALF) {
        return if (rotationWeek % 2 == 1) {
            WeekEmphasis(listOf(DanielsQFamily.T, DanielsQFamily.R), LongRole.LONG)
        } else {
            WeekEmphasis(listOf(DanielsQFamily.T, DanielsQFamily.I), LongRole.M)
        }
    }
    if (phase == DanielsPhase.II) {
        return if (phaseWeek % 3 == 0) {
            WeekEmphasis(listOf(DanielsQFamily.H, DanielsQFamily.M, DanielsQFamily.R), LongRole.LONG)
        } else {
            WeekEmphasis(listOf(DanielsQFamily.R, DanielsQFamily.T, DanielsQFamily.R), LongRole.LONG)
        }
    }
    if (phase == DanielsPhase.III) {
        val second = if (phaseWeek % 2 == 1) DanielsQFamily.T else DanielsQFamily.M
        return WeekEmphasis(
            if (build) listOf(DanielsQFamily.I, second) else listOf(DanielsQFamily.I, second, DanielsQFamily.R),
            LongRole.LONG
        )
    }
    return WeekEmphasis(
        listOf(
            DanielsQFamily.T,
            if (phaseWeek % 2 ==
                1
            ) {
                DanielsQFamily.R
            } else {
                DanielsQFamily.I
            },
            DanielsQFamily.T
        ),
        LongRole.LONG
    )
}

private enum class FillKind { L, Q, E, E_STRIDES, REST }

private data class DayFill(
    val day: Int,
    val kind: FillKind,
    val family: DanielsQFamily? = null,
    val longRole: LongRole? = null,
    val ids: List<String>? = null,
    val rotate: Boolean? = null,
    val useKey: String? = null
)

private fun prevDay(d: Int) = ((d + 5) % 7) + 1

private fun cyclicGap(a: Int, b: Int) = min((a - b + 7) % 7, (b - a + 7) % 7)

private fun MarathonQ1.role(): LongRole = when (this) {
    MarathonQ1.M -> LongRole.M
    MarathonQ1.TLT -> LongRole.TLT
    MarathonQ1.LONG -> LongRole.LONG
}

private fun slotFill(d: WeekTemplateDay): DayFill? = when (d.slot) {
    WeekSlotKind.REST -> DayFill(d.day, FillKind.REST)
    WeekSlotKind.E -> DayFill(d.day, FillKind.E)
    WeekSlotKind.E_STRIDES -> DayFill(d.day, FillKind.E_STRIDES)
    else -> null
}

/** Fills a 2Q marathon week: Q1 in the long-run slot, Q2 in the Q slot farthest from it (never the day after). */
private fun fillMarathonWeek(t: WeekTemplate, q1: MarathonQ1, q2: MarathonQ2): List<DayFill> {
    val lDay = t.days.find { it.slot == WeekSlotKind.L }?.day
    val usable = t.days.filter { it.slot.isQ }.filter { !(lDay != null && prevDay(it.day) == lDay) }
    var q2Day: Int? = null
    for (d in usable) {
        val cur = q2Day
        if (cur == null || (lDay != null && cyclicGap(d.day, lDay) > cyclicGap(cur, lDay))) q2Day = d.day
    }
    return t.days.map { d ->
        when {
            d.slot == WeekSlotKind.L -> DayFill(d.day, FillKind.L, longRole = q1.role())

            slotFill(d) != null -> slotFill(d)!!

            d.day != q2Day -> DayFill(d.day, FillKind.E)

            q2 == MarathonQ2.IR -> DayFill(
                d.day,
                FillKind.Q,
                family = DanielsQFamily.I,
                ids = listOf(Marathon2QSessions.IR),
                rotate = false
            )

            else -> DayFill(d.day, FillKind.Q, family = DanielsQFamily.T)
        }
    }
}

/** Fills a week's template: Q slots get the emphasis' families in calendar order; the rest are E. */
private fun fillWeek(t: WeekTemplate, emphasis: WeekEmphasis, cls: TaperDistance): List<DayFill> {
    val lDay = t.days.find { it.slot == WeekSlotKind.L }?.day
    val usable = t.days.filter { it.slot.isQ }
        .filter { !(cls == TaperDistance.HALF && emphasis.q.isNotEmpty() && lDay != null && prevDay(it.day) == lDay) }
    val families = mutableMapOf<Int, DanielsQFamily>()
    usable.forEachIndexed { i, d -> emphasis.q.getOrNull(i)?.let { families[d.day] = it } }
    return t.days.map { d ->
        when {
            d.slot == WeekSlotKind.L -> DayFill(d.day, FillKind.L, longRole = emphasis.long)
            slotFill(d) != null -> slotFill(d)!!
            else -> families[d.day]?.let { DayFill(d.day, FillKind.Q, family = it) } ?: DayFill(d.day, FillKind.E)
        }
    }
}

private fun isHardFill(f: DayFill?) = f?.kind == FillKind.Q

private class Anchors(val vdot: Double, val thresholdSpeedMps: Double)

private fun dist(s: WorkoutSuggestion) = s.targetDistanceM ?: 0.0
private fun dur(s: WorkoutSuggestion) = s.targetDurationSec ?: 0.0

private fun anchored(s: WorkoutSuggestion, a: Anchors) = s.copy(vdot = a.vdot, thresholdSpeedMps = a.thresholdSpeedMps)

/** Metres per second of a [type] session at these anchors (E runs from the E range, PLAN-028). Mirrors daniels-plan.ts#speedOf. */
private fun speedOf(type: WorkoutType, a: Anchors): Double {
    val probe = makeSession(type, 60.0, a.thresholdSpeedMps, vdot = a.vdot)
    return dist(probe) / dur(probe)
}

private fun runOfDistance(
    type: WorkoutType,
    m: Double,
    a: Anchors,
    date: String? = null,
    rationale: String? = null,
    description: String? = null,
    title: String? = null
): WorkoutSuggestion {
    val minutes = m / speedOf(type, a) / 60
    val s = makeSession(
        type,
        minutes,
        a.thresholdSpeedMps,
        date = date,
        rationale = rationale,
        description = description,
        vdot = a.vdot
    )
    return anchored(if (title != null) s.copy(title = title) else s, a)
}

/** The makeSession type whose intensity scores each step intensity's time (walk and rest score nothing). */
private val STEP_TSS_TYPE: List<Pair<StepIntensity, WorkoutType?>> = listOf(
    StepIntensity.E to WorkoutType.EASY,
    StepIntensity.JOG to WorkoutType.RECOVERY,
    StepIntensity.M to WorkoutType.TEMPO,
    StepIntensity.T to WorkoutType.THRESHOLD,
    StepIntensity.I to WorkoutType.INTERVAL,
    StepIntensity.R to WorkoutType.REPETITION,
    StepIntensity.WALK to null,
    StepIntensity.REST to null
)

/** TSS of a structured session: each step intensity's minutes scored like the matching makeSession type. */
fun structuredSessionTss(steps: List<WorkoutStep>, threshold: Double): Double {
    val by = sessionTotals(steps).byIntensity
    var tss = 0.0
    for ((i, type) in STEP_TSS_TYPE) {
        val sec = by[i]?.durationSec ?: 0.0
        if (type != null && sec > 0) tss += (makeSession(type, 60.0, threshold).targetTss ?: 0.0) * sec / 3600
    }
    return jsRound(tss)
}

private fun tssOf(s: WorkoutSuggestion, threshold: Double): Double {
    val steps = s.steps
    return if (steps != null) structuredSessionTss(steps, threshold) else makeSession(s.type, dur(s) / 60, threshold).targetTss ?: 0.0
}

private fun scaleLeaf(step: SimpleStep, f: Double): SimpleStep = if (step.distanceM != null) {
    step.copy(distanceM = max(1.0, jsRound(step.distanceM * f)))
} else {
    step.copy(durationSec = max(1.0, jsRound((step.durationSec ?: 0.0) * f)))
}

/** A repeat block of strides (short timed R reps), never shortened. */
private fun isStrideBlock(step: WorkoutStep): Boolean = step is RepeatStep &&
    step.steps.all { l ->
        l.kind != StepKind.WORK || (l.intensity == StepIntensity.R && l.distanceM == null && (l.durationSec ?: 0.0) <= STRIDE_MAX_SEC)
    }

/**
 * The plan with every metric session text in [units]: the taper and the guardrail repairs write theirs in metric
 * (#1166). Mirrors daniels-plan.ts#inUnits.
 */
private fun inUnits(plan: TrainingPlan, units: Units): TrainingPlan {
    if (units == Units.METRIC) return plan
    fun convert(s: WorkoutSuggestion): WorkoutSuggestion {
        val steps = s.steps?.takeIf { it.isNotEmpty() } ?: return s
        val metric = describeSteps(steps)
        val own = describeSteps(steps, units)
        return s.copy(
            title = if (s.title.endsWith(metric)) s.title.removeSuffix(metric) + own else s.title,
            description = if (s.description == metric) own else s.description
        )
    }
    return plan.copy(
        weeks = plan.weeks.map { w -> w.copy(days = w.days.map { d -> d.copy(sessions = d.sessions.map(::convert)) }) }
    )
}

private fun restep(s: WorkoutSuggestion, steps: List<WorkoutStep>, units: Units): WorkoutSuggestion =
    withSteps(s, steps).copy(description = describeSteps(steps, units))

/**
 * Fits a structured quality session under [maxM] metres: shrinks its top-level E warm-up and cool-down (to at least
 * 40%), then drops reps from the largest repeat block (never below one, never the strides). Null when it still does
 * not fit. Mirrors daniels-plan.ts#fitQualityToDistance.
 */
fun fitQualityToDistance(s: WorkoutSuggestion, maxM: Double, units: Units = Units.METRIC): WorkoutSuggestion? {
    if (dist(s) <= maxM) return s
    var steps = s.steps?.toList() ?: return null
    val easyIdx = steps.indices.filter { steps[it] is SimpleStep && (steps[it] as SimpleStep).intensity == StepIntensity.E }
    val easyM = easyIdx.sumOf { sessionTotals(listOf(steps[it])).distanceM }
    val excess = dist(s) - maxM
    if (easyM > 0) {
        val f = max(Q_EASY_MIN_FRACTION, 1 - (excess + BUILDER_MARGIN_M * 2) / easyM)
        steps = steps.mapIndexed { i, st -> if (i in easyIdx) scaleLeaf(st as SimpleStep, f) else st }
    }
    var out = restep(s, steps, units)
    var iter = 0
    while (iter < 50 && dist(out) > maxM) {
        var idx = -1
        var most = 1
        steps.forEachIndexed { i, st ->
            if (st is RepeatStep && !isStrideBlock(st) && st.repeat > most) {
                most = st.repeat
                idx = i
            }
        }
        if (idx < 0) break
        steps = steps.mapIndexed { i, st -> if (i == idx && st is RepeatStep) st.copy(repeat = st.repeat - 1) else st }
        out = restep(s, steps, units)
        iter++
    }
    if (dist(out) > maxM) return null
    return out.copy(rationale = "${s.rationale} Shortened to stay within +10% of your longest recent run.")
}

/** Adds about [m] metres of E running to a structured session's cool-down. Mirrors daniels-plan.ts#padCooldown. */
fun padCooldown(s: WorkoutSuggestion, m: Double, units: Units, vdot: Double): WorkoutSuggestion {
    val original = s.steps
    if (original == null || m <= 0) return s
    val steps = original.toMutableList()
    var idx = -1
    steps.forEachIndexed { i, st -> if (st is SimpleStep && st.intensity == StepIntensity.E && st.kind == StepKind.COOLDOWN) idx = i }
    val p = danielsPaces(vdot)
    val easy = StepPaceRange(jsRound(p.easy.fast.secPerKm), jsRound(p.easy.slow.secPerKm))
    if (idx < 0) {
        val sec = jsRound(m * (easy.fastSecPerKm + easy.slowSecPerKm) / 2 / 1000)
        steps.add(SimpleStep(StepKind.COOLDOWN, StepIntensity.E, durationSec = sec, paceRange = easy))
    } else {
        val leaf = steps[idx] as SimpleStep
        val range = leaf.paceRange ?: easy
        val mid = (range.fastSecPerKm + range.slowSecPerKm) / 2
        steps[idx] = if (leaf.distanceM != null) {
            leaf.copy(distanceM = jsRound(leaf.distanceM + m))
        } else {
            leaf.copy(durationSec = jsRound((leaf.durationSec ?: 0.0) + m * mid / 1000))
        }
    }
    return restep(s, steps, units)
}

private fun idsFor(family: DanielsQFamily, weeklyKm: Double, vdot: Double): List<String> {
    if (family == DanielsQFamily.H) {
        val ids = workoutsFor(DanielsWorkoutFamily.I, weeklyKm, vdot)
        val h = ids.filter { DANIELS_WORKOUTS[it]?.title?.contains(" H ") == true }
        return h.ifEmpty { ids }
    }
    return workoutsFor(family.library, weeklyKm, vdot)
}

private class HistoryRun(val abs: Int, val distanceM: Double)

@Suppress("LongParameterList")
private class WeekContext(
    val weekNumber: Int,
    val phase: DanielsPhase,
    val fills: List<DayFill>,
    val nextFills: List<DayFill>?,
    val startDate: String,
    val anchors: Anchors,
    val units: Units,
    val cls: TaperDistance,
    val limitM: Double,
    val uses: MutableMap<String, Int>,
    val mPaceSecPerKm: Double?,
    val marathonLongMaxM: Double?,
    /** #1219: the most this week's long run may be with the option for longer ones, metres. */
    val extraLongMaxM: Double?,
    /** #1219: [limitM] as it would be without the option; it holds for every other run. */
    val otherLimitM: Double,
    /** #1219: [limitM] for that run, from the runs that count for the option. */
    val extraLimitM: Double? = null,
    /** #1219: the share of the runner's recent running that counts for the option, 0-1. */
    val extraShare: Double? = null
)

/** Day 7 sees days -23..6: runs from this many days before a week on are in every day's window. */
private const val WEEK_LIMIT_DAYS = 23

private fun weekLimitM(history: List<HistoryRun>, weekStartAbs: Int): Double {
    val prior = history.filter { it.abs < weekStartAbs && it.abs >= weekStartAbs - WEEK_LIMIT_DAYS }.map { it.distanceM }
    val base = prior.maxOrNull() ?: 0.0
    return singleRunLimitM(base) - BUILDER_MARGIN_M
}

/** Slows a session's M steps to [secPerKm] when that is slower than their Daniels M pace (PLAN-024). */
fun withMarathonPace(s: WorkoutSuggestion, secPerKm: Double, units: Units = Units.METRIC): WorkoutSuggestion {
    val original = s.steps ?: return s
    val pace = jsRound(secPerKm)
    var changed = false
    fun slow(leaf: SimpleStep): SimpleStep {
        val range = leaf.paceRange
        if (leaf.intensity != StepIntensity.M || range == null || range.slowSecPerKm >= pace) return leaf
        changed = true
        return leaf.copy(paceRange = StepPaceRange(pace, pace))
    }
    val steps = original.map { st ->
        when (st) {
            is RepeatStep -> st.copy(steps = st.steps.map(::slow))
            is SimpleStep -> slow(st)
        }
    }
    if (!changed) return s
    val out = restep(s, steps, units)
    return if (s.label == IntensityLabel.M) out.copy(targetPaceSecPerKm = pace) else out
}

private class QualitySpec(
    val family: DanielsQFamily,
    val ids: List<String>? = null,
    val rotate: Boolean? = null,
    val useKey: String? = null,
    val fallback: Boolean? = null
)

@Suppress("ReturnCount") // one return per fallback, as in the TS source
private fun qualitySession(spec: QualitySpec, plannedKm: Double, maxM: Double, ctx: WeekContext, date: String): WorkoutSuggestion? {
    val anchors = ctx.anchors
    val units = ctx.units
    fun build(id: String): WorkoutSuggestion? {
        var s = danielsWorkout(id, DanielsWorkoutOptions(vdot = anchors.vdot, weeklyKm = plannedKm, units = units))
        ctx.mPaceSecPerKm?.let { s = withMarathonPace(s, it, units) }
        s = trimSessionToCaps(s, plannedKm * 1000).session
        val fit = fitQualityToDistance(s, maxM, units) ?: return null
        val out = fit.copy(date = date)
        return out.copy(targetTss = tssOf(out, anchors.thresholdSpeedMps))
    }
    if (spec.ids != null && spec.rotate == false) {
        for (id in spec.ids) build(id)?.let { return it }
        if (spec.fallback == false) return null
    }
    val key = spec.useKey ?: spec.family.name
    val ids = if (spec.ids != null && spec.rotate != false) spec.ids else idsFor(spec.family, plannedKm, anchors.vdot)
    if (ids.isEmpty()) return null
    val n = ctx.uses[key] ?: 0
    ctx.uses[key] = n + 1
    for (k in ids.indices) build(ids[(n + k) % ids.size])?.let { return it }
    return null
}

private val PHASE_NAME = mapOf(
    DanielsPhase.I to "foundation and injury prevention",
    DanielsPhase.II to "early quality",
    DanielsPhase.III to "transition quality",
    DanielsPhase.IV to "final quality"
)

private val FAMILY_NAME = mapOf(
    DanielsQFamily.M to "marathon pace (M)",
    DanielsQFamily.T to "threshold (T)",
    DanielsQFamily.I to "intervals (I)",
    DanielsQFamily.H to "hard-by-time intervals (H)",
    DanielsQFamily.R to "repetitions (R)"
)

/** The deterministic focus line of a loading week. Mirrors daniels-plan.ts#danielsWeekFocus. */
fun danielsWeekFocus(
    cls: TaperDistance,
    phase: DanielsPhase,
    q: List<DanielsQFamily>,
    longRole: LongRole = LongRole.LONG,
    build: Boolean = false
): String {
    val name = if (build && phase == DanielsPhase.III) {
        "Phase III-lite, transition quality"
    } else {
        "Phase ${phase.name}, ${PHASE_NAME.getValue(phase)}"
    }
    if (phase == DanielsPhase.I) return "$name: easy running and strides build the base; no quality yet."
    if (cls == TaperDistance.HALF) {
        val q1 = if (longRole == LongRole.M) "Q1 an M run" else "Q1 the long run"
        val rest = q.mapIndexed { i, f -> "Q${i + 2} ${FAMILY_NAME.getValue(f)}" }
        return "$name: half-marathon rotation, ${(listOf(q1) + rest).joinToString(", ")}."
    }
    if (q.isEmpty()) return "$name: easy running and the long run this week."
    return "$name: ${q.mapIndexed { i, f -> "Q${i + 1} ${FAMILY_NAME.getValue(f)}" }.joinToString(", ")}, plus the long run."
}

private const val HALF_LONG_RATIONALE =
    "The long run builds the endurance a half marathon needs (DRF4 ch. 15: 18–24 km once volume allows)."
private const val MARATHON_LONG_RATIONALE =
    "The long run builds marathon endurance: aiming for 30–35 km once volume allows (Fokkema et al. 2020), never over 35 km or " +
        "150 min, and held to Daniels' share of the week (DRF4 ch. 4, 16)."

/** Why a marked long run is this long (#1219). */
private const val EXTRA_LONG_RATIONALE =
    "You asked for longer long runs. This one goes past the normal limits: up to 40% of the week and 3 hours. " +
        "$EXTRA_LONG_RUN_STOP It costs more recovery, so the week after it is easier."
private const val LONG_RATIONALE = "The long run builds aerobic endurance, held to Daniels' share of the week (DRF4 ch. 4)."

/**
 * Builds one loading week to [plannedKm]: quality from the library (trimmed to the caps, fitted under the single-run
 * limit), then the long run and the E days sized under the long-run share, 44% of the minutes, 150 min and the spike
 * limit; cool-downs padded when the week is short. Mirrors daniels-plan.ts#buildLoadingWeek.
 */
@Suppress("LongMethod", "CyclomaticComplexMethod", "NestedBlockDepth", "LoopWithTooManyJumpStatements") // mirrors the TS sizing loop
private fun buildLoadingWeek(plannedKm: Double, ctx: WeekContext): PlanWeek {
    val anchors = ctx.anchors
    val fills = ctx.fills
    val limitM = ctx.limitM
    val otherLimitM = ctx.otherLimitM
    val threshold = anchors.thresholdSpeedMps
    val targetM = plannedKm * 1000
    fun dateOf(day: Int) = DateKeys.addDays(ctx.startDate, (ctx.weekNumber - 1) * 7 + day - 1)
    val sessions = LinkedHashMap<Int, WorkoutSuggestion>()
    val caps = danielsVolumeCaps(targetM)
    val longSpeed = speedOf(WorkoutType.LONG, anchors)
    val easySpeed = speedOf(WorkoutType.EASY, anchors)

    val lFill = fills.find { it.kind == FillKind.L }
    var longBudget = minOf(caps.longM - BUILDER_MARGIN_M, limitM, LONG_RUN_MAX_SEC * longSpeed)
    if (ctx.cls == TaperDistance.HALF) longBudget = min(longBudget, HALF_LONG_RUN_MAX_M - BUILDER_MARGIN_M)
    val marathonMax = ctx.marathonLongMaxM?.let { it - BUILDER_MARGIN_M }
    if (marathonMax != null) longBudget = min(longBudget, marathonMax)
    fun nextOf(day: Int) = if (day == 7) ctx.nextFills?.find { it.day == 1 } else fills.find { it.day == day + 1 }
    if (lFill != null && isHardFill(nextOf(lFill.day))) longBudget = min(longBudget, HARD_LONG_RUN_MIN_SEC * longSpeed)
    // #1219: the option loosens only the long run's own budget. The other runs keep baseBudget, the budget without it.
    val baseBudget = min(longBudget, otherLimitM)
    var extra = false
    if (ctx.extraLongMaxM != null && !(lFill != null && isHardFill(nextOf(lFill.day)))) {
        val loosened = minOf(
            targetM * (ctx.extraShare ?: 1.0) * EXTRA_LONG_RUN_FRACTION - BUILDER_MARGIN_M,
            min(limitM, ctx.extraLimitM ?: limitM),
            min(EXTRA_LONG_RUN_MAX_SEC * longSpeed - BUILDER_MARGIN_M, ctx.extraLongMaxM)
        )
        extra = loosened > longBudget
        if (extra) longBudget = loosened
    }
    for (f in fills) {
        val isLQ = f.kind == FillKind.L && (f.longRole == LongRole.M || f.longRole == LongRole.TLT)
        if (f.kind != FillKind.Q && !isLQ) continue
        var spec = QualitySpec(family = f.family ?: DanielsQFamily.M, ids = f.ids, rotate = f.rotate, useKey = f.useKey)
        var maxM = if (isLQ) min(otherLimitM, baseBudget) else otherLimitM
        if (isLQ && f.longRole == LongRole.TLT) {
            spec = QualitySpec(DanielsQFamily.T, ids = listOf(Marathon2QSessions.TLT), rotate = false, fallback = false)
        } else if (isLQ && marathonMax != null) {
            val combo = if (plannedKm >= MARATHON_SPLIT_M_FROM_KM) Marathon2QSessions.SPLIT_M else Marathon2QSessions.MT
            spec = QualitySpec(
                DanielsQFamily.M,
                ids = listOf(combo) + workoutsFor(DanielsWorkoutFamily.M, plannedKm, anchors.vdot),
                useKey = "marathon-M"
            )
            maxM = minOf(otherLimitM, marathonMax, LONG_RUN_MAX_SEC * longSpeed)
        } else if (isLQ) {
            spec = QualitySpec(DanielsQFamily.M)
        }
        qualitySession(spec, plannedKm, maxM, ctx, dateOf(f.day))?.let { sessions[f.day] = anchored(it, anchors) }
    }
    // Low volume: quality days beyond their share of the week become E days, the latest first.
    val qDays = fills.filter { it.kind == FillKind.Q && sessions.containsKey(it.day) }.map { it.day }
    fun qTotal() = qDays.sumOf { d -> sessions[d]?.let(::dist) ?: 0.0 }
    var qi = qDays.size - 1
    while (qi > 0 && qTotal() > Q_MAX_WEEK_SHARE * targetM) {
        sessions.remove(qDays[qi])
        qi--
    }

    val minEm = E_DAY_MIN_MINUTES * 60 * easySpeed
    var longFill: DayFill? = null
    var eDays: List<DayFill> = emptyList()
    var dropOrder: List<DayFill> = emptyList()
    var minKept = 0
    fun layout() {
        longFill = if (lFill != null && !sessions.containsKey(lFill.day)) lFill else null
        eDays = fills.filter {
            it.kind == FillKind.E || it.kind == FillKind.E_STRIDES || (it.kind == FillKind.Q && !sessions.containsKey(it.day))
        }
        dropOrder = eDays.filter { it.kind != FillKind.E_STRIDES }.reversed() + eDays.filter { it.kind == FillKind.E_STRIDES }.reversed()
        minKept = max(0, MIN_WEEK_RUNS - sessions.size - (if (longFill != null) 1 else 0))
    }
    val timeRatio = LONGEST_SESSION_TIME_SHARE / (1 - LONGEST_SESSION_TIME_SHARE)
    val eMaxM = min(max(baseBudget, minEm), LONG_RUN_MAX_SEC * easySpeed - BUILDER_MARGIN_M)
    var kept = eDays.size
    var longM = 0.0
    var eM = 0.0
    var pass = 0
    while (pass++ < SIZE_PASSES) {
        layout()
        val qM = sessions.values.sumOf(::dist)
        val qSec = sessions.values.sumOf(::dur)
        val hasLong = longFill != null
        fun eOf(k: Int, l: Double): Double {
            if (k <= 0) return 0.0
            val free = 1 - timeRatio * (k - 1)
            val eTime = if (free > 0) timeRatio * (qSec + l / longSpeed) * easySpeed / free - BUILDER_MARGIN_M else Double.POSITIVE_INFINITY
            return max(0.0, minOf((targetM - qM - l) / k, otherLimitM, eTime, eMaxM))
        }
        fun fits(k: Int, l: Double): Boolean {
            val e = eOf(k, l)
            val w = qM + l + k * e
            val share = if (extra) w * EXTRA_LONG_RUN_FRACTION else danielsVolumeCaps(w).longM
            val capL = share - BUILDER_MARGIN_M
            val capT = timeRatio * (qSec + k * e / easySpeed) * longSpeed - BUILDER_MARGIN_M
            return l <= capL && l <= capT
        }
        fun size(k: Int): Pair<Double, Double> {
            var l = if (hasLong) max(0.0, longBudget) else 0.0
            if (hasLong && !fits(k, l)) {
                var lo = 0.0
                var hi = l
                repeat(40) {
                    val mid = (lo + hi) / 2
                    if (fits(k, mid)) lo = mid else hi = mid
                }
                l = lo
            }
            return l to eOf(k, l)
        }
        kept = eDays.size
        var sized = size(kept)
        var drops = dropOrder.size
        while (drops-- > 0) {
            if (kept <= minKept || sized.second >= minEm) break
            kept--
            sized = size(kept)
        }
        longM = sized.first
        eM = sized.second
        val weekM = qM + longM + kept * eM
        var changed = false
        for ((day, q) in sessions.entries.toList()) {
            val t = trimSessionToCaps(q, weekM)
            if (t.fixed.isEmpty()) continue
            sessions[day] = t.session.copy(targetTss = tssOf(t.session, threshold))
            changed = true
        }
        val totalSec = sessions.values.sumOf(::dur) + longM / longSpeed + kept * eM / easySpeed
        for ((day, q) in sessions.entries.toList()) {
            val allowed = timeRatio * (totalSec - dur(q))
            if (dur(q) <= allowed || dur(q) <= 0) continue
            val fit = fitQualityToDistance(q, dist(q) * allowed / dur(q) - BUILDER_MARGIN_M, ctx.units)
            if (fit != null) sessions[day] = fit.copy(targetTss = tssOf(fit, threshold)) else sessions.remove(day)
            changed = true
        }
        if (changed) continue
        val deficit = targetM - weekM
        if (deficit <= PAD_MIN_M || sessions.isEmpty()) break
        var padded = false
        val count = sessions.size
        for ((day, q) in sessions.entries.toList()) {
            val longest = max(eM, if (extra) min(longM, baseBudget) else longM)
            val room = min(otherLimitM, longest) - dist(q)
            if (room <= PAD_MIN_M) continue
            val out = padCooldown(q, min(room, deficit / count), ctx.units, anchors.vdot)
            sessions[day] = out.copy(targetTss = tssOf(out, threshold))
            padded = true
        }
        if (!padded) break
    }
    layout()

    // Marked only when the long run needs the longer limits.
    val sizedM = sessions.values.sumOf(::dist) + longM + kept * eM
    val marked = extra && longFill != null &&
        (longM > danielsVolumeCaps(sizedM).longM - BUILDER_MARGIN_M || longM > LONG_RUN_MAX_SEC * longSpeed)
    longFill?.let { lf ->
        val rationale = when {
            marked -> EXTRA_LONG_RATIONALE
            ctx.cls == TaperDistance.HALF -> HALF_LONG_RATIONALE
            ctx.marathonLongMaxM != null -> MARATHON_LONG_RATIONALE
            else -> LONG_RATIONALE
        }
        sessions[lf.day] = runOfDistance(WorkoutType.LONG, longM, anchors, date = dateOf(lf.day), rationale = rationale)
    }
    // JS `slice(0, n)`: a negative n counts from the end.
    val dropN = eDays.size - kept
    val droppedDays = dropOrder.take(if (dropN >= 0) dropN else max(0, dropOrder.size + dropN)).toSet()
    val keptDays = eDays.filter { it !in droppedDays }.map { it.day }.toSet()
    for (f in eDays) {
        if (f.day !in keptDays || eM <= 0) continue
        if (f.kind == FillKind.E_STRIDES) {
            val minutes = jsString(jsRound(eM / easySpeed / 60))
            sessions[f.day] = runOfDistance(
                WorkoutType.EASY,
                eM,
                anchors,
                date = dateOf(f.day),
                title = "Easy run + strides ($minutes min)",
                description = "$minutes min at a conversational pace, then ${STRIDES.repsMin}-${STRIDES.repsMax} × " +
                    "${STRIDES.secMin}-${STRIDES.secMax} s strides w/45-60 s jog.",
                rationale = "Strides keep leg speed and form sharp without adding fatigue (DRF4 ch. 10)."
            )
        } else {
            sessions[f.day] = runOfDistance(WorkoutType.EASY, eM, anchors, date = dateOf(f.day))
        }
    }

    val days = (1..7).map { day ->
        val date = dateOf(day)
        val s = sessions[day] ?: anchored(
            makeSession(
                WorkoutType.REST,
                0.0,
                threshold,
                date = date,
                rationale = "Rest lets fitness consolidate and keeps the week safe."
            ),
            anchors
        )
        PlanDay(day, date, listOf(s))
    }
    return danielsWeekTotals(
        PlanWeek(
            weekNumber = ctx.weekNumber,
            phase = danielsToPlanPhase(ctx.phase),
            focus = "",
            days = days,
            danielsPhase = ctx.phase,
            extraLongRun = if (marked) true else null
        )
    )
}

/**
 * Recomputes a Daniels week's cached totals: targetTss (0 dp) and targetDistanceKm (1 dp) by [weekDistanceM] (the race
 * counts, PLAN-029). Mirrors daniels-plan.ts#danielsWeekTotals.
 */
fun danielsWeekTotals(week: PlanWeek): PlanWeek {
    var tss = 0.0
    for (d in week.days) for (s in d.sessions) tss += s.targetTss ?: 0.0
    return week.copy(targetTss = toFixed(tss, 0), targetDistanceKm = toFixed(weekDistanceM(week.days) / 1000, 1))
}

private fun round1(x: Double) = toFixed(x, 1)

private fun stampAnchors(plan: TrainingPlan, a: Anchors): TrainingPlan = plan.copy(
    weeks = plan.weeks.map { w ->
        w.copy(
            days = w.days.map { d ->
                d.copy(
                    sessions = d.sessions.map { s ->
                        if (s.vdot != null && s.thresholdSpeedMps != null) {
                            s
                        } else {
                            s.copy(vdot = s.vdot ?: a.vdot, thresholdSpeedMps = s.thresholdSpeedMps ?: a.thresholdSpeedMps)
                        }
                    }
                )
            }
        )
    }
)

private fun checkParams(p: DanielsPlanParams) {
    require(p.vdot.isFinite() && p.vdot > 0) { "buildDanielsPlan: vdot must be positive, got ${jsString(p.vdot)}" }
    require(p.recentWeeklyKm.isFinite() && p.recentWeeklyKm > 0) {
        "buildDanielsPlan: recentWeeklyKm must be positive, got ${jsString(p.recentWeeklyKm)}"
    }
    require(p.weeks >= 1) { "buildDanielsPlan: weeks must be a positive integer, got ${p.weeks}" }
    val peak = p.peakKm
    require(peak == null || (peak.isFinite() && peak > 0)) { "buildDanielsPlan: peakKm must be positive, got ${peak?.let(::jsString)}" }
}

/** The last third of the 2Q template is the peak. */
const val MARATHON_PEAK_WEEKS = MARATHON_VDOT_THIRD_WEEKS

/** The deterministic focus line of a 2Q week, from what the week holds. Mirrors daniels-plan.ts#marathonWeekFocus. */
fun marathonWeekFocus(weeksToRace: Int, week: PlanWeek, vdot: Double, extraLongRuns: Boolean = false): String {
    val all = week.days.flatMap { it.sessions }
    val ids = all.mapNotNull { it.libraryId }.toSet()
    val plan2q = marathon2QWeek(weeksToRace, extraLongRuns)
    val hasM = all.any { s ->
        val id = s.libraryId
        id != null && (id.startsWith("M-") || id == Marathon2QSessions.MT || id == Marathon2QSessions.SPLIT_M)
    }
    val q1 = when {
        plan2q.q1 == MarathonQ1.TLT && Marathon2QSessions.TLT in ids -> "Q1 T-L-T"
        plan2q.q1 == MarathonQ1.M && hasM -> "Q1 an M run"
        else -> "Q1 the long run"
    }
    val q2s = all.filter { s ->
        val id = s.libraryId
        id != null && id != Marathon2QSessions.TLT && id != Marathon2QSessions.MT && id != Marathon2QSessions.SPLIT_M &&
            !id.startsWith("M-")
    }
    val first = q2s.firstOrNull()?.libraryId
    val q2 = when {
        first == null -> ""
        first == Marathon2QSessions.IR -> ", Q2 intervals and repetitions (I+R)"
        first.startsWith("I-") -> ", Q2 intervals (I)"
        else -> ", Q2 threshold (T)"
    }
    val togo = if (weeksToRace == 1) "1 week" else "$weeksToRace weeks"
    return "2Q marathon, $togo to go: $q1$q2; training VDOT ${jsString(vdot)}."
}

private fun hms(sec: Double): String {
    val s = jsRound(sec).toLong()
    val h = s / 3600
    val m = (s % 3600) / 60
    return "$h:${m.toString().padStart(2, '0')}:${(s % 60).toString().padStart(2, '0')}"
}

@Suppress("LongParameterList") // the TS signature
private fun marathonSummary(
    weeks: Int,
    baseWeeks: Int,
    name: String,
    anchorsOf: (Int) -> Anchors,
    distanceM: Double,
    extraLongRuns: Boolean
): String {
    val vdots = mutableListOf<Double>()
    for (i in baseWeeks until weeks) {
        val v = anchorsOf(i).vdot
        if (vdots.lastOrNull() != v) vdots.add(v)
    }
    val base = if (baseWeeks > 0) "$baseWeeks weeks of easy base, then " else ""
    val asked = if (extraLongRuns) "It has the longer long runs you asked for. " else ""
    return "${aWeeks(weeks)} Daniels 2Q $name plan (DRF4 ch. 16): ${base}the last ${weeks - baseWeeks} weeks of the 2Q programme " +
        "(Q1 an M run, T-L-T or the long run; Q2 T or I+R), training VDOT ${vdots.joinToString(" → ") { jsString(it) }}, " +
        "then a progressive taper to race day. $asked" +
        "After the race: ${easyDaysAfterRace(distanceM)} days of easy running."
}

@Suppress("LongParameterList")
private class MarathonInfoInput(
    val currentVdot: Double,
    val goalVdot: Double,
    val trainingVdot: List<Double>,
    val mPaceSecPerKm: List<Double>,
    val vickersMarathonSec: Double?,
    val baseWeeks: Int,
    val twoQWeeks: Int,
    val longRunTargetM: Double,
    val peakKm: Double,
    val goalTimeSec: Double?,
    val distanceM: Double
)

private fun km1(m: Double) = jsString(toFixed(m / 1000, 1))

/** A plan's 30 km runs and the longest run of its final weeks, whole metres. */
private fun marathonLongRuns(plan: TrainingPlan): Pair<List<MarathonLongRun>, Double> {
    val n = plan.weeks.size
    val longRuns30k = mutableListOf<MarathonLongRun>()
    var longestFinalWeeksM = 0.0
    for (w in plan.weeks) {
        for (s in w.days.flatMap { it.sessions }.filter { it.type != WorkoutType.RACE && it.type != WorkoutType.REST }) {
            if (dist(s) >= MARATHON_LONG_RUN_MIN_M) longRuns30k.add(MarathonLongRun(w.weekNumber, n - w.weekNumber + 1, jsRound(dist(s))))
            if (w.weekNumber > n - MARATHON_READINESS_WINDOW_WEEKS) longestFinalWeeksM = max(longestFinalWeeksM, jsRound(dist(s)))
        }
    }
    return longRuns30k to longestFinalWeeksM
}

private fun marathonReadinessWarning(longestFinalWeeksM: Double): String? =
    if (longestFinalWeeksM < MARATHON_READINESS_LONG_RUN_M) {
        "Readiness: the longest run in the final $MARATHON_READINESS_WINDOW_WEEKS weeks is ${km1(longestFinalWeeksM)} km, under " +
            "${km1(MARATHON_READINESS_LONG_RUN_M)} km; runners whose longest run was under 25 km finished about 13 min slower than those " +
            "who reached 30–35 km (Fokkema et al. 2020). More weekly volume lets the long run grow within its share of the week."
    } else {
        null
    }

/**
 * [info] for a later revision of its plan (a re-plan or an undo): the long runs, the longest run and the readiness
 * warning are measured again on [plan]; what the builder decided (VDOTs, volume tier, the other advisories) stays.
 */
fun remeasureMarathonInfo(info: MarathonPlanInfo, plan: TrainingPlan): MarathonPlanInfo {
    val (longRuns30k, longestFinalWeeksM) = marathonLongRuns(plan)
    val warning = marathonReadinessWarning(longestFinalWeeksM)
    return info.copy(
        longRuns30k = longRuns30k,
        longestFinalWeeksM = longestFinalWeeksM,
        readinessWarning = warning,
        advisories = listOfNotNull(warning) + info.advisories.filter { it != info.readinessWarning }
    )
}

private fun marathonInfo(plan: TrainingPlan, o: MarathonInfoInput): MarathonPlanInfo {
    val (longRuns30k, longestFinalWeeksM) = marathonLongRuns(plan)
    val volumeTier = marathonVolumeTier(o.peakKm, FUSION_LOW_VOLUME_KM)
    val advisories = mutableListOf<String>()
    val readinessWarning = marathonReadinessWarning(longestFinalWeeksM)
    readinessWarning?.let(advisories::add)
    when (volumeTier) {
        MarathonVolumeTier.LOW -> advisories.add(
            "Low volume: the peak week is under ${jsString(FUSION_LOW_VOLUME_KM)} km, so the finish-time range is widened (PLAN-005)."
        )

        MarathonVolumeTier.PERFORMANCE -> advisories.add("Performance tier: the peak week is 65 km or more.")

        MarathonVolumeTier.STANDARD -> Unit
    }
    if (o.goalVdot > o.currentVdot) {
        advisories.add(
            "Your goal asks for VDOT ${jsString(o.goalVdot)}, above your current ${jsString(o.currentVdot)}: training paces stay at or " +
                "below ${jsString(o.currentVdot)} until a race proves more (DRF4 ch. 16)."
        )
    }
    val vickers = o.vickersMarathonSec
    if (vickers != null && o.peakKm < MARATHON_PACE_VOLUME_KM) {
        advisories.add(
            "At ${jsString(o.peakKm)} km a week the volume-aware estimate is ${hms(vickers)} (Vickers & Vertosick 2016); M pace is never " +
                "faster than it."
        )
    }
    if (o.goalTimeSec != null && vickers != null && o.goalTimeSec < vickers) {
        advisories.add("Your goal of ${hms(o.goalTimeSec)} is faster than the volume-aware estimate of ${hms(vickers)}.")
    }
    val postRaceEasyDays = easyDaysAfterRace(o.distanceM)
    advisories.add("After the race: $postRaceEasyDays days of easy running (DRF4 ch. 16).")
    return MarathonPlanInfo(
        currentVdot = o.currentVdot,
        goalVdot = o.goalVdot,
        trainingVdot = o.trainingVdot,
        mPaceSecPerKm = o.mPaceSecPerKm,
        vickersMarathonSec = o.vickersMarathonSec,
        baseWeeks = o.baseWeeks,
        twoQWeeks = o.twoQWeeks,
        longRunTargetM = o.longRunTargetM,
        longRuns30k = longRuns30k,
        longestFinalWeeksM = longestFinalWeeksM,
        readinessWarning = readinessWarning,
        volumeTier = volumeTier,
        advisories = advisories,
        postRaceEasyDays = postRaceEasyDays
    )
}

private fun RaceDistance.orMetres(distanceM: Double): RaceDistanceOrMetres =
    if (this == RaceDistance.CUSTOM) RaceDistanceOrMetres.Metres(distanceM) else RaceDistanceOrMetres.Named(this)

/**
 * Builds a Daniels season for a 5k, 10k or half marathon (or a custom race up to 30 km), a marathon (the 2Q
 * programme) or a no-race build block. Deterministic for the same params. Throws IllegalArgumentException for bad
 * params and [DanielsPlanException] listing the violations when the plan cannot be made to validate.
 * Mirrors daniels-plan.ts#buildDanielsPlan.
 */
@Suppress("ReturnCount") // one return per answer, as in the TS source
fun buildDanielsPlan(params: DanielsPlanParams): DanielsPlanResult {
    val goal = params.goal
    val prefs = params.preferences ?: goal.preferences
    if (prefs?.extraLongRuns != true) return buildPlan(params)
    // #1219: today's plan first. The option only counts when its plan really reaches 28 km; else this is the plan, as if
    // the runner had not asked.
    val today = buildPlan(
        params.copy(
            preferences = params.preferences?.copy(extraLongRuns = null),
            goal = goal.copy(preferences = goal.preferences?.copy(extraLongRuns = null))
        )
    )
    val check = extraLongRunCheck(params, today)
    fun refuse(refusal: ExtraLongRunRefusal) =
        today.copy(extraLongRuns = ExtraLongRuns(on = false, refusal = refusal, reason = extraLongRunReason(refusal, check)))
    if (params.extraLongRunsPaused == true) return refuse(ExtraLongRunRefusal.PAUSED)
    extraLongRunRefusal(check)?.let { return refuse(it) }
    val longer = try {
        buildPlan(params, today)
    } catch (_: IllegalArgumentException) {
        return refuse(ExtraLongRunRefusal.CANNOT_REACH)
    } catch (_: IllegalStateException) {
        return refuse(ExtraLongRunRefusal.CANNOT_REACH)
    }
    val marked = longer.plan.weeks.filter { it.extraLongRun == true }
    if (marked.isEmpty()) {
        val already = today.plan.weeks.any { longestRunM(it) >= EXTRA_LONG_RUN_MIN_M }
        return refuse(if (already) ExtraLongRunRefusal.NOT_NEEDED else ExtraLongRunRefusal.CANNOT_REACH)
    }
    val leastM = if (params.extraLongRunsKept == true) EXTRA_LONG_RUN_KEEP_MIN_M else EXTRA_LONG_RUN_MIN_M
    if (marked.none { longestRunM(it) >= leastM }) return refuse(ExtraLongRunRefusal.CANNOT_REACH)
    return longer.copy(extraLongRuns = ExtraLongRuns(on = true))
}

/** The week's longest long run, metres. */
private fun longestRunM(w: PlanWeek): Double =
    w.days.flatMap { it.sessions }.filter { it.type == WorkoutType.LONG }.maxOfOrNull(::dist) ?: 0.0

/** What [extraLongRunRefusal] needs, from the params and the plan without the option. */
private fun extraLongRunCheck(params: DanielsPlanParams, today: DanielsPlanResult): ExtraLongRunCheck {
    val weeks = today.plan.weeks.size
    val prefs = params.preferences ?: params.goal.preferences ?: PlanPreferences()
    // The long runs' fastest planned pace: the last of them, 4 weeks before the race.
    val vdot = today.marathon?.trainingVdot?.let { it.getOrNull(it.size - EXTRA_LONG_RUN_WEEKS_OUT.min()) } ?: params.vdot
    val longSpeed = speedOf(WorkoutType.LONG, Anchors(vdot, thresholdSpeedFromVdot(vdot)))
    val seen = params.extraLongRunsHistory?.let(::extraLongRunEvidence)
    val recent = (seen?.counted ?: params.recentRuns.orEmpty())
        .filter { DateKeys.daysBetween(today.plan.startDate, DateKeys.toDateKey(it.date)) in -SINGLE_RUN_SPIKE_WINDOW_DAYS..-1 }
        .maxOfOrNull { it.distanceM }
    return ExtraLongRunCheck(
        marathon = today.marathon != null,
        weeks = weeks,
        runDays = min(prefs.runDaysPerWeek, 7 - prefs.unavailableDays.orEmpty().toSet().size),
        recentWeeklyKm = seen?.let { min(it.weeklyKm, params.recentWeeklyKm) } ?: params.recentWeeklyKm,
        peakKm = seasonPeakKm(params) * (seen?.share ?: 1.0),
        minRunSec = EXTRA_LONG_RUN_MIN_M / longSpeed,
        longestRecentM = max(recent ?: 0.0, params.longestRecentRunM?.takeIf { seen == null } ?: 0.0),
        underWay = params.underWay == true,
        imperial = prefs.units == "mi",
        fullWeeks = seen?.fullWeeks,
        enough = params.extraLongRunsEnough
    )
}

/** The season's biggest week, km: the chosen peak or the default above the current level. */
private fun seasonPeakKm(params: DanielsPlanParams): Double =
    max(params.recentWeeklyKm, params.peakKm ?: round1(params.recentWeeklyKm * DANIELS_DEFAULT_PEAK_FACTOR))

/**
 * One plan. With [today], the plan without the option, the marathon's long runs may be longer (#1219) and its taper is
 * that plan's own.
 */
@Suppress("LongMethod", "CyclomaticComplexMethod", "LoopWithTooManyJumpStatements") // mirrors buildPlan step for step
private fun buildPlan(params: DanielsPlanParams, today: DanielsPlanResult? = null): DanielsPlanResult {
    checkParams(params)
    val extraLongRuns = today != null
    val goal = params.goal
    val kind = params.kind ?: PlanKind.RACE
    val build = kind == PlanKind.BUILD
    val distanceM = resolveRaceDistanceM(goal)
    val cls = taperDistanceClass(goal.distance.orMetres(distanceM))
    val marathon = cls == TaperDistance.MARATHON && !build
    val prefs = params.preferences ?: goal.preferences ?: PlanPreferences()
    val units = if (prefs.units == "mi") Units.IMPERIAL else Units.METRIC
    val paces = danielsPaces(params.vdot)
    val anchors = Anchors(paces.vdot, thresholdSpeedFromVdot(paces.vdot))

    val (startDate, weeks) = if (build) {
        DateKeys.toDateKey(params.startDate) to clampBuildWeeks(params.weeks)
    } else {
        alignToRace(params.startDate, params.weeks, goal).let { it.startDate to it.weeks }
    }

    val entry = params.entry ?: DanielsAllocationOptions()
    val baseWeeks = if (marathon) marathonBaseWeeks(weeks, entry) else 0
    fun twoQ(i: Int) = marathon && i >= baseWeeks
    val taperWeeks = if (marathon) ceil(taperLengthDays(TaperDistance.MARATHON, weeks) / 7.0).toInt() else 0
    val allocation = allocateDanielsPhases(weeks, entry)
    val phases: List<DanielsPhase> = if (marathon) {
        List(weeks) { if (twoQ(it)) DanielsPhase.IV else DanielsPhase.I }
    } else {
        allocation.weeks.map { if (build && (it == DanielsPhase.III || it == DanielsPhase.IV)) DanielsPhase.III else it }
    }
    val tplDistance = if (cls == TaperDistance.MARATHON) RaceDistance.MARATHON else goal.distance

    // The preferences name weekdays; a race plan's weeks end on race day (#1162).
    val firstWeekday = DateKeys.isoWeekday(startDate)
    val templates = LinkedHashMap<String, WeekTemplate>()
    val phaseWeeks = mutableListOf<Int>()
    val counts = DanielsPhase.entries.associateWith { 0 }.toMutableMap()
    var rotation = 0
    val emphases = mutableListOf<WeekEmphasis>()
    val fills: List<List<DayFill>> = phases.mapIndexed { i, phase ->
        counts[phase] = counts.getValue(phase) + 1
        val phaseWeek = counts.getValue(phase)
        phaseWeeks.add(phaseWeek)
        if (phase != DanielsPhase.I) rotation++
        val key = "${phase.name}:${if (phase == DanielsPhase.I) min(phaseWeek, 4) else 4}"
        val t = templates.getOrPut(key) { weekTemplate(prefs, phase, tplDistance, WeekTemplateOptions(phaseWeek, firstWeekday)) }
        val beforeRaceWeek = !build && i == weeks - 2
        val emphasis = weekEmphasis(cls, phase, phaseWeek, if (beforeRaceWeek && rotation % 2 == 0) rotation + 1 else rotation, build)
        emphases.add(emphasis)
        if (twoQ(i)) {
            val w = marathon2QWeek(weeks - i, extraLongRuns)
            if (weeks - i <= taperWeeks) fillMarathonWeek(t, MarathonQ1.LONG, MarathonQ2.T) else fillMarathonWeek(t, w.q1, w.q2)
        } else {
            fillWeek(t, emphasis, cls)
        }
    }
    val runsPerWeek = max(1, templates.values.maxOfOrNull { it.runDays } ?: 1)

    val startKm = params.recentWeeklyKm
    val recent = params.recentRuns ?: emptyList()
    val inWindow = recent.filter { r ->
        val d = DateKeys.daysBetween(startDate, DateKeys.toDateKey(r.date))
        d < 0 && d >= -WEEK_LIMIT_DAYS && r.distanceM > 0
    }
    val longest = params.longestRecentRunM
        ?: if (inWindow.isNotEmpty()) inWindow.maxOf { it.distanceM } else startKm * 1000 * DEFAULT_LONGEST_RUN_SHARE
    val ctxRuns = recent.toMutableList()
    if (params.longestRecentRunM != null || inWindow.isEmpty()) ctxRuns.add(RecentRun(DateKeys.addDays(startDate, -1), jsRound(longest)))
    val athlete = params.athleteContext
    val guardrailContext = PlanGuardrailContext(
        seedCtl = athlete?.seedCtl,
        seedAtl = athlete?.seedAtl,
        experienceLevel = athlete?.experienceLevel,
        recentRuns = ctxRuns.toList()
    )
    val history = ctxRuns.map { HistoryRun(DateKeys.daysBetween(startDate, DateKeys.toDateKey(it.date)), it.distanceM) }.toMutableList()

    // #1219: the same with each longer long run counted as the normal limits would have it, so the other runs never grow
    // because of one.
    val asNormal = params.extraLongRunsDone?.normalM.orEmpty().associate { it.date to it.distanceM }
    val otherHistory = history.mapIndexed { i, run ->
        HistoryRun(run.abs, min(run.distanceM, asNormal[DateKeys.toDateKey(ctxRuns[i].date)] ?: Double.POSITIVE_INFINITY))
    }.toMutableList()

    // #1219: the runs a longer long run may grow from, and how much of the week counts.
    val seen = params.extraLongRunsHistory?.takeIf { extraLongRuns }?.let(::extraLongRunEvidence)
    val extraHistory = seen?.counted
        ?.map { HistoryRun(DateKeys.daysBetween(startDate, DateKeys.toDateKey(it.date)), it.distanceM) }?.toMutableList()

    val peakKm = seasonPeakKm(params)

    val goalTime = goal.goalTimeSec
    val goalVdot = if (goalTime != null && goalTime > 0) round1(vdotFromEffort(distanceM, goalTime)) else anchors.vdot
    val race = params.recentRace
    val vickersMarathonSec = if (marathon && race != null) {
        jsRound(vickersModel1(race.distanceM, race.timeSec, milesPerWeek(peakKm))).takeIf { it != 0.0 && !it.isNaN() }
    } else {
        null
    }
    fun weekAnchors(i: Int): Anchors {
        if (!marathon) return anchors
        val v = danielsPaces(marathonTrainingVdot(weeks - i, anchors.vdot, goalVdot)).vdot
        return Anchors(v, thresholdSpeedFromVdot(v))
    }
    fun weekMPace(i: Int): Double? = if (marathon) marathonTrainingPaceSecPerKm(weekAnchors(i).vdot, peakKm, vickersMarathonSec) else null
    val longTargetM = min(MARATHON_LONG_RUN_MAX_M, max(MARATHON_LONG_RUN_MIN_M, params.longRunTargetM ?: MARATHON_LONG_RUN_TARGET_M))
    val weeks30k = if (marathon) marathonLong30kWeeks(weeks - baseWeeks, marathonLong30kCount(params.longRuns30k)).toSet() else emptySet()
    fun weekLongMaxM(i: Int): Double? = if (marathon) (if ((weeks - i) in weeks30k) longTargetM else MARATHON_LONG_RUN_MIN_M) else null

    val replaced = afterReplacedLongRun(params.extraLongRunsDone, startDate)
    val easierWeek = params.extraLongRunsDone?.easierWeek ?: replaced?.easierWeek
    val noneUntil = listOfNotNull(params.extraLongRunsNotUntil, replaced?.notUntil).maxOrNull().orEmpty()

    val kmHistory = mutableListOf<Double>()
    val levelHistory = mutableListOf<Double>()
    val phaseIKm = mutableListOf<Double>()
    val uses = LinkedHashMap<String, Int>()
    val built = mutableListOf<PlanWeek>()
    var prevTss: Double? = null
    val progress = ProgressOptions(MILEAGE_HOLD_WEEKS)

    for (i in 0 until weeks) {
        val phase = phases[i]
        var km = if (i == 0) round1(min(peakKm, startKm)) else progressWeeklyKm(kmHistory, min(runsPerWeek, 14), peakKm, progress)
        if (phase == DanielsPhase.II) km = min(km, phaseIICapKm(phaseIKm) ?: round1(startKm + 16))
        var level = km
        if (marathon) {
            level = if (i == 0) round1(min(peakKm, startKm)) else progressWeeklyKm(levelHistory, min(runsPerWeek, 14), peakKm, progress)
            km = if (twoQ(i)) min(level, round1(peakKm * marathon2QWeek(weeks - i, extraLongRuns).fraction)) else level
        }
        // A runner coming back: a week held under its level does not lower the level itself.
        val fullKm = km
        km = min(km, params.weekMaxKm?.getOrNull(i) ?: Double.POSITIVE_INFINITY)
        built.lastOrNull()?.takeIf { it.extraLongRun == true }?.let {
            km = min(km, round1((it.targetDistanceKm ?: 0.0) * EXTRA_LONG_RUN_NEXT_WEEK_FRACTION))
        }
        if (easierWeek?.index == i) km = min(km, easierWeek.maxKm)
        val plannedKm = km
        // Not in a week held under its level after missed training.
        val heldBack = (params.weekMaxKm?.getOrNull(i) ?: Double.POSITIVE_INFINITY) < fullKm
        val longDay = fills[i].find { it.kind == FillKind.L }?.day ?: 7
        val tooSoon = DateKeys.addDays(startDate, i * 7 + longDay - 1) <= noneUntil
        // Not beside a longer long run that is done or stays, when the race moved or the plan is new: its week and the easier one
        // after it get no other.
        val beside = easierWeek != null && i <= easierWeek.index
        val noLonger = heldBack || tooSoon || beside
        val ctx = WeekContext(
            weekNumber = i + 1,
            phase = phase,
            fills = fills[i],
            nextFills = fills.getOrNull(i + 1),
            startDate = startDate,
            anchors = weekAnchors(i),
            units = units,
            cls = cls,
            limitM = weekLimitM(history, i * 7),
            uses = uses,
            mPaceSecPerKm = weekMPace(i),
            marathonLongMaxM = weekLongMaxM(i),
            extraLongMaxM = if (extraLongRuns && !noLonger) extraLongRunMaxM(weeks - i) else null,
            otherLimitM = weekLimitM(otherHistory, i * 7),
            extraLimitM = extraHistory?.let { weekLimitM(it, i * 7) },
            extraShare = seen?.share
        )
        val usesBefore = LinkedHashMap(uses)
        var week = buildLoadingWeek(km, ctx)
        var usesOfWeek = LinkedHashMap(uses)
        for (iter in 0 until RAMP_ITERS) {
            val tss = week.targetTss ?: 0.0
            val prev = prevTss
            if (prev == null || prev <= 0 || tss <= prev * DANIELS_BUILDER_RAMP) break
            km = round1(km * (prev * DANIELS_BUILDER_RAMP / tss) * 0.98)
            uses.clear()
            uses.putAll(usesBefore)
            val next = buildLoadingWeek(km, ctx)
            if ((next.targetTss ?: 0.0) >= tss) {
                uses.clear()
                uses.putAll(usesOfWeek)
                break
            }
            week = next
            usesOfWeek = LinkedHashMap(uses)
        }
        week = if (twoQ(i)) {
            week.copy(
                danielsPhase = null,
                phase = if (weeks - i > MARATHON_PEAK_WEEKS) PlanPhase.BUILD else PlanPhase.PEAK,
                focus = marathonWeekFocus(weeks - i, week, ctx.anchors.vdot, extraLongRuns)
            )
        } else {
            val withQ = fills[i].filter { f ->
                f.kind == FillKind.Q &&
                    week.days.getOrNull(f.day - 1)?.sessions?.firstOrNull()?.libraryId != null
            }
            week.copy(focus = danielsWeekFocus(cls, phase, withQ.map { it.family!! }, emphases[i].long, build))
        }
        prevTss = week.targetTss
        val shrunk = km < plannedKm && params.weekMaxKm == null
        levelHistory.add(if (shrunk) km else level)
        kmHistory.add(if (shrunk) km else fullKm)
        if (phase == DanielsPhase.I) phaseIKm.add(if (shrunk) km else fullKm)
        val normalLongM = danielsVolumeCaps(weekDistanceM(week.days)).longM
        for (d in week.days) {
            for (s in d.sessions.filter { it.type != WorkoutType.REST && dist(it) > 0 }) {
                val abs = i * 7 + d.day - 1
                history.add(HistoryRun(abs, dist(s)))
                if (s.type != WorkoutType.RACE) extraHistory?.add(HistoryRun(abs, dist(s)))
                val other = if (week.extraLongRun == true && s.type == WorkoutType.LONG) {
                    minOf(min(dist(s), normalLongM), LONG_RUN_MAX_SEC * dist(s) / dur(s), ctx.otherLimitM)
                } else {
                    dist(s)
                }
                otherHistory.add(HistoryRun(abs, other))
            }
        }
        built.add(week)
    }

    // With longer long runs the taper is the plan's without them, week for week.
    val planWeeks = if (build) {
        built
    } else if (today != null) {
        built.take(weeks - taperWeeks) + today.plan.weeks.drop(weeks - taperWeeks)
    } else {
        applyTaper(
            built,
            ApplyTaperOptions(
                distance = goal.distance.orMetres(distanceM),
                blockWeeks = weeks,
                distanceM = distanceM,
                importance = params.importance ?: RaceImportance.GOAL,
                vdot = weekAnchors(weeks - 1).vdot,
                goalTimeSec = goal.goalTimeSec,
                raceName = goal.name,
                unavailableDays = prefs.unavailableDays?.map { planDayOfWeekday(it, firstWeekday) }
            )
        ).weeks
    }

    val phaseList = DanielsPhase.entries.filter { it in phases }.joinToString(" → ") { it.name }
    val name = goal.name ?: goal.distance.wire
    val summary = when {
        build ->
            "${aWeeks(weeks)} Daniels fitness build: phases $phaseList" +
                "${if (DanielsPhase.III in phases) " (III-lite)" else ""}. No race."

        marathon -> marathonSummary(weeks, baseWeeks, name, ::weekAnchors, distanceM, extraLongRuns)

        else -> "${aWeeks(weeks)} Daniels $name plan: phases $phaseList, then a progressive taper to race day."
    }
    val stamp = weekAnchors(weeks - 1)

    var plan = stampAnchors(
        TrainingPlan(
            id = params.planId,
            createdAt = params.asOf,
            goal = goal,
            startDate = startDate,
            endDate = DateKeys.addDays(startDate, weeks * 7 - 1),
            summary = summary,
            weeks = planWeeks.map(::danielsWeekTotals),
            kind = if (build) kind else null,
            methodology = PlanMethodology.DANIELS
        ),
        stamp
    )

    var validation = validateDanielsPlan(plan, guardrailContext)
    var repairs: List<GuardrailViolation> = emptyList()
    var unrepaired: TrainingPlan? = null
    if (!validation.valid) {
        unrepaired = plan
        val repaired = repairPlan(plan, guardrailContext)
        repairs = repaired.fixed
        plan = stampAnchors(repaired.plan, stamp)
        validation = validateDanielsPlan(plan, guardrailContext).copy(repaired = true)
    }
    if (!validation.valid) {
        val broken = validation.violations.filter { it.severity == "error" }
        val errors = broken.joinToString("\n") { "${it.rule}: ${it.message}" }
        throw DanielsPlanException("buildDanielsPlan: the plan does not validate:\n$errors", broken.map { it.rule })
    }
    plan = inUnits(plan, units)
    val result = DanielsPlanResult(plan, guardrailContext, repairs, validation, unrepaired = unrepaired?.let { inUnits(it, units) })
    if (!marathon) return result
    val info = marathonInfo(
        plan,
        MarathonInfoInput(
            currentVdot = anchors.vdot,
            goalVdot = goalVdot,
            trainingVdot = plan.weeks.indices.map { weekAnchors(it).vdot },
            mPaceSecPerKm = plan.weeks.indices.map { jsRound(weekMPace(it) ?: 0.0) },
            vickersMarathonSec = vickersMarathonSec,
            baseWeeks = baseWeeks,
            twoQWeeks = weeks - baseWeeks,
            longRunTargetM = longTargetM,
            peakKm = peakKm,
            goalTimeSec = goal.goalTimeSec,
            distanceM = distanceM
        )
    )
    return result.copy(marathon = info)
}
