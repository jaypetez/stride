package org.stride.core.shared.review

import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.stride.core.model.Activity
import org.stride.core.model.ActivityStreams
import org.stride.core.model.DataSource
import org.stride.core.model.PersonalRecordEntry
import org.stride.core.model.PersonalRecordsTable
import org.stride.core.model.RecordDistance
import org.stride.core.model.RecordEffort
import org.stride.core.model.SportType
import org.stride.core.science.model.PlanProgress
import org.stride.core.science.model.PlanProgressEntry
import org.stride.core.science.model.PlanProgressSource
import org.stride.core.science.model.PlanSessionStatus
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.plan.flattenSteps
import org.stride.core.science.plan.planSessions
import org.stride.core.science.plan.plannedIntensityLevel
import org.stride.core.science.plan.stepAmount
import org.stride.core.shared.demo.DemoDataGenerator
import org.stride.core.shared.metrics.SyncRecomputeGolden
import org.stride.core.shared.metrics.toModel
import org.stride.core.shared.runs.RunDetailRows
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
    fun fasterSessionRows(): RunDetailRows {
        val session = planSessions(plan).first { plannedIntensityLevel(it.session) >= 1 && it.session.steps != null }
        val time = mutableListOf(0.0)
        val distance = mutableListOf(0.0)
        for (step in flattenSteps(session.session.steps.orEmpty())) {
            val sec = stepAmount(step).durationSec
            val pace = step.paceRange?.slowSecPerKm ?: 420.0
            repeat((sec / SAMPLE_SEC).toInt()) {
                time += time.last() + SAMPLE_SEC
                distance += distance.last() + SAMPLE_SEC * 1000 / pace
            }
        }
        val activity = Activity(
            id = 1,
            name = "Faster session",
            sport = SportType.RUN,
            startEpochSec = 1_794_000_000,
            timeZone = "UTC",
            durationSec = time.last(),
            movingTimeSec = time.last(),
            distanceM = distance.last(),
            elevationGainM = null,
            avgHr = null,
            maxHr = null,
            avgSpeedMps = distance.last() / time.last(),
            maxSpeedMps = null,
            avgCadenceSpm = null,
            calories = null,
            source = DataSource.GARMIN,
            hasStreams = true
        )
        val entry = PlanProgressEntry(
            session.key,
            session.date,
            session.index,
            PlanSessionStatus.COMPLETED,
            activityId = "1",
            source = PlanProgressSource.MATCHER
        )
        return RunDetailRows(
            activity = activity,
            zone = zone,
            streams = ActivityStreams(1, time.toDoubleArray(), distanceM = distance.toDoubleArray()),
            plan = plan,
            progress = PlanProgress(plan.id, "", listOf(entry))
        )
    }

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

    private const val SAMPLE_SEC = 5.0
}
