package org.stride.core.data.plan

import org.stride.core.data.race.raceDate
import org.stride.core.science.model.PlanProgress
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.model.WorkoutType
import org.stride.core.science.plan.planSessions
import org.stride.core.shared.today.ranKeys

/** The race of this saved plan was run, by the rule that leaves a day already run out of a hold ([ranKeys]). */
fun TrainingPlan.raceRun(progress: PlanProgress?): Boolean {
    val date = raceDate() ?: return false
    val ran = ranKeys(this, progress)
    return planSessions(this).any { it.date == date && it.session.type == WorkoutType.RACE && it.key in ran }
}

/** A check-in holds a race on [raceDate] that is still to be run: no surface sends the runner to it. [saved] as in [raceHold]. */
fun CheckInHoldState.holdsRace(saved: TrainingPlan?, progress: PlanProgress?, raceDate: String, today: String): Boolean {
    val run = saved?.raceDate() == raceDate && saved.raceRun(progress)
    return !run && raceHold(saved, raceDate, today)?.coversRace == true
}
