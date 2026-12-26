package org.stride.core.science.plan

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import org.stride.core.science.coach.RECENT_LONG_RUN_MIN_KM
import org.stride.core.science.coach.resolveRaceDistanceM
import org.stride.core.science.model.PlanProgress
import org.stride.core.science.model.PlanSessionStatus
import org.stride.core.science.model.StepIntensity
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.model.WorkoutType
import org.stride.core.science.util.DateKeys
import org.stride.core.science.util.jsRound

/*
 * Long-run progress toward a goal race: what was really run, and what the plan still holds. It only reports: nothing
 * here changes a plan. Mirrors packages/core/src/coach/long-runs.ts.
 */

/** Engineering default: long runs are counted over the last 12 weeks. */
const val LONG_RUN_WINDOW_WEEKS = 12

/** Engineering default: a run counts from this share of the threshold (29.8 km counts as a 30 km run). */
const val LONG_RUN_TOLERANCE = 0.99

private val LONG_RUN_TYPES = setOf("run", "trail_run", "treadmill_run")

/** Arguments of [longRunProgress]. Mirrors long-runs.ts#LongRunProgressInput. */
@Serializable
data class LongRunProgressInput(
    val plan: TrainingPlan,
    val runs: List<PlanHistoryRun>,
    /** The plan's matched progress; without it no planned session counts as done. */
    val progress: PlanProgress? = null,
    val asOf: String
)

/** Mirrors long-runs.ts#LongRunProgress. */
@Serializable
data class LongRunProgress(
    val asOf: String,
    val windowStart: String,
    /** What counts as a long run: 30 km for a marathon, else 14 km. */
    val thresholdM: Double,
    val longestM: Double?,
    val longestDate: String?,
    /** Runs in the window at or over the threshold. */
    val count: Int,
    /** Planned sessions at or over the threshold still to come (the race excluded). */
    val plannedCount: Int,
    val plannedLongestM: Double?,
    /** Planned marathon-pace seconds of the sessions completed so far. */
    val marathonPaceDoneSec: Double,
    /** Planned marathon-pace seconds of the whole plan (the race excluded). */
    val marathonPacePlannedSec: Double
)

/** The marathon plan's 30 km, else the planner's 14 km. Mirrors long-runs.ts#longRunThresholdM. */
fun longRunThresholdM(distanceM: Double): Double =
    if (taperDistanceClass(distanceM) == TaperDistance.MARATHON) MARATHON_LONG_RUN_MIN_M else RECENT_LONG_RUN_MIN_KM * 1000.0

/** Long runs done and still planned, and time at marathon pace. Mirrors long-runs.ts#longRunProgress. */
fun longRunProgress(input: LongRunProgressInput): LongRunProgress {
    val asOf = DateKeys.toDateKey(input.asOf)
    val windowStart = DateKeys.addDays(asOf, -(LONG_RUN_WINDOW_WEEKS * 7 - 1))
    val thresholdM = longRunThresholdM(resolveRaceDistanceM(input.plan.goal))
    fun counts(m: Double) = m >= thresholdM * LONG_RUN_TOLERANCE

    val runs = input.runs.map { DateKeys.toDateKey(it.date) to it }
        .filter { (date, r) -> r.sportType in LONG_RUN_TYPES && date in windowStart..asOf && r.distanceM > 0 }
    val longest = runs.map { (date, r) -> date to jsRound(r.distanceM) }
        .maxWithOrNull(compareBy<Pair<String, Double>> { it.second }.thenBy { it.first })

    val statusByKey = input.progress?.takeIf { it.planId == input.plan.id }?.entries.orEmpty()
        .associate { sessionKey(it.date, it.index) to it.status }
    var plannedCount = 0
    var plannedLongestM: Double? = null
    var doneSec = 0.0
    var plannedSec = 0.0
    for (p in planSessions(input.plan)) {
        if (p.session.type == WorkoutType.RACE || p.session.type == WorkoutType.CROSS_TRAINING) continue
        val status = statusByKey[p.key]
        val mSec = p.session.steps?.let { sessionTotals(it).byIntensity.getValue(StepIntensity.M).durationSec } ?: 0.0
        plannedSec += mSec
        if (status == PlanSessionStatus.COMPLETED) doneSec += mSec
        val m = jsRound(p.session.targetDistanceM ?: 0.0)
        if (p.date >= asOf && status == null && m > 0) {
            if (counts(m)) plannedCount++
            plannedLongestM = maxOf(m, plannedLongestM ?: m)
        }
    }
    return LongRunProgress(
        asOf = asOf,
        windowStart = windowStart,
        thresholdM = thresholdM,
        longestM = longest?.second,
        longestDate = longest?.first,
        count = runs.count { (_, r) -> counts(r.distanceM) },
        plannedCount = plannedCount,
        plannedLongestM = plannedLongestM,
        marathonPaceDoneSec = doneSec,
        marathonPacePlannedSec = plannedSec
    )
}

/** Where the longest run of the last weeks comes from. Mirrors long-runs.ts#LongRunReadiness.basis. */
@Serializable
enum class LongRunBasis {
    @SerialName("planned")
    PLANNED,

    @SerialName("done")
    DONE
}

/** The longest run of a marathon's last weeks. Mirrors long-runs.ts#LongRunReadiness. */
@Serializable
data class LongRunReadiness(
    /** First day of the [MARATHON_READINESS_WINDOW_WEEKS] weeks that end on race day. */
    val windowStart: String,
    /** Planned while the plan still holds a longer run than any done in the window, else done. */
    val basis: LongRunBasis,
    /** That run, whole metres; null when nothing was run and nothing is left. */
    val longestM: Double?,
    /** Under the [MARATHON_READINESS_LONG_RUN_M] the marathon builder warns below. */
    val isShort: Boolean
)

/**
 * Whether the longest run before a marathon is short, by what was really run once the plan holds nothing longer. Null
 * without a race date. It only reports: no caller may turn it into a longer run than the plan holds. Mirrors
 * long-runs.ts#longRunReadiness.
 */
fun longRunReadiness(input: LongRunProgressInput): LongRunReadiness? {
    val asOf = DateKeys.toDateKey(input.asOf)
    val raceDate = DateKeys.toDateKey(input.plan.goal.date?.takeIf { it.isNotEmpty() } ?: return null)
    val windowStart = DateKeys.addDays(raceDate, -(MARATHON_READINESS_WINDOW_WEEKS * 7 - 1))
    fun inWindow(date: String) = date >= windowStart && date < raceDate

    val done = input.runs.filter { it.sportType in LONG_RUN_TYPES }
        .filter { r -> DateKeys.toDateKey(r.date).let { inWindow(it) && it <= asOf } }
        .maxOfOrNull { jsRound(it.distanceM) } ?: 0.0
    val settled = input.progress?.takeIf { it.planId == input.plan.id }?.entries.orEmpty().map { sessionKey(it.date, it.index) }.toSet()
    val planned = planSessions(input.plan)
        .filter { it.session.type != WorkoutType.RACE && it.session.type != WorkoutType.CROSS_TRAINING }
        .filter { inWindow(it.date) && it.date >= asOf && it.key !in settled }
        .maxOfOrNull { jsRound(it.session.targetDistanceM ?: 0.0) } ?: 0.0
    return LongRunReadiness(
        windowStart = windowStart,
        basis = if (planned > done) LongRunBasis.PLANNED else LongRunBasis.DONE,
        longestM = maxOf(done, planned).takeIf { it > 0 },
        isShort = planned < MARATHON_READINESS_LONG_RUN_M && done < MARATHON_READINESS_LONG_RUN_M * LONG_RUN_TOLERANCE
    )
}
