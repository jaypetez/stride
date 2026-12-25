package org.stride.core.shared.today

import org.stride.core.science.model.PlanDay
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.model.WorkoutType
import org.stride.core.science.plan.planDayDate

/**
 * The plan as the screens may show it while check-ins are in force: [adapted] is the plan after the illness rules (the
 * stored one when [ill] is false) and [pain] the one the pain check-in proposes, null without one. A day either of them
 * rests is a rest day; a day both run keeps the illness version, or [pain]'s when that is no longer. Nothing is saved and
 * no running is added.
 */
fun planAfterCheckIns(adapted: TrainingPlan?, pain: TrainingPlan?, ill: Boolean): TrainingPlan? {
    if (adapted == null || pain == null) return adapted
    val eased = pain.weeks.flatMap { w -> w.days.map { planDayDate(pain, w, it) to it } }.toMap()
    return adapted.copy(
        weeks = adapted.weeks.map { w ->
            w.copy(
                days = w.days.map { day ->
                    val other = eased[planDayDate(adapted, w, day)]
                    val rests = other != null && other.sessions.all { it.type == WorkoutType.REST }
                    val takesPain = rests || !ill || (other != null && other.seconds() <= day.seconds())
                    if (other != null && takesPain) other else day
                }
            )
        }
    )
}

private fun PlanDay.seconds(): Double = sessions.sumOf { it.targetDurationSec ?: 0.0 }
