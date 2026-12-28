package org.stride.core.shared.race

import kotlin.math.abs
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import org.stride.core.science.model.RaceGoal
import org.stride.core.science.vdot.RacePredictions
import org.stride.core.science.vdot.assessGoal

/** Where the time being paced for comes from. The screens always say which one is in use. */
@Serializable
enum class RaceTargetSource {
    @SerialName("goal")
    GOAL,

    @SerialName("prediction")
    PREDICTION,

    /** A time the runner set themselves. */
    @SerialName("chosen")
    CHOSEN
}

/** The finish time to pace and fuel for. */
@Serializable
data class RaceTarget(
    val sec: Double,
    val source: RaceTargetSource,
    /** The goal is rated out of reach for now: it is only used when the runner picks it. */
    val goalTooFast: Boolean
)

object RaceTargets {
    private const val SAME_SEC = 0.5

    fun isTooFast(goal: RaceGoal, predictions: RacePredictions): Boolean = assessGoal(goal, predictions).rating == "unrealistic"

    /**
     * The runner's own choice ([chosenSec]) first; else the goal, unless it is [goalTooFast]; else the prediction. Null
     * when there is nothing to pace for.
     */
    fun choose(chosenSec: Double?, goalSec: Double?, goalTooFast: Boolean, predictedSec: Double?): RaceTarget? {
        fun same(a: Double?, b: Double?) = a != null && b != null && abs(a - b) < SAME_SEC
        val source = when {
            same(chosenSec, goalSec) -> RaceTargetSource.GOAL
            same(chosenSec, predictedSec) -> RaceTargetSource.PREDICTION
            chosenSec != null -> RaceTargetSource.CHOSEN
            goalSec != null && !(goalTooFast && predictedSec != null) -> RaceTargetSource.GOAL
            predictedSec != null -> RaceTargetSource.PREDICTION
            else -> return null
        }
        val sec = when (source) {
            RaceTargetSource.CHOSEN -> chosenSec
            RaceTargetSource.GOAL -> goalSec
            RaceTargetSource.PREDICTION -> predictedSec
        }
        return sec?.let { RaceTarget(it, source, goalTooFast) }
    }
}
