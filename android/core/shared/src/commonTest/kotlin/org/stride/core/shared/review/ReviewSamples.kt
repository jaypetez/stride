package org.stride.core.shared.review

import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.stride.core.model.PersonalRecordEntry
import org.stride.core.model.PersonalRecordsTable
import org.stride.core.model.RecordDistance
import org.stride.core.model.RecordEffort
import org.stride.core.science.model.PlanProgress
import org.stride.core.science.model.TrainingPlan
import org.stride.core.shared.demo.DemoDataGenerator
import org.stride.core.shared.metrics.SyncRecomputeGolden
import org.stride.core.shared.metrics.toModel
import org.stride.core.shared.runs.RunDetailRows
import org.stride.core.shared.runs.RunDetailScenarios
import org.stride.core.shared.runs.RunDetails

/** The demo season after a sync, as the run page and the week review read it, plus one faster session run to the letter. */
object ReviewSamples {
    private val zone = TimeZone.of(SyncRecomputeGolden.ZONE)
    private val season = DemoDataGenerator.generate(LocalDate.parse(SyncRecomputeGolden.TODAY))
    private val tables = SyncRecomputeGolden.compute()
    val plan: TrainingPlan = SyncRecomputeGolden.plan
    val progress = PlanProgress(planId = plan.id, updatedAt = "", entries = tables.progress.map { it.toModel() })

    /** One demo run by id. */
    fun runRows(id: Long): RunDetailRows {
        val run = season.activities.first { it.activity.id == id }
        return RunDetailRows(
            activity = run.activity,
            zone = zone,
            streams = run.streams?.let(SyncRecomputeGolden::float32),
            laps = run.laps,
            load = tables.metrics.firstOrNull { it.activityId == id }?.load,
            plan = plan,
            progress = progress
        )
    }

    val matchedIds: List<Long> = progress.entries.mapNotNull { it.activityId?.toLongOrNull() }

    /** The longest demo run with streams. */
    val longestId: Long = season.activities.filter {
        it.activity.sport.isRun && it.streams != null
    }.maxBy { it.activity.durationSec }.activity.id

    /** A run that does the plan's first faster session step by step, each at the slow end of its range. */
    fun fasterSessionRows(): RunDetailRows = RunDetailScenarios.fasterSession(plan, zone)

    fun weekRows(weekStart: String) = WeekReviewRows(
        weekStart = weekStart,
        today = SyncRecomputeGolden.TODAY,
        zone = zone,
        activities = season.activities.map { it.activity },
        loads = tables.metrics.associate { it.activityId to it.load },
        wellness = season.wellness,
        records = PersonalRecordsTable(
            listOf(
                PersonalRecordEntry(
                    distance = RecordDistance.K5,
                    best = record(1_262.0, "2026-12-02"),
                    history = listOf(record(1_290.0, "2026-09-12"), record(1_262.0, "2026-12-02")),
                    isNew = true,
                    improvementSec = 28.0
                )
            )
        ),
        plan = plan,
        progress = progress,
        executions = progress.entries.mapNotNull { e ->
            e.activityId?.toLongOrNull()?.let { id -> RunDetails.report(runRows(id))?.let { e.key to it } }
        }.toMap()
    )

    private fun record(timeSec: Double, date: String) = RecordEffort(timeSec, 1, "Run", date, isRace = false)

    fun meta(test: String, description: String): JsonObject = buildJsonObject {
        put("generator", "android/core/shared $test (Kotlin; no TypeScript twin)")
        put("update", "./android/gradlew -p android :core:shared:jvmTest -PupdateGoldens=true")
        put("description", description)
    }
}
