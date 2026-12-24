package org.stride.core.shared.widget

import org.stride.core.model.RaceGoal as ProfileGoal
import org.stride.core.science.model.PlanKind
import org.stride.core.science.model.RaceDistance
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.util.DateKeys
import org.stride.core.shared.plan.PlanViews
import org.stride.core.shared.profile.ProfileRaceDistance

/**
 * The race countdown (the Android revamp's race widget): how many days are left, and what the race is. The race is the
 * saved plan's goal, else the profile's; the texts are the plan screen's, so the two agree.
 */
data class RaceCountdown(
    /** The race date (YYYY-MM-DD). */
    val raceDate: String,
    /** Whole days left; 0 on race day. */
    val daysToGo: Int,
    /** The race's own name, when the goal has one. */
    val name: String?,
    /** The distance's wire name ("5k", "10k", "half", "marathon", "custom"). */
    val distance: String,
    /** A custom race's distance, "15.0 km"; null for the standard ones. */
    val customDistanceText: String?,
    /** The goal time, "1:45:00"; null without one, and when [halted]. */
    val goalTimeText: String?,
    /** The plan week holding today, 1-based; null outside the plan, without one, and when [halted]. */
    val weekNumber: Int?,
    /** The plan's weeks, with [weekNumber]. */
    val weekCount: Int?,
    /** The safety layer stopped coaching today: count the days, but cheer nobody on. */
    val halted: Boolean
)

object RaceCountdowns {
    /** The countdown on [today], or null with no race date or once the race is over. */
    fun build(today: String, plan: TrainingPlan?, profileGoal: ProfileGoal?, imperial: Boolean, halted: Boolean): RaceCountdown? {
        val goal = planGoal(plan, imperial) ?: profileGoal?.let { profileGoal(it, imperial) } ?: return null
        val days = DateKeys.daysBetween(today, goal.date)
        if (days < 0) return null
        val week = plan?.weeks?.firstOrNull { w -> w.days.any { it.date == today } }?.weekNumber?.takeIf { goal.fromPlan && !halted }
        return RaceCountdown(
            raceDate = DateKeys.toDateKey(goal.date),
            daysToGo = days,
            name = goal.name?.takeIf { it.isNotBlank() },
            distance = goal.distance,
            customDistanceText = goal.customDistanceText,
            goalTimeText = goal.goalTimeSec?.takeIf { !halted }?.let(PlanViews::duration),
            weekNumber = week,
            weekCount = week?.let { plan?.weeks?.size },
            halted = halted
        )
    }

    private class Goal(
        val date: String,
        val name: String?,
        val distance: String,
        val customDistanceText: String?,
        val goalTimeSec: Double?,
        val fromPlan: Boolean
    )

    /** The plan's race; a build plan has none. */
    private fun planGoal(plan: TrainingPlan?, imperial: Boolean): Goal? {
        val goal = plan?.takeIf { it.kind != PlanKind.BUILD }?.goal ?: return null
        val date = goal.date ?: return null
        val custom = goal.customDistanceM?.takeIf { goal.distance == RaceDistance.CUSTOM }
        return Goal(date, goal.name, goal.distance.wire, custom?.let { distanceText(it, imperial) }, goal.goalTimeSec, fromPlan = true)
    }

    private fun profileGoal(goal: ProfileGoal, imperial: Boolean): Goal {
        val known = ProfileRaceDistance.of(goal.distanceM)
        return Goal(
            date = goal.date,
            name = null,
            distance = known?.key ?: RaceDistance.CUSTOM.wire,
            customDistanceText = if (known == null) distanceText(goal.distanceM, imperial) else null,
            goalTimeSec = goal.targetTimeSec,
            fromPlan = false
        )
    }

    private fun distanceText(metres: Double, imperial: Boolean) = PlanViews.distanceWithUnit(metres, imperial, 1)
}
