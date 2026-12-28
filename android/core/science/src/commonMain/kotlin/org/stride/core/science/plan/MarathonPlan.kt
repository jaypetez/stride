package org.stride.core.science.plan

import kotlin.math.max
import kotlin.math.min
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import org.stride.core.science.util.jsRound
import org.stride.core.science.util.toFixed

/*
 * Daniels' 2Q marathon programme (PLAN-024, DRF4 ch. 16, Table 16.3): Q1 in the long-run slot rotates M run ->
 * T-L-T -> long run, Q2 mid-week rotates T -> I+R -> T; weekly km 0.8-1.0 of the peak; the long run aims for 32 km
 * (Fokkema et al. 2020); training VDOT goal - 2, +1, +1 by thirds, never above current.
 * Mirrors packages/core/src/coach/marathon-plan.ts.
 */

const val MARATHON_2Q_WEEKS = 18
const val MARATHON_2Q_MIN_RUNNING_WEEKS = 6

/** Engineering default: base weeks before the 2Q weeks when the runner lacks 6 weeks of running. */
const val MARATHON_MIN_BASE_WEEKS = 3

/** Base weeks after a break of 4+ weeks (DRF4 ch. 10). */
const val MARATHON_BASE_WEEKS_AFTER_BREAK = 4

/** What Q1 (the long-run slot) holds. Mirrors marathon-plan.ts#MarathonQ1. */
@Serializable
enum class MarathonQ1 {
    M,
    TLT,

    @SerialName("long")
    LONG
}

/** What Q2 (mid-week) holds. Mirrors marathon-plan.ts#MarathonQ2. */
@Serializable
enum class MarathonQ2 {
    T,
    IR
}

val MARATHON_Q1_ROTATION: List<MarathonQ1> = listOf(MarathonQ1.M, MarathonQ1.TLT, MarathonQ1.LONG)
val MARATHON_Q2_ROTATION: List<MarathonQ2> = listOf(MarathonQ2.T, MarathonQ2.IR, MarathonQ2.T)

/** Engineering default: each 2Q week's distance as a fraction of the peak, by Q1 (the T-L-T week is the deload). */
val MARATHON_2Q_WEEK_FRACTION: Map<MarathonQ1, Double> = mapOf(
    MarathonQ1.M to MARATHON_WEEK_MAX_FRACTION,
    MarathonQ1.TLT to MARATHON_WEEK_MIN_FRACTION,
    MarathonQ1.LONG to MARATHON_WEEK_MAX_FRACTION
)

/** Library ids of the 2Q sessions. Mirrors marathon-plan.ts#MARATHON_2Q_SESSIONS. */
object Marathon2QSessions {
    const val MT = "COMBO-MT"
    const val SPLIT_M = "COMBO-SPLITM"
    const val TLT = "COMBO-TLT"
    const val IR = "COMBO-IR"
}

/** From this weekly volume the M week's combination is the split M run. */
const val MARATHON_SPLIT_M_FROM_KM = 114.0

const val MARATHON_LONG_RUN_MIN_M = 30_000.0
const val MARATHON_LONG_RUN_MAX_M = 35_000.0

/** Engineering default: the long run aims for 32 km. */
const val MARATHON_LONG_RUN_TARGET_M = 32_000.0

/** Engineering default (weak evidence): 30 km runs in the last 12 weeks, 2-5. */
const val MARATHON_LONG_30K_COUNT = 3
const val MARATHON_LONG_30K_COUNT_MIN = 2
const val MARATHON_LONG_30K_COUNT_MAX = 5
const val MARATHON_LONG_30K_WINDOW_WEEKS = 12
const val MARATHON_LONG_30K_LAST_MIN_WEEKS_OUT = 3
const val MARATHON_READINESS_LONG_RUN_M = 25_000.0
const val MARATHON_READINESS_WINDOW_WEEKS = 10
const val MARATHON_GOAL_VDOT_OFFSET = 2.0
const val MARATHON_VDOT_STEP = 1.0
const val MARATHON_VDOT_THIRD_WEEKS = 6

/** Engineering default: from this peak weekly km a marathoner is in the performance tier. */
const val MARATHON_PERFORMANCE_TIER_KM = 65.0

/** One 2Q week. Mirrors marathon-plan.ts#Marathon2QWeek. */
@Serializable
data class Marathon2QWeek(val weeksToRace: Int, val q1: MarathonQ1, val q2: MarathonQ2, val fraction: Double)

/**
 * The 2Q week [weeksToRace] weeks out (1 = race week). With [extraLongRuns] (#1219) the M run week and the lighter T-L-T
 * week swap places, so the week after each long run week is the lighter one. Mirrors marathon-plan.ts#marathon2QWeek.
 */
fun marathon2QWeek(weeksToRace: Int, extraLongRuns: Boolean = false): Marathon2QWeek {
    require(weeksToRace >= 1) { "weeksToRace must be a positive integer, got $weeksToRace" }
    val turn = (((MARATHON_2Q_WEEKS - weeksToRace) % 3) + 3) % 3
    val k = if (extraLongRuns && turn < 2) 1 - turn else turn
    val q1 = MARATHON_Q1_ROTATION[k]
    return Marathon2QWeek(weeksToRace, q1, MARATHON_Q2_ROTATION[k], MARATHON_2Q_WEEK_FRACTION.getValue(q1))
}

/**
 * Base weeks before the 2Q weeks: the weeks beyond 18, and at least 3 (4 after a break) for an untrained runner;
 * never the whole plan. Mirrors marathon-plan.ts#marathonBaseWeeks.
 */
fun marathonBaseWeeks(weeks: Int, entry: DanielsAllocationOptions = DanielsAllocationOptions()): Int {
    require(weeks >= 1) { "weeks must be a positive integer, got $weeks" }
    val fromBreak = entry.returningFromBreak == true
    val trained = !fromBreak && (entry.skipPhaseI == true || entry.startAtIII == true)
    val floor = if (fromBreak) {
        MARATHON_BASE_WEEKS_AFTER_BREAK
    } else if (trained) {
        0
    } else {
        MARATHON_MIN_BASE_WEEKS
    }
    return min(weeks - 1, max(weeks - MARATHON_2Q_WEEKS, floor))
}

/**
 * Training VDOT [weeksToRace] weeks out: min(current, goal - 2), +1 from 12 weeks out, +1 from 6; never above
 * current; 0.1. Mirrors marathon-plan.ts#marathonTrainingVdot.
 */
fun marathonTrainingVdot(weeksToRace: Int, currentVdot: Double, goalVdot: Double? = null): Double {
    require(weeksToRace >= 1) { "weeksToRace must be a positive integer, got $weeksToRace" }
    val goal = if (goalVdot != null && goalVdot > 0) goalVdot else currentVdot
    val start = min(currentVdot, goal - MARATHON_GOAL_VDOT_OFFSET)
    val thirds = when {
        weeksToRace > 2 * MARATHON_VDOT_THIRD_WEEKS -> 0
        weeksToRace > MARATHON_VDOT_THIRD_WEEKS -> 1
        else -> 2
    }
    return toFixed(min(currentVdot, start + thirds * MARATHON_VDOT_STEP), 1)
}

/** The 30 km run count, clamped to 2-5 (default 3). Mirrors marathon-plan.ts#marathonLong30kCount. */
fun marathonLong30kCount(count: Double? = null): Int {
    if (count == null || !count.isFinite()) return MARATHON_LONG_30K_COUNT
    return min(MARATHON_LONG_30K_COUNT_MAX.toDouble(), max(MARATHON_LONG_30K_COUNT_MIN.toDouble(), jsRound(count))).toInt()
}

/**
 * Weeks-to-race of the long-E weeks whose long run may reach 30 km: the latest [count] long weeks at least 4 weeks
 * out, within [twoQWeeks]. Mirrors marathon-plan.ts#marathonLong30kWeeks.
 */
fun marathonLong30kWeeks(twoQWeeks: Int, count: Int = MARATHON_LONG_30K_COUNT): List<Int> {
    val out = mutableListOf<Int>()
    for (w in MARATHON_LONG_30K_LAST_MIN_WEEKS_OUT + 1..twoQWeeks) {
        if (out.size >= count) break
        if (marathon2QWeek(w).q1 == MarathonQ1.LONG) out.add(w)
    }
    return out
}

/** The plan's volume tier. Mirrors marathon-plan.ts#MarathonVolumeTier. */
@Serializable
enum class MarathonVolumeTier {
    @SerialName("low")
    LOW,

    @SerialName("standard")
    STANDARD,

    @SerialName("performance")
    PERFORMANCE
}

fun marathonVolumeTier(peakKm: Double, lowVolumeKm: Double): MarathonVolumeTier = when {
    peakKm < lowVolumeKm -> MarathonVolumeTier.LOW
    peakKm >= MARATHON_PERFORMANCE_TIER_KM -> MarathonVolumeTier.PERFORMANCE
    else -> MarathonVolumeTier.STANDARD
}
