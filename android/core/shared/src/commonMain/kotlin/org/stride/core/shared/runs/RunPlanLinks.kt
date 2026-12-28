package org.stride.core.shared.runs

import kotlinx.serialization.Serializable
import org.stride.core.science.model.PlanProgress
import org.stride.core.science.model.PlanSessionStatus
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.model.WorkoutSuggestion
import org.stride.core.science.plan.planSessions

/** The planned session a run was matched to. [key] is the plan-progress key, `<date>.<index>`. */
@Serializable
data class PlannedSessionLink(val key: String, val date: String, val title: String, val statusText: String)

/** The links between runs and planned sessions, both ways. They only read what the plan matcher stored. */
object RunPlanLinks {
    /** The run that [sessionKey] was done as; null when none was matched. */
    fun runOf(sessionKey: String, progress: PlanProgress?): Long? =
        progress?.entries?.firstOrNull { it.key == sessionKey }?.activityId?.toLongOrNull()

    /** The planned session that [activityId] was matched to; null when it was not part of [plan]. */
    fun sessionOf(activityId: Long, plan: TrainingPlan?, progress: PlanProgress?): PlannedSessionLink? =
        match(activityId, plan, progress)?.first

    /** The planned session of every run that was matched to one, by activity id. */
    fun sessions(plan: TrainingPlan?, progress: PlanProgress?): Map<Long, PlannedSessionLink> =
        progress?.entries.orEmpty().mapNotNull { it.activityId?.toLongOrNull() }
            .mapNotNull { id -> sessionOf(id, plan, progress)?.let { id to it } }
            .toMap()

    /** The link and the session itself; null too when nothing says how that session went. */
    fun match(activityId: Long, plan: TrainingPlan?, progress: PlanProgress?): Pair<PlannedSessionLink, WorkoutSuggestion>? {
        if (plan == null || progress == null || progress.planId != plan.id) return null
        val entry = progress.entries.firstOrNull { it.activityId == activityId.toString() && !it.unmarked } ?: return null
        val planned = planSessions(plan).firstOrNull { it.key == entry.key } ?: return null
        return PlannedSessionLink(entry.key, planned.date, planned.session.title, statusText(entry.status)) to planned.session
    }

    private fun statusText(status: PlanSessionStatus): String = when (status) {
        PlanSessionStatus.COMPLETED -> "Done"
        PlanSessionStatus.PARTIAL -> "Partly done"
        PlanSessionStatus.MISSED -> "Not done"
        PlanSessionStatus.SKIPPED -> "Left out"
    }
}
