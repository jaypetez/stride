package org.stride.core.science.plan

import kotlin.math.abs
import kotlin.math.min
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import org.stride.core.science.model.DanielsPhase
import org.stride.core.science.model.PlanPhase
import org.stride.core.science.util.jsString
import org.stride.core.science.util.toFixed

/*
 * Season skeleton (PLAN-020): Daniels' four-phase allocation and stepwise weekly mileage (DRF4 ch. 4, 10, 13, 16).
 * Distance-first and pure. Mirrors packages/core/src/coach/season.ts.
 */

/** The phases in the order a season runs through them. */
val DANIELS_PHASES: List<DanielsPhase> = DanielsPhase.entries

/** Daniels' season-planning priorities (DRF4 ch. 10, Figure 10.2): entry i is the phase of priority number i + 1. */
val DANIELS_PRIORITY: List<DanielsPhase> = listOf(
    DanielsPhase.I, DanielsPhase.I, DanielsPhase.I,
    DanielsPhase.IV, DanielsPhase.IV, DanielsPhase.IV,
    DanielsPhase.II, DanielsPhase.II, DanielsPhase.II,
    DanielsPhase.III, DanielsPhase.III, DanielsPhase.III,
    DanielsPhase.I,
    DanielsPhase.III, DanielsPhase.III, DanielsPhase.III,
    DanielsPhase.IV,
    DanielsPhase.II, DanielsPhase.II, DanielsPhase.II,
    DanielsPhase.I,
    DanielsPhase.IV,
    DanielsPhase.I,
    DanielsPhase.IV
)

/** Weeks of regular running that let a runner skip phase I (DRF4 ch. 10). */
const val PHASE_I_SKIP_MIN_WEEKS = 6

/** Recent demanding weeks that let a runner start in phase III (DRF4 ch. 10). */
const val START_AT_III_MIN_DEMANDING_WEEKS = 3

/** A break of at least this many weeks means phase I must be rebuilt (DRF4 ch. 10). */
const val BREAK_RESETS_PHASE_I_WEEKS = 4

/** Phase I lasts at least this many weeks after a break (DRF4 ch. 10). */
const val PHASE_I_AFTER_BREAK_MIN_WEEKS = 4

/** Options for [allocateDanielsPhases]. Mirrors season.ts#DanielsAllocationOptions. */
@Serializable
data class DanielsAllocationOptions(
    val skipPhaseI: Boolean? = null,
    val startAtIII: Boolean? = null,
    val returningFromBreak: Boolean? = null
)

/** How many weeks each phase gets, and the phase of each week in order. Mirrors season.ts#DanielsAllocation. */
@Serializable
data class DanielsAllocation(val counts: Map<DanielsPhase, Int>, val weeks: List<DanielsPhase>)

/**
 * Splits a season of [weeks] weeks into Daniels' phases I-IV (DRF4 ch. 10, Figure 10.2). Above 24 weeks the extra
 * weeks go to the first phase the season uses. Mirrors season.ts#allocateDanielsPhases.
 */
fun allocateDanielsPhases(weeks: Int, opts: DanielsAllocationOptions = DanielsAllocationOptions()): DanielsAllocation {
    require(weeks >= 1) { "weeks must be a positive integer, got $weeks" }
    val fromBreak = opts.returningFromBreak == true
    val startAtIII = opts.startAtIII == true && !fromBreak
    val skipI = (opts.skipPhaseI == true || startAtIII) && !fromBreak
    val excluded = when {
        startAtIII -> setOf(DanielsPhase.I, DanielsPhase.II)
        skipI -> setOf(DanielsPhase.I)
        else -> emptySet()
    }
    val overflow = when {
        startAtIII -> DanielsPhase.III
        skipI -> DanielsPhase.II
        else -> DanielsPhase.I
    }
    val assigned = mutableListOf<DanielsPhase>()
    for (phase in DANIELS_PRIORITY) {
        if (assigned.size == weeks) break
        if (phase !in excluded) assigned.add(phase)
    }
    while (assigned.size < weeks) assigned.add(overflow)
    if (fromBreak) {
        val need = min(weeks, PHASE_I_AFTER_BREAK_MIN_WEEKS)
        var have = assigned.count { it == DanielsPhase.I }
        var i = assigned.size - 1
        while (i >= 0 && have < need) {
            if (assigned[i] != DanielsPhase.I) {
                assigned[i] = DanielsPhase.I
                have++
            }
            i--
        }
    }
    val counts = DANIELS_PHASES.associateWith { p -> assigned.count { it == p } }
    return DanielsAllocation(counts, DANIELS_PHASES.flatMap { p -> List(counts.getValue(p)) { p } })
}

/** What a runner's recent history says about where the season may start. Mirrors season.ts#DanielsEntryInput. */
@Serializable
data class DanielsEntryInput(val weeksOfRegularRunning: Int, val demandingWeeks: Int? = null, val breakWeeks: Int? = null)

/** The skip rules of DRF4 ch. 10 as [allocateDanielsPhases] options. Mirrors season.ts#danielsEntryOptions. */
fun danielsEntryOptions(input: DanielsEntryInput): DanielsAllocationOptions {
    if ((input.breakWeeks ?: 0) >= BREAK_RESETS_PHASE_I_WEEKS) return DanielsAllocationOptions(returningFromBreak = true)
    val skipPhaseI = input.weeksOfRegularRunning >= PHASE_I_SKIP_MIN_WEEKS
    val startAtIII = skipPhaseI && (input.demandingWeeks ?: 0) >= START_AT_III_MIN_DEMANDING_WEEKS
    return DanielsAllocationOptions(skipPhaseI = skipPhaseI, startAtIII = startAtIII)
}

/** A week's role outside its Daniels phase. Mirrors season.ts#SeasonWeekRole. */
@Serializable
enum class SeasonWeekRole {
    @SerialName("taper")
    TAPER,

    @SerialName("recovery")
    RECOVERY
}

/**
 * The legacy plan phase of a week: I base, II/III build, IV peak; a taper week is taper and a recovery week recovery.
 * Mirrors season.ts#danielsToPlanPhase.
 */
fun danielsToPlanPhase(phase: DanielsPhase, role: SeasonWeekRole? = null): PlanPhase = when (role) {
    SeasonWeekRole.TAPER -> PlanPhase.TAPER

    SeasonWeekRole.RECOVERY -> PlanPhase.RECOVERY

    null -> when (phase) {
        DanielsPhase.I -> PlanPhase.BASE
        DanielsPhase.II, DanielsPhase.III -> PlanPhase.BUILD
        DanielsPhase.IV -> PlanPhase.PEAK
    }
}

/** Weeks to hold a mileage level before stepping up (DRF4 ch. 4). */
const val MILEAGE_HOLD_WEEKS = 3
const val MILEAGE_HOLD_WEEKS_MIN = 3
const val MILEAGE_HOLD_WEEKS_MAX = 4

/** Largest single step up in weekly distance: 10 miles ~ 16 km (DRF4 ch. 4). */
const val MILEAGE_STEP_MAX_KM = 16.0

/** Step per weekly run: 1 mile ~ 1.6 km (DRF4 ch. 4). */
const val MILEAGE_STEP_PER_RUN_KM = 1.6

/** Phase II weekly distance is at most phase I's last-3-week level plus this (DRF4 ch. 10, 13). */
const val PHASE_II_MAX_ABOVE_PHASE_I_KM = 16.0
const val PHASE_II_REFERENCE_WEEKS = 3

/** Marathon training weeks vary between these fractions of peak distance (DRF4 ch. 16). */
const val MARATHON_WEEK_MIN_FRACTION = 0.8
const val MARATHON_WEEK_MAX_FRACTION = 1.0

/** Engineering default: weeks within this fraction of a step of the latest week count as one held level. */
const val LEVEL_BAND_STEP_FRACTION = 0.5

/** Engineering default: the most runs per week the step rule accepts. */
const val MAX_RUNS_PER_WEEK = 14

private fun round1(x: Double) = toFixed(x, 1)

/** The step for [runsPerWeek] runs: min(16 km, 1.6 km x runs). Mirrors season.ts#mileageStepKm. */
fun mileageStepKm(runsPerWeek: Int): Double {
    require(runsPerWeek in 1..MAX_RUNS_PER_WEEK) { "runsPerWeek must be an integer in [1, $MAX_RUNS_PER_WEEK], got $runsPerWeek" }
    return round1(min(MILEAGE_STEP_MAX_KM, MILEAGE_STEP_PER_RUN_KM * runsPerWeek))
}

/** Options for [progressWeeklyKm]. Mirrors season.ts#ProgressOptions. */
@Serializable
data class ProgressOptions(val holdWeeks: Int? = null)

private fun checkHold(holdWeeks: Int) {
    require(holdWeeks in MILEAGE_HOLD_WEEKS_MIN..MILEAGE_HOLD_WEEKS_MAX) {
        "holdWeeks must be an integer in [$MILEAGE_HOLD_WEEKS_MIN, $MILEAGE_HOLD_WEEKS_MAX], got $holdWeeks"
    }
}

private fun checkKm(name: String, km: Double, positive: Boolean) {
    require(km.isFinite() && km >= 0 && !(positive && km == 0.0)) {
        "$name must be a ${if (positive) "positive" else "non-negative"} km value (got ${jsString(km)})"
    }
}

/**
 * Next week's distance in km (DRF4 ch. 4, 13): when the last holdWeeks weeks sit within half a step of the latest,
 * step up from the lowest of them; else hold at the latest. Never above [peakKm]; 0.1 km.
 * Mirrors season.ts#progressWeeklyKm.
 */
fun progressWeeklyKm(history: List<Double>, runsPerWeek: Int, peakKm: Double, opts: ProgressOptions = ProgressOptions()): Double {
    val hold = opts.holdWeeks ?: MILEAGE_HOLD_WEEKS
    checkHold(hold)
    checkKm("peakKm", peakKm, true)
    require(history.isNotEmpty()) { "history needs at least one week" }
    for (km in history) checkKm("history", km, false)
    val step = mileageStepKm(runsPerWeek)
    val latest = history.last()
    val tail = history.takeLast(hold)
    val band = LEVEL_BAND_STEP_FRACTION * step
    val held = tail.size == hold && tail.all { abs(it - latest) <= band }
    val next = if (held) tail.min() + step else latest
    return round1(min(peakKm, next))
}

/** The phase II ceiling: the lowest of phase I's last 3 weeks plus 16 km. Mirrors season.ts#phaseIICapKm. */
fun phaseIICapKm(phaseIWeeksKm: List<Double>): Double? {
    if (phaseIWeeksKm.isEmpty()) return null
    for (km in phaseIWeeksKm) checkKm("phaseIWeeksKm", km, false)
    return round1(phaseIWeeksKm.takeLast(PHASE_II_REFERENCE_WEEKS).min() + PHASE_II_MAX_ABOVE_PHASE_I_KM)
}

/** A marathon plan's weekly range. Mirrors season.ts#marathonWeeklyKmRange. */
@Serializable
data class MarathonWeeklyKmRange(val minKm: Double, val maxKm: Double)

/** A marathon plan's weekly range: 0.8-1.0 of peak (DRF4 ch. 16). Mirrors season.ts#marathonWeeklyKmRange. */
fun marathonWeeklyKmRange(peakKm: Double): MarathonWeeklyKmRange {
    checkKm("peakKm", peakKm, true)
    return MarathonWeeklyKmRange(round1(peakKm * MARATHON_WEEK_MIN_FRACTION), round1(peakKm * MARATHON_WEEK_MAX_FRACTION))
}

/** Inputs for [seasonSkeleton]. Mirrors season.ts#SeasonOptions. */
@Serializable
data class SeasonOptions(
    val startKm: Double,
    val runsPerWeek: Int,
    val peakKm: Double,
    val holdWeeks: Int? = null,
    val skipPhaseI: Boolean? = null,
    val startAtIII: Boolean? = null,
    val returningFromBreak: Boolean? = null
) {
    val allocation: DanielsAllocationOptions get() = DanielsAllocationOptions(skipPhaseI, startAtIII, returningFromBreak)
}

/** One week of a season skeleton. Mirrors season.ts#SeasonWeek. */
@Serializable
data class SeasonWeek(val weekNumber: Int, val danielsPhase: DanielsPhase, val phase: PlanPhase, val weeklyKm: Double)

/**
 * A season skeleton: week 1 is startKm (capped at peak); each later week is [progressWeeklyKm] of the weeks before;
 * phase II weeks never exceed [phaseIICapKm] (or startKm + 16 km without phase I). Mirrors season.ts#seasonSkeleton.
 */
fun seasonSkeleton(weeks: Int, opts: SeasonOptions): List<SeasonWeek> {
    val phases = allocateDanielsPhases(weeks, opts.allocation).weeks
    checkKm("startKm", opts.startKm, false)
    checkKm("peakKm", opts.peakKm, true)
    val hold = opts.holdWeeks ?: MILEAGE_HOLD_WEEKS
    checkHold(hold)
    mileageStepKm(opts.runsPerWeek)
    val phaseIKm = mutableListOf<Double>()
    val history = mutableListOf<Double>()
    return phases.mapIndexed { i, danielsPhase ->
        var km = if (i == 0) {
            round1(min(opts.peakKm, opts.startKm))
        } else {
            progressWeeklyKm(history, opts.runsPerWeek, opts.peakKm, ProgressOptions(hold))
        }
        if (danielsPhase == DanielsPhase.II) {
            km = min(km, phaseIICapKm(phaseIKm) ?: round1(opts.startKm + PHASE_II_MAX_ABOVE_PHASE_I_KM))
        }
        if (danielsPhase == DanielsPhase.I) phaseIKm.add(km)
        history.add(km)
        SeasonWeek(i + 1, danielsPhase, danielsToPlanPhase(danielsPhase), km)
    }
}
