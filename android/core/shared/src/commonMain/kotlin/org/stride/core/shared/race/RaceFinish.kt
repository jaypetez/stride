package org.stride.core.shared.race

import kotlin.math.abs
import kotlinx.serialization.Serializable
import org.stride.core.science.coach.resolveRaceDistanceM
import org.stride.core.science.model.RaceGoal
import org.stride.core.science.model.TrainingPlan

/** The finished race, from the runner's own run. The official time may differ, and the screen says so. */
@Serializable
data class RaceFinish(
    val raceName: String,
    val eventName: String?,
    val raceDateText: String,
    val timeSec: Double,
    val timeText: String,
    val distanceText: String,
    val paceText: String,
    /** "1:19 faster than your goal"; null without a goal time, or when the run was not the full distance. */
    val goalText: String?,
    /** At or under the goal time. */
    val goalMet: Boolean,
    /** The run covered the race distance; a shorter one may be a race that was stopped. */
    val fullDistance: Boolean
)

object RaceFinishes {
    /** Engineering default: a watch that measured this much less still ran the whole race. */
    const val MIN_DISTANCE_SHARE = 0.98

    /** Null when the run has no time or distance. */
    fun build(plan: TrainingPlan, timeSec: Double, distanceM: Double, imperial: Boolean): RaceFinish? {
        if (!(timeSec > 0) || !(distanceM > 0)) return null
        val raceM = resolveRaceDistanceM(plan.goal)
        val whole = distanceM >= raceM * MIN_DISTANCE_SHARE
        val goal = plan.goal.goalTimeSec?.takeIf { it > 0 && whole }
        return RaceFinish(
            raceName = RaceText.raceName(plan.goal, raceM, imperial),
            eventName = plan.goal.name,
            raceDateText = plan.goal.date?.let(RaceText::date).orEmpty(),
            timeSec = timeSec,
            timeText = RaceText.time(timeSec),
            distanceText = RaceText.distance(distanceM, imperial),
            paceText = RaceText.averagePace(timeSec, distanceM, imperial),
            goalText = goal?.let { goalText(it - timeSec) },
            goalMet = goal != null && timeSec <= goal,
            fullDistance = whole
        )
    }

    private fun goalText(gapSec: Double): String =
        if (abs(gapSec) < 1) "Exactly your goal time" else "${RaceText.gap(gapSec)} your goal"
}

/** "Marathon", "15 km race": the race by its distance, in km. */
fun raceNameOf(goal: RaceGoal, imperial: Boolean = false): String = RaceText.raceName(goal, resolveRaceDistanceM(goal), imperial)
