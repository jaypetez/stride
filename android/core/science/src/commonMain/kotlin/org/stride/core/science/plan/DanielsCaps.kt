package org.stride.core.science.plan

import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import org.stride.core.science.coach.rescaleSession
import org.stride.core.science.coach.resolveRaceDistanceM
import org.stride.core.science.model.GuardrailViolation
import org.stride.core.science.model.PlanDay
import org.stride.core.science.model.PlanKind
import org.stride.core.science.model.PlanMethodology
import org.stride.core.science.model.PlanWeek
import org.stride.core.science.model.RepeatStep
import org.stride.core.science.model.SimpleStep
import org.stride.core.science.model.StepIntensity
import org.stride.core.science.model.StepKind
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.model.Units
import org.stride.core.science.model.WorkoutStep
import org.stride.core.science.model.WorkoutSuggestion
import org.stride.core.science.model.WorkoutType
import org.stride.core.science.util.DateKeys
import org.stride.core.science.util.jsRound
import org.stride.core.science.util.jsString

/*
 * Daniels' per-session intensity caps (PLAN-012, DRF4 ch. 4 and 16): T/I/R/M volume, I/R bouts and recoveries on
 * sessions with structured steps, and the long-run cap on Daniels plans, each with a repair that trims the work.
 * "Weekly" is the week's planned distance. Legacy plans (no steps, no methodology) never trigger any of them.
 * Mirrors the second half of packages/core/src/coach/guardrail-daniels.ts; rule codes and messages are contract text.
 */

private const val METERS_PER_MILE = 1609.344

/** Below this weekly volume the long run may be 30% of the week (else 25%). DRF4 ch. 4. */
const val LONG_RUN_LOW_VOLUME_KM = 64.0

/** Long-run share of the week under [LONG_RUN_LOW_VOLUME_KM]. */
const val LONG_RUN_FRACTION_LOW_VOLUME = 0.3

/** Long-run share of the week from [LONG_RUN_LOW_VOLUME_KM] up. */
const val LONG_RUN_FRACTION = 0.25

/** A long run never exceeds 150 min (DRF4 ch. 4). */
const val LONG_RUN_MAX_SEC = 150.0 * 60

/** One session's M running: at most 29 km, 20% of the week (30% under 64 km) and 110 min. DRF4 ch. 4. */
const val M_SESSION_MAX_M = 29_000.0
const val M_SESSION_FRACTION = 0.2
const val M_SESSION_FRACTION_LOW_VOLUME = 0.3
const val M_SESSION_MAX_SEC = 110.0 * 60

/** One session's T running: 10% of the week, but a steady 20 min or 30 min of cruise intervals, never over 24 km. */
const val T_SESSION_FRACTION = 0.1
const val T_STEADY_FLOOR_SEC = 20.0 * 60
const val T_CRUISE_FLOOR_SEC = 30.0 * 60
const val T_SESSION_MAX_M = 24_000.0

/** One session's I (and H) running: at most 10 km and 8% of the week. DRF4 ch. 4. */
const val I_SESSION_MAX_M = 10_000.0
const val I_SESSION_FRACTION = 0.08

/** H (hard by time) counts 5 min as 1 mile of I volume (DRF4 ch. 4). */
const val H_SEC_PER_MILE = 300.0

/** At most two I sessions a week (DRF4 ch. 4). */
const val I_MAX_SESSIONS_PER_WEEK = 2

/** One session's R running: at most 8 km and 5% of the week. DRF4 ch. 4. */
const val R_SESSION_MAX_M = 8000.0
const val R_SESSION_FRACTION = 0.05

/** R recovery: at least 2 x the rep's time, or the same distance jogged. DRF4 ch. 4. */
const val R_RECOVERY_MIN_RATIO = 2.0

/** I and R in one session: each at most half its stand-alone cap. */
const val COMBINED_IR_FACTOR = 0.5

/** An E run should last at least 30 min (DRF4 ch. 4); shorter is a warning. */
const val E_RUN_MIN_SEC = 30.0 * 60

/** Bout lengths and I/R recoveries get 10% slack (engineering default). */
const val BOUT_TOLERANCE = 0.1

/** Engineering default: an R step by time of at most 30 s is a stride and counts toward no cap. */
const val STRIDE_MAX_SEC = 30.0

/** Metres of rounding slack when comparing a volume with its cap (engineering default). */
const val CAP_TOLERANCE_M = 1.0

private const val ERROR = "error"
private const val WARNING = "warning"

/** Long-run caps. Mirrors guardrail-daniels.ts#DANIELS_CAP_POLICY.longRun. */
@Serializable
data class LongRunCapPolicy(val lowVolumeKm: Double, val fractionLowVolume: Double, val fraction: Double, val maxSec: Double)

/** M caps. Mirrors guardrail-daniels.ts#DANIELS_CAP_POLICY.m. */
@Serializable
data class MCapPolicy(val maxM: Double, val fraction: Double, val fractionLowVolume: Double, val maxSec: Double)

/** T caps. Mirrors guardrail-daniels.ts#DANIELS_CAP_POLICY.t. */
@Serializable
data class TCapPolicy(val fraction: Double, val steadyFloorSec: Double, val cruiseFloorSec: Double, val maxM: Double)

/** I caps. Mirrors guardrail-daniels.ts#DANIELS_CAP_POLICY.i. */
@Serializable
data class ICapPolicy(val maxM: Double, val fraction: Double, val boutMaxSec: Double, val hSecPerMile: Double, val maxSessionsPerWeek: Int)

/** R caps. Mirrors guardrail-daniels.ts#DANIELS_CAP_POLICY.r. */
@Serializable
data class RCapPolicy(
    val maxM: Double,
    val fraction: Double,
    val boutMaxSec: Double,
    val recoveryMinRatio: Double,
    val strideMaxSec: Double
)

/** Every number of the session caps. Mirrors guardrail-daniels.ts#DANIELS_CAP_POLICY. */
@Serializable
data class DanielsCapPolicy(
    val source: String,
    val longRun: LongRunCapPolicy,
    val m: MCapPolicy,
    val t: TCapPolicy,
    val i: ICapPolicy,
    val r: RCapPolicy,
    val combinedIrFactor: Double,
    val eRunMinSec: Double,
    val boutTolerance: Double,
    val capToleranceM: Double
)

/** Mirrors guardrail-daniels.ts#DANIELS_CAP_POLICY. */
val DANIELS_CAP_POLICY = DanielsCapPolicy(
    source = "J. Daniels, Daniels' Running Formula 4th ed., ch. 4 and 16",
    longRun = LongRunCapPolicy(LONG_RUN_LOW_VOLUME_KM, LONG_RUN_FRACTION_LOW_VOLUME, LONG_RUN_FRACTION, LONG_RUN_MAX_SEC),
    m = MCapPolicy(M_SESSION_MAX_M, M_SESSION_FRACTION, M_SESSION_FRACTION_LOW_VOLUME, M_SESSION_MAX_SEC),
    t = TCapPolicy(T_SESSION_FRACTION, T_STEADY_FLOOR_SEC, T_CRUISE_FLOOR_SEC, T_SESSION_MAX_M),
    i = ICapPolicy(I_SESSION_MAX_M, I_SESSION_FRACTION, I_BOUT_LIMIT_SEC, H_SEC_PER_MILE, I_MAX_SESSIONS_PER_WEEK),
    r = RCapPolicy(R_SESSION_MAX_M, R_SESSION_FRACTION, R_BOUT_LIMIT_SEC, R_RECOVERY_MIN_RATIO, STRIDE_MAX_SEC),
    combinedIrFactor = COMBINED_IR_FACTOR,
    eRunMinSec = E_RUN_MIN_SEC,
    boutTolerance = BOUT_TOLERANCE,
    capToleranceM = CAP_TOLERANCE_M
)

/** Stable rule codes of the Daniels session caps. Mirrors guardrail-daniels.ts#CAP_RULES. */
object CapRules {
    const val LONG_CAP = "daniels.long_cap"
    const val LONG_RECOVERY = "daniels.long_recovery"
    const val LONG_TIME = "daniels.long_time"
    const val M_CAP = "daniels.m_cap"
    const val M_TIME = "daniels.m_time"
    const val T_CAP = "daniels.t_cap"
    const val I_CAP = "daniels.i_cap"
    const val I_BOUT = "daniels.i_bout"
    const val I_RECOVERY = "daniels.i_recovery"
    const val I_SESSIONS = "daniels.i_sessions"
    const val R_CAP = "daniels.r_cap"
    const val R_BOUT = "daniels.r_bout"
    const val R_RECOVERY = "daniels.r_recovery"
    const val IR_COMBINED = "daniels.ir_combined"
    const val E_MIN = "daniels.e_min"
}

/** The volume caps for one week, in metres. Mirrors guardrail-daniels.ts#DanielsVolumeCaps. */
@Serializable
data class DanielsVolumeCaps(
    val weeklyM: Double,
    val longM: Double,
    val longSec: Double,
    val mM: Double,
    val mSec: Double,
    val tM: Double,
    val iM: Double,
    val rM: Double
)

private fun isLowVolume(weeklyM: Double) = weeklyM < LONG_RUN_LOW_VOLUME_KM * 1000

/** Daniels' per-session volume caps for a week of [weeklyM] metres. Mirrors guardrail-daniels.ts#danielsVolumeCaps. */
fun danielsVolumeCaps(weeklyM: Double): DanielsVolumeCaps {
    val low = isLowVolume(weeklyM)
    return DanielsVolumeCaps(
        weeklyM = weeklyM,
        longM = weeklyM * (if (low) LONG_RUN_FRACTION_LOW_VOLUME else LONG_RUN_FRACTION),
        longSec = LONG_RUN_MAX_SEC,
        mM = min(M_SESSION_MAX_M, weeklyM * (if (low) M_SESSION_FRACTION_LOW_VOLUME else M_SESSION_FRACTION)),
        mSec = M_SESSION_MAX_SEC,
        tM = min(T_SESSION_MAX_M, weeklyM * T_SESSION_FRACTION),
        iM = min(I_SESSION_MAX_M, weeklyM * I_SESSION_FRACTION),
        rM = min(R_SESSION_MAX_M, weeklyM * R_SESSION_FRACTION)
    )
}

private val WORK_INTENSITIES = listOf(StepIntensity.M, StepIntensity.T, StepIntensity.I, StepIntensity.R)

/** One intensity's work in a session: cap volume (m), time (s) and number of bouts. Mirrors guardrail-daniels.ts#WorkVolume. */
@Serializable
data class WorkVolume(val volumeM: Double = 0.0, val durationSec: Double = 0.0, val bouts: Int = 0)

/** M/T/I/R work of a session. Mirrors the `Record<WorkIntensity, WorkVolume>` of guardrail-daniels.ts#sessionWorkVolume. */
@Serializable
data class SessionWorkVolume(
    @SerialName("M") val m: WorkVolume,
    @SerialName("T") val t: WorkVolume,
    @SerialName("I") val i: WorkVolume,
    @SerialName("R") val r: WorkVolume
) {
    operator fun get(intensity: StepIntensity): WorkVolume = when (intensity) {
        StepIntensity.M -> m
        StepIntensity.T -> t
        StepIntensity.I -> i
        StepIntensity.R -> r
        else -> WorkVolume()
    }
}

/** A stride: an R step by time of at most [STRIDE_MAX_SEC]. */
private fun isStride(step: SimpleStep) =
    step.intensity == StepIntensity.R && step.distanceM == null && (step.durationSec ?: 0.0) <= STRIDE_MAX_SEC

private fun isWorkLeaf(step: SimpleStep, i: StepIntensity? = null): Boolean {
    val ok = if (i != null) step.intensity == i else step.intensity in WORK_INTENSITIES
    return ok && step.kind != StepKind.RECOVERY && !isStride(step)
}

/** An I or R work bout (not a stride, not a recovery). */
private fun isBout(step: SimpleStep) = isWorkLeaf(step, StepIntensity.I) || isWorkLeaf(step, StepIntensity.R)

/** Metres one leaf counts toward its cap: its distance, except an I step by time (H), which counts 5 min as 1 mile. */
private fun leafVolumeM(step: SimpleStep): Double {
    if (step.intensity == StepIntensity.I && step.distanceM == null && step.durationSec != null) {
        return step.durationSec / H_SEC_PER_MILE * METERS_PER_MILE
    }
    return stepAmount(step).distanceM
}

/** M/T/I/R work of a session's steps (repeats expanded; strides and recoveries left out). Mirrors guardrail-daniels.ts#sessionWorkVolume. */
fun sessionWorkVolume(steps: List<WorkoutStep>): SessionWorkVolume {
    val out = WORK_INTENSITIES.associateWith { WorkVolume() }.toMutableMap()
    fun add(leaf: SimpleStep, times: Int) {
        if (!isWorkLeaf(leaf)) return
        val v = out.getValue(leaf.intensity)
        out[leaf.intensity] = WorkVolume(
            volumeM = v.volumeM + leafVolumeM(leaf) * times,
            durationSec = v.durationSec + stepAmount(leaf).durationSec * times,
            bouts = v.bouts + times
        )
    }
    for (step in steps) {
        when (step) {
            is RepeatStep -> step.steps.forEach { add(it, step.repeat) }
            is SimpleStep -> add(step, 1)
        }
    }
    return SessionWorkVolume(
        out.getValue(StepIntensity.M),
        out.getValue(StepIntensity.T),
        out.getValue(StepIntensity.I),
        out.getValue(StepIntensity.R)
    )
}

/** One cap finding on a session (no week or day yet). Mirrors guardrail-daniels.ts#CapFinding. */
@Serializable
data class CapFinding(val rule: String, val severity: String, val message: String)

/** The metre cap of each intensity for this session (M also by time, T raised to its floor, I/R halved when mixed). */
private fun effectiveCaps(vol: SessionWorkVolume, caps: DanielsVolumeCaps): Map<StepIntensity, Double> {
    val t = vol.t
    val floorSec = if (t.bouts > 1) T_CRUISE_FLOOR_SEC else T_STEADY_FLOOR_SEC
    val tFloorM = if (t.durationSec > 0) t.volumeM * floorSec / t.durationSec else 0.0
    val m = vol.m
    val mTimeM = if (m.durationSec > 0) m.volumeM * caps.mSec / m.durationSec else caps.mM
    val combined = if (vol.i.volumeM > 0 && vol.r.volumeM > 0) COMBINED_IR_FACTOR else 1.0
    return mapOf(
        StepIntensity.M to min(caps.mM, mTimeM),
        StepIntensity.T to min(T_SESSION_MAX_M, max(caps.tM, tFloorM)),
        StepIntensity.I to caps.iM * combined,
        StepIntensity.R to caps.rM * combined
    )
}

/**
 * The effective M/T/I/R metre caps of one session in a week of [weeklyM] metres, as [sessionCapFindings] applies them.
 * Mirrors guardrail-daniels.ts#sessionEffectiveCaps.
 */
fun sessionEffectiveCaps(steps: List<WorkoutStep>, weeklyM: Double): Map<StepIntensity, Double> =
    effectiveCaps(sessionWorkVolume(steps), danielsVolumeCaps(weeklyM))

private class BoutPair(val work: SimpleStep, val recovery: SimpleStep?)

/** Each I/R bout with the recovery right after it in the same list, if any. */
private fun boutPairs(steps: List<WorkoutStep>): List<BoutPair> {
    val out = mutableListOf<BoutPair>()
    fun scan(list: List<WorkoutStep>) {
        list.forEachIndexed { i, step ->
            when (step) {
                is RepeatStep -> scan(step.steps)

                is SimpleStep -> if (isBout(step)) {
                    val next = list.getOrNull(i + 1)
                    out += BoutPair(step, (next as? SimpleStep)?.takeIf { it.kind == StepKind.RECOVERY })
                }
            }
        }
    }
    scan(steps)
    return out
}

/** I: recovery no longer than the rep. R: at least 2 x the rep's time, or the same distance. */
private fun recoveryOk(work: SimpleStep, recovery: SimpleStep): Boolean {
    val w = stepAmount(work)
    val r = stepAmount(recovery)
    if (work.intensity == StepIntensity.I) return r.durationSec <= w.durationSec * (1 + BOUT_TOLERANCE)
    return r.durationSec * (1 + BOUT_TOLERANCE) >= R_RECOVERY_MIN_RATIO * w.durationSec ||
        (w.distanceM > 0 && r.distanceM * (1 + BOUT_TOLERANCE) >= w.distanceM)
}

private fun boutLimitSec(step: SimpleStep) = if (step.intensity == StepIntensity.I) I_BOUT_LIMIT_SEC else R_BOUT_LIMIT_SEC

/** Minutes, at most one decimal. */
private fun mins(sec: Double): String = jsString(jsRound(sec / 6) / 10)

private fun num(n: Double) = jsString(n)

/** One finding per rule: the first wins. */
private class Findings {
    val out = mutableListOf<CapFinding>()

    fun err(rule: String, message: String) {
        if (out.none { it.rule == rule }) out += CapFinding(rule, ERROR, message)
    }
}

private data class VolumeCap(val intensity: StepIntensity, val capM: Double, val rule: String, val limit: String)

private fun Findings.volumeFindings(vol: SessionWorkVolume, caps: DanielsVolumeCaps, eff: Map<StepIntensity, Double>) {
    val week = "a ${km(caps.weeklyM)} km week"
    val mPct = if (isLowVolume(caps.weeklyM)) 30 else 20
    if (vol.m.volumeM > caps.mM + CAP_TOLERANCE_M) {
        err(CapRules.M_CAP, "${km(vol.m.volumeM)} km of M is over the ${km(caps.mM)} km cap for $week (min(29 km, $mPct% of the week)).")
    }
    if (vol.m.durationSec > M_SESSION_MAX_SEC) {
        err(CapRules.M_TIME, "${mins(vol.m.durationSec)} min of M is over the ${mins(M_SESSION_MAX_SEC)} min cap.")
    }
    val effT = eff.getValue(StepIntensity.T)
    if (vol.t.volumeM > effT + CAP_TOLERANCE_M) {
        val floor = if (vol.t.bouts > 1) "30 min as cruise intervals" else "20 min steady"
        err(
            CapRules.T_CAP,
            "${km(vol.t.volumeM)} km of T is over the ${km(effT)} km cap for $week (10% of the week or $floor, never over 24 km)."
        )
    }
    val volumeCaps = listOf(
        VolumeCap(StepIntensity.I, caps.iM, CapRules.I_CAP, "min(10 km, 8% of the week)"),
        VolumeCap(StepIntensity.R, caps.rM, CapRules.R_CAP, "min(8 km, 5% of the week)")
    )
    for ((i, cap, rule, limit) in volumeCaps) {
        val v = vol[i].volumeM
        val effI = eff.getValue(i)
        if (v > cap + CAP_TOLERANCE_M) {
            err(rule, "${km(v)} km of ${i.name} is over the ${km(cap)} km cap for $week ($limit).")
        } else if (v > effI + CAP_TOLERANCE_M) {
            err(
                CapRules.IR_COMBINED,
                "${km(v)} km of ${i.name} is over ${km(effI)} km, half its cap, because the session mixes I and R."
            )
        }
    }
}

private fun Findings.boutFindings(steps: List<WorkoutStep>) {
    for (pair in boutPairs(steps)) {
        val work = pair.work
        val w = stepAmount(work)
        val limit = boutLimitSec(work)
        val isI = work.intensity == StepIntensity.I
        if (w.durationSec > limit * (1 + BOUT_TOLERANCE)) {
            err(
                if (isI) CapRules.I_BOUT else CapRules.R_BOUT,
                "A ${num(w.durationSec)} s ${work.intensity.name} rep is over the ${num(limit)} s bout limit."
            )
        }
        val recovery = pair.recovery
        if (recovery != null && !recoveryOk(work, recovery)) {
            val r = stepAmount(recovery)
            if (isI) {
                err(CapRules.I_RECOVERY, "A ${num(r.durationSec)} s recovery after a ${num(w.durationSec)} s I rep is longer than the rep.")
            } else {
                err(
                    CapRules.R_RECOVERY,
                    "A ${num(r.durationSec)} s recovery after a ${num(w.durationSec)} s R rep is under ${num(R_RECOVERY_MIN_RATIO)} x " +
                        "the rep and shorter than its distance."
                )
            }
        }
    }
}

/**
 * Daniels' cap findings for one structured session in a week of [weeklyM] metres: M/T/I/R volume, I/R bout length and
 * recovery (errors) and the 30 min E-run minimum (warning). One finding per rule; a session without steps has none.
 * Mirrors guardrail-daniels.ts#sessionCapFindings.
 */
fun sessionCapFindings(session: WorkoutSuggestion, weeklyM: Double): List<CapFinding> {
    val steps = session.steps
    if (steps.isNullOrEmpty() || !isRun(session)) return emptyList()
    val caps = danielsVolumeCaps(weeklyM)
    val vol = sessionWorkVolume(steps)
    val f = Findings()
    f.volumeFindings(vol, caps, effectiveCaps(vol, caps))
    f.boutFindings(steps)
    val totalSec = sessionTotals(steps).durationSec
    if ((session.type == WorkoutType.EASY || session.type == WorkoutType.RECOVERY) && totalSec < E_RUN_MIN_SEC) {
        f.out += CapFinding(
            CapRules.E_MIN,
            WARNING,
            "An E run of ${mins(totalSec)} min is under ${mins(E_RUN_MIN_SEC)} min; run at least 30 min or take the day off."
        )
    }
    return f.out
}

// --- Trimming (repairs) ---

private fun withDurationOnly(step: SimpleStep, durationSec: Double) =
    step.copy(distanceM = null, durationSec = max(1.0, jsRound(durationSec)))

/** Shortens an I/R bout to its limit: a time rep to the limit, a distance rep to the whole 100 m that fit. */
private fun shortenBout(step: SimpleStep): SimpleStep {
    val limit = boutLimitSec(step)
    if (step.distanceM == null) return step.copy(durationSec = limit)
    val a = stepAmount(step)
    if (a.durationSec <= 0) return step
    val fitM = limit * a.distanceM / a.durationSec
    return step.copy(distanceM = max(100.0, floor(fitM / 100) * 100))
}

/** Fixes I/R bout lengths, then their recoveries, in one list (a repeat's steps or the top level). */
private fun fixBoutList(list: List<WorkoutStep>, fixed: MutableSet<String>): List<WorkoutStep> {
    val out: MutableList<WorkoutStep> = list.map { s ->
        if (s is RepeatStep) s.copy(steps = fixBoutList(s.steps, fixed).map { it as SimpleStep }) else s
    }.toMutableList()
    for (i in out.indices) {
        val step = (out[i] as? SimpleStep)?.takeIf(::isBout) ?: continue
        val isI = step.intensity == StepIntensity.I
        var work = step
        if (stepAmount(step).durationSec > boutLimitSec(step) * (1 + BOUT_TOLERANCE)) {
            work = shortenBout(step)
            out[i] = work
            fixed += if (isI) CapRules.I_BOUT else CapRules.R_BOUT
        }
        val next = out.getOrNull(i + 1) as? SimpleStep
        if (next != null && next.kind == StepKind.RECOVERY && !recoveryOk(work, next)) {
            val workSec = stepAmount(work).durationSec
            out[i + 1] = withDurationOnly(next, if (isI) workSec else R_RECOVERY_MIN_RATIO * workSec)
            fixed += if (isI) CapRules.I_RECOVERY else CapRules.R_RECOVERY
        }
    }
    return out
}

private fun intensityVolume(steps: List<WorkoutStep>, i: StepIntensity) = sessionWorkVolume(steps)[i].volumeM

private fun scaleLeaf(step: SimpleStep, f: Double): SimpleStep = if (step.distanceM != null) {
    step.copy(distanceM = max(1.0, floor(step.distanceM * f)))
} else {
    step.copy(durationSec = max(1.0, floor((step.durationSec ?: 0.0) * f)))
}

/** Scales every [i] work leaf by [f], and the recovery right after each (rep length, never pace). */
private fun scaleList(list: List<SimpleStep>, i: StepIntensity, f: Double): List<SimpleStep> = list.mapIndexed { idx, s ->
    val prev = list.getOrNull(idx - 1)
    when {
        isWorkLeaf(s, i) -> scaleLeaf(s, f)
        s.kind == StepKind.RECOVERY && prev != null && isWorkLeaf(prev, i) -> scaleLeaf(s, f)
        else -> s
    }
}

private fun scaleIntensity(steps: List<WorkoutStep>, i: StepIntensity, f: Double): List<WorkoutStep> {
    // Runs of top-level leaves are scaled as one list so a recovery follows its rep.
    val out = mutableListOf<WorkoutStep>()
    var run = mutableListOf<SimpleStep>()
    fun flush() {
        out += scaleList(run, i, f)
        run = mutableListOf()
    }
    for (s in steps) {
        when (s) {
            is RepeatStep -> {
                flush()
                out += s.copy(steps = scaleList(s.steps, i, f))
            }

            is SimpleStep -> run += s
        }
    }
    flush()
    return out
}

private const val TRIM_REPEAT_ITERS = 500
private const val TRIM_SCALE_ITERS = 20

/** Trims intensity [i] to [capM]: fewer reps first (the last block first), then shorter reps. */
private fun trimIntensity(steps: List<WorkoutStep>, i: StepIntensity, capM: Double): List<WorkoutStep> {
    var cur = steps
    var iter = 0
    while (iter++ < TRIM_REPEAT_ITERS && intensityVolume(cur, i) > capM + CAP_TOLERANCE_M) {
        val idx = cur.indexOfLast { s -> s is RepeatStep && s.repeat > 1 && s.steps.any { isWorkLeaf(it, i) } }
        if (idx < 0) break
        cur = cur.mapIndexed { k, s -> if (k == idx && s is RepeatStep) s.copy(repeat = s.repeat - 1) else s }
    }
    repeat(TRIM_SCALE_ITERS) {
        val v = intensityVolume(cur, i)
        if (v <= capM + CAP_TOLERANCE_M) return cur
        cur = scaleIntensity(cur, i, max(0.0, capM / v))
    }
    return cur
}

/** A trimmed session plus the rules it fixed (sorted). Mirrors the return type of guardrail-daniels.ts#trimSessionToCaps. */
@Serializable
data class TrimResult(val session: WorkoutSuggestion, val fixed: List<String>)

private const val TRIM_PASSES = 10

/**
 * Trims a structured session to Daniels' caps in a week of [weeklyM] metres (this session included): bout lengths and
 * recoveries first, then each intensity's volume, by fewer reps and then shorter reps; paces never change. The week
 * shrinks with the session, so the caps are re-derived until it fits. Returns the session unchanged and no rules when
 * nothing is over a cap; a trimmed one is described in [units]. Mirrors guardrail-daniels.ts#trimSessionToCaps.
 */
fun trimSessionToCaps(session: WorkoutSuggestion, weeklyM: Double, units: Units = Units.METRIC): TrimResult {
    val original = session.steps
    if (original.isNullOrEmpty() || !isRun(session)) return TrimResult(session, emptyList())
    val otherM = max(0.0, weeklyM - sessionDistanceM(session))
    val fixed = linkedSetOf<String>()
    var steps: List<WorkoutStep> = original
    var pass = 0
    while (pass++ < TRIM_PASSES) {
        val weekly = otherM + sessionTotals(steps).distanceM
        val findings = sessionCapFindings(session.copy(steps = steps), weekly).filter { it.severity == ERROR }
        if (findings.isEmpty()) break
        findings.forEach { fixed += it.rule }
        steps = fixBoutList(steps, fixed)
        val vol = sessionWorkVolume(steps)
        val eff = effectiveCaps(vol, danielsVolumeCaps(weekly))
        for (i in WORK_INTENSITIES) {
            val cap = eff.getValue(i)
            if (vol[i].volumeM > cap + CAP_TOLERANCE_M) steps = trimIntensity(steps, i, cap)
        }
    }
    if (fixed.isEmpty()) return TrimResult(session, emptyList())
    return TrimResult(
        withSteps(session, steps).copy(
            description = describeSteps(steps, units),
            rationale = "${session.rationale} Trimmed to Daniels' per-session caps (DRF4 ch. 4)."
        ),
        fixed.sorted()
    )
}

// --- Plan level ---

internal fun sessionDurationSec(s: WorkoutSuggestion): Double = s.targetDurationSec ?: s.steps?.let { sessionTotals(it).durationSec } ?: 0.0

private fun hasIWork(s: WorkoutSuggestion): Boolean {
    val steps = s.steps ?: return false
    return isRun(s) && sessionWorkVolume(steps).i.volumeM > 0
}

private fun longPct(weeklyM: Double) = if (isLowVolume(weeklyM)) 30 else 25

private fun capViolation(rule: String, severity: String, weekNumber: Int, message: String) =
    GuardrailViolation(rule = rule, message = message, severity = severity, weekNumber = weekNumber)

/** The limits of one week's long run; [over] is what [maxM] comes from. Mirrors guardrail-daniels.ts#LongRunLimits. */
data class LongRunLimits(val maxM: Double, val maxSec: Double, val over: String)

/**
 * A long run's limits in a week of [weeklyM] metres: Daniels' share and 150 min, or with [extra] (a week marked for a
 * longer marathon long run, #1219) 40% of the week, 32 km and 180 min. Mirrors guardrail-daniels.ts#longRunLimits.
 */
fun longRunLimits(weeklyM: Double, extra: Boolean = false): LongRunLimits {
    if (!extra) {
        return LongRunLimits(danielsVolumeCaps(weeklyM).longM, LONG_RUN_MAX_SEC, "${longPct(weeklyM)}% of the ${km(weeklyM)} km week")
    }
    val share = weeklyM * EXTRA_LONG_RUN_FRACTION
    val over = if (EXTRA_LONG_RUN_MAX_M < share) "the limit for any week" else "$EXTRA_LONG_RUN_PCT% of the ${km(weeklyM)} km week"
    return LongRunLimits(min(EXTRA_LONG_RUN_MAX_M, share), EXTRA_LONG_RUN_MAX_SEC, over)
}

/** Races longer than this get the marathon programme (guardrail-daniels.ts#MARATHON_PLAN_FROM_M). */
private const val MARATHON_PLAN_FROM_M = 30_000.0

/**
 * Whether the week's long run has the longer limits (#1219): the builder marked it, in a Daniels plan for a marathon. A
 * mark in any other plan counts for nothing. Mirrors guardrail-daniels.ts#isExtraLongRunWeek.
 */
fun isExtraLongRunWeek(plan: TrainingPlan, week: PlanWeek): Boolean = week.extraLongRun == true &&
    plan.methodology == PlanMethodology.DANIELS && plan.kind != PlanKind.BUILD && resolveRaceDistanceM(plan.goal) > MARATHON_PLAN_FROM_M

/**
 * Whether the longer limits hold for a long run on [day] of [week]: the week is marked ([isExtraLongRunWeek]) and the race is
 * at least [EXTRA_LONG_RUN_MIN_DAYS_OUT] days later (#1219). Mirrors guardrail-daniels.ts#isExtraLongRunDay.
 */
fun isExtraLongRunDay(plan: TrainingPlan, week: PlanWeek, day: PlanDay): Boolean {
    val race = (plan.goal.date ?: plan.endDate)?.let(DateKeys::toDateKey)
    return isExtraLongRunWeek(plan, week) &&
        (race == null || DateKeys.daysBetween(planDayDate(plan, week, day), race) >= EXTRA_LONG_RUN_MIN_DAYS_OUT)
}

private fun longRunFindings(s: WorkoutSuggestion, limits: LongRunLimits, at: String): List<Pair<String, String>> = buildList {
    val d = sessionDistanceM(s)
    if (d > limits.maxM + CAP_TOLERANCE_M) {
        val message = "$at: a ${km(d)} km long run is over ${limits.over} (${km(limits.maxM)} km)."
        add(CapRules.LONG_CAP to message)
    }
    val sec = sessionDurationSec(s)
    if (sec > limits.maxSec) {
        add(CapRules.LONG_TIME to "$at: a ${mins(sec)} min long run is over the ${mins(limits.maxSec)} min ceiling.")
    }
}

/** The finding when [week] is not easier than [before] with its longer long run. */
private fun recoveryFinding(plan: TrainingPlan, before: PlanWeek, week: PlanWeek): GuardrailViolation? {
    val maxM = overRecoveryWeek(plan, before, week) ?: return null
    val message = "Week ${week.weekNumber} has ${km(weekVolumeM(week))} km. After the longer long run in week ${before.weekNumber} " +
        "it can have at most ${km(maxM)} km."
    return capViolation(CapRules.LONG_RECOVERY, ERROR, week.weekNumber, message)
}

/**
 * Daniels' per-session caps over a plan: each structured session's [sessionCapFindings] against its week's distance,
 * at most 2 sessions with I work a week and, for Daniels plans, the long-run cap (30% of the week under 64 km, else
 * 25%; never over 150 min; see [longRunLimits] for a week marked for a longer one). Mirrors guardrail-daniels.ts#validateDanielsCaps.
 */
fun validateDanielsCaps(plan: TrainingPlan): List<GuardrailViolation> {
    val daniels = plan.methodology == PlanMethodology.DANIELS
    val out = mutableListOf<GuardrailViolation>()
    var before: PlanWeek? = null
    for (week in sortedWeeks(plan)) {
        val weeklyM = weekVolumeM(week)
        val n = week.weekNumber
        before?.let { out += listOfNotNull(recoveryFinding(plan, it, week)) }
        before = week
        var iSessions = 0
        val runs = week.days.flatMap { d -> d.sessions.filter(::isRun).map { d to it } }
        for ((day, s) in runs) {
            val at = "Week $n day ${day.day}"
            sessionCapFindings(s, weeklyM).forEach { out += capViolation(it.rule, it.severity, n, "$at: ${it.message}") }
            if (hasIWork(s)) iSessions++
            if (daniels && s.type == WorkoutType.LONG) {
                longRunFindings(s, longRunLimits(weeklyM, isExtraLongRunDay(plan, week, day)), at).forEach { (rule, message) ->
                    out +=
                        capViolation(rule, ERROR, n, message)
                }
            }
        }
        if (iSessions > I_MAX_SESSIONS_PER_WEEK) {
            val message = "Week $n has $iSessions sessions with I work; at most $I_MAX_SESSIONS_PER_WEEK."
            out += capViolation(CapRules.I_SESSIONS, ERROR, n, message)
        }
    }
    return out
}

/** Resizes a session to about [targetM] metres at its own re-derived pace (drops steps). */
internal fun resizeToDistance(s: WorkoutSuggestion, targetM: Double): WorkoutSuggestion {
    val speed = rescaledSpeed(s)
    if (speed <= 0) return s.copy(steps = null, targetDistanceM = jsRound(targetM))
    return rescaleSession(s, targetM / speed / 60)
}

/** Repairs cap the long run this many metres under its limit (engineering default). */
private const val LONG_CAP_MARGIN_M = 5.0

/** Engineering default: an easy or recovery run takes on at most 25% more distance from a capped long run. */
private const val LONG_EXCESS_MAX_GROWTH = 0.25

/** Bound the long-run cap loop; each round shrinks the overshoot by the cap fraction. */
private const val LONG_CAP_ITERS = 12
private const val TRIM_WEEK_PASSES = 5
private const val EXCESS_ROUNDS = 3

/** The fixes of one repair, with the repaired weeks updated in place. */
private class CapRepair(val weeks: MutableList<PlanWeek>, val units: Units, private val free: FreeDays) {
    val fixed = mutableListOf<GuardrailViolation>()

    fun fix(rule: String, weekNumber: Int, message: String) {
        fixed += capViolation(rule, ERROR, weekNumber, "Repaired: $message")
    }

    /** Whether the day of [slot] may change: a day that is over stays as it is (#1306). */
    fun open(slot: Slot): Boolean = free(slot.week, slot.day)

    /** The runs of a week but its race, which is never trimmed. */
    fun slotsOf(wi: Int): List<Slot> = timeline(listOf(weeks[wi]), wiOffset = wi).filter { it.session.type != WorkoutType.RACE }
}

/** (1) Too many I sessions: the later ones become easy runs. */
private fun CapRepair.tooManyI(wi: Int) {
    var iCount = 0
    for (slot in slotsOf(wi)) {
        if (!hasIWork(slot.session) || ++iCount <= I_MAX_SESSIONS_PER_WEEK || !open(slot)) continue
        val easy = downgradeSessionToEasy(
            slot.session,
            "Downgraded to easy: at most $I_MAX_SESSIONS_PER_WEEK I sessions a week (DRF4 ch. 4)."
        )
        replaceSession(weeks, slot, easy)
        fix(CapRules.I_SESSIONS, weeks[wi].weekNumber, "converted ${where(slot)} to an easy run.")
    }
}

/** (2) Trims structured sessions; the week shrinks with them, so it repeats. */
private fun CapRepair.trimSessions(wi: Int) {
    repeat(TRIM_WEEK_PASSES) {
        var changed = false
        for (slot in slotsOf(wi).filter(::open)) {
            val t = trimSessionToCaps(slot.session, weekVolumeM(weeks[wi]), units)
            if (t.fixed.isEmpty()) continue
            replaceSession(weeks, slot, t.session)
            changed = true
            for (rule in t.fixed) fix(rule, weeks[wi].weekNumber, "trimmed the ${where(slot)} session to Daniels' caps.")
        }
        if (!changed) return
    }
}

private fun slotKey(s: Slot) = "${s.di}:${s.si}"

/** (3) Long-run cap (Daniels plans), the excess moved to easy runs; repeats while capping shrinks the week. */
private fun CapRepair.capLongRuns(wi: Int, extraOn: (PlanDay) -> Boolean) {
    val n = weeks[wi].weekNumber
    val original = slotsOf(wi)
        .filter { (it.session.type == WorkoutType.EASY || it.session.type == WorkoutType.RECOVERY) && open(it) }
        .associate { slotKey(it) to sessionDistanceM(it.session) }
    val reported = mutableSetOf<String>()
    fun fixOnce(rule: String, slot: Slot, message: String) {
        if (reported.add("$rule@${slotKey(slot)}")) fix(rule, n, message)
    }
    repeat(LONG_CAP_ITERS) {
        var changed = false
        for (slot in slotsOf(wi).filter { it.session.type == WorkoutType.LONG && open(it) }) {
            val weeklyM = weekVolumeM(weeks[wi])
            val before = sessionDistanceM(slot.session)
            val extra = extraOn(slot.day)
            // A few metres under the cap, so the easy runs' rounding cannot tip it over.
            val limits = longRunLimits(weeklyM, extra)
            val limit = limits.maxM - LONG_CAP_MARGIN_M
            val share = if (extra) limits.over else "${longPct(weeklyM)}% of the week"
            val whose = if (extra) "the" else "Daniels'"
            var session = slot.session
            var touched = false
            if (sessionDurationSec(session) > limits.maxSec) {
                session = rescaleSession(session, limits.maxSec / 60).copy(
                    rationale = "${session.rationale} Capped at ${mins(limits.maxSec)} min, $whose long-run ceiling."
                )
                touched = true
                fixOnce(CapRules.LONG_TIME, slot, "capped the ${where(slot)} long run at ${mins(limits.maxSec)} min.")
            }
            // Only a run over its cap is touched; it is reported even when the 150 min cap already brought it within its share.
            if (before > limit + LONG_CAP_MARGIN_M + CAP_TOLERANCE_M) {
                if (sessionDistanceM(session) > limit + CAP_TOLERANCE_M) {
                    session = capSessionDistance(
                        session,
                        limit,
                        "to stay within $share ($whose long-run cap)"
                    )
                    touched = true
                }
                fixOnce(CapRules.LONG_CAP, slot, "capped the ${where(slot)} long run to $share.")
            }
            if (!touched) continue
            changed = true
            replaceSession(weeks, slot, session)
            spreadExcess(wi, original, before - sessionDistanceM(session))
        }
        if (!changed) return
    }
}

/**
 * Spreads [excessM] over the week's easy and recovery runs, each growing at most 25% over its [original] distance, and
 * never past the time limit of a long run (#1319).
 */
private fun CapRepair.spreadExcess(wi: Int, original: Map<String, Double>, excessM: Double) {
    fun roomOf(s: Slot): Double {
        val d = sessionDistanceM(s.session)
        val grown = (original[slotKey(s)] ?: d) * (1 + LONG_EXCESS_MAX_GROWTH)
        val inTime = d * LONG_RUN_MAX_SEC / max(1.0, sessionDurationSec(s.session))
        return min(grown, inTime - LONG_CAP_MARGIN_M) - d
    }
    var left = excessM
    var round = 0
    while (round++ < EXCESS_ROUNDS && left > CAP_TOLERANCE_M) {
        val takers = slotsOf(wi).filter { slotKey(it) in original && roomOf(it) > CAP_TOLERANCE_M }
        if (takers.isEmpty()) return
        val share = left / takers.size
        for (e in takers) {
            val d = sessionDistanceM(e.session)
            val add = min(share, roomOf(e))
            val note = "from the capped long run"
            val rationale = if (e.session.rationale.contains(note)) {
                e.session.rationale
            } else {
                "${e.session.rationale} Took on extra distance $note."
            }
            replaceSession(weeks, e, resizeToDistance(e.session, d + add).copy(rationale = rationale))
            left -= add
        }
    }
}

/**
 * Repairs Daniels' cap errors week by week: (1) the 3rd and later I sessions become easy runs; (2) structured sessions
 * are trimmed to their caps; (3) for Daniels plans the long run is capped at 150 min and its share of the week, the
 * excess spread over the week's easy and recovery runs (each to 150 min at most). Returns the input plan when nothing is
 * over a cap; week totals
 * are not recomputed. [free]: the days that may change. Mirrors
 * guardrail-daniels.ts#repairDanielsCaps.
 */
fun repairDanielsCaps(plan: TrainingPlan, free: FreeDays = ALL_DAYS): RepairResult {
    if (validateDanielsCaps(plan).none { it.severity == ERROR }) return RepairResult(plan, emptyList())
    val daniels = plan.methodology == PlanMethodology.DANIELS
    val repair = CapRepair(sortedWeeks(plan).toMutableList(), planDisplayUnits(plan), free)
    for (wi in repair.weeks.indices) {
        repair.tooManyI(wi)
        repair.trimSessions(wi)
        if (daniels) repair.capLongRuns(wi) { isExtraLongRunDay(plan, repair.weeks[wi], it) }
    }
    val eased = easeWeeksAfterLongRuns(plan.copy(weeks = repair.weeks), free)
    return RepairResult(eased.plan, repair.fixed + eased.fixed)
}
