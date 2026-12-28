package org.stride.engine

import kotlinx.datetime.TimeZone
import kotlinx.serialization.builtins.ListSerializer
import org.stride.core.model.Activity
import org.stride.core.model.ActivityStreams
import org.stride.core.model.RunFeel
import org.stride.core.science.model.Activity as SciActivity
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.model.WorkoutSuggestion
import org.stride.core.science.plan.ExecutionOptions
import org.stride.core.science.plan.ExecutionReport
import org.stride.core.science.plan.executionReport
import org.stride.core.shared.metrics.PlanProgressRow
import org.stride.core.shared.runs.RunDetailRows
import org.stride.core.shared.runs.RunDetailScenarios

/** The faster session of run-detail-screen.json as the app stores a run. */
class EngineFasterSession internal constructor(rows: RunDetailRows, plan: TrainingPlan) {
    val activityJson: String = wireJson.encodeToString(Activity.serializer(), rows.activity)
    val feelJson: String = wireJson.encodeToString(RunFeel.serializer(), RunDetailScenarios.feel)
    val progressJson: String = wireJson.encodeToString(
        ListSerializer(PlanProgressRow.serializer()),
        rows.progress?.entries.orEmpty().map { entry ->
            PlanProgressRow(
                planId = plan.id,
                sessionKey = entry.key,
                date = entry.date,
                sessionIndex = entry.index,
                status = entry.status.name.lowercase(),
                activityId = entry.activityId,
                matchedAt = entry.matchedAt,
                overridden = false
            )
        }
    )
    val streamsJson: String = wireJson.encodeToString(ActivityStreams.serializer(), requireNotNull(rows.streams))
}

/** What the Swift bridge tests of the run page (IOS-130) need and the app never calls, as [EngineGoldenFixtures]. */
object RunPageGoldenFixtures {
    @Throws(Throwable::class)
    fun fasterSession(plan: TrainingPlan, zone: String): EngineFasterSession =
        EngineFasterSession(RunDetailScenarios.fasterSession(plan, TimeZone.of(zone)), plan)

    /** `executionReport` of a case of execution.json; null when the engine has none. */
    @Throws(Throwable::class)
    fun executionReport(sessionJson: String, activityJson: String, optionsJson: String): String? = executionReport(
        wireJson.decodeFromString(WorkoutSuggestion.serializer(), sessionJson),
        wireJson.decodeFromString(SciActivity.serializer(), activityJson),
        wireJson.decodeFromString(ExecutionOptions.serializer(), optionsJson)
    )?.let { wireJson.encodeToString(ExecutionReport.serializer(), it) }
}
