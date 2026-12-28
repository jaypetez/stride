package org.stride.core.science.plan

import kotlin.math.floor
import kotlin.math.max
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import org.stride.core.science.coach.carryPaceAnchors
import org.stride.core.science.coach.makeSession
import org.stride.core.science.coach.rescaleSession
import org.stride.core.science.coach.thresholdFromSession
import org.stride.core.science.model.EvidenceStrength
import org.stride.core.science.model.GuardrailViolation
import org.stride.core.science.model.PlanDay
import org.stride.core.science.model.PlanPhase
import org.stride.core.science.model.PlanWeek
import org.stride.core.science.model.StepIntensity
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.model.WorkoutSuggestion
import org.stride.core.science.model.WorkoutType
import org.stride.core.science.util.DateKeys
import org.stride.core.science.util.jsRound
import org.stride.core.science.util.jsString
import org.stride.core.science.util.toFixedString

/*
 * Evidence-based load guardrails for `methodology: daniels` plans (PLAN-013): single-run spike (Frandsen et al. 2025),
 * hard-day spacing (Stanley et al. 2013) and weak-evidence weekly warnings. ACWR is deliberately not used.
 * Mirrors the first half of packages/core/src/coach/guardrail-daniels.ts; rule codes and messages are contract text.
 */

/** A planned run may be at most 1.10 x the longest run of the previous 30 days (Frandsen et al. 2025). */
const val SINGLE_RUN_SPIKE_MAX_RATIO = 1.1

/** Look-back window for the longest run (Frandsen et al. 2025: 30 days). */
const val SINGLE_RUN_SPIKE_WINDOW_DAYS = 30

/** Engineering default: +1 km is always allowed when 10% of the longest run is under 1 km. */
const val SINGLE_RUN_SPIKE_FLOOR_M = 1000.0

/** Metres of rounding slack when comparing a run with its limit (engineering default). */
const val SINGLE_RUN_SPIKE_TOLERANCE_M = 1.0

/** Minimum hours between two Z3 (I/R) sessions (Stanley et al. 2013). */
const val Z3_MIN_GAP_HOURS = 48

/** Minimum hours after a Z2 (M/T) session before the next hard session (Stanley et al. 2013). */
const val Z2_MIN_GAP_HOURS = 24

/** Engineering default: a long run longer than 90 min counts as a hard (Z2) session. */
const val HARD_LONG_RUN_MIN_SEC = 90.0 * 60

/** Two-week running volume may be at most 1.30 x the previous two weeks (Nielsen et al. 2014). Warning only. */
const val TWO_WEEK_VOLUME_MAX_RATIO = 1.3

/** Engineering default: a deload week is at least 15% below the streak's peak week. Warning only. */
const val DELOAD_MIN_DROP = 0.15

/** Engineering default: at most 3 consecutive loading weeks before a deload week. Warning only. */
const val MAX_CONSECUTIVE_LOADING_WEEKS = 3

/** Z1 time should be at least 70% of a week's running time (Seiler 2010). Warning only. */
const val MIN_Z1_TIME_SHARE = 0.7

private const val ERROR = "error"
private const val WARNING = "warning"

/** Single-run spike rule. Mirrors guardrail-daniels.ts#GuardrailPolicy.singleRunSpike. */
@Serializable
data class SingleRunSpikePolicy(
    val severity: String,
    val evidence: EvidenceStrength,
    val source: String,
    val maxRatio: Double,
    val windowDays: Int,
    val floorM: Double
)

/** Hard-day spacing rule. Mirrors guardrail-daniels.ts#GuardrailPolicy.hardDaySpacing. */
@Serializable
data class HardDaySpacingPolicy(
    val severity: String,
    val evidence: EvidenceStrength,
    val source: String,
    val z3MinGapHours: Int,
    val z2MinGapHours: Int,
    val hardLongRunMinSec: Double
)

/** Two-week volume warning. Mirrors guardrail-daniels.ts#GuardrailPolicy.twoWeekVolume. */
@Serializable
data class TwoWeekVolumePolicy(val severity: String, val evidence: EvidenceStrength, val source: String, val maxRatio: Double)

/** Deload cadence warning. Mirrors guardrail-daniels.ts#GuardrailPolicy.deloadCadence. */
@Serializable
data class DeloadCadencePolicy(
    val severity: String,
    val evidence: EvidenceStrength,
    val source: String,
    val minDrop: Double,
    val maxConsecutiveLoadingWeeks: Int
)

/** Z1 share warning. Mirrors guardrail-daniels.ts#GuardrailPolicy.intensityDistribution. */
@Serializable
data class IntensityDistributionPolicy(val severity: String, val evidence: EvidenceStrength, val source: String, val minZ1Share: Double)

/** Every tunable number of the load guardrail with its strength rating. Mirrors guardrail-daniels.ts#GuardrailPolicy. */
@Serializable
data class GuardrailPolicy(
    val singleRunSpike: SingleRunSpikePolicy,
    val hardDaySpacing: HardDaySpacingPolicy,
    val twoWeekVolume: TwoWeekVolumePolicy,
    val deloadCadence: DeloadCadencePolicy,
    val intensityDistribution: IntensityDistributionPolicy
)

/** Mirrors guardrail-daniels.ts#LOAD_GUARDRAIL_POLICY. */
val LOAD_GUARDRAIL_POLICY = GuardrailPolicy(
    singleRunSpike = SingleRunSpikePolicy(
        severity = ERROR,
        evidence = EvidenceStrength.MODERATE,
        source = "Frandsen et al. 2025, Br J Sports Med 59:1203-10 (Garmin-RUNSAFE)",
        maxRatio = SINGLE_RUN_SPIKE_MAX_RATIO,
        windowDays = SINGLE_RUN_SPIKE_WINDOW_DAYS,
        floorM = SINGLE_RUN_SPIKE_FLOOR_M
    ),
    hardDaySpacing = HardDaySpacingPolicy(
        severity = ERROR,
        evidence = EvidenceStrength.MODERATE,
        source = "Stanley et al. 2013, Sports Med 43:1259-77",
        z3MinGapHours = Z3_MIN_GAP_HOURS,
        z2MinGapHours = Z2_MIN_GAP_HOURS,
        hardLongRunMinSec = HARD_LONG_RUN_MIN_SEC
    ),
    twoWeekVolume = TwoWeekVolumePolicy(
        severity = WARNING,
        evidence = EvidenceStrength.WEAK,
        source = "Nielsen et al. 2014, J Orthop Sports Phys Ther 44:739-47",
        maxRatio = TWO_WEEK_VOLUME_MAX_RATIO
    ),
    deloadCadence = DeloadCadencePolicy(
        severity = WARNING,
        evidence = EvidenceStrength.WEAK,
        source = "engineering default (3:1 periodisation practice)",
        minDrop = DELOAD_MIN_DROP,
        maxConsecutiveLoadingWeeks = MAX_CONSECUTIVE_LOADING_WEEKS
    ),
    intensityDistribution = IntensityDistributionPolicy(
        severity = WARNING,
        evidence = EvidenceStrength.WEAK,
        source = "Seiler 2010, Int J Sports Physiol Perform 5:276-91; Rosenblat et al. 2025",
        minZ1Share = MIN_Z1_TIME_SHARE
    )
)

/** Stable rule codes of the load guardrail. Mirrors guardrail-daniels.ts#LOAD_RULES. */
object LoadRules {
    const val SINGLE_RUN_SPIKE = "load.single_run_spike"
    const val Z3_SPACING = "load.z3_spacing"
    const val Z2_SPACING = "load.z2_spacing"
    const val BACK_TO_BACK_Q = "load.back_to_back_q"
    const val LONG_AFTER_QUALITY = "load.long_after_quality"
    const val TWO_WEEK_VOLUME = "load.two_week_volume"
    const val DELOAD_CADENCE = "load.deload_cadence"
    const val Z1_SHARE = "load.z1_share"
}

/** A completed run before (or during) the plan, e.g. a daily-load day. Mirrors guardrail-daniels.ts#RecentRun. */
@Serializable
data class RecentRun(
    val date: String,
    val distanceM: Double,
    /** #1219: a race; it does not count for the option for longer long runs. */
    val race: Boolean? = null
)

/** Athlete context for the load guardrail. Mirrors guardrail-daniels.ts#LoadGuardrailContext. */
@Serializable
data class LoadGuardrailContext(val recentRuns: List<RecentRun>? = null)

/** Hard-session zone: Z3 = I/R work, Z2 = M/T work (or a hard long run). Mirrors guardrail-daniels.ts#HardZone. */
@Serializable
enum class HardZone {
    @SerialName("z2")
    Z2,

    @SerialName("z3")
    Z3
}

// --- Session classification ---

private fun StepAmount.hasAmount() = distanceM > 0 || durationSec > 0

internal fun isRun(s: WorkoutSuggestion) = s.type != WorkoutType.REST && s.type != WorkoutType.CROSS_TRAINING

/** A session's distance in metres: its target, else its step totals. Mirrors guardrail-daniels.ts#sessionDistanceM. */
fun sessionDistanceM(s: WorkoutSuggestion): Double = s.targetDistanceM ?: s.steps?.let { sessionTotals(it).distanceM } ?: 0.0

/**
 * The hard zone of a session, if any: structured sessions by their steps (any I/R -> Z3, else any M/T -> Z2), legacy
 * ones by type; a long run longer than hardLongRunMinSec is Z2. Mirrors guardrail-daniels.ts#sessionHardZone.
 */
fun sessionHardZone(s: WorkoutSuggestion, policy: GuardrailPolicy = LOAD_GUARDRAIL_POLICY): HardZone? {
    if (!isRun(s)) return null
    val steps = s.steps
    val zone = if (!steps.isNullOrEmpty()) {
        val b = sessionTotals(steps).byIntensity
        fun has(i: StepIntensity) = b.getValue(i).hasAmount()
        when {
            has(StepIntensity.I) || has(StepIntensity.R) -> HardZone.Z3
            has(StepIntensity.M) || has(StepIntensity.T) -> HardZone.Z2
            else -> null
        }
    } else {
        when (s.type) {
            WorkoutType.INTERVAL, WorkoutType.REPETITION, WorkoutType.RACE -> HardZone.Z3
            WorkoutType.TEMPO, WorkoutType.THRESHOLD -> HardZone.Z2
            else -> null
        }
    }
    val longHard = s.type == WorkoutType.LONG && (s.targetDurationSec ?: 0.0) > policy.hardDaySpacing.hardLongRunMinSec
    return zone ?: if (longHard) HardZone.Z2 else null
}

/** A quality (Q) session: hard, and not a long run. */
internal fun isQuality(s: WorkoutSuggestion, policy: GuardrailPolicy) = s.type != WorkoutType.LONG && sessionHardZone(s, policy) != null

// --- Plan timeline ---

/** One session in the sorted plan: indices into weeks / days / sessions and days from week 1 day 1. Identity equality. */
internal class Slot(
    val wi: Int,
    val di: Int,
    val si: Int,
    val week: PlanWeek,
    val day: PlanDay,
    val session: WorkoutSuggestion,
    val abs: Int
)

/** The days a repair may change. The others are over and count as they are (#1306). Mirrors guardrail-daniels.ts#FreeDays. */
typealias FreeDays = (PlanWeek, PlanDay) -> Boolean

internal val ALL_DAYS: FreeDays = { _, _ -> true }

/** Whether a repair may change a day of [week]. */
internal fun hasFreeDay(week: PlanWeek, free: FreeDays): Boolean = week.days.any { free(week, it) }

/** Weeks by number, each with its days by day number. */
internal fun sortedWeeks(plan: TrainingPlan): List<PlanWeek> =
    plan.weeks.sortedBy { it.weekNumber }.map { w -> w.copy(days = w.days.sortedBy { it.day }) }

internal fun timeline(weeks: List<PlanWeek>, wiOffset: Int = 0): List<Slot> = buildList {
    weeks.forEachIndexed { wi, week ->
        week.days.forEachIndexed { di, day ->
            day.sessions.forEachIndexed { si, session ->
                add(Slot(wi + wiOffset, di, si, week, day, session, (week.weekNumber - 1) * 7 + (day.day - 1)))
            }
        }
    }
}

internal fun where(slot: Slot) = "week ${slot.week.weekNumber} day ${slot.day.day}"

internal fun km(m: Double): String = toFixedString(m / 1000, 1)

private fun violation(rule: String, severity: String, evidence: EvidenceStrength, message: String, weekNumber: Int?) =
    GuardrailViolation(rule = rule, message = message, severity = severity, weekNumber = weekNumber, evidence = evidence)

// --- Single-run spike ---

/** The longest a run may be: `prior + max((maxRatio - 1) x prior, floorM)`. Mirrors guardrail-daniels.ts#singleRunLimitM. */
fun singleRunLimitM(priorMaxM: Double, policy: GuardrailPolicy = LOAD_GUARDRAIL_POLICY): Double {
    val p = policy.singleRunSpike
    return priorMaxM + max((p.maxRatio - 1) * priorMaxM, p.floorM)
}

/** One run checked against its 30-day baseline. Mirrors guardrail-daniels.ts#SpikeCheck. */
@Serializable
data class SpikeCheck(val weekNumber: Int, val day: Int, val distanceM: Double, val priorMaxM: Double, val limitM: Double)

private class DatedRun(val abs: Int, val distanceM: Double)

/**
 * Walks the plan's runs in calendar order with each one's baseline (the longest of recentRuns and earlier plan runs in
 * the window). [onSpike] gets every run over its limit and returns its (possibly capped) distance, which later
 * baselines use. Races are never capped but count. Mirrors guardrail-daniels.ts#walkSpikes.
 */
private fun walkSpikes(
    weeks: List<PlanWeek>,
    plan: TrainingPlan,
    ctx: LoadGuardrailContext,
    policy: GuardrailPolicy,
    onSpike: (Slot, SpikeCheck) -> Double
) {
    val window = policy.singleRunSpike.windowDays
    val history = (ctx.recentRuns ?: emptyList())
        .filter { it.distanceM > 0 }
        .map { DatedRun(DateKeys.daysBetween(plan.startDate, it.date), it.distanceM) }
    val planRuns = mutableListOf<DatedRun>()
    for (slot in timeline(weeks).filter { isRun(it.session) && sessionDistanceM(it.session) > 0 }) {
        var distanceM = sessionDistanceM(slot.session)
        val prior = (history + planRuns).filter { it.abs < slot.abs && it.abs >= slot.abs - window }.map { it.distanceM }
        if (prior.isNotEmpty() && slot.session.type != WorkoutType.RACE) {
            val priorMaxM = prior.max()
            val limitM = singleRunLimitM(priorMaxM, policy)
            if (distanceM > limitM + SINGLE_RUN_SPIKE_TOLERANCE_M) {
                distanceM = onSpike(slot, SpikeCheck(slot.week.weekNumber, slot.day.day, distanceM, priorMaxM, limitM))
            }
        }
        planRuns += DatedRun(slot.abs, distanceM)
    }
}

/** Every run over its single-run spike limit (no repair). Mirrors guardrail-daniels.ts#singleRunSpikes. */
fun singleRunSpikes(
    plan: TrainingPlan,
    ctx: LoadGuardrailContext = LoadGuardrailContext(),
    policy: GuardrailPolicy = LOAD_GUARDRAIL_POLICY
): List<SpikeCheck> {
    val out = mutableListOf<SpikeCheck>()
    walkSpikes(sortedWeeks(plan), plan, ctx, policy) { _, check ->
        out += check
        check.distanceM
    }
    return out
}

private fun spikeMessage(c: SpikeCheck, policy: GuardrailPolicy): String {
    val pct = toFixedString((c.distanceM / c.priorMaxM - 1) * 100, 1)
    val p = policy.singleRunSpike
    val ratioPct = jsString(jsRound((p.maxRatio - 1) * 100))
    return "Week ${c.weekNumber} day ${c.day}: a ${km(c.distanceM)} km run is $pct% longer than the longest run of the previous " +
        "${p.windowDays} days (${km(c.priorMaxM)} km); the limit is ${km(c.limitM)} km (+$ratioPct%, at least +${km(p.floorM)} km)."
}

private const val CAP_DISTANCE_ITERS = 50

/**
 * Shrinks a session to at most [limitM], re-deriving it in code (rescaleSession; steps are dropped). A session without
 * a usable pace gets its distance set directly. Mirrors guardrail-daniels.ts#capSessionDistance.
 */
internal fun capSessionDistance(
    s: WorkoutSuggestion,
    limitM: Double,
    why: String = "to stay within +10% of your longest run in the last 30 days"
): WorkoutSuggestion {
    val rationale = "${s.rationale} Capped at ${km(limitM)} km $why."
    val distanceM = sessionDistanceM(s)
    val speed = rescaledSpeed(s)
    if (speed > 0 && distanceM > 0) {
        var sec = floor(limitM / speed)
        var iter = 0
        while (iter < CAP_DISTANCE_ITERS && sec > 0) {
            val next = rescaleSession(s, sec / 60)
            val d = next.targetDistanceM ?: 0.0
            if (d <= limitM + SINGLE_RUN_SPIKE_TOLERANCE_M) return next.copy(rationale = rationale)
            sec = minOf(sec - 1, floor(sec * limitM / d))
            iter++
        }
    }
    return s.copy(steps = null, targetDistanceM = floor(limitM), rationale = rationale)
}

/** The speed (m/s) a session re-derived by rescaleSession runs at; 0 when it has no duration or pace. */
internal fun rescaledSpeed(s: WorkoutSuggestion): Double {
    val durationSec = s.targetDurationSec ?: 0.0
    val probe = if (durationSec > 0) rescaleSession(s, durationSec / 60) else return 0.0
    val probeSec = probe.targetDurationSec ?: 0.0
    return if (probeSec > 0) (probe.targetDistanceM ?: 0.0) / probeSec else 0.0
}

// --- Hard-day spacing ---

private class SpacingIssue(val rule: String, val fix: Slot, val message: String, val weekNumber: Int)

private fun isRaceWeek(week: PlanWeek) = week.days.any { d -> d.sessions.any { it.type == WorkoutType.RACE } }

/** Daniels' race-week back-to-back Q pattern (DRF4 ch. 10): I (Z3) then T (Z2) quality in a week that allows it. */
private fun isAllowedBackToBackQ(prev: Slot, next: Slot, policy: GuardrailPolicy): Boolean = prev.wi == next.wi &&
    next.week.allowBackToBackQ == true &&
    isRaceWeek(next.week) &&
    isQuality(prev.session, policy) &&
    isQuality(next.session, policy) &&
    sessionHardZone(prev.session, policy) == HardZone.Z3 &&
    sessionHardZone(next.session, policy) == HardZone.Z2

private fun spacingIssues(weeks: List<PlanWeek>, policy: GuardrailPolicy): List<SpacingIssue> {
    val p = policy.hardDaySpacing
    val z3GapDays = p.z3MinGapHours / 24.0
    val z2GapDays = p.z2MinGapHours / 24.0
    val slots = timeline(weeks)
    val issues = mutableListOf<SpacingIssue>()

    // No long run the day after a quality session: downgrade the quality one.
    val longAfter = mutableSetOf<Slot>()
    for (next in slots.filter { it.session.type == WorkoutType.LONG }) {
        val prev = slots.firstOrNull { it.abs == next.abs - 1 && isQuality(it.session, policy) } ?: continue
        longAfter += next
        issues += SpacingIssue(
            LoadRules.LONG_AFTER_QUALITY,
            if (prev.session.type == WorkoutType.RACE) next else prev,
            "A long run on ${where(next)} follows a quality session on ${where(prev)}; put an easy day or rest between them.",
            next.week.weekNumber
        )
    }

    val hard = slots.filter { sessionHardZone(it.session, policy) != null }
    for (i in 1 until hard.size) {
        val prev = hard[i - 1]
        val next = hard[i]
        if (next in longAfter && next.abs - prev.abs == 1 && isQuality(prev.session, policy)) continue
        val gap = next.abs - prev.abs
        val prevZone = sessionHardZone(prev.session, policy)
        val nextZone = sessionHardZone(next.session, policy)
        val n = next.week.weekNumber
        // A race stays: the session before it gives way.
        val fix = if (next.session.type == WorkoutType.RACE) prev else next
        when {
            prevZone == HardZone.Z3 && nextZone == HardZone.Z3 && gap < z3GapDays -> issues += SpacingIssue(
                LoadRules.Z3_SPACING,
                fix,
                "Z3 (I/R) sessions on ${where(prev)} and ${where(next)} are ${gap * 24} h apart; allow at least ${p.z3MinGapHours} h.",
                n
            )

            gap < z2GapDays -> issues += SpacingIssue(
                LoadRules.Z2_SPACING,
                fix,
                "Two hard sessions on ${where(next)}; allow at least ${p.z2MinGapHours} h after a hard session.",
                n
            )

            gap < 2 && !isAllowedBackToBackQ(prev, next, policy) -> issues += SpacingIssue(
                LoadRules.BACK_TO_BACK_Q,
                fix,
                "Hard sessions on consecutive days (${where(prev)} and ${where(next)}); back-to-back Q days are only allowed " +
                    "as Daniels' race-week I-then-T pattern.",
                n
            )
        }
    }
    return issues.sortedWith(compareBy<SpacingIssue> { it.fix.abs }.thenBy { it.fix.si })
}

private const val DEFAULT_DOWNGRADE_SEC = 2700.0

/** The session as an easy run of the same length at its own pace anchors. Mirrors guardrail-daniels.ts#downgradeToEasy. */
internal fun downgradeSessionToEasy(
    s: WorkoutSuggestion,
    rationale: String = "Downgraded to easy to keep hard sessions spaced (48 h after I/R, no long run after a quality day)."
): WorkoutSuggestion = carryPaceAnchors(
    s,
    makeSession(
        WorkoutType.EASY,
        (s.targetDurationSec ?: DEFAULT_DOWNGRADE_SEC) / 60,
        thresholdFromSession(s),
        date = s.date,
        rationale = rationale,
        vdot = s.vdot
    )
)

// --- Weekly warnings ---

internal fun weekVolumeM(week: PlanWeek): Double = week.days.sumOf { d -> d.sessions.filter(::isRun).sumOf { sessionDistanceM(it) } }

/** A week's running time in Z1 and in Z2/Z3. Mirrors guardrail-daniels.ts#weekZoneTimeSec. */
@Serializable
data class WeekZoneTime(val z1Sec: Double, val hardSec: Double)

/**
 * Z1 = E, jog and walk steps (easy, long and recovery runs without steps); hard = M, T, I, R steps (the whole duration
 * of a legacy quality or race session). Mirrors guardrail-daniels.ts#weekZoneTimeSec.
 */
fun weekZoneTimeSec(week: PlanWeek): WeekZoneTime {
    var z1Sec = 0.0
    var hardSec = 0.0
    for (s in week.days.flatMap { it.sessions }.filter(::isRun)) {
        val steps = s.steps
        if (!steps.isNullOrEmpty()) {
            val b = sessionTotals(steps).byIntensity
            z1Sec += listOf(StepIntensity.E, StepIntensity.JOG, StepIntensity.WALK).sumOf { b.getValue(it).durationSec }
            hardSec += listOf(StepIntensity.M, StepIntensity.T, StepIntensity.I, StepIntensity.R).sumOf { b.getValue(it).durationSec }
        } else if (s.type == WorkoutType.EASY || s.type == WorkoutType.LONG || s.type == WorkoutType.RECOVERY) {
            z1Sec += s.targetDurationSec ?: 0.0
        } else {
            hardSec += s.targetDurationSec ?: 0.0
        }
    }
    return WeekZoneTime(z1Sec, hardSec)
}

private fun isLoadingPhase(week: PlanWeek) = week.phase != PlanPhase.RECOVERY && week.phase != PlanPhase.TAPER

private fun pct(x: Double) = jsString(jsRound(x * 100))

private fun twoWeekWarnings(weeks: List<PlanWeek>, volume: Map<Int, Double>, policy: GuardrailPolicy): List<GuardrailViolation> {
    val tw = policy.twoWeekVolume
    return weeks.mapNotNull { w ->
        val n = w.weekNumber
        val vols = listOf(n - 3, n - 2, n - 1, n).map { volume[it] }
        if (vols.any { it == null }) return@mapNotNull null
        val prior = vols[0]!! + vols[1]!!
        val recent = vols[2]!! + vols[3]!!
        if (prior <= 0 || recent <= prior * tw.maxRatio) return@mapNotNull null
        violation(
            LoadRules.TWO_WEEK_VOLUME,
            tw.severity,
            tw.evidence,
            "Weeks ${n - 1}-$n total ${km(recent)} km, ${pct(recent / prior - 1)}% over weeks ${n - 3}-${n - 2} (${km(prior)} km); " +
                "keep 2-week growth within ${pct(tw.maxRatio - 1)}%.",
            n
        )
    }
}

private fun deloadWarnings(weeks: List<PlanWeek>, volume: Map<Int, Double>, policy: GuardrailPolicy): List<GuardrailViolation> {
    val dl = policy.deloadCadence
    val out = mutableListOf<GuardrailViolation>()
    var streak = 0
    var peak = 0.0
    for (w in weeks) {
        val v = volume[w.weekNumber] ?: 0.0
        val deload = streak > 0 && v <= peak * (1 - dl.minDrop)
        if (deload) {
            streak = 0
            peak = 0.0
        } else if (isLoadingPhase(w)) {
            streak++
            peak = max(peak, v)
        }
        if (!deload && isLoadingPhase(w) && streak == dl.maxConsecutiveLoadingWeeks + 1) {
            out += violation(
                LoadRules.DELOAD_CADENCE,
                dl.severity,
                dl.evidence,
                "Week ${w.weekNumber} is the ${streak}th loading week in a row; plan a week at least ${pct(dl.minDrop)}% lighter " +
                    "every ${dl.maxConsecutiveLoadingWeeks + 1} weeks.",
                w.weekNumber
            )
        }
    }
    return out
}

private fun z1Warnings(weeks: List<PlanWeek>, policy: GuardrailPolicy): List<GuardrailViolation> {
    val id = policy.intensityDistribution
    return weeks.mapNotNull { w ->
        val (z1Sec, hardSec) = weekZoneTimeSec(w)
        val total = z1Sec + hardSec
        if (total <= 0) return@mapNotNull null
        val share = z1Sec / total
        if (share >= id.minZ1Share) return@mapNotNull null
        violation(
            LoadRules.Z1_SHARE,
            id.severity,
            id.evidence,
            "Week ${w.weekNumber} has ${pct(share)}% of running time in Z1 (easy); aim for at least ${pct(id.minZ1Share)}%.",
            w.weekNumber
        )
    }
}

private fun weeklyWarnings(weeks: List<PlanWeek>, policy: GuardrailPolicy): List<GuardrailViolation> {
    val volume = weeks.associate { it.weekNumber to weekVolumeM(it) }
    return twoWeekWarnings(weeks, volume, policy) + deloadWarnings(weeks, volume, policy) + z1Warnings(weeks, policy)
}

// --- Public entry points ---

/**
 * All load-guardrail findings: single-run spikes and hard-day spacing (errors) and the weekly warnings. Used by
 * validatePlan for Daniels plans. Mirrors guardrail-daniels.ts#validateDanielsLoad.
 */
fun validateDanielsLoad(
    plan: TrainingPlan,
    ctx: LoadGuardrailContext = LoadGuardrailContext(),
    policy: GuardrailPolicy = LOAD_GUARDRAIL_POLICY
): List<GuardrailViolation> {
    val weeks = sortedWeeks(plan)
    val spike = policy.singleRunSpike
    val spacing = policy.hardDaySpacing
    return singleRunSpikes(plan, ctx, policy).map {
        violation(LoadRules.SINGLE_RUN_SPIKE, spike.severity, spike.evidence, spikeMessage(it, policy), it.weekNumber)
    } + spacingIssues(weeks, policy).map {
        violation(it.rule, spacing.severity, spacing.evidence, it.message, it.weekNumber)
    } + weeklyWarnings(weeks, policy)
}

/** Replaces the session at [slot]'s indices in [weeks] (in place). Mirrors guardrail-daniels.ts#replaceSession. */
internal fun replaceSession(weeks: MutableList<PlanWeek>, slot: Slot, next: WorkoutSuggestion) {
    val week = weeks[slot.wi]
    val days = week.days.mapIndexed { di, d ->
        if (di == slot.di) d.copy(sessions = d.sessions.mapIndexed { si, s -> if (si == slot.si) next else s }) else d
    }
    weeks[slot.wi] = week.copy(days = days)
}

/**
 * Repairs the error-level load findings: (1) downgrades sessions to easy until spacing is clean, then (2) caps each
 * spike at its limit in calendar order. Warnings are never repaired; week totals are not recomputed. Only the [free] days change.
 * Mirrors guardrail-daniels.ts#repairDanielsLoad.
 */
fun repairDanielsLoad(
    plan: TrainingPlan,
    ctx: LoadGuardrailContext = LoadGuardrailContext(),
    policy: GuardrailPolicy = LOAD_GUARDRAIL_POLICY,
    free: FreeDays = ALL_DAYS
): RepairResult {
    val fixed = mutableListOf<GuardrailViolation>()
    val weeks = sortedWeeks(plan).toMutableList()
    val spacing = policy.hardDaySpacing
    if (spacing.severity == ERROR) {
        val maxIters = timeline(weeks).size + 1
        var iters = 0
        while (iters++ < maxIters) {
            val issue = spacingIssues(weeks, policy)
                .firstOrNull { it.fix.session.type != WorkoutType.RACE && free(it.fix.week, it.fix.day) } ?: break
            replaceSession(weeks, issue.fix, downgradeSessionToEasy(issue.fix.session))
            fixed += violation(
                issue.rule,
                spacing.severity,
                spacing.evidence,
                "Repaired: converted ${where(issue.fix)} to an easy run.",
                issue.fix.week.weekNumber
            )
        }
    }
    val spike = policy.singleRunSpike
    if (spike.severity == ERROR) {
        val caps = mutableListOf<Triple<Slot, WorkoutSuggestion, SpikeCheck>>()
        walkSpikes(weeks, plan, ctx, policy) { slot, check ->
            if (free(slot.week, slot.day)) {
                val capped = capSessionDistance(slot.session, check.limitM)
                caps += Triple(slot, capped, check)
                sessionDistanceM(capped)
            } else {
                check.distanceM
            }
        }
        for ((slot, session, check) in caps) {
            replaceSession(weeks, slot, session)
            fixed += violation(
                LoadRules.SINGLE_RUN_SPIKE,
                spike.severity,
                spike.evidence,
                "Repaired: capped the ${where(slot)} run at ${km(sessionDistanceM(session))} km (limit ${km(check.limitM)} km).",
                check.weekNumber
            )
        }
    }
    return RepairResult(plan.copy(weeks = weeks), fixed)
}
