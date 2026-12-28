package org.stride.core.shared.fitness

import org.stride.core.model.RaceGoal as ProfileRaceGoal
import org.stride.core.science.anchors.estimateAnchors
import org.stride.core.science.model.Activity
import org.stride.core.science.model.AthleteProfile
import org.stride.core.science.model.DailyLoad
import org.stride.core.science.model.PlanKind
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.plan.fitnessSeed
import org.stride.core.science.pmc.toDailyLoads
import org.stride.core.science.race.ResolvedRaceResult
import org.stride.core.science.vdot.PredictionContext
import org.stride.core.science.vdot.PredictionRace
import org.stride.core.science.vdot.RacePredictions
import org.stride.core.science.vdot.ResolveVdotInput
import org.stride.core.science.vdot.VdotCheckpoint
import org.stride.core.science.vdot.VdotHistory
import org.stride.core.science.vdot.VdotHistoryGoalInput
import org.stride.core.science.vdot.VdotHistoryInput
import org.stride.core.science.vdot.VdotProfileInput
import org.stride.core.science.vdot.goalDistanceM
import org.stride.core.science.vdot.predictRaces
import org.stride.core.science.vdot.predictionRangeAt
import org.stride.core.science.vdot.resolveCurrentVdot
import org.stride.core.science.vdot.toTrainingDay
import org.stride.core.science.vdot.vdotHistory
import org.stride.core.shared.race.VdotUserInputs
import org.stride.core.shared.race.toVdotInput

/*
 * The VDOT card's numbers (PLAN-065 on Android, IOS-045 on iOS): the resolver's current VDOT, the fused race
 * predictions and the VDOT history, from the same inputs the TS surfaces gather (`loadVdotInputs`,
 * `loadRacePredictionsView`, `loadVdotHistoryView`). Android's InsightsRepository and the iOS Fitness screen both call
 * these, so the two apps show the same card for the same stored rows.
 */

/**
 * One race estimate (PLAN-065): the fused median [timeSec] and its 80% interval [lowSec]..[highSec] from core:science
 * `predictRaces` (PLAN-005), whole seconds. The interval is null only when the fusion had nothing to fuse.
 */
data class FitnessRacePrediction(
    val label: String,
    val distanceM: Double,
    val timeSec: Double,
    val lowSec: Double? = null,
    val highSec: Double? = null
)

/** The VDOT card's inputs, computed: [currentVdot] is null with nothing to go on. */
data class FitnessVdot(
    /** The resolver's current VDOT (PLAN-004), else the profile or training estimate. */
    val currentVdot: Double?,
    /** 5k, 10k, half and marathon with their fused ranges (PLAN-005); empty without a race or an anchor. */
    val predictions: List<FitnessRacePrediction>,
    /** The VDOT step history with its evidence, the band to race day and the shared axis. */
    val history: VdotHistory
)

/** The goal race: the saved race plan's goal, else the profile's race goal; null without one. */
fun fitnessVdotGoal(plan: TrainingPlan?, profileGoal: ProfileRaceGoal?): VdotHistoryGoalInput? {
    val planGoal = plan?.goal?.takeIf { plan.kind != PlanKind.BUILD && !it.date.isNullOrEmpty() }
    if (planGoal != null) {
        val m = goalDistanceM(planGoal)
        if (m > 0) return VdotHistoryGoalInput(m, planGoal.date, planGoal.goalTimeSec, planGoal.name)
    }
    val goal = profileGoal ?: return null
    return VdotHistoryGoalInput(goal.distanceM, goal.date, goal.targetTimeSec)
}

/**
 * The resolver input, the fused race predictions, the goal and the VDOT history the VDOT card (and the Progress hub's
 * metric tiles, NAV-002) read: the same gathering as the TS `loadVdotInputs`, `loadRacePredictionsView` and
 * `loadVdotHistoryView`.
 */
data class VdotSources(
    val inputs: ResolveVdotInput,
    val predictions: RacePredictions,
    val goal: VdotHistoryGoalInput?,
    val history: VdotHistory
)

/** What the resolver reads as of [asOf], from the same rows as [vdotSources]. */
@Suppress("LongParameterList") // the stored rows, one argument each
private fun resolverInputs(
    activities: List<Activity>,
    profile: AthleteProfile,
    races: List<ResolvedRaceResult>,
    dailyLoads: List<DailyLoad>,
    asOf: String,
    user: VdotUserInputs
) = ResolveVdotInput(
    asOf = asOf,
    races = races.map { it.toVdotInput(user) },
    timeTrials = user.timeTrials,
    profile = profile.vdot?.let { VdotProfileInput(it, profile.anchorsUpdatedAt) },
    trainingVdot = fitnessSeed(activities, asOf)?.vdot,
    dailyLoads = dailyLoads.map { it.toTrainingDay() }
)

/** The resolver's VDOT, else the profile's, else an estimate from training; null with nothing to go on. */
private fun currentVdot(inputs: ResolveVdotInput, activities: List<Activity>, profile: AthleteProfile): Double? =
    resolveCurrentVdot(inputs).vdot ?: profile.vdot ?: estimateAnchors(activities).vdot

/** [FitnessVdot.currentVdot] alone, for a page that shows no prediction and no history. */
fun currentVdot(
    activities: List<Activity>,
    profile: AthleteProfile,
    races: List<ResolvedRaceResult>,
    asOf: String,
    user: VdotUserInputs = VdotUserInputs()
): Double? = currentVdot(resolverInputs(activities, profile, races, toDailyLoads(activities, profile), asOf, user), activities, profile)

/**
 * [VdotSources] as of [asOf] (YYYY-MM-DD) from every stored activity (as core:science activities), the resolved
 * profile, the resolved race results (the user's verdicts win), the saved plan (goal and checkpoints) and the
 * profile's race goal. [weeks] is the history window (null: the engine default). [user] holds the time trials and race
 * conditions the athlete typed in; the time trials feed the resolver, the history and the
 * predictions, the conditions the resolver and the history, as on web.
 */
@Suppress("LongParameterList") // the stored rows the card reads, one argument each
fun vdotSources(
    activities: List<Activity>,
    profile: AthleteProfile,
    races: List<ResolvedRaceResult>,
    plan: TrainingPlan?,
    profileGoal: ProfileRaceGoal?,
    asOf: String,
    weeks: Double? = null,
    user: VdotUserInputs = VdotUserInputs()
): VdotSources {
    val dailyLoads = toDailyLoads(activities, profile)
    val inputs = resolverInputs(activities, profile, races, dailyLoads, asOf, user)
    val predictions = predictRaces(
        PredictionContext(
            profile = profile,
            raceResults = races.map {
                PredictionRace(it.activityId, it.date, it.name, it.distance, it.movingTime, it.vdot, it.isRace, it.decidedBy)
            },
            asOfDate = asOf,
            dailyLoads = dailyLoads,
            timeTrials = user.timeTrials
        )
    )
    val goal = fitnessVdotGoal(plan, profileGoal)
    val history = vdotHistory(
        VdotHistoryInput(
            asOf = inputs.asOf,
            races = inputs.races,
            timeTrials = inputs.timeTrials,
            profile = inputs.profile,
            trainingVdot = inputs.trainingVdot,
            dailyLoads = inputs.dailyLoads,
            weeks = weeks,
            checkpoints = plan?.checkpoints.orEmpty().map { VdotCheckpoint(it.date, it.from, it.to, it.reason) },
            goal = goal,
            prediction = goal?.let { predictionRangeAt(predictions, it.distanceM) }
        )
    )
    return VdotSources(inputs, predictions, goal, history)
}

/** The VDOT card's numbers as of [asOf] from the stored rows ([vdotSources]). */
@Suppress("LongParameterList") // the stored rows the card reads, one argument each
fun fitnessVdot(
    activities: List<Activity>,
    profile: AthleteProfile,
    races: List<ResolvedRaceResult>,
    plan: TrainingPlan?,
    profileGoal: ProfileRaceGoal?,
    asOf: String,
    user: VdotUserInputs = VdotUserInputs()
): FitnessVdot {
    val sources = vdotSources(activities, profile, races, plan, profileGoal, asOf, user = user)
    val rows = sources.predictions.predictions.map { p ->
        FitnessRacePrediction(p.label, p.meters, p.range?.medianSec ?: p.vdotTimeSec, p.range?.lowSec, p.range?.highSec)
    }
    return FitnessVdot(currentVdot(sources.inputs, activities, profile), rows, sources.history)
}
