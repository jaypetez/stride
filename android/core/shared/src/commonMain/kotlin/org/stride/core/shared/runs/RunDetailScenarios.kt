package org.stride.core.shared.runs

import kotlinx.datetime.TimeZone
import org.stride.core.model.Activity
import org.stride.core.model.ActivityStreams
import org.stride.core.model.DataSource
import org.stride.core.model.RunFeel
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

/**
 * The made-up run of contracts/science-golden/run-detail-screen.json, for the golden test and the iOS bridge tests
 * ([org.stride.engine.RunPageGoldenFixtures]).
 */
internal object RunDetailScenarios {
    private const val SAMPLE_SEC = 5.0

    val feel = RunFeel(1, effort = 7, note = "Heavy legs", updatedAt = "2026-11-10T08:00:00Z")

    /** A run that does the first faster session of [plan] step by step, each at the slow end of its range. */
    fun fasterSession(plan: TrainingPlan, zone: TimeZone): RunDetailRows {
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
}
