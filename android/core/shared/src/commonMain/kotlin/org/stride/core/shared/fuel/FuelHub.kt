package org.stride.core.shared.fuel

import kotlinx.datetime.TimeZone
import org.stride.core.model.Activity
import org.stride.core.science.model.PlanProgress
import org.stride.core.science.util.DateKeys
import org.stride.core.shared.metrics.localDate
import org.stride.core.shared.race.RaceHold
import org.stride.core.shared.race.raceDate

/** The Fuel page with what the runner can log next. */
data class FuelHub(
    val today: String,
    val model: FuelScreenModel,
    /** "4 of 6 runs"; null without practice in the plan. */
    val practice: FuelPracticeCount?,
    /** The long run waiting for a log; null when there is none. */
    val draft: FuelLogDraft?,
    /** A saved plan with a race: without one there are no race amounts. */
    val hasRace: Boolean,
    /** A fever hold: practice waits until it ends; when it covers race day there are no amounts at all. */
    val hold: RaceHold? = null
)

/**
 * Fuel on one run's page: what was logged for it, or the log to fill in. Both null when there is nothing to say. While a check-in
 * holds the race the planned amount of [draft] is marked as hidden.
 */
data class RunFuel(val logged: FuelLogEntry?, val draft: FuelLogDraft?)

/** Puts the Fuel page together. The one copy both apps use. */
object FuelHubs {
    private const val SECONDS_PER_MINUTE = 60.0

    /** The Fuel page for [inputs], with the last days' [runs] ([recentRuns]). */
    fun build(inputs: FuelInputs, runs: List<FuelledRun>): FuelHub {
        val model = FuelScreens.build(inputs)
        return FuelHub(
            today = inputs.today,
            model = model,
            practice = FuelLogs.practice(inputs, model),
            draft = FuelLogs.draft(inputs, runs),
            hasRace = inputs.plan?.raceDate() != null,
            hold = inputs.hold
        )
    }

    /** The fuel log of the run [activityId], for its own page. */
    fun run(inputs: FuelInputs, runs: List<FuelledRun>, activityId: Long): RunFuel {
        val logged = inputs.logs.firstOrNull { it.activityId == activityId }
        val draft = if (logged == null) FuelLogs.draftFor(inputs, runs, activityId) else null
        return RunFuel(logged, draft?.copy(plannedHidden = inputs.hold?.coversRace == true))
    }

    /** The first day whose runs can still be logged on [today]. */
    fun firstDay(today: String): String = DateKeys.addDays(today, -FuelLogs.OFFER_DAYS)

    /** The runs among [activities] of the last days before [today], with the planned session each was matched to. */
    fun recentRuns(activities: List<Activity>, progress: PlanProgress?, today: String, zone: TimeZone): List<FuelledRun> =
        activities.filter { it.sport.isRun }.map { a ->
            val key = progress?.entries?.firstOrNull { it.activityId == a.id.toString() }?.key
            FuelledRun(a.localDate(zone), (a.movingTimeSec ?: a.durationSec) / SECONDS_PER_MINUTE, a.id, key)
        }.filter { it.date in firstDay(today)..today }
}
