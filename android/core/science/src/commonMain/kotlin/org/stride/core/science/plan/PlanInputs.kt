package org.stride.core.science.plan

import kotlin.math.max
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import org.stride.core.science.coach.thresholdOf
import org.stride.core.science.model.Activity
import org.stride.core.science.model.AthleteProfile
import org.stride.core.science.model.PlanKind
import org.stride.core.science.model.PlanPreferences
import org.stride.core.science.model.RaceGoal
import org.stride.core.science.util.DateKeys
import org.stride.core.science.util.jsRound
import org.stride.core.science.util.toFixed
import org.stride.core.science.vdot.MaximalEffort
import org.stride.core.science.vdot.ResolveVdotInput
import org.stride.core.science.vdot.VdotProfileInput
import org.stride.core.science.vdot.VdotSource
import org.stride.core.science.vdot.resolveCurrentVdot
import org.stride.core.science.vdot.vdotFromThresholdSpeed

/*
 * PLAN-026: what the Daniels builder needs from the athlete's history, read the same way on every surface: the VDOT
 * (resolver, else the profile threshold), the weekly km of the last 4 weeks (floored at 20 km) and the runs of the last
 * 30 days (the spike baseline). Pure: everything is relative to asOf. Mirrors packages/core/src/coach/plan-inputs.ts.
 */

/** Engineering default: a plan never starts below this weekly distance. */
const val PLAN_MIN_START_WEEKLY_KM = 20.0

private val RUN_TYPES = setOf("run", "trail_run", "treadmill_run")

/** Where the plan's VDOT came from: a resolver source, or the profile's threshold speed. Mirrors plan-inputs.ts#PlanVdotSource. */
@Serializable
enum class PlanVdotSource {
    @SerialName("race")
    RACE,

    @SerialName("time_trial")
    TIME_TRIAL,

    @SerialName("profile")
    PROFILE,

    @SerialName("training")
    TRAINING,

    @SerialName("threshold")
    THRESHOLD;

    companion object {
        fun of(source: VdotSource): PlanVdotSource = when (source) {
            VdotSource.RACE -> RACE
            VdotSource.TIME_TRIAL -> TIME_TRIAL
            VdotSource.PROFILE -> PROFILE
            VdotSource.TRAINING -> TRAINING
        }
    }
}

/** The history-derived inputs of [buildDanielsPlan]. Mirrors plan-inputs.ts#DanielsPlanInputs. */
@Serializable
data class DanielsPlanInputs(
    val vdot: Double,
    val vdotSource: PlanVdotSource,
    val recentWeeklyKm: Double,
    val measuredWeeklyKm: Double,
    val recentRuns: List<RecentRun>
)

/** A run as the inputs read it. Mirrors plan-inputs.ts#PlanHistoryRun; sportType is the schema's wire value. */
@Serializable
data class PlanHistoryRun(
    val date: String,
    val distanceM: Double,
    val sportType: String,
    /** The source marked it as a race. */
    val race: Boolean? = null
)

/** Activities as [PlanHistoryRun]s (local day, metres). Mirrors plan-inputs.ts#planHistoryRuns. */
fun planHistoryRuns(activities: List<Activity>): List<PlanHistoryRun> = activities.map { a ->
    PlanHistoryRun(
        date = DateKeys.toDateKey(a.startDateLocal ?: a.startDate),
        distanceM = a.distance,
        sportType = a.sportType.name.lowercase(),
        race = a.isRaceFlagged?.takeIf { it }
    )
}

/** The resolver's current VDOT the caller already has. */
@Serializable
data class GivenVdot(val vdot: Double? = null, val source: VdotSource? = null)

/** Arguments of [danielsPlanInputs]. Mirrors the params object of plan-inputs.ts#danielsPlanInputs. */
@Serializable
data class DanielsPlanInputsParams(
    val profile: AthleteProfile,
    val runs: List<PlanHistoryRun>,
    val asOf: String,
    val currentVdot: GivenVdot? = null,
    val trainingVdot: Double? = null
)

/** The builder inputs for an athlete as of asOf. Mirrors plan-inputs.ts#danielsPlanInputs. */
@Suppress("LoopWithTooManyJumpStatements") // mirrors the TS filter loop
fun danielsPlanInputs(params: DanielsPlanInputsParams): DanielsPlanInputs {
    val asOf = DateKeys.toDateKey(params.asOf)
    var vdot: Double? = null
    var vdotSource = PlanVdotSource.THRESHOLD
    val given = params.currentVdot
    val givenVdot = given?.vdot
    val givenSource = given?.source
    if (givenVdot != null && givenVdot > 0 && givenSource != null) {
        vdot = givenVdot
        vdotSource = PlanVdotSource.of(givenSource)
    } else {
        val res = resolveCurrentVdot(
            ResolveVdotInput(
                asOf = asOf,
                profile = params.profile.vdot?.let { VdotProfileInput(it, params.profile.anchorsUpdatedAt) },
                trainingVdot = params.trainingVdot
            )
        )
        val v = res.vdot
        val source = res.source
        if (v != null && v > 0 && source != null) {
            vdot = v
            vdotSource = PlanVdotSource.of(source)
        }
    }
    val planVdot = vdot ?: toFixed(vdotFromThresholdSpeed(thresholdOf(params.profile)), 1)

    val volumeStart = DateKeys.addDays(asOf, -(SEED_WINDOW_DAYS - 1))
    val spikeStart = DateKeys.addDays(asOf, -SINGLE_RUN_SPIKE_WINDOW_DAYS)
    var totalM = 0.0
    val recentRuns = mutableListOf<RecentRun>()
    for (r in params.runs) {
        if (r.sportType !in RUN_TYPES || !(r.distanceM > 0)) continue
        val day = DateKeys.toDateKey(r.date)
        if (day > asOf) continue
        if (day >= volumeStart) totalM += r.distanceM
        if (day >= spikeStart) recentRuns.add(RecentRun(day, jsRound(r.distanceM), r.race))
    }
    val measuredWeeklyKm = toFixed(totalM / 1000 / (SEED_WINDOW_DAYS / 7.0), 1)
    return DanielsPlanInputs(
        vdot = planVdot,
        vdotSource = vdotSource,
        recentWeeklyKm = max(PLAN_MIN_START_WEEKLY_KM, measuredWeeklyKm),
        measuredWeeklyKm = measuredWeeklyKm,
        recentRuns = recentRuns.sortedWith(compareBy<RecentRun> { it.date }.thenBy { it.distanceM })
    )
}

/** How the single-run spike baseline was given to the builder. Mirrors plan-inputs.ts#PlanSpikeBaseline. */
@Serializable
enum class PlanSpikeBaseline {
    @SerialName("recent-runs")
    RECENT_RUNS,

    @SerialName("longest-run")
    LONGEST_RUN,

    @SerialName("default")
    DEFAULT
}

/** [DanielsPlanParams] without the history-derived fields [buildAthletePlan] fills in. */
data class AthletePlanParams(
    val goal: RaceGoal,
    val startDate: String,
    val weeks: Int,
    val asOf: String,
    val planId: String,
    val preferences: PlanPreferences? = null,
    val kind: PlanKind? = null,
    val peakKm: Double? = null,
    val entry: DanielsAllocationOptions? = null,
    val importance: RaceImportance? = null,
    val recentRace: MaximalEffort? = null,
    val athleteContext: AthleteGuardrailContext? = null,
    val weekMaxKm: List<Double>? = null,
    /** #1219: the rest of a plan under way ([DanielsPlanParams.underWay]). */
    val underWay: Boolean? = null,
    /** #1219: see [DanielsPlanParams.extraLongRunsHistory]; by default the runs of the inputs. */
    val extraLongRunsHistory: ExtraLongRunsHistory? = null,
    /** #1219: see [DanielsPlanParams.extraLongRunsEnough]. */
    val extraLongRunsEnough: Boolean? = null,
    /** #1219: see [DanielsPlanParams.extraLongRunsNotUntil]. */
    val extraLongRunsNotUntil: String? = null,
    /** #1219: see [DanielsPlanParams.extraLongRunsKept]. */
    val extraLongRunsKept: Boolean? = null,
    /** #1219: see [DanielsPlanParams.extraLongRunsPaused]. */
    val extraLongRunsPaused: Boolean? = null,
    /** #1219: see [DanielsPlanParams.extraLongRunsDone]. */
    val extraLongRunsDone: ExtraLongRunsDone? = null
)

/** A built plan and the spike baseline it took. */
data class AthletePlan(val result: DanielsPlanResult, val baseline: PlanSpikeBaseline)

/**
 * [buildDanielsPlan] from [danielsPlanInputs], trying the spike baseline from most to least detailed (every run of
 * the last 30 days, then only the longest, then none) until the plan validates; throws the last error when all fail.
 * #1219: a break in the runs keeps longer long runs away for 14 days, as [AthletePlanParams.extraLongRunsNotUntil] does for
 * what only the caller knows. The plan keeps the day while it is ahead, also when it gets none, for the plan after it. So it
 * does for a longer long run of the plan it replaces ([AthletePlanParams.extraLongRunsDone]).
 * Mirrors plan-inputs.ts#buildAthletePlan.
 */
fun buildAthletePlan(inputs: DanielsPlanInputs, params: AthletePlanParams): AthletePlan {
    val history = params.extraLongRunsHistory ?: ExtraLongRunsHistory(
        inputs.recentRuns,
        minOf(DateKeys.toDateKey(params.asOf), DateKeys.addDays(params.startDate, -1))
    )
    val notUntil = listOfNotNull(waitAfterDaysOff(history), params.extraLongRunsNotUntil).maxOrNull()
    val base = DanielsPlanParams(
        goal = params.goal,
        preferences = params.preferences,
        vdot = inputs.vdot,
        recentWeeklyKm = inputs.recentWeeklyKm,
        startDate = params.startDate,
        weeks = params.weeks,
        asOf = params.asOf,
        planId = params.planId,
        kind = params.kind,
        peakKm = params.peakKm,
        entry = params.entry,
        importance = params.importance,
        recentRace = params.recentRace,
        athleteContext = params.athleteContext,
        weekMaxKm = params.weekMaxKm,
        underWay = params.underWay,
        extraLongRunsHistory = history,
        extraLongRunsEnough = params.extraLongRunsEnough,
        extraLongRunsNotUntil = notUntil,
        extraLongRunsKept = params.extraLongRunsKept,
        extraLongRunsPaused = params.extraLongRunsPaused,
        extraLongRunsDone = params.extraLongRunsDone
    )
    val longest = max(0.0, inputs.recentRuns.maxOfOrNull { it.distanceM } ?: 0.0)
    val steps = buildList {
        add(PlanSpikeBaseline.RECENT_RUNS to base.copy(recentRuns = inputs.recentRuns))
        if (longest > 0) add(PlanSpikeBaseline.LONGEST_RUN to base.copy(longestRecentRunM = longest))
        add(PlanSpikeBaseline.DEFAULT to base)
    }
    var last: RuntimeException? = null
    for ((baseline, p) in steps) {
        try {
            val result = buildDanielsPlan(p)
            val beside = afterReplacedLongRun(params.extraLongRunsDone, result.plan.startDate)?.notUntil
            val until = listOfNotNull(notUntil, beside).maxOrNull()?.takeIf { it > history.to }
            val waits = until != null && (params.preferences ?: params.goal.preferences)?.extraLongRuns == true
            return AthletePlan(if (waits) result.copy(plan = result.plan.copy(longRunsNotUntil = until)) else result, baseline)
        } catch (e: IllegalArgumentException) {
            last = e
        } catch (e: IllegalStateException) {
            last = e
        }
    }
    throw checkNotNull(last)
}
