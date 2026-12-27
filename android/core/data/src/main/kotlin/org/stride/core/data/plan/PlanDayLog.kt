package org.stride.core.data.plan

import org.stride.core.database.StrideDatabase
import org.stride.core.database.toModel
import org.stride.core.science.model.PlanProgress
import org.stride.core.shared.plan.PlanDayLog as SharedPlanDayLog

/** The log and its rules are core:shared's, for both apps; here it is stored ([PlanDays]), as the check-in is. */
typealias PlanDayLog = SharedPlanDayLog

/** The engine's input for the plan [stored] on [today]. */
internal fun PlanDayLog.input(stored: StoredPlan?, progress: PlanProgress?, today: String, runDates: Set<String>) =
    input(stored?.toAdapt(), progress, today, runDates)

/** The days from [from] through [to] with a run; none without a [from]. */
internal suspend fun StrideDatabase.runDates(from: String?, to: String): Set<String> {
    if (from == null) return emptySet()
    return activityDao().between(from, to).filter { it.toModel().sport.isRun }.mapTo(mutableSetOf()) { it.localDate }
}
