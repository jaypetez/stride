@file:Suppress("TooManyFunctions") // one function per rule, as in disruptions.ts

package org.stride.core.science.plan

import kotlin.math.max
import kotlin.math.min
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient
import org.stride.core.science.coach.INJURY_REST_REASON
import org.stride.core.science.coach.IllnessKind
import org.stride.core.science.coach.RedFlagInput
import org.stride.core.science.coach.carryPaceAnchors
import org.stride.core.science.coach.classifyIllness
import org.stride.core.science.coach.describesInjury
import org.stride.core.science.coach.detectRedFlags
import org.stride.core.science.coach.makeSession
import org.stride.core.science.coach.resolveRaceDistanceM
import org.stride.core.science.coach.thresholdFromSession
import org.stride.core.science.model.AthleteProfile
import org.stride.core.science.model.ExperienceLevel
import org.stride.core.science.model.GuardrailViolation
import org.stride.core.science.model.PlanDay
import org.stride.core.science.model.PlanHold
import org.stride.core.science.model.PlanHoldKind
import org.stride.core.science.model.PlanKind
import org.stride.core.science.model.PlanPhase
import org.stride.core.science.model.PlanProgress
import org.stride.core.science.model.PlanProgressEntry
import org.stride.core.science.model.PlanSessionStatus
import org.stride.core.science.model.PlanValidation
import org.stride.core.science.model.PlanWeek
import org.stride.core.science.model.ReadinessLevel
import org.stride.core.science.model.RedFlagSeverity
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.model.WorkoutSuggestion
import org.stride.core.science.model.WorkoutType
import org.stride.core.science.util.DateKeys
import org.stride.core.science.util.jsRound
import org.stride.core.science.util.jsRoundLong
import org.stride.core.science.util.jsString
import org.stride.core.science.util.toFixed
import org.stride.core.science.util.toFixedString
import org.stride.core.science.util.truthy
import org.stride.core.science.vdot.ReturnToRunPlan
import org.stride.core.science.vdot.TrainingDay
import org.stride.core.science.vdot.VdotAdjustmentKind
import org.stride.core.science.vdot.VdotResolution
import org.stride.core.science.vdot.VdotResolverAdjustment
import org.stride.core.science.vdot.VdotSource
import org.stride.core.science.vdot.detrainingFactor
import org.stride.core.science.vdot.predictRaceTimeSec
import org.stride.core.science.vdot.returnToRunPlan

/*
 * Missed days, illness, breaks and low readiness (PLAN-033): defer or reduce the plan, never add load. Mirrors
 * packages/core/src/coach/disruptions.ts (ported in PLAN-061); every reason string is contract text.
 *
 * - detectGap finds the break the athlete is returning from, and its band.
 * - adaptForGap carries on (1-2 days), resumes at 80% (3-6 days), or re-plans through replan with the DRF4 Table 9.1
 *   VDOT factor and the Table 9.2 return loads (7+ days).
 * - adaptForIllness applies the "neck check" after the safety layer: a cardiac red flag halts with no plan.
 * - applyReadinessToPlan swaps a quality session for easy running on a low-readiness day and defers it 1-2 days when
 *   spacing allows; never in the taper, never an upgrade.
 *
 * Days before asOf, and days with a session the athlete ran, are history and never change. No week holds more
 * distance, load (TSS) or quality sessions than the plan it replaces planned for it (effectiveWeekLoads). Pure.
 */

/** Engineering default (Feely et al. 2023; DRF4 ch. 9): up to this many days off is "carry on". */
const val GAP_CARRY_ON_MAX_DAYS = 2

/** Engineering default (Feely et al. 2023): up to this many days, resume at [GAP_RESUME_FRACTION]. */
const val GAP_RESUME_MAX_DAYS = 6

/** Engineering default (Feely et al. 2023): the short return band's last day. */
const val GAP_SHORT_RETURN_MAX_DAYS = 13

/** Engineering default (Feely et al. 2023; DRF4 Table 9.2): the long return band's last day. */
const val GAP_LONG_RETURN_MAX_DAYS = 27

/** Engineering default (Feely et al. 2023): after 3-6 days off, the return week runs at about 80%. */
const val GAP_RESUME_FRACTION = 0.8

/** Engineering default (Feely et al. 2023): after 3-6 days off, the first days back are E only. */
const val GAP_RESUME_EASY_DAYS = 2

/** Engineering default (Feely et al. 2023): widen the race prediction by this many percent after 7+ days off. */
const val GAP_PREDICTION_WIDEN_PCT = 4

/** Engineering default: after 28+ days off, recommend moving a race fewer than this many weeks away. */
const val GAP_MOVE_RACE_WEEKS = 8

/** DRF4 ch. 9, Table 9.2: breaks are looked for this far back. */
const val GAP_LOOKBACK_DAYS = 56

/** Engineering default (DRF4 ch. 10): a rescheduled Q keeps this many days from any other Q. */
const val Q_SPACING_DAYS = 2

/** Engineering default: a session cut below this many minutes becomes rest. */
const val DISRUPTION_MIN_SESSION_MIN = 10.0

/** Engineering default: targeted fix passes over an adapted plan. */
const val DISRUPTION_FIT_PASSES = 24

/** Engineering default: a loading week made at least this much lighter (TSS) becomes a recovery week. */
const val DISRUPTION_RECOVERY_WEEK_CUT = 0.1

/** Engineering default: validate-and-repair passes over an adapted plan. */
const val DISRUPTION_REPAIR_PASSES = 4

/** Clinical rule of thumb: a head cold runs E only, at most this many minutes. */
const val ILLNESS_ABOVE_NECK_MAX_MIN = 45.0

/** Clinical rule of thumb: a head cold keeps E only until symptom-free this many days (24 h). */
const val ILLNESS_ABOVE_NECK_CLEAR_DAYS = 1

/** Clinical rule of thumb: no running until symptom-free this many days. */
const val ILLNESS_SYSTEMIC_CLEAR_DAYS = 2

/** Engineering default (cautious, not a clinical rule): each run on the easy days after a systemic illness, at most. */
const val ILLNESS_SYSTEMIC_EASY_MAX_MIN = 45.0

/** Clinical rule of thumb: at least this many easy days after a systemic illness before any quality. */
const val ILLNESS_MIN_EASY_DAYS = 2

/** Engineering default: without a symptom-free date, the illness rules cover this many days from today. */
const val ILLNESS_RECHECK_DAYS = 2

/** Engineering default (Vesterinen et al. 2016): one session is deferred at most this many times. */
const val READINESS_MAX_DEFERRALS = 2

/** Engineering default (Vesterinen et al. 2016): a deferred session moves at most this many days forward. */
const val READINESS_DEFER_MAX_DAYS = 2

/** Engineering default: this many low days in [READINESS_WINDOW_DAYS] turn the week into a deload. */
const val READINESS_OUT_OF_BAND_DAYS = 5

/** Engineering default: the window [READINESS_OUT_OF_BAND_DAYS] counts over. */
const val READINESS_WINDOW_DAYS = 7

/** Engineering default: a readiness deload keeps this share of each remaining session. */
const val READINESS_DELOAD_FACTOR = 0.7

/** Engineering default: a low-readiness swap is E of at most this many minutes. */
const val READINESS_EASY_MAX_MIN = 40.0

/** The "neck check" label every illness reason carries. Mirrors disruptions.ts#NECK_CHECK_NOTE. */
const val NECK_CHECK_NOTE =
    "A clinical rule of thumb (the \"neck check\"), not medical advice; see a clinician if symptoms are severe or do not improve."

private const val PERCENT = 100
private const val DAYS_PER_WEEK = 7
private const val SECONDS_PER_MINUTE = 60.0
private const val METERS_PER_KM = 1000.0
private const val SECONDS_PER_HOUR = 3600
private const val BOUNDED_SESSION_ITERS = 6
private const val BOUNDED_SESSION_STEP_MIN = 0.05
private const val CAP_PASSES = 3
private const val CAP_SCALE_MARGIN = 0.995
private const val CAP_EPS = 1e-9
private const val PRE_BREAK_DAYS = 28
private const val PRE_BREAK_WEEKS_M = 4000.0

/** Tolerance for rounding in the load comparison (km, TSS). */
private const val LOAD_EPS = 0.01

/** Margin under a share cap a fitted session aims for, so rounding cannot tip it back over. */
private const val FIT_MARGIN = 0.98

private const val RULE_LONG = "long_run_cap"
private const val RULE_RAMP = "ramp"
private const val RULE_REST = "rest_minimum"
private const val ERROR = "error"
private const val WARNING = "warning"

private val RAN = setOf(PlanSessionStatus.COMPLETED, PlanSessionStatus.PARTIAL)
private val MISSED = setOf(PlanSessionStatus.MISSED, PlanSessionStatus.SKIPPED)
private val RUN_SPORTS = setOf("run", "trail_run", "treadmill_run")
private val SESSION_FINDING = Regex("""^Week \d+ day (\d)\b""")

// ---------------------------------------------------------------------------------------------------------------
// Types
// ---------------------------------------------------------------------------------------------------------------

/** What changed on one day. Mirrors disruptions.ts#DisruptionChange. */
@Serializable
data class DisruptionChange(val date: String, val before: String, val after: String, val reason: String)

/** The result every disruption function returns. Mirrors disruptions.ts#DisruptionResult. */
data class DisruptionResult(
    /** The adapted plan; null only when the safety layer halted. */
    val plan: TrainingPlan?,
    /** Why, in plain sentences, most important first. */
    val reasons: List<String>,
    /** Per-day changes from asOf on. */
    val changes: List<DisruptionChange>,
    /** True when the plan differs from the one given. */
    val changed: Boolean,
    /** True when a safety STOP halted coaching. */
    val halted: Boolean,
    /** Safety messages (the STOP referral when halted). */
    val flags: List<String>,
    /** The adapted plan's guardrail result (null when halted or unchanged). */
    val validation: PlanValidation?
)

/** A break's band. Mirrors disruptions.ts#GapBand. */
@Serializable
enum class GapBand {
    @SerialName("none")
    NONE,

    @SerialName("carry_on")
    CARRY_ON,

    @SerialName("resume")
    RESUME,

    @SerialName("return_short")
    RETURN_SHORT,

    @SerialName("return_long")
    RETURN_LONG,

    @SerialName("regenerate")
    REGENERATE
}

/** The break the athlete is returning from. Mirrors disruptions.ts#TrainingGap. */
@Serializable
data class TrainingGap(
    /** Whole days with no training, or no running ([detectRunningGap]); 0 = none. */
    val days: Int,
    val band: GapBand,
    val firstDay: String?,
    val lastDay: String?,
    /** The break runs up to yesterday and there is no training today. */
    val ongoing: Boolean,
    /** Keys of the planned sessions missed (or skipped) in the break. */
    val missedKeys: List<String>
)

/** One week's load (the race excluded). Mirrors disruptions.ts#WeekLoad. */
@Serializable
data class WeekLoad(val weekNumber: Int, val km: Double, val tss: Double, val quality: Int)

/** Common options. Mirrors disruptions.ts#DisruptionOptions. */
data class DisruptionOptions(
    /** The reference instant (ISO or YYYY-MM-DD): days before its date are history. */
    val asOf: String,
    /** Every real run (the single-run spike baseline). */
    val runs: List<PlanHistoryRun> = emptyList(),
    val experienceLevel: ExperienceLevel? = null
)

/** The resolved current VDOT as [adaptForGap] reads it: vdot, source and the resolver's adjustments. */
data class GapCurrentVdot(
    val vdot: Double?,
    val source: VdotSource?,
    val adjustments: List<VdotResolverAdjustment> = emptyList()
)

/** What [adaptForGap] needs beyond the plan. Mirrors disruptions.ts#GapOptions. */
data class GapOptions(
    val base: DisruptionOptions,
    val profile: AthleteProfile,
    /** When its adjustments already hold an applied detraining factor for a break this long, it is not applied twice. */
    val currentVdot: GapCurrentVdot? = null,
    val trainingVdot: Double? = null,
    val athleteContext: AthleteGuardrailContext? = null,
    /** Leg-based aerobic cross-training during the break (DRF4 Table 9.1 FVDOT-2). */
    val crossTraining: Boolean = false,
    /** The weekly km before the break; default: the mean of the 4 weeks before it. */
    val preBreakWeeklyKm: Double? = null,
    /**
     * Days an illness rests or eases ([illnessHeld]): a missed session never moves onto them, and a re-plan gives none of
     * them more than the plan had.
     */
    val held: List<HeldDays> = emptyList(),
    /** As [ReplanOptions.easedUntil] (#1219). */
    val easedUntil: String? = null
)

/**
 * The DRF4 Table 9.1 VDOT factor of a 7+ day break: [factor] is for the whole break, from the VDOT before it. Part of it may
 * already be taken off [before], the current VDOT, and only the rest is applied to give [after]. Mirrors the `vdot` field of
 * disruptions.ts#GapAdaptation.
 */
@Serializable
data class GapVdot(val factor: Double, val before: Double?, val after: Double?, val alreadyApplied: Boolean)

/** 28+ days off: whether to move the race. */
@Serializable
data class MoveRace(val daysToRace: Int, val recommended: Boolean)

/** [adaptForGap]'s result. Mirrors disruptions.ts#GapAdaptation. */
data class GapAdaptation(
    val result: DisruptionResult,
    val gap: TrainingGap,
    val vdot: GapVdot?,
    val predictionWidenPct: Int,
    val suggestedGoalSec: Double? = null,
    val moveRace: MoveRace? = null,
    val returnPlan: ReturnToRunPlan? = null,
    /** The plan with its first days as rebuilt, before they were cut (#1323); see [ReplanResult.untrimmed]. */
    val untrimmed: TrainingPlan? = null
)

/** Mirrors disruptions.ts#IllnessOptions. */
data class IllnessOptions(
    val base: DisruptionOptions,
    /** The athlete's note; classified by classifyIllness unless [kind] is given. */
    val note: String? = null,
    val kind: IllnessKind? = null,
    /** First day of symptoms. */
    val sickSince: String? = null,
    /** First day without symptoms; unknown while still ill. */
    val symptomFreeSince: String? = null
)

/** Mirrors disruptions.ts#IllnessAdaptation. */
data class IllnessAdaptation(
    val result: DisruptionResult,
    val kind: IllnessKind,
    val qualityFrom: String?,
    /** The days this illness rests or eases: no later step may add work to them. Null when it holds none. */
    val held: HeldDays? = null
)

/** A day's readiness: only the level is used. Mirrors disruptions.ts#DayReadiness. */
@Serializable
data class DayReadiness(val level: ReadinessLevel, val score: Int? = null)

/** Mirrors disruptions.ts#ReadinessPlanOptions. */
data class ReadinessPlanOptions(
    val base: DisruptionOptions,
    /** Readiness by date for the days of the current week up to asOf; missing days are not low. */
    val readiness: Map<String, DayReadiness?>,
    /** Turn the rest of the week into a deload for this reason (a checkpoint deload). Still suspended in the taper. */
    val deload: String? = null,
    /**
     * Days an illness rests or eases ([IllnessAdaptation.held]): a deferred session never lands on them. It goes to a
     * later day that fits, or is dropped.
     */
    val held: List<HeldDays> = emptyList()
)

/** The deferral the readiness rules made today. */
@Serializable
data class ReadinessDeferral(val from: String, val to: String?, val title: String, val count: Int)

/** Mirrors disruptions.ts#ReadinessAdaptation. */
data class ReadinessAdaptation(val result: DisruptionResult, val deferred: ReadinessDeferral?, val deload: Boolean)

// ---------------------------------------------------------------------------------------------------------------
// Shared helpers
// ---------------------------------------------------------------------------------------------------------------

internal fun ranEntries(plan: TrainingPlan, progress: PlanProgress?): Map<String, PlanProgressEntry> {
    val out = LinkedHashMap<String, PlanProgressEntry>()
    if (progress == null || progress.planId != plan.id) return out
    for (e in progress.entries) if (e.status in RAN) out[e.key] = e
    return out
}

internal fun weeksInOrder(plan: TrainingPlan): List<PlanWeek> = plan.weeks.sortedBy { it.weekNumber }

/** A running session that is not the race. */
internal fun isAdaptableRun(s: WorkoutSuggestion): Boolean =
    s.type != WorkoutType.REST && s.type != WorkoutType.RACE && s.type != WorkoutType.CROSS_TRAINING

/** A planned Z2/Z3 session (M/T/I/R work), never the race. Mirrors disruptions.ts#isQualitySession (renamed: Taper.kt has its own). */
fun isPlannedQuality(s: WorkoutSuggestion): Boolean = isAdaptableRun(s) && plannedIntensityLevel(s) >= 1

/** A [type] session of about [minutes], paced from [prev], never more than [fraction] of its distance, load or time. */
private fun boundedSession(
    prev: WorkoutSuggestion,
    type: WorkoutType,
    minutes: Double,
    fraction: Double,
    rationale: String
): WorkoutSuggestion {
    val threshold = thresholdFromSession(prev)
    val date = prev.date
    fun make(m: Double) = if (m < DISRUPTION_MIN_SESSION_MIN) {
        makeSession(WorkoutType.REST, 0.0, threshold, date = date, rationale = rationale)
    } else {
        // A Daniels session's easy or recovery run takes the E pace (PLAN-028).
        carryPaceAnchors(prev, makeSession(type, m, threshold, date = date, rationale = rationale, vdot = prev.vdot))
    }
    val maxDist = prev.targetDistanceM?.let { it * fraction }
    val maxTss = prev.targetTss?.let { it * fraction }
    val maxSec = prev.targetDurationSec?.let { it * fraction }
    var m = min(minutes, maxSec?.let { it / SECONDS_PER_MINUTE } ?: minutes)
    var s = make(m)
    var i = 0
    while (i < BOUNDED_SESSION_ITERS && s.type != WorkoutType.REST) {
        val r = minOf(1.0, ratio(maxDist, s.targetDistanceM), ratio(maxTss, s.targetTss), ratio(maxSec, s.targetDurationSec))
        if (r >= 1) return s
        m = m * r - BOUNDED_SESSION_STEP_MIN
        s = make(m)
        i++
    }
    return s
}

/** E running instead of [s], at most [maxMin] minutes and [fraction] of its load. */
fun easyInstead(
    s: WorkoutSuggestion,
    rationale: String,
    maxMin: Double = Double.POSITIVE_INFINITY,
    fraction: Double = 1.0
): WorkoutSuggestion {
    if (!isAdaptableRun(s)) return s
    return boundedSession(s, WorkoutType.EASY, min(minutesOf(s), maxMin) * fraction, fraction, rationale)
}

/** [easyInstead] at [share], no further than that share of [s]: easy running covers more than standing rests. */
private fun easyWithin(s: WorkoutSuggestion, rationale: String, share: Double): WorkoutSuggestion {
    val easy = easyInstead(s, rationale, fraction = share)
    val most = (s.targetDistanceM ?: 0.0) * share
    val far = easy.targetDistanceM ?: 0.0
    return if (most > 0 && far > most * 1.01) easyInstead(s, rationale, fraction = share * most / far) else easy
}

/** [s] at [fraction] of its duration and load (structure dropped); unchanged at 1. */
internal fun scaledSession(s: WorkoutSuggestion, fraction: Double, rationale: String): WorkoutSuggestion {
    if (!isAdaptableRun(s) || fraction >= 1) return s
    // The rebuilt session has no steps, so its type alone sets its intensity.
    val type = if (isPlannedQuality(s) || TYPE_LEVEL.getValue(s.type) == 0) s.type else WorkoutType.EASY
    return boundedSession(s, type, minutesOf(s) * fraction, fraction, rationale)
}

internal fun restInstead(s: WorkoutSuggestion, rationale: String): WorkoutSuggestion {
    if (!isAdaptableRun(s)) return s
    return makeSession(WorkoutType.REST, 0.0, thresholdFromSession(s), date = s.date, rationale = rationale)
}

/** Short words for a day's sessions, e.g. "Threshold session (60 min), 12.0 km". Mirrors disruptions.ts#describeDay. */
fun describeDay(day: PlanDay?): String {
    if (day == null || day.sessions.isEmpty()) return "Rest"
    return day.sessions.joinToString(" + ") { s ->
        if (s.type == WorkoutType.REST) {
            "Rest"
        } else {
            val d = s.targetDistanceM
            val km = if (d.truthy()) ", ${toFixedString(d!! / METERS_PER_KM, 1)} km" else ""
            "${s.title}$km"
        }
    }
}

// ---------------------------------------------------------------------------------------------------------------
// Load accounting (the never-add-load property)
// ---------------------------------------------------------------------------------------------------------------

private class Load(var km: Double = 0.0, var tss: Double = 0.0, var quality: Int = 0) {
    fun add(o: Load) {
        km += o.km
        tss += o.tss
        quality += o.quality
    }
}

private fun sessionLoad(s: WorkoutSuggestion, f: Double): Load {
    if (!isAdaptableRun(s)) return Load()
    return Load((s.targetDistanceM ?: 0.0) / METERS_PER_KM * f, (s.targetTss ?: 0.0) * f, if (isPlannedQuality(s)) 1 else 0)
}

private fun dayKm(day: PlanDay): Double = day.sessions.fold(0.0) { t, s -> t + sessionLoad(s, 1.0).km }

private fun dayTss(day: PlanDay): Double = day.sessions.fold(0.0) { t, s -> t + sessionLoad(s, 1.0).tss }

private fun dayQuality(day: PlanDay): Int = day.sessions.fold(0) { t, s -> t + sessionLoad(s, 1.0).quality }

private fun weekTss(w: PlanWeek): Double = w.days.fold(0.0) { t, d -> t + dayTss(d) }

/** Each week's load as planned. Mirrors disruptions.ts#plannedWeekLoads. */
fun plannedWeekLoads(plan: TrainingPlan): List<WeekLoad> = weeksInOrder(plan).map { w ->
    val load = Load()
    for (d in w.days) for (s in d.sessions) load.add(sessionLoad(s, 1.0))
    WeekLoad(w.weekNumber, load.km, load.tss, load.quality)
}

/**
 * Each week's load with past days as actually run: a session before asOf counts only when the athlete ran it, at most
 * at its planned size; days from asOf on count as planned. Mirrors disruptions.ts#effectiveWeekLoads.
 */
fun effectiveWeekLoads(plan: TrainingPlan, progress: PlanProgress?, asOf: String): List<WeekLoad> {
    val at = DateKeys.toDateKey(asOf)
    val ran = ranEntries(plan, progress)
    return weeksInOrder(plan).map { w ->
        val load = Load()
        for (d in w.days) {
            val date = planDayDate(plan, w, d)
            d.sessions.forEachIndexed { i, s ->
                var f = 1.0
                val key = sessionKey(date, i)
                if (date < at || key in ran) {
                    val e = ran[key] ?: return@forEachIndexed
                    val planned = s.targetDistanceM ?: 0.0
                    val actual = e.actualDistanceM
                    f = if (actual != null && planned > 0) min(1.0, actual / planned) else 1.0
                }
                load.add(sessionLoad(s, f))
            }
        }
        WeekLoad(w.weekNumber, load.km, load.tss, load.quality)
    }
}

/** True when [after] carries no more load than [before] in any week. Mirrors disruptions.ts#neverAddsLoad. */
fun neverAddsLoad(before: TrainingPlan, after: TrainingPlan, progress: PlanProgress?, asOf: String): Boolean {
    val b = plannedWeekLoads(before).associateBy { it.weekNumber }
    return effectiveWeekLoads(after, progress, asOf).all { a ->
        val p = b[a.weekNumber] ?: return@all false
        a.km <= p.km + LOAD_EPS && a.tss <= p.tss + LOAD_EPS && a.quality <= p.quality
    }
}

private class FreeDay(val day: PlanDay, val date: String)

/** Scale (and, past the planned quality count, ease) the editable days of any week above [baseline]'s plan for it. */
@Suppress("NestedBlockDepth", "LoopWithTooManyJumpStatements") // mirrors the TS loop
private fun capToBaseline(baseline: TrainingPlan, plan: TrainingPlan, progress: PlanProgress?, asOf: String): TrainingPlan {
    val ran = ranEntries(plan, progress)
    val before = plannedWeekLoads(baseline).associateBy { it.weekNumber }
    var out = plan
    var pass = 0
    while (pass++ < CAP_PASSES) {
        val after = effectiveWeekLoads(out, progress, asOf)
        val edits = LinkedHashMap<String, Edit>()
        for (a in after) {
            val b = before[a.weekNumber] ?: continue
            val week = out.weeks.first { it.weekNumber == a.weekNumber }
            val free = week.days
                .map { FreeDay(it, planDayDate(out, week, it)) }
                .filter { editable(it.date, it.day, asOf, ran) }
                .sortedByDescending { it.date }
            var extraQ = a.quality - b.quality
            val sessionsOf = LinkedHashMap<String, MutableList<WorkoutSuggestion>>()
            for (fd in free) sessionsOf[fd.date] = fd.day.sessions.toMutableList()
            for (fd in free) {
                val ss = sessionsOf.getValue(fd.date)
                var i = 0
                while (i < ss.size && extraQ > 0) {
                    if (isPlannedQuality(ss[i])) {
                        ss[i] = easyInstead(ss[i], "Eased: the week keeps no more quality sessions than planned.")
                        extraQ--
                    }
                    i++
                }
            }
            var freeKm = 0.0
            var freeTss = 0.0
            for (ss in sessionsOf.values) {
                for (s in ss) {
                    val l = sessionLoad(s, 1.0)
                    freeKm += l.km
                    freeTss += l.tss
                }
            }
            val fixedKm = a.km - free.fold(0.0) { t, fd -> t + dayKm(fd.day) }
            val fixedTss = a.tss - free.fold(0.0) { t, fd -> t + dayTss(fd.day) }
            val f = minOf(
                1.0,
                if (freeKm > 0) (b.km - fixedKm) / freeKm else 1.0,
                if (freeTss > 0) (b.tss - fixedTss) / freeTss else 1.0
            )
            val scale = if (f < 1 - CAP_EPS) max(0.0, f * CAP_SCALE_MARGIN) else 1.0
            for ((date, ss) in sessionsOf) {
                val next = ss.map { if (scale < 1) scaledSession(it, scale, "Reduced: the week keeps no more load than planned.") else it }
                edits[date] = Edit(next, "capped to the planned week")
            }
        }
        val next = applyEdits(out, edits, asOf, ran)
        if (next == out) break
        out = next
    }
    return out
}

// ---------------------------------------------------------------------------------------------------------------
// Validation and repair (guardrails on the adapted plan)
// ---------------------------------------------------------------------------------------------------------------

/** Every real run before asOf, the spike rule's baseline. */
internal fun realRuns(runs: List<PlanHistoryRun>, asOf: String): List<RecentRun> = runs
    .filter { it.distanceM > 0 && it.sportType in RUN_SPORTS && DateKeys.toDateKey(it.date) < asOf }
    .map { RecentRun(DateKeys.toDateKey(it.date), jsRound(it.distanceM), it.race) }
    .sortedWith(compareBy<RecentRun> { it.date }.thenBy { it.distanceM })

private class LongestSession(val date: String, val day: PlanDay, val i: Int, val sec: Double)

/**
 * One round of targeted fixes for the errors an adaptation caused, each on an editable day and each only shrinking or
 * easing a session. Mirrors disruptions.ts#fitPass.
 */
// Mirrors the TS function rule for rule.
@Suppress("CyclomaticComplexMethod", "LongMethod", "NestedBlockDepth", "LoopWithTooManyJumpStatements")
internal fun fitPass(
    plan: TrainingPlan,
    errors: List<GuardrailViolation>,
    asOf: String,
    ran: Map<String, PlanProgressEntry>,
    ctx: PlanGuardrailContext
): TrainingPlan {
    val weeks = weeksInOrder(plan)
    val edits = LinkedHashMap<String, Edit>()
    fun free(week: PlanWeek) = week.days.map { FreeDay(it, planDayDate(plan, week, it)) }.filter { editable(it.date, it.day, asOf, ran) }
    fun sessionsAt(date: String, day: PlanDay) = edits[date]?.sessions ?: day.sessions
    fun put(date: String, sessions: List<WorkoutSuggestion>, reason: String) {
        edits[date] = Edit(sessions, reason)
    }
    val spikes = if (errors.any { it.rule == LoadRules.SINGLE_RUN_SPIKE }) singleRunSpikes(plan, ctx.load) else emptyList()

    for (e in errors) {
        val week = weeks.find { it.weekNumber == e.weekNumber } ?: continue
        val at = SESSION_FINDING.find(e.message)
        val target = at?.let { m -> week.days.find { it.day == m.groupValues[1].toInt() } }
        val tDate = target?.let { planDayDate(plan, week, it) }
        val tFree = target != null && tDate != null && editable(tDate, target, asOf, ran)

        when {
            e.rule == LoadRules.SINGLE_RUN_SPIKE && tFree -> {
                val spike = spikes.find { it.weekNumber == week.weekNumber && it.day == target!!.day } ?: continue
                put(
                    tDate!!,
                    sessionsAt(tDate, target!!).map { s ->
                        if (isAdaptableRun(s) && (s.targetDistanceM ?: 0.0) > spike.limitM) {
                            scaledSession(
                                s,
                                spike.limitM / s.targetDistanceM!! * FIT_MARGIN,
                                "Shortened: within +10% of your longest run in the last 30 days."
                            )
                        } else {
                            s
                        }
                    },
                    "single-run spike"
                )
            }

            e.rule == CapRules.LONG_CAP && tFree -> {
                val weekM = week.days.fold(0.0) { t, d -> t + dayKm(d) * METERS_PER_KM }
                put(
                    tDate!!,
                    sessionsAt(tDate, target!!).map { s ->
                        if (s.type != WorkoutType.LONG) return@map s
                        val d = s.targetDistanceM ?: 0.0
                        // L' <= p * (W - L + L'), p the cap share of the lighter week.
                        val p = longRunLimits(weekM, isExtraLongRunDay(plan, week, target)).maxM / max(1.0, weekM)
                        val fit = p * (weekM - d) / (1 - p) * FIT_MARGIN
                        if (d > 0 && fit < d) scaledSession(s, fit / d, "Shortened: the long run's share of a lighter week.") else s
                    },
                    "long-run share"
                )
            }

            e.rule == RULE_LONG -> {
                var longest: LongestSession? = null
                for (fd in free(week)) {
                    sessionsAt(fd.date, fd.day).forEachIndexed { i, s ->
                        val sec = if (isAdaptableRun(s)) (s.targetDurationSec ?: 0.0) else 0.0
                        if (longest == null || sec > longest!!.sec) longest = LongestSession(fd.date, fd.day, i, sec)
                    }
                }
                val pick = longest
                if (pick == null || pick.sec <= 0) continue
                val total = week.days.fold(0.0) { t, d ->
                    t + d.sessions.filter { it.type != WorkoutType.RACE }.fold(0.0) { a, s -> a + (s.targetDurationSec ?: 0.0) }
                }
                val fit = LONG_RUN_MAX_FRACTION * (total - pick.sec) / (1 - LONG_RUN_MAX_FRACTION) * FIT_MARGIN
                if (fit >= pick.sec) continue
                put(
                    pick.date,
                    sessionsAt(pick.date, pick.day).mapIndexed { i, s ->
                        if (i == pick.i) scaledSession(s, fit / pick.sec, "Shortened: the long run's share of a lighter week.") else s
                    },
                    "long-run share"
                )
            }

            e.rule == RULE_RAMP -> {
                val idx = weeks.indexOf(week)
                val prev = weeks.take(idx).reversed().find { it.phase != PlanPhase.RECOVERY && it.phase != PlanPhase.TAPER } ?: continue
                val days = free(week)
                val freeTss = days.fold(0.0) { t, fd -> t + dayTss(fd.day) }
                val fixed = weekTss(week) - freeTss
                val allowed = weekTss(prev) * MAX_WEEKLY_RAMP * FIT_MARGIN - fixed
                if (freeTss <= 0 || allowed >= freeTss) continue
                val f = max(0.0, allowed / freeTss)
                for (fd in days) {
                    put(
                        fd.date,
                        sessionsAt(fd.date, fd.day).map {
                            scaledSession(it, f, "Reduced: the return to full training ramps up gradually.")
                        },
                        "ramp"
                    )
                }
            }

            e.rule == RULE_REST -> {
                val pick = free(week)
                    .filter { fd -> fd.day.sessions.all { it.type != WorkoutType.RACE } }
                    .sortedBy { dayKm(it.day) }
                    .firstOrNull() ?: continue
                put(pick.date, sessionsAt(pick.date, pick.day).map { restInstead(it, "Rest: at least one a week.") }, "rest day")
            }

            tFree && (e.rule.startsWith("daniels.") || e.rule.startsWith("load.")) -> {
                put(
                    tDate!!,
                    sessionsAt(tDate, target!!).map {
                        if (isPlannedQuality(it) || it.type == WorkoutType.LONG) {
                            easyInstead(it, "Eased: within the guardrails of a lighter week.")
                        } else {
                            it
                        }
                    },
                    "guardrail"
                )
            }
        }
    }
    val next = applyEdits(plan, edits, asOf, ran)
    return if (errors.any { it.rule == CapRules.LONG_RECOVERY }) easeAfterLongRuns(next, asOf, ran) else next
}

/** A loading week the adaptation made at least [DISRUPTION_RECOVERY_WEEK_CUT] lighter becomes a recovery week. */
private fun markLighterWeeks(baseline: TrainingPlan, plan: TrainingPlan): TrainingPlan {
    val before = baseline.weeks.associate { it.weekNumber to weekTss(it) }
    return plan.copy(
        weeks = plan.weeks.map { w ->
            val b = before[w.weekNumber] ?: 0.0
            when {
                w.phase == PlanPhase.RECOVERY || w.phase == PlanPhase.TAPER || b <= 0 -> w
                weekTss(w) < b * (1 - DISRUPTION_RECOVERY_WEEK_CUT) -> w.copy(phase = PlanPhase.RECOVERY)
                else -> w
            }
        }
    )
}

class Finalized internal constructor(val plan: TrainingPlan, val validation: PlanValidation)

/** Whether a finding is only about days that are over or already run. Mirrors disruptions.ts#aboutHistory. */
private fun aboutHistory(p: TrainingPlan, v: GuardrailViolation, asOf: String, ran: Map<String, PlanProgressEntry>): Boolean {
    val week = p.weeks.find { it.weekNumber == v.weekNumber } ?: return false
    fun kept(d: PlanDay) = !editable(planDayDate(p, week, d), d, asOf, ran)
    val at = findingDay(v.message)
    val about = when {
        at != null -> week.days.find { it.day == at }

        // The first of the longest runs, as in the TS loop.
        v.rule == RULE_LONG -> week.days.flatMap { d -> d.sessions.map { d to it } }
            .maxByOrNull { (_, s) -> if (s.type == WorkoutType.REST || s.type == WorkoutType.RACE) 0.0 else (s.targetDurationSec ?: 0.0) }
            ?.first

        else -> null
    }
    return week.days.all(::kept) || (about != null && kept(about)) ||
        (v.rule == CapRules.LONG_RECOVERY && recoveryWeekOver(p, week, ::kept))
}

private val NAMED_DAY = Regex("""week (\d+) day (\d)""", RegexOption.IGNORE_CASE)
private val NAMED_PAIR = Regex("""\((\d) & (\d)\)""")

/** The (week, day) pairs a finding names; empty for one about a whole week. Mirrors disruptions.ts#findingDays. */
private fun findingDays(v: GuardrailViolation): List<Pair<Int, Int>> {
    val named = NAMED_DAY.findAll(v.message).map { it.groupValues[1].toInt() to it.groupValues[2].toInt() }.toList()
    val week = v.weekNumber
    if (named.isNotEmpty() || week == null) return named
    return NAMED_PAIR.find(v.message)?.groupValues?.drop(1)?.map { week to it.toInt() }.orEmpty()
}

/** Which finding it is: its rule, week and days, not its numbers. Mirrors disruptions.ts#findingKey. */
internal data class FindingKey(val rule: String, val weekNumber: Int?, val days: List<Pair<Int, Int>>)

internal fun findingKey(v: GuardrailViolation) = FindingKey(v.rule, v.weekNumber, findingDays(v))

/** The longest run (s) of a week among the days still ahead. Mirrors disruptions.ts#longestAheadSec. */
private fun longestAheadSec(p: TrainingPlan, weekNumber: Int, asOf: String, ran: Map<String, PlanProgressEntry>): Double {
    val week = p.weeks.find { it.weekNumber == weekNumber } ?: return 0.0
    return week.days
        .filter { editable(planDayDate(p, week, it), it, asOf, ran) }
        .flatMap { d -> d.sessions.filter(::isCappedSession).map { it.targetDurationSec ?: 0.0 } }
        .maxOrNull() ?: 0.0
}

/** Whether a run still ahead is over the long-run share of its week by itself. Mirrors disruptions.ts#longRunAhead. */
internal fun longRunAhead(p: TrainingPlan, weekNumber: Int, asOf: String, ran: Map<String, PlanProgressEntry>): Boolean {
    val total = p.weeks.find { it.weekNumber == weekNumber }?.let { weekDurationSec(it.days) } ?: 0.0
    return longestAheadSec(p, weekNumber, asOf, ran) > total * LONG_RUN_MAX_FRACTION
}

/** Whether the days a finding is about carry no more than in [before]. Mirrors disruptions.ts#noHeavier. */
private fun noHeavier(before: TrainingPlan, after: TrainingPlan, v: GuardrailViolation): Boolean {
    fun load(p: TrainingPlan, weekNumber: Int?, day: Int?): List<Double> {
        val days = p.weeks.find { it.weekNumber == weekNumber }?.days.orEmpty().filter { day == null || it.day == day }
        return listOf(days.sumOf { dayKm(it) }, days.sumOf { dayTss(it) }, days.sumOf { dayQuality(it).toDouble() })
    }
    val spots: List<Pair<Int?, Int?>> = findingDays(v).ifEmpty { listOf(v.weekNumber to null) }
    return spots.all { (week, day) ->
        load(after, week, day).zip(load(before, week, day)).all { (now, was) -> now <= was + LOAD_EPS }
    }
}

/**
 * What a store must accept to keep [plan] under [ctx]: findings about running already done, and those [before] (the
 * plan it was edited from) already had on the same days, which now carry no more than they did. Null when it breaks a
 * limit in days still ahead, so it must not be saved. After a rebuild of [rebuiltFrom], also a share of the week broken by
 * a run no longer than it was there. Mirrors disruptions.ts#acceptedFindings.
 */
fun acceptedFindings(
    plan: TrainingPlan,
    progress: PlanProgress?,
    asOf: String,
    ctx: PlanGuardrailContext,
    before: TrainingPlan? = null,
    rebuiltFrom: TrainingPlan? = null
): List<AcceptedFinding>? {
    val today = DateKeys.toDateKey(asOf)
    val ran = ranEntries(plan, progress)
    // What an earlier edit had accepted never excuses this one.
    val fresh = ctx.copy(accepted = null)
    fun errors(p: TrainingPlan) = validatePlan(p, fresh).violations.filter { it.severity == ERROR }
    val had = before?.let { errors(it).map(::findingKey).toSet() }.orEmpty()

    fun excused(v: GuardrailViolation): Boolean {
        val week = v.weekNumber ?: return false
        val known = before != null && findingKey(v) in had && noHeavier(before, plan, v)
        return when {
            rebuiltFrom != null && shareOfLess(rebuiltFrom, plan, v, today, ran) -> true

            !known && !aboutHistory(plan, v, today, ran) -> false

            // A long run already done must not hide one still ahead.
            v.rule != RULE_LONG || !longRunAhead(plan, week, today, ran) -> true

            else ->
                before != null &&
                    longestAheadSec(plan, week, today, ran) <= longestAheadSec(before, week, today, ran) + LOAD_EPS
        }
    }
    val found = errors(plan)
    if (!found.all(::excused)) return null
    return found.mapNotNull { v -> v.weekNumber?.let { AcceptedFinding(v.rule, it, findingDay(v.message)) } }
}

/**
 * Validate the adapted plan and repair what the adaptation caused. Repairs only touch editable days and are only
 * taken when they do not add load to the day. Findings only about history, or ones the plan already had, are
 * warnings, and so is a share of the week broken by a run no longer than it was in [saved], when that is given.
 * Mirrors disruptions.ts#finalize.
 */
// It mirrors the TS function step for step.
@Suppress("LongParameterList", "CyclomaticComplexMethod", "LongMethod", "ReturnCount", "LoopWithTooManyJumpStatements")
internal fun finalize(
    baseline: TrainingPlan,
    adapted: TrainingPlan,
    progress: PlanProgress?,
    asOf: String,
    ctx: PlanGuardrailContext,
    known: TrainingPlan = baseline,
    saved: TrainingPlan? = null
): Finalized {
    val ran = ranEntries(adapted, progress)
    var plan = markLighterWeeks(known, capToBaseline(baseline, adapted, progress, asOf))
    val already = validatePlan(known, ctx).violations
        .filter { it.severity == ERROR }
        .map(::findingKey)
        .toSet()

    // A long run already done must not hide one still ahead: that one can be shortened.
    fun hidesOne(p: TrainingPlan, v: GuardrailViolation): Boolean =
        v.rule == RULE_LONG && v.weekNumber != null && longRunAhead(p, v.weekNumber, asOf, ran)

    fun onHistory(p: TrainingPlan, v: GuardrailViolation): Boolean =
        findingKey(v) in already || (saved != null && shareOfLess(saved, p, v, asOf, ran)) ||
            (aboutHistory(p, v, asOf, ran) && !hidesOne(p, v))

    fun actionable(p: TrainingPlan) = validatePlan(p, ctx).violations.filter { it.severity == ERROR && !onHistory(p, it) }

    // Targeted fixes first: each only shrinks or eases one editable session.
    var pass = 0
    while (pass++ < DISRUPTION_FIT_PASSES) {
        val errors = actionable(plan)
        if (errors.isEmpty()) break
        val next = fitPass(plan, errors, asOf, ran, ctx)
        if (next == plan) break
        plan = next
    }
    pass = 0
    while (pass++ < DISRUPTION_REPAIR_PASSES) {
        if (actionable(plan).isEmpty()) break
        val current = plan
        val repaired = repairPlan(plan, ctx) { w, d -> editable(planDayDate(current, w, d), d, asOf, ran) }.plan
        val fixed = HashMap<String, PlanDay>()
        for (w in repaired.weeks) for (d in w.days) fixed[planDayDate(repaired, w, d)] = d
        val edits = LinkedHashMap<String, Edit>()
        for (w in plan.weeks) {
            for (d in w.days) {
                val date = planDayDate(plan, w, d)
                val r = fixed[date]
                if (r == null || !editable(date, d, asOf, ran)) continue
                if (dayKm(r) <= dayKm(d) + CAP_EPS && dayTss(r) <= dayTss(d) + CAP_EPS && dayQuality(r) <= dayQuality(d)) {
                    edits[date] = Edit(r.sessions.map { it.copy(date = it.date ?: date) }, "guardrail repair")
                }
            }
        }
        val next = applyEdits(plan, edits, asOf, ran)
        if (next == plan) break
        plan = next
    }
    val final = plan
    val violations = validatePlan(final, ctx).violations.map {
        if (it.severity == ERROR && onHistory(final, it)) {
            it.copy(severity = WARNING, message = "${it.message} $KEPT_HISTORY")
        } else {
            it
        }
    }
    return Finalized(final, PlanValidation(valid = violations.none { it.severity == ERROR }, violations = violations, repaired = false))
}

/** The per-day changes between [before] and [after] from [asOf] on. */
@Suppress("LoopWithTooManyJumpStatements") // mirrors the TS loop
internal fun diffChanges(
    before: TrainingPlan,
    after: TrainingPlan,
    asOf: String,
    reasons: Map<String, String>,
    fallback: String
): List<DisruptionChange> {
    val b = daysByDate(before)
    // The names only: what counts as a change is read from the plans themselves.
    val was = daysByDate(before.asShown(null))
    val now = daysByDate(after.asShown(null))
    val out = mutableListOf<DisruptionChange>()
    for ((date, at) in daysByDate(after).entries.sortedBy { it.key }) {
        if (date < asOf) continue
        val old = b[date]?.day
        if (old != null && old.sessions == at.day.sessions) continue
        out += DisruptionChange(date, describeDay(was[date]?.day), describeDay(now[date]?.day), reasons[date] ?: fallback)
    }
    return out
}

/** Stamp a changed plan as a new revision (as replan does), unless replan already did. */
internal fun stampRevision(original: TrainingPlan, plan: TrainingPlan, asOf: String, reason: String): TrainingPlan {
    if ((plan.revision ?: 1) > (original.revision ?: 1)) return plan
    val start = DateKeys.toDateKey(plan.startDate)
    return plan.copy(
        revision = (original.revision ?: 1) + 1,
        replannedFrom = if (asOf < start) start else asOf,
        replanReason = reason.take(REPLAN_REASON_MAX)
    )
}

internal fun guardCtx(opts: DisruptionOptions, asOf: String) =
    PlanGuardrailContext(recentRuns = realRuns(opts.runs, asOf), experienceLevel = opts.experienceLevel)

internal fun unchanged(plan: TrainingPlan, reasons: List<String> = emptyList()) =
    DisruptionResult(plan, reasons, emptyList(), changed = false, halted = false, flags = emptyList(), validation = null)

/**
 * Finish an adaptation: cap, validate, stamp, diff. With [backFrom], one for a break, an illness or an injury: the longer
 * long runs still ahead go first (#1219).
 */
@Suppress("LongParameterList") // mirrors disruptions.ts#finish
internal fun finish(
    original: TrainingPlan,
    adapted: TrainingPlan,
    progress: PlanProgress?,
    asOf: String,
    opts: DisruptionOptions,
    reasons: List<String>,
    dayReasons: Map<String, String>,
    backFrom: Boolean = false
): DisruptionResult {
    if (backFrom) {
        val less = dropExtraLongRuns(adapted, progress, asOf)
        val said = if (less.reasons.isEmpty()) reasons else reasons + EXTRA_LONG_RUNS_PAUSED
        return finish(original, less.plan, progress, asOf, opts, said, less.reasons + dayReasons)
    }
    val f = finalize(original, adapted, progress, asOf, guardCtx(opts, asOf))
    val first = reasons.firstOrNull() ?: "Adapted."
    val changes = diffChanges(original, f.plan, asOf, dayReasons, first)
    val phaseChanged = f.plan.weeks.withIndex().any { (i, w) -> w.phase != original.weeks.getOrNull(i)?.phase }
    val changed = changes.isNotEmpty() || phaseChanged || f.plan.revision != original.revision
    return DisruptionResult(
        plan = if (changed) stampRevision(original, f.plan, asOf, first) else original,
        reasons = reasons,
        changes = changes,
        changed = changed,
        halted = false,
        flags = emptyList(),
        validation = f.validation
    )
}

// ---------------------------------------------------------------------------------------------------------------
// Gaps: missed consecutive days and breaks
// ---------------------------------------------------------------------------------------------------------------

/** The band of a break of [days] days. Mirrors disruptions.ts#gapBand. */
fun gapBand(days: Int): GapBand = when {
    days <= 0 -> GapBand.NONE
    days <= GAP_CARRY_ON_MAX_DAYS -> GapBand.CARRY_ON
    days <= GAP_RESUME_MAX_DAYS -> GapBand.RESUME
    days <= GAP_SHORT_RETURN_MAX_DAYS -> GapBand.RETURN_SHORT
    days <= GAP_LONG_RETURN_MAX_DAYS -> GapBand.RETURN_LONG
    else -> GapBand.REGENERATE
}

/** Days from the first day back a break still shapes the plan. Mirrors disruptions.ts#gapReturnDays. */
fun gapReturnDays(days: Int): Int =
    if (days <= GAP_RESUME_MAX_DAYS) DAYS_PER_WEEK else returnToRunPlan(days.toDouble(), 0.0).returnDays

internal val NO_GAP = TrainingGap(0, GapBand.NONE, null, null, ongoing = false, missedKeys = emptyList())

/**
 * The break the athlete is returning from as of [asOf]: a run of whole days with no logged training that held at
 * least one missed or skipped planned session. Today is never part of a break. Of the breaks in the last
 * [GAP_LOOKBACK_DAYS] days whose return period still covers asOf, the longest wins (the latest on a tie).
 * Mirrors disruptions.ts#detectGap.
 */
fun detectGap(progress: PlanProgress?, dailyLoads: List<TrainingDay>, asOf: String): TrainingGap =
    relevantGaps(progress, dailyLoads, asOf).firstOrNull() ?: NO_GAP

/** The breaks whose return period still covers [asOf], the longest first (the latest on a tie). */
internal fun relevantGaps(
    progress: PlanProgress?,
    dailyLoads: List<TrainingDay>,
    asOf: String,
    since: String = DateKeys.addDays(DateKeys.toDateKey(asOf), -GAP_LOOKBACK_DAYS)
): List<TrainingGap> = gapsSince(progress, dailyLoads, asOf, since)
    .filter { DateKeys.daysBetween(it.lastDay!!, DateKeys.toDateKey(asOf)) <= gapReturnDays(it.days) }

/** Every break since [since], in the same order. */
internal fun gapsSince(progress: PlanProgress?, dailyLoads: List<TrainingDay>, asOf: String, since: String): List<TrainingGap> {
    val today = DateKeys.toDateKey(asOf)
    val active = HashSet<String>()
    for (d in dailyLoads) if (d.durationSec > 0) active += DateKeys.toDateKey(d.date)
    val missed = LinkedHashMap<String, MutableList<String>>()
    for (e in progress?.entries ?: emptyList()) {
        val date = DateKeys.toDateKey(e.date)
        if (e.status in RAN) {
            active += date
        } else if (e.status in MISSED && date < today) {
            missed.getOrPut(date) { mutableListOf() } += e.key
        }
    }
    val known = (active + missed.keys).sorted()
    if (known.isEmpty()) return emptyList()
    val first = maxOf(known.first(), since)

    val gaps = mutableListOf<TrainingGap>()
    var runStart: String? = null
    fun close(lastDay: String) {
        val start = runStart ?: return
        val keys = mutableListOf<String>()
        var k = start
        while (k <= lastDay) {
            keys += missed[k] ?: emptyList()
            k = DateKeys.addDays(k, 1)
        }
        val days = DateKeys.daysBetween(start, lastDay) + 1
        if (keys.isNotEmpty()) {
            gaps += TrainingGap(
                days = days,
                band = gapBand(days),
                firstDay = start,
                lastDay = lastDay,
                ongoing = lastDay == DateKeys.addDays(today, -1) && today !in active,
                missedKeys = keys.sorted()
            )
        }
        runStart = null
    }
    var k = first
    while (k < today) {
        if (k in active) {
            close(DateKeys.addDays(k, -1))
        } else if (runStart == null) {
            runStart = k
        }
        k = DateKeys.addDays(k, 1)
    }
    close(DateKeys.addDays(today, -1))

    return gaps.sortedWith(compareByDescending<TrainingGap> { it.days }.thenByDescending { it.lastDay })
}

private fun preBreakKm(gap: TrainingGap, opts: GapOptions, plan: TrainingPlan): Double {
    opts.preBreakWeeklyKm?.takeIf { it >= 0 }?.let { return it }
    val start = gap.firstDay!!
    val from = DateKeys.addDays(start, -PRE_BREAK_DAYS)
    val km = opts.base.runs
        .filter { DateKeys.toDateKey(it.date).let { d -> d >= from && d < start } }
        .fold(0.0) { t, r -> t + r.distanceM } / PRE_BREAK_WEEKS_M
    if (km > 0) return km
    val loads = plannedWeekLoads(plan)
    return if (loads.isNotEmpty()) loads.maxOf { it.km } else 0.0
}

private fun replanCode(code: ReplanErrorCode): String = when (code) {
    ReplanErrorCode.PLAN_FINISHED -> "plan-finished"
    ReplanErrorCode.MISALIGNED -> "misaligned"
    ReplanErrorCode.BUILD_FAILED -> "build-failed"
    ReplanErrorCode.GUARDRAIL_FAILED -> "guardrail-failed"
}

/**
 * Adapt the plan for a break (PLAN-033). Never moves missed volume forward: 1-2 days carry on (one missed Q may move
 * onto a later E day of the same week); 3-6 days resume at [GAP_RESUME_FRACTION]; 7+ days re-plan at VDOT x
 * detrainingFactor and hold the return period to the Table 9.2 loads, E only (28+ days: consider moving the race).
 * Mirrors disruptions.ts#adaptForGap.
 */
@Suppress("CyclomaticComplexMethod", "LongMethod", "LoopWithTooManyJumpStatements") // mirrors the TS function band for band
fun adaptForGap(plan: TrainingPlan, progress: PlanProgress?, gap: TrainingGap, opts: GapOptions): GapAdaptation {
    val asOf = DateKeys.toDateKey(opts.base.asOf)
    val lastDay = gap.lastDay
    if (gap.band == GapBand.NONE || lastDay == null) return GapAdaptation(unchanged(plan), gap, null, 0)
    val ran = ranEntries(plan, progress)
    val back = DateKeys.addDays(lastDay, 1)
    val days = daysByDate(plan)
    val edits = LinkedHashMap<String, Edit>()
    val dayReasons = LinkedHashMap<String, String>()
    val missedWords = "${gap.days} day${if (gap.days == 1) "" else "s"} without running (${gap.firstDay} to $lastDay)"
    val reasons = mutableListOf<String>()
    val counts = isLongRunBreak(gap.missedKeys.size, gap.days)

    // An app saves one change a day, so the longer long runs (#1219) are fitted here too, or go after a break that counts.
    fun finishFitted(eased: TrainingPlan): DisruptionResult {
        if (counts || opts.base.runs.isEmpty()) return finish(plan, eased, progress, asOf, opts.base, reasons, dayReasons, counts)
        val (less, why) = fitExtraLongRuns(eased, progress, asOf, opts.base.runs)
        if (less.plan !== eased) reasons += why
        dayReasons += less.reasons
        return finish(plan, less.plan, progress, asOf, opts.base, reasons, dayReasons)
    }

    if (gap.band == GapBand.CARRY_ON) {
        reasons += "$missedWords: carry on with the plan. Missed volume is not made up."
        rescheduleMissedQ(plan, gap, asOf, ran, opts.held)?.let { moved ->
            edits[moved.to] = Edit(moved.sessions, moved.reason)
            dayReasons[moved.to] = moved.reason
            reasons += moved.reason
        }
        return GapAdaptation(finishFitted(applyEdits(plan, edits, asOf, ran)), gap, null, 0)
    }

    if (gap.band == GapBand.RESUME) {
        val pct = jsRoundLong(GAP_RESUME_FRACTION * PERCENT)
        reasons += "$missedWords: the first week back runs at about $pct% of the plan, easy only for the first " +
            "$GAP_RESUME_EASY_DAYS days. Missed volume is not made up."
        val end = DateKeys.addDays(back, 6)
        for ((date, at) in days) {
            if (date < back || date > end || !editable(date, at.day, asOf, ran)) continue
            val easyOnly = date < DateKeys.addDays(back, GAP_RESUME_EASY_DAYS)
            val why = if (easyOnly) {
                "Back after ${gap.days} days off: easy running only for the first $GAP_RESUME_EASY_DAYS days."
            } else {
                "Back after ${gap.days} days off: $pct% of the planned session."
            }
            edits[date] = Edit(
                at.day.sessions.map {
                    if (easyOnly) {
                        easyInstead(it, why, Double.POSITIVE_INFINITY, GAP_RESUME_FRACTION)
                    } else {
                        scaledSession(it, GAP_RESUME_FRACTION, why)
                    }
                },
                why
            )
            dayReasons[date] = why
        }
        return GapAdaptation(finishFitted(applyEdits(plan, edits, asOf, ran)), gap, null, 0)
    }

    // 7+ days: the DRF4 Table 9.1 factor and a re-plan from current fitness.
    val factor = detrainingFactor(gap.days.toDouble(), opts.crossTraining)
    val before = opts.currentVdot?.vdot
    val applied = (opts.currentVdot?.adjustments ?: emptyList()).firstOrNull { it.kind == VdotAdjustmentKind.DETRAINING && it.applied }
    val alreadyApplied = applied != null && (applied.gapDays ?: 0) >= gap.days
    // The resolver counts every sport: for the days a ride ended the rest but not the break, only the difference is left.
    val remaining = if (alreadyApplied) 1.0 else min(1.0, factor / (applied?.factor ?: 1.0))
    val after = when {
        before == null -> null
        alreadyApplied -> before
        else -> toFixed(before * remaining, 1)
    }
    val atVdot = if (after != null && !alreadyApplied && factor < 1) {
        val from = if (remaining == factor) "" else " from your VDOT before the break"
        " at VDOT ${jsString(after)} (x ${jsString(factor)}$from, DRF4 Table 9.1)"
    } else {
        ""
    }
    reasons += "$missedWords: re-planned from your current fitness$atVdot. Missed volume is not made up."
    var rebuilt = plan
    var uncut: TrainingPlan? = null
    fun notRebuilt(why: String) {
        reasons += "The rest of the plan could not be rebuilt$why, so the existing plan is held to the return loads instead."
    }
    try {
        val r = replan(
            plan,
            progress,
            ReplanOptions(
                asOf = asOf,
                profile = opts.profile,
                runs = opts.base.runs,
                reason = reasons[0],
                currentVdot = opts.currentVdot?.let { GivenVdot(it.vdot, it.source) },
                trainingVdot = opts.trainingVdot,
                athleteContext = opts.athleteContext,
                gap = ReplanGap(gap.days, remaining),
                easedUntil = (opts.held.map { it.to } + listOfNotNull(opts.easedUntil)).maxOrNull()
            )
        )
        rebuilt = r.plan
        uncut = r.untrimmed
        if (r.savedPlanEased) notRebuilt("")
    } catch (err: ReplanException) {
        notRebuilt(" (${replanCode(err.code)})")
    }

    // DRF4 Table 9.2: the return period, E only, at a share of the pre-break week.
    val pre = preBreakKm(gap, opts, plan)
    val rtr = returnToRunPlan(gap.days.toDouble(), pre)
    reasons += "Return (DRF4 Table 9.2): " +
        rtr.phases.joinToString(", then ") {
            "${it.days} days at ${jsRoundLong(it.loadFraction * PERCENT)}% (about ${toFixedString(it.weeklyKm, 0)} km/week)"
        } + ", easy running only."
    val rebuiltDays = daysByDate(rebuilt)

    // The share is of the rebuilt 7 days, not of the saved week: those are already lighter.
    fun kmOf7(first: String) = (0 until DAYS_PER_WEEK).fold(0.0) { t, k ->
        t + (rebuiltDays[DateKeys.addDays(first, k)]?.let { dayKm(it.day) } ?: 0.0)
    }
    for (i in 0 until rtr.returnDays) {
        val date = DateKeys.addDays(back, i)
        val at = rebuiltDays[date] ?: continue
        if (!editable(date, at.day, asOf, ran)) continue
        val frac = rtr.dailyLoadFractions[i]
        val weekKm = kmOf7(DateKeys.addDays(asOf, DateKeys.daysBetween(asOf, date) / DAYS_PER_WEEK * DAYS_PER_WEEK))
        val phase = rtr.phases.find { i + 1 >= it.startDay && i + 1 < it.startDay + it.days }
        val allowed = phase?.weeklyKm ?: (frac * pre)
        val share = if (weekKm > 0) min(1.0, allowed / weekKm) else 1.0
        val why = "Day ${i + 1} of the return from ${gap.days} days off: easy running at ${jsRoundLong(frac * PERCENT)}% of your " +
            "pre-break volume (DRF4 Table 9.2)."
        edits[date] = Edit(at.day.sessions.map { easyWithin(it, why, share) }, why)
        dayReasons[date] = why
    }
    for ((date, at) in rebuiltDays) {
        if (!isIn(opts.held, date) || !editable(date, at.day, asOf, ran)) continue
        val sessions = edits[date]?.sessions ?: at.day.sessions
        val kept = atMostPlanned(sessions, days[date]?.day?.sessions.orEmpty())
        if (kept === sessions) continue
        edits[date] = Edit(kept, NO_MORE_THAN_PLANNED)
        dayReasons[date] = NO_MORE_THAN_PLANNED
    }
    val adapted = applyEdits(rebuilt, edits, asOf, ranEntries(rebuilt, progress))
    // Keep the replan's own reasons on the regenerated days.
    for (c in diffChanges(plan, adapted, asOf, emptyMap(), "")) {
        if (c.date !in dayReasons) dayReasons[c.date] = reasons[0]
    }

    val result = finish(plan, adapted, progress, asOf, opts.base, reasons, dayReasons, backFrom = true)
    // What it says about the longer long runs (#1219).
    reasons += result.reasons.drop(reasons.size)
    // The return already holds its own days: only the others that were cut are told.
    val untrimmed = result.plan?.let { untrimmedFor(it, rebuilt, uncut) }
    if (untrimmed != null) reasons += TRIMMED_NOTE
    reasons += "Race predictions are about $GAP_PREDICTION_WIDEN_PCT% less certain after a break this long (Feely et al. 2023)."
    var suggestedGoalSec: Double? = null
    val goalTime = plan.goal.goalTimeSec
    if (gap.band != GapBand.RETURN_SHORT && after != null && goalTime != null) {
        val predicted = jsRound(predictRaceTimeSec(after, resolveRaceDistanceM(plan.goal)))
        if (predicted > goalTime) {
            suggestedGoalSec = predicted
            reasons += "Your goal time now looks out of reach; consider ${formatTime(predicted.toLong())} instead."
        }
    }
    var moveRace: MoveRace? = null
    val raceDate = plan.goal.date
    if (gap.band == GapBand.REGENERATE && !raceDate.isNullOrEmpty() && plan.kind != PlanKind.BUILD) {
        val daysToRace = DateKeys.daysBetween(asOf, DateKeys.toDateKey(raceDate))
        val recommended = daysToRace >= 0 && daysToRace < GAP_MOVE_RACE_WEEKS * DAYS_PER_WEEK
        moveRace = MoveRace(daysToRace, recommended)
        if (recommended) {
            reasons += "The race is $daysToRace days away, under $GAP_MOVE_RACE_WEEKS weeks after a month or more off: " +
                "consider moving to a later race."
        }
    }
    val out = result.plan!!
    val finalPlan = if (out.replanReason != null) out.copy(replanReason = reasons[0].take(REPLAN_REASON_MAX)) else out
    return GapAdaptation(
        result = result.copy(plan = finalPlan, reasons = reasons.toList()),
        gap = gap,
        vdot = GapVdot(factor, before, after, alreadyApplied),
        predictionWidenPct = GAP_PREDICTION_WIDEN_PCT,
        suggestedGoalSec = suggestedGoalSec,
        moveRace = moveRace,
        returnPlan = rtr,
        untrimmed = untrimmed
    )
}

/** `h:mm:ss`, or `m:ss` under an hour. Mirrors disruptions.ts#formatTime. */
private fun formatTime(sec: Long): String {
    val h = sec / SECONDS_PER_HOUR
    val m = sec % SECONDS_PER_HOUR / 60
    val s = sec % 60
    val mm = m.toString().padStart(if (h > 0) 2 else 1, '0')
    return "${if (h > 0) "$h:" else ""}$mm:${s.toString().padStart(2, '0')}"
}

/** A plan day is hard for spacing when it holds a planned Q, run or not (the guardrails see the plan as stored). */
private fun hardOn(at: DayAt?): Boolean = at?.day?.sessions?.any(::isPlannedQuality) ?: false

/** A run of days that must stay as easy as they are, first and last day included. Mirrors disruptions.ts#HeldDays. */
@Serializable
data class HeldDays(
    val from: String,
    val to: String,
    /**
     * Fever or severe pain today: no running for now, so a changed plan puts no run back on any day either. Everyone who
     * holds days has to say it: leaving it out must never read as "may run".
     */
    val stop: Boolean,
    /**
     * No running on these days themselves, also when the days after them allow easy running (moderate pain). Only an undo reads
     * it, so it is not in the shape both engines share.
     */
    @Transient val rest: Boolean = stop
)

/** The days of this hold saved in the plan. */
internal fun PlanHold.asHeld(asOf: String): HeldDays = HeldDays(from, to, stop = stopsRunning(asOf))

/**
 * True when no step may add work to [date] or move a session onto it: it lies in one of [held] (the days an illness
 * check-in rests or eases, or the easy days after a break) or in one of the plan's own holds (time off, pain). Mirrors
 * disruptions.ts#isHeld.
 */
private fun isHeld(plan: TrainingPlan, held: List<HeldDays>, date: String): Boolean =
    plan.holds.orEmpty().any { date >= it.from && date <= it.to } || isIn(held, date)

private fun isIn(held: List<HeldDays>, date: String): Boolean = held.any { date >= it.from && date <= it.to }

/** Why a re-planned day is shorter. It is saved with the plan, so it does not name the illness. */
private const val NO_MORE_THAN_PLANNED = "No more than was planned for this day before the break."

/**
 * [sessions] of a re-planned day, with no more running than [planned] had: rest when that day had no run, else easy running
 * within its time and distance. [sessions] itself when it already is. Mirrors disruptions.ts#atMostPlanned.
 */
private fun atMostPlanned(
    sessions: List<WorkoutSuggestion>,
    planned: List<WorkoutSuggestion>,
    why: String = NO_MORE_THAN_PLANNED
): List<WorkoutSuggestion> {
    val runs = sessions.filter(::isAdaptableRun)
    val before = planned.filter(::isAdaptableRun)
    fun metres(ss: List<WorkoutSuggestion>) = ss.sumOf { it.targetDistanceM ?: 0.0 }
    // A plan without a time or a distance sets no limit by it.
    val maxMin = before.sumOf(::minutesOf).takeIf { it > 0 }
    val maxM = metres(before).takeIf { it > 0 }
    val share = minOf(1.0, ratio(maxMin, runs.sumOf(::minutesOf)), ratio(maxM, metres(runs)))
    val harder = listOf(::isPlannedQuality, ::hasHardWork).any { runs.any(it) && before.none(it) }
    return when {
        runs.isEmpty() -> sessions
        before.isEmpty() -> sessions.map { restInstead(it, why) }
        share >= 1 && !harder -> sessions
        else -> sessions.map { easyInstead(it, why, fraction = share) }
    }
}

/** Why a day of a rebuilt plan is easier. It is saved with the plan, so it does not name the reason for the hold. */
internal const val HELD_DAY = "No more than was planned for this day, and nothing hard for now."

/** [sessions] of a held day within [planned]; [light] when only a light hold covers the day, [whole] when none is held otherwise. */
private fun withinPlanned(
    sessions: List<WorkoutSuggestion>,
    planned: List<WorkoutSuggestion>,
    most: DayLimit,
    light: Boolean,
    whole: Boolean
): List<WorkoutSuggestion> = if (most == DayLimit.LENGTH) {
    atMostPlanned(sessions, planned, HELD_DAY)
} else {
    noMoreThanPlanned(sessions, planned, keep = most == DayLimit.PLANNED && light, whole = whole)
}

/**
 * [plan], rebuilt or brought back in place of [before], with the [held] days no longer than [before] had them and without
 * a hard session. A day [before] did not have, or had a race on, only loses its hard session; a race stays. The holds
 * saved in [before] (pain, time off) are held days too: what it has on them is already eased, so it is the most they
 * get. Only a light one keeps a hard session it had. When that would empty a week (the runs of a moved race fall on the
 * old rest days), its held days keep the runs [before] had instead, all easy. [most] is the limit of each day. With
 * [refill] (a healthy athlete close to the race) every run lost that way goes to a day the athlete ran on instead, see
 * [refilled]. [join] eases the first days to the ones already run. Null when nothing changes. Mirrors disruptions.ts#easeHeldDays.
 */
@Suppress("LongParameterList") // the plan's state, passed explicitly
fun easeHeldDays(
    plan: TrainingPlan,
    before: TrainingPlan?,
    held: List<HeldDays>,
    progress: PlanProgress?,
    asOf: String,
    ctx: PlanGuardrailContext,
    most: DayLimit = DayLimit.LENGTH,
    refill: Boolean = false,
    join: (TrainingPlan) -> TrainingPlan = { it }
): Finalized? {
    val today = DateKeys.toDateKey(asOf)
    val ran = ranEntries(plan, progress)
    val old = before?.let(::daysByDate).orEmpty()
    val saved = before?.holds.orEmpty()
    val easy = held + saved.filter { it.kind != PlanHoldKind.LIGHT }.map { it.asHeld(today) }
    val all = easy + saved.map { it.asHeld(today) }
    val edits = LinkedHashMap<String, Edit>()
    val own = LinkedHashMap<String, Edit>()
    for ((date, at) in daysByDate(plan)) {
        val day = at.day
        val race = day.sessions.any { it.type == WorkoutType.RACE }
        if (race || !isIn(all, date) || !editable(date, day, today, ran)) continue
        val planned = old[date]?.day?.sessions?.takeIf { ss -> ss.none { it.type == WorkoutType.RACE } }
        val kept = planned?.let { withinPlanned(day.sessions, it, most, !isIn(easy, date), easy.isEmpty()) } ?: day.sessions
        val hard = isIn(easy, date) && kept.any(::hasHardWork)
        val sessions = if (hard) kept.map { easyInstead(it, HELD_DAY) } else kept
        if (sessions !== day.sessions) edits[date] = Edit(sessions, HELD_DAY)
        // Close to the race an emptied week gets back no run of a held day, and none after a break or at other paces.
        val free = !isIn(easy, date) && before?.raceBuiltFor != null
        if ((most == DayLimit.LENGTH || free) && planned?.any(::isAdaptableRun) == true) {
            val run = planned.map { if (hasHardWork(it)) easyInstead(it, HELD_DAY) else it }
            own[date] = Edit(atMostPlanned(run, planned, HELD_DAY), HELD_DAY)
        }
    }
    if (edits.isEmpty()) return null
    val limited = applyEdits(plan, edits, today, ran)
    if (refill && before != null) {
        val days = OwnDays(plan, limited, before, easy, today, ran)
        return refilled(plan, days, before, progress, today, ctx, join)
    }
    val done = finalize(plan, join(limited), progress, today, ctx)
    return withOwnRuns(plan, done, edits, own, progress, today, ctx, join)
}

/** [done], or [plan] with the [own] runs of the held days in the weeks that [edits] left without any running. */
@Suppress("LongParameterList") // the locals of its one caller
private fun withOwnRuns(
    plan: TrainingPlan,
    done: Finalized,
    edits: Map<String, Edit>,
    own: Map<String, Edit>,
    progress: PlanProgress?,
    today: String,
    ctx: PlanGuardrailContext,
    join: (TrainingPlan) -> TrainingPlan
): Finalized {
    val days = daysByDate(plan)
    val empty = emptiedWeeks(plan, done.plan)
    val off = plan.goal.preferences?.unavailableDays.orEmpty()
    val instead = own.filterKeys { days.getValue(it).week.weekNumber in empty && DateKeys.isoWeekday(it) !in off }
    if (instead.isEmpty()) return done
    val swapped = join(applyEdits(plan, edits + instead, today, ranEntries(plan, progress)))
    val again = finalize(swapped, swapped, progress, today, ctx, known = plan)
    return if (again.validation.valid && emptiedWeeks(plan, again.plan).size < empty.size) again else done
}

/** The numbers of the weeks that have running in [plan] and none in [after]. */
private fun emptiedWeeks(plan: TrainingPlan, after: TrainingPlan): Set<Int> {
    val km = plannedWeekLoads(after).associate { it.weekNumber to it.km }
    return plannedWeekLoads(plan).filter { it.km > 0 && km[it.weekNumber] == 0.0 }.map { it.weekNumber }.toSet()
}

/** The easy-only days after a break of 3 days or more, or null. Mirrors disruptions.ts#heldAfterGap. */
fun heldAfterGap(gap: TrainingGap): HeldDays? {
    val lastDay = gap.lastDay
    if (lastDay == null || gap.band == GapBand.NONE || gap.band == GapBand.CARRY_ON) return null
    val easyDays = if (gap.band == GapBand.RESUME) GAP_RESUME_EASY_DAYS else gapReturnDays(gap.days)
    return HeldDays(DateKeys.addDays(lastDay, 1), DateKeys.addDays(lastDay, easyDays), stop = false)
}

/** A day that can take a moved Q: one E/recovery run. */
private fun easySlot(sessions: List<WorkoutSuggestion>): Boolean =
    sessions.size == 1 && (sessions[0].type == WorkoutType.EASY || sessions[0].type == WorkoutType.RECOVERY)

private class MovedQ(val to: String, val sessions: List<WorkoutSuggestion>, val reason: String)

private class MissedQ(val date: String, val s: WorkoutSuggestion, val week: PlanWeek)

/**
 * 1-2 days off: move the latest missed Q of the break onto a later E day of the same week (from asOf on) that keeps
 * [Q_SPACING_DAYS] from every other Q, is not the day before the long run and is not held ([held], or the plan's own
 * holds). Null when none fits.
 */
@Suppress("CyclomaticComplexMethod", "LoopWithTooManyJumpStatements") // mirrors the TS function
private fun rescheduleMissedQ(
    plan: TrainingPlan,
    gap: TrainingGap,
    asOf: String,
    ran: Map<String, PlanProgressEntry>,
    held: List<HeldDays>
): MovedQ? {
    val days = daysByDate(plan)
    val missedQ = gap.missedKeys
        .mapNotNull { key ->
            val parts = key.split(".")
            val date = parts[0]
            val at = days[date]
            val s = parts.getOrNull(1)?.toIntOrNull()?.let { at?.day?.sessions?.getOrNull(it) }
            if (s != null && at != null && isPlannedQuality(s)) MissedQ(date, s, at.week) else null
        }
        .sortedByDescending { it.date }
        .firstOrNull() ?: return null
    for ((date, at) in days.entries.sortedBy { it.key }) {
        if (date < asOf || at.week.weekNumber != missedQ.week.weekNumber) continue
        if (!editable(date, at.day, asOf, ran) || !easySlot(at.day.sessions)) continue
        if (isHeld(plan, held, date)) continue
        var spaced = true
        var k = 1
        while (k < Q_SPACING_DAYS && spaced) {
            val prev = DateKeys.addDays(date, -k)
            val next = DateKeys.addDays(date, k)
            if (hardOn(days[prev]) || hardOn(days[next])) spaced = false
            if (days[next]?.day?.sessions?.any { it.type == WorkoutType.LONG } == true) spaced = false
            k++
        }
        if (!spaced) continue
        val reason = "The missed ${missedQ.s.title} from ${missedQ.date} moves to $date, replacing an easy run; nothing else is added."
        return MovedQ(
            date,
            listOf(missedQ.s.copy(date = date, rationale = "Rescheduled from ${missedQ.date} (missed). ${missedQ.s.rationale}")),
            reason
        )
    }
    return null
}

// ---------------------------------------------------------------------------------------------------------------
// Illness: the safety layer first, then the neck check
// ---------------------------------------------------------------------------------------------------------------

/** What a cardiac stop says after the safety message. */
const val NO_RETURN_UNTIL_CLEARED = "No return-to-running plan is made until a clinician has cleared you."

private const val DEFAULT_STOP_MESSAGE =
    "Symptoms you described can be serious. Stop exercising and seek advice from a medical professional before continuing."

/** The days an illness rests (to [restUntil]) and eases ([easyFrom] to [easyUntil]), whatever the plan. */
private class IllnessDays(val from: String, val restUntil: String?, val easyFrom: String, val easyUntil: String, val easyDays: Int)

/** Mirrors disruptions.ts#illnessDays. */
private fun illnessDays(kind: IllnessKind, opts: IllnessOptions): IllnessDays {
    val asOf = DateKeys.toDateKey(opts.base.asOf)
    val free = opts.symptomFreeSince?.takeIf { it.isNotEmpty() }?.let(DateKeys::toDateKey)
    val from = minOf(DateKeys.toDateKey(opts.sickSince ?: free ?: asOf), asOf)
    if (kind == IllnessKind.ABOVE_NECK) {
        val easyUntil = if (free != null) {
            DateKeys.addDays(free, ILLNESS_ABOVE_NECK_CLEAR_DAYS - 1)
        } else {
            DateKeys.addDays(asOf, ILLNESS_RECHECK_DAYS - 1)
        }
        return IllnessDays(from, restUntil = null, easyFrom = asOf, easyUntil = easyUntil, easyDays = 0)
    }
    val runFrom = if (free != null) {
        DateKeys.addDays(free, ILLNESS_SYSTEMIC_CLEAR_DAYS)
    } else {
        DateKeys.addDays(asOf, ILLNESS_RECHECK_DAYS)
    }
    val sickDays = opts.sickSince?.let { max(0, DateKeys.daysBetween(DateKeys.toDateKey(it), free ?: asOf)) } ?: 0
    val easyDays = max(ILLNESS_MIN_EASY_DAYS, sickDays)
    return IllnessDays(from, DateKeys.addDays(runFrom, -1), runFrom, DateKeys.addDays(runFrom, easyDays - 1), easyDays)
}

/**
 * The days a reported illness holds, known before any plan is looked at: the `held` of [adaptForIllness]. Null when it
 * holds none (no illness, over, or a cardiac stop, which leaves no plan at all). Mirrors disruptions.ts#illnessHeld.
 */
fun illnessHeld(opts: IllnessOptions): HeldDays? {
    val kind = opts.kind ?: classifyIllness(opts.note)
    if (kind == IllnessKind.NONE || kind == IllnessKind.CARDIAC) return null
    val days = illnessDays(kind, opts)
    val today = DateKeys.toDateKey(opts.base.asOf)
    val stop = days.restUntil != null && today <= days.restUntil
    return HeldDays(days.from, days.easyUntil, stop).takeIf { today <= it.to }
}

/**
 * Adapt the plan for a self-reported illness (PLAN-033). The safety layer screens first: a cardiac red flag halts with
 * the safety message and no plan. Systemic: no running until [ILLNESS_SYSTEMIC_CLEAR_DAYS] days symptom-free, then
 * easy days equal to the sick days (at least [ILLNESS_MIN_EASY_DAYS]), each run at most [ILLNESS_SYSTEMIC_EASY_MAX_MIN] min.
 * Above the neck: E only, at most [ILLNESS_ABOVE_NECK_MAX_MIN] min, until symptom-free for 24 h. Mirrors
 * disruptions.ts#adaptForIllness.
 */
@Suppress("CyclomaticComplexMethod", "LongMethod") // mirrors the TS function
fun adaptForIllness(plan: TrainingPlan, progress: PlanProgress?, opts: IllnessOptions): IllnessAdaptation {
    val asOf = DateKeys.toDateKey(opts.base.asOf)
    val kind = opts.kind ?: classifyIllness(opts.note)
    if (kind == IllnessKind.CARDIAC) {
        val stop = detectRedFlags(RedFlagInput(text = opts.note)).find { it.severity == RedFlagSeverity.STOP }?.message
            ?: DEFAULT_STOP_MESSAGE
        return IllnessAdaptation(
            DisruptionResult(
                plan = null,
                reasons = listOf(stop, NO_RETURN_UNTIL_CLEARED),
                changes = emptyList(),
                changed = true,
                halted = true,
                flags = listOf(stop),
                validation = null
            ),
            kind,
            null
        )
    }
    if (kind == IllnessKind.NONE) return IllnessAdaptation(unchanged(plan), kind, null)

    val ran = ranEntries(plan, progress)
    val days = daysByDate(plan)
    val edits = LinkedHashMap<String, Edit>()
    val dayReasons = LinkedHashMap<String, String>()
    val reasons = mutableListOf<String>()
    val illness = illnessDays(kind, opts)
    val restUntil = illness.restUntil
    val easyUntil = illness.easyUntil
    var maxMin = ILLNESS_SYSTEMIC_EASY_MAX_MIN
    if (kind == IllnessKind.ABOVE_NECK) {
        maxMin = ILLNESS_ABOVE_NECK_MAX_MIN
        reasons += "Head cold (above the neck, no fever): easy running only, at most ${jsString(ILLNESS_ABOVE_NECK_MAX_MIN)} min, " +
            "and no M, T, I or R work until you have been symptom-free for 24 hours. $NECK_CHECK_NOTE"
    } else {
        reasons += "Fever, chest, body aches or stomach symptoms (below the neck): no running until you have been symptom-free " +
            "for ${ILLNESS_SYSTEMIC_CLEAR_DAYS * 24} hours, then ${illness.easyDays} easy days of at most " +
            "${jsString(ILLNESS_SYSTEMIC_EASY_MAX_MIN)} min before any quality. $NECK_CHECK_NOTE"
    }
    if (opts.symptomFreeSince.isNullOrEmpty()) {
        reasons += "Check in again when you are symptom-free; until then the next $ILLNESS_RECHECK_DAYS days follow these rules."
    }
    for ((date, at) in days) {
        if (!editable(date, at.day, asOf, ran)) continue
        if (restUntil != null && date <= restUntil) {
            val why = "Rest while ill: no running until symptom-free."
            edits[date] = Edit(at.day.sessions.map { restInstead(it, why) }, why)
            dayReasons[date] = why
        } else if (date >= illness.easyFrom && date <= easyUntil) {
            val why = if (kind == IllnessKind.ABOVE_NECK) {
                "Head cold: easy only, at most ${jsString(ILLNESS_ABOVE_NECK_MAX_MIN)} min."
            } else {
                "Easy days after illness, at most ${jsString(ILLNESS_SYSTEMIC_EASY_MAX_MIN)} min, before any quality."
            }
            edits[date] = Edit(at.day.sessions.map { easyInstead(it, why, maxMin) }, why)
            dayReasons[date] = why
        }
    }
    val qualityFrom = DateKeys.addDays(easyUntil, 1)
    val held = illnessHeld(opts.copy(kind = kind))
        ?: return IllnessAdaptation(unchanged(plan, listOf("Symptom-free long enough: back to the plan.")), kind, qualityFrom)
    val adapted = applyEdits(plan, edits, asOf, ran)
    val done = finish(plan, adapted, progress, asOf, opts.base, reasons, dayReasons, backFrom = true)
    return IllnessAdaptation(done, kind, qualityFrom, held)
}

/**
 * Rest today when the note describes an injury ([describesInjury]). Only today changes: the athlete says each day how
 * it is. A session already run and a race are left alone. A STOP red flag is handled by [adaptForIllness]. Mirrors
 * disruptions.ts#adaptForInjury.
 */
fun adaptForInjury(plan: TrainingPlan, progress: PlanProgress?, opts: DisruptionOptions, note: String?): DisruptionResult {
    val asOf = DateKeys.toDateKey(opts.asOf)
    val ran = ranEntries(plan, progress)
    val day = daysByDate(plan)[asOf]?.day
    val applies = day != null && describesInjury(note) && editable(asOf, day, asOf, ran) && day.sessions.any(::isAdaptableRun)
    if (day == null || !applies) return unchanged(plan)
    val why = "Rest: you mentioned an injury."
    val edits = mapOf(asOf to Edit(day.sessions.map { restInstead(it, INJURY_REST_REASON) }, why))
    val adapted = applyEdits(plan, edits, asOf, ran)
    return finish(plan, adapted, progress, asOf, opts, listOf(INJURY_REST_REASON), mapOf(asOf to why), backFrom = true)
}

// ---------------------------------------------------------------------------------------------------------------
// Readiness: defer, never add
// ---------------------------------------------------------------------------------------------------------------

/**
 * Apply readiness to the plan (PLAN-033; Vesterinen et al. 2016): readiness defers, never adds. Replays the current
 * week up to asOf: on each low-readiness day holding a planned Z2/Z3 session that was not run, the session moves 1-2
 * days forward onto an E day of the same week when 48 h spacing allows (the two days swap), else today's session
 * becomes E of at most [READINESS_EASY_MAX_MIN] min. A session deferred [READINESS_MAX_DEFERRALS] times that meets low
 * readiness again, or [READINESS_OUT_OF_BAND_DAYS] low days in [READINESS_WINDOW_DAYS], turns the rest of the week into
 * a deload. Suspended in a taper week; good readiness never upgrades anything. Mirrors
 * disruptions.ts#applyReadinessToPlan.
 */
// Mirrors the TS replay.
@Suppress("CyclomaticComplexMethod", "LongMethod", "NestedBlockDepth", "ReturnCount", "LoopWithTooManyJumpStatements")
fun applyReadinessToPlan(plan: TrainingPlan, progress: PlanProgress?, opts: ReadinessPlanOptions): ReadinessAdaptation {
    val asOf = DateKeys.toDateKey(opts.base.asOf)
    val weeks = weeksInOrder(plan)
    val idx = DateKeys.daysBetween(DateKeys.toDateKey(plan.startDate), asOf).floorDiv(DAYS_PER_WEEK)
    fun low(d: String) = opts.readiness[d]?.level == ReadinessLevel.LOW
    val week = weeks.getOrNull(idx)
    if (week == null || idx < 0) return ReadinessAdaptation(unchanged(plan), null, false)
    if (week.phase == PlanPhase.TAPER) {
        val why = if (low(asOf)) listOf("Readiness is low, but readiness swaps are suspended during the taper.") else emptyList()
        return ReadinessAdaptation(unchanged(plan, why), null, false)
    }
    val ran = ranEntries(plan, progress)
    val days = daysByDate(plan)
    val weekStart = DateKeys.addDays(DateKeys.toDateKey(plan.startDate), idx * DAYS_PER_WEEK)
    val weekEnd = DateKeys.addDays(weekStart, 6)
    // The working week: sessions by date, and how often the Q now on a date was deferred.
    val work = LinkedHashMap<String, List<WorkoutSuggestion>>()
    for (d in week.days) work[planDayDate(plan, week, d)] = d.sessions.toList()
    val deferrals = HashMap<String, Int>()
    // Minutes of the easy run a deferred Q replaced: a deload never makes that day longer than its own.
    val easyMinutes = HashMap<String, Double>()
    val dayReasons = LinkedHashMap<String, String>()
    val reasons = mutableListOf<String>()
    var deferred: ReadinessDeferral? = null
    var deload = false
    var deloadWhy = ""

    fun hard(d: String) = (work[d] ?: emptyList()).withIndex().any { (i, s) ->
        isPlannedQuality(s) && (d >= asOf || sessionKey(d, i) in ran)
    }
    val ranDates = ran.values.map { DateKeys.toDateKey(it.date) }.toSet()
    fun ranOn(d: String) = d in ranDates

    var d = weekStart
    while (d <= asOf && d <= weekEnd) {
        val day = d
        d = DateKeys.addDays(d, 1)
        if (!low(day)) continue
        val ss = work[day] ?: emptyList()
        val qi = ss.indexOfFirst(::isPlannedQuality)
        if (qi < 0 || ranOn(day)) continue
        val q = ss[qi]
        val count = deferrals[day] ?: 0
        if (count >= READINESS_MAX_DEFERRALS) {
            deload = true
            deloadWhy = "${q.title} met low readiness a third time."
            break
        }
        var to: String? = null
        var k = 1
        while (k <= READINESS_DEFER_MAX_DAYS && to == null) {
            val t = DateKeys.addDays(day, k)
            k++
            if (t > weekEnd) continue
            val tDay = week.days.find { planDayDate(plan, week, it) == t }
            val tSessions = work[t]
            if (tDay == null || tSessions == null) continue
            // A past target only carries the replay: the athlete must not have run there.
            if (if (t >= asOf) !editable(t, tDay, asOf, ran) else ranOn(t)) continue
            if (!easySlot(tSessions)) continue
            if (isHeld(plan, opts.held, t)) continue
            val before = DateKeys.addDays(t, -1)
            val after = DateKeys.addDays(t, 1)
            // From today on, the guardrails see past days as planned (a missed Q counts).
            val hardBefore = if (t >= asOf && before < asOf) hardOn(days[before]) else before != day && hard(before)
            if (hardBefore) continue
            if (hard(after) || (work[after] ?: emptyList()).any { it.type == WorkoutType.LONG }) continue
            to = t
        }
        val n = count + 1
        if (to != null) {
            val easy = work.getValue(to)[0]
            val why = "Low readiness on $day: ${q.title} moved to $to (deferral $n of $READINESS_MAX_DEFERRALS)."
            work[to] = listOf(q.copy(date = to, rationale = "Deferred from $day: low readiness. ${q.rationale}"))
            deferrals[to] = n
            easyMinutes[to] = minutesOf(easy)
            val swapped = boundedSession(
                easy,
                WorkoutType.EASY,
                minOf(minutesOf(easy), minutesOf(q), READINESS_EASY_MAX_MIN),
                1.0,
                "Low readiness: easy instead of ${q.title}, which moved to $to."
            )
            work[day] = ss.mapIndexed { i, s -> if (i == qi) swapped.copy(date = day) else s }
            dayReasons[day] = why
            dayReasons[to] = why
            if (day == asOf) deferred = ReadinessDeferral(day, to, q.title, n)
        } else if (day >= asOf) {
            val why = "Low readiness on $day: ${q.title} became an easy run; with no room to move it 48 h from other quality, " +
                "it is dropped, not made up."
            work[day] = ss.mapIndexed { i, s -> if (i == qi) easyInstead(s, why, READINESS_EASY_MAX_MIN).copy(date = day) else s }
            dayReasons[day] = why
            deferred = ReadinessDeferral(day, null, q.title, n)
        }
    }

    var lowDays = 0
    for (k in 0 until READINESS_WINDOW_DAYS) if (low(DateKeys.addDays(asOf, -k))) lowDays++
    if (!deload && lowDays >= READINESS_OUT_OF_BAND_DAYS) {
        deload = true
        deloadWhy = "Readiness was low on $lowDays of the last $READINESS_WINDOW_DAYS days."
    }
    if (!deload && opts.deload != null) {
        deload = true
        deloadWhy = opts.deload
    }
    if (deferred != null) reasons += dayReasons[asOf] ?: ""
    if (deload) {
        reasons.add(
            0,
            "$deloadWhy The rest of this week is a deload: easy running at ${jsRoundLong(READINESS_DELOAD_FACTOR * PERCENT)}%. " +
                "Are you unwell? If so, tell Stride (a note such as \"fever\" or \"head cold\") so the plan can follow the illness rules."
        )
        val why = "Deload week after repeated low readiness."
        for ((date, ss) in work.entries.toList()) {
            if (date < asOf) continue
            work[date] = ss.map {
                if (it.type == WorkoutType.LONG || isPlannedQuality(it)) {
                    easyInstead(it, why, easyMinutes[date] ?: Double.POSITIVE_INFINITY, READINESS_DELOAD_FACTOR)
                } else {
                    scaledSession(it, READINESS_DELOAD_FACTOR, why)
                }
            }
            dayReasons[date] = why
        }
    }
    val edits = LinkedHashMap<String, Edit>()
    for ((date, sessions) in work) if (date >= asOf) edits[date] = Edit(sessions, dayReasons[date] ?: "")
    val phases = if (deload) mapOf(week.weekNumber to PlanPhase.RECOVERY) else null
    val adapted = applyEdits(plan, edits, asOf, ran, phases)
    val kept = reasons.filter { it.isNotEmpty() }
    if (adapted == plan) return ReadinessAdaptation(unchanged(plan, kept), null, false)
    return ReadinessAdaptation(finish(plan, adapted, progress, asOf, opts.base, kept, dayReasons), deferred, deload)
}

// ---------------------------------------------------------------------------------------------------------------
// Today's plan, adapted (what `stride next` and `GET /next` show)
// ---------------------------------------------------------------------------------------------------------------

/** The checkpoint flag a reported illness raises. Mirrors disruptions.ts#illnessFlags. */
fun illnessFlags(kind: IllnessKind, date: String): List<CheckpointFlag> =
    if (kind == IllnessKind.NONE) emptyList() else listOf(CheckpointFlag(DateKeys.toDateKey(date), CheckpointFlagKind.ILLNESS))

/** Mirrors disruptions.ts#TodayAdaptationInput. */
data class TodayAdaptationInput(
    val plan: TrainingPlan,
    val progress: PlanProgress?,
    val gap: GapOptions,
    /** The durable daily-load series (break detection). */
    val dailyLoads: List<TrainingDay>,
    /** The days with a run ([detectRunningGap]); null: every training day counts as one. */
    val runningLoads: List<TrainingDay>? = null,
    /** The athlete's note (illness via the safety layer). */
    val note: String? = null,
    /** Readiness by date for this week up to today. */
    val readiness: Map<String, DayReadiness?> = emptyMap(),
    /** The resolver's output: with it the VDOT checkpoint sets the re-plan VDOT and may call for a deload. */
    val resolved: VdotResolution? = null,
    /** Readiness flags for the checkpoint (readinessFlags); illness from the note is added. */
    val flags: List<CheckpointFlag> = emptyList(),
    /**
     * Android only (PLAN-063): breaks already saved into [plan] by the adaptation loop, or undone by the athlete. A
     * detected break that is one of them ([breakSettled]) is reported in [TodayAdaptation.gap] but not applied again, so
     * the saved plan is never reduced twice. Empty (the default) is the TS behaviour.
     */
    val settledGaps: List<TrainingGap> = emptyList(),
    /** The [settledGaps] that are in [plan], so without the ones the athlete undid ([gapCurrentVdot]). */
    val savedGaps: List<TrainingGap> = emptyList(),
    /** A kept check-in's spell (core:shared `checkInHold`): the illness days count from these dates, not from `asOf`. */
    val sickSince: String? = null,
    val symptomFreeSince: String? = null
)

/** Today's planned session after the disruption rules. Mirrors disruptions.ts#TodayAdaptation. */
data class TodayAdaptation(
    val date: String,
    val planned: List<WorkoutSuggestion>?,
    val today: List<WorkoutSuggestion>?,
    val plan: TrainingPlan?,
    val gap: TrainingGap,
    val illness: IllnessKind,
    val deferred: ReadinessDeferral?,
    val deload: Boolean,
    val halted: Boolean,
    val reasons: List<String>,
    val changes: List<DisruptionChange>,
    val vdot: GapVdot?,
    val predictionWidenPct: Int,
    val suggestedGoalSec: Double? = null,
    val moveRace: MoveRace? = null,
    /** The VDOT checkpoint's action and why, when [TodayAdaptationInput.resolved] was given. */
    val checkpoint: CheckpointEvaluation? = null
)

private fun todaySessions(plan: TrainingPlan?, date: String): List<WorkoutSuggestion>? =
    plan?.let { daysByDate(it)[date]?.day?.sessions }

/** [cp] as the break rule may use it: a raise does not come in with the days that ease a break. */
private fun raiseForToday(input: TodayAdaptationInput, cp: CheckpointEvaluation, asOf: String): CheckpointEvaluation {
    val waits = cp.action == CheckpointAction.RAISE &&
        raiseWaitsForReturn(input.progress, input.runningLoads ?: input.dailyLoads, asOf, input.savedGaps)
    return if (waits) cp.withoutRaise() else cp
}

/**
 * The disruption rules in order, as the surfaces apply them for today: a break first (it may re-plan), then illness
 * (the safety layer can halt), then readiness, then an injury (rest today). Each step only reduces or defers. Mirrors
 * disruptions.ts#adaptPlanForToday.
 */
@Suppress("LongMethod") // mirrors the TS function
fun adaptPlanForToday(input: TodayAdaptationInput): TodayAdaptation {
    val asOf = DateKeys.toDateKey(input.gap.base.asOf)
    val planned = todaySessions(input.plan, asOf)
    val gap = detectRunningGap(input.progress, input.dailyLoads, input.runningLoads, asOf)
    // PLAN-032: the checkpoint sets the re-plan VDOT and may call for a deload.
    val flags = input.flags + illnessFlags(classifyIllness(input.note), asOf)
    val resolved = input.resolved
    val cp = resolved?.let { evaluateCheckpoint(input.plan, input.progress, it, asOf, flags) }
    val currentVdot = if (cp != null && resolved != null) {
        gapCurrentVdot(raiseForToday(input, cp, asOf), resolved, input.savedGaps, gap)
    } else {
        input.gap.currentVdot
    }
    val checkpoint = cp?.let { CheckpointEvaluation(it.action, it.from, reason = it.reason) }
    val illnessOptions = IllnessOptions(
        input.gap.base.copy(asOf = asOf),
        note = input.note,
        sickSince = input.sickSince,
        symptomFreeSince = input.symptomFreeSince
    )
    val settled = breakSettled(input.settledGaps, gap)
    val g = if (settled) {
        GapAdaptation(unchanged(input.plan), gap, null, 0)
    } else {
        // The break must not put more on a day that the illness rule only eases later.
        val held = listOfNotNull(illnessHeld(illnessOptions))
        adaptForGap(input.plan, input.progress, gap, input.gap.copy(currentVdot = currentVdot, held = held))
    }
    var plan = g.result.plan!!
    val reasons = g.result.reasons.toMutableList()
    val changes = LinkedHashMap<String, DisruptionChange>()
    for (c in g.result.changes) changes[c.date] = c
    fun merge(r: DisruptionResult) {
        reasons += r.reasons
        for (c in r.changes) {
            val prev = changes[c.date]
            changes[c.date] = if (prev != null) c.copy(before = prev.before) else c
        }
    }
    val ill = adaptForIllness(plan, input.progress, illnessOptions)
    if (ill.result.halted) {
        return TodayAdaptation(
            date = asOf,
            planned = planned,
            today = null,
            plan = null,
            gap = gap,
            illness = ill.kind,
            deferred = null,
            deload = false,
            halted = true,
            reasons = ill.result.reasons,
            changes = emptyList(),
            vdot = g.vdot,
            predictionWidenPct = g.predictionWidenPct,
            checkpoint = checkpoint
        )
    }
    merge(ill.result)
    plan = ill.result.plan!!
    val r = applyReadinessToPlan(
        plan,
        input.progress,
        ReadinessPlanOptions(
            input.gap.base.copy(asOf = asOf),
            input.readiness,
            deload = if (cp?.action == CheckpointAction.DELOAD) cp.reason else null,
            held = listOfNotNull(ill.held, heldAfterGap(gap))
        )
    )
    merge(r.result)
    plan = r.result.plan!!
    val missed = adaptForMissedLongRuns(plan, input.progress, input.gap.base.copy(asOf = asOf))
    merge(missed)
    plan = missed.plan!!
    // Last, so no earlier rule can put a run back on the day.
    val injury = adaptForInjury(plan, input.progress, input.gap.base.copy(asOf = asOf), input.note)
    merge(injury)
    plan = injury.plan!!
    return TodayAdaptation(
        date = asOf,
        planned = planned,
        today = todaySessions(plan, asOf),
        plan = plan,
        gap = gap,
        illness = ill.kind,
        deferred = r.deferred,
        deload = r.deload,
        halted = false,
        reasons = reasons,
        changes = changes.values.sortedBy { it.date },
        vdot = g.vdot,
        predictionWidenPct = g.predictionWidenPct,
        suggestedGoalSec = g.suggestedGoalSec,
        moveRace = g.moveRace,
        checkpoint = checkpoint
    )
}
