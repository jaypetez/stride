package org.stride.core.data.plan

import kotlinx.serialization.Serializable
import org.stride.core.database.StrideDatabase
import org.stride.core.database.toModel
import org.stride.core.science.model.PlanProgress
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.model.WorkoutSuggestion
import org.stride.core.science.model.WorkoutType
import org.stride.core.science.plan.PlanDayRecord
import org.stride.core.science.plan.TodayAdaptation
import org.stride.core.science.plan.WeeksOnPlanInput

/**
 * What the weeks on plan need and the saved plan cannot tell (#1114): it changes, and what a day was eased to is never
 * saved. Dates and counts only, never why a day was held.
 */
@Serializable
data class PlanDayLog(
    /** The past days of plans that were changed, replaced or deleted since. */
    val days: List<PlanDayRecord> = emptyList(),
    /** Days nothing was asked on: held, stopped, turned into rest, or without a plan because it was deleted for a while. */
    val rested: Set<String> = emptySet(),
    /** Days whose run was changed, but still asked for. */
    val eased: Set<String> = emptySet(),
    /** The day of the last sync. */
    val syncedOn: String? = null
) {
    /** The first day whose runs [input] needs; null when it needs none. */
    internal val firstRunDate: String? get() = (eased + days.filter { it.open > 0 }.map { it.date }).minOrNull()

    /** The engine's input for [plan] on [today]. */
    internal fun input(plan: TrainingPlan?, progress: PlanProgress?, today: String, runDates: Set<String>) = WeeksOnPlanInput(
        plan = plan,
        progress = progress,
        asOf = today,
        syncedOn = syncedOn,
        restedDates = rested,
        easedDates = eased,
        runDates = runDates,
        earlier = days
    )

    /** This with what [view] left of its day, and with the [held] days. */
    internal fun noting(view: TodayAdaptation, held: Collection<String>): PlanDayLog {
        val planned = view.planned.runs()
        val left = view.today.runs()
        val asksNothing = view.halted || (planned.isNotEmpty() && left.isEmpty())
        return copy(
            rested = rested + held + listOfNotNull(view.date.takeIf { asksNothing }),
            eased = eased + listOfNotNull(view.date.takeIf { !asksNothing && left != planned })
        )
    }
}

private fun List<WorkoutSuggestion>?.runs(): List<WorkoutSuggestion> =
    orEmpty().filter { it.type != WorkoutType.REST && it.type != WorkoutType.CROSS_TRAINING }

/** The days from [from] through [to] with a run; none without a [from]. */
internal suspend fun StrideDatabase.runDates(from: String?, to: String): Set<String> =
    if (from ==
        null
    ) {
        emptySet()
    } else {
        activityDao().between(from, to).filter { it.toModel().sport.isRun }.mapTo(mutableSetOf()) { it.localDate }
    }
