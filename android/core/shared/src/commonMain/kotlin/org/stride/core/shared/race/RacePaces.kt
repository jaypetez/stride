package org.stride.core.shared.race

import org.stride.core.science.coach.resolveRaceDistanceM
import org.stride.core.science.model.PmcPoint
import org.stride.core.science.model.RaceGoal
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.vdot.PredictionAt
import org.stride.core.science.vdot.RacePredictions
import org.stride.core.science.vdot.predictionRangeAt

/** The splits and the time they are for. */
data class PacedRace(val target: RaceTarget, val outcome: RaceDayOutcome)

/** The race of [plan] and what is predicted for it: what every target and split starts from. */
class RaceBasis private constructor(private val plan: TrainingPlan, private val goal: RaceGoal, private val predictions: RacePredictions) {
    private val prediction: PredictionAt? = predictionRangeAt(predictions, resolveRaceDistanceM(goal))

    /** What to pace and fuel for: the runner's [chosenSec], else [RaceTargets.choose]'s default. */
    fun target(chosenSec: Double?): RaceTarget? =
        RaceTargets.choose(chosenSec, goal.goalTimeSec, RaceTargets.isTooFast(goal, predictions), prediction?.medianSec)

    /**
     * The splits for what the runner entered; null when there is no time to pace for. [form] is today's, as `formOnDay`.
     * [imperial] is the app's own, for a runner who did not choose km or miles here.
     */
    fun pace(inputs: RacePlanInputs, form: PmcPoint?, imperial: Boolean): PacedRace? {
        val target = target(inputs.targetSec) ?: return null
        val outcome = RaceDays.build(
            RaceDayRequest(
                goal = goal,
                targetSec = target.sec,
                imperial = inputs.mileSplits ?: imperial,
                strategy = inputs.strategy,
                profile = inputs.course,
                conditions = inputs.conditions,
                plan = plan,
                form = form,
                prediction = prediction
            )
        )
        return PacedRace(target, outcome)
    }

    companion object {
        /** Null for a plan without a race. */
        fun of(plan: TrainingPlan, predictions: RacePredictions): RaceBasis? =
            raceDayGoal(plan)?.let { RaceBasis(plan, it, predictions) }
    }
}
