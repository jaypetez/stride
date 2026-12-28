package org.stride.core.shared.fuel

import kotlin.math.floor
import kotlinx.serialization.Serializable
import org.stride.core.science.fuel.GUT_MIN_RUN_MIN
import org.stride.core.science.fuel.StomachComfort
import org.stride.core.science.util.DateKeys

/** Fuel practice so far: "4 of 6 runs", counted from logged runs only. */
@Serializable
data class FuelPracticeCount(val done: Int, val total: Int)

/** A run long enough for fuel practice that the runner has done. */
@Serializable
data class FuelledRun(
    /** YYYY-MM-DD. */
    val date: String,
    val durationMin: Double,
    val activityId: Long,
    /** The planned session it was matched to, when known. */
    val sessionKey: String? = null
)

/** What the two-tap log fills in before the runner says how it felt. Everything can be changed afterwards. */
@Serializable
data class FuelLogDraft(
    val run: FuelledRun,
    val plannedG: Double,
    /** A check-in holds the race: [plannedG] is kept for the entry, but no screen shows it. Ask what was taken. */
    val plannedHidden: Boolean = false
) {
    /** The planned amount as taken, unless the runner says what it was. */
    fun toEntry(comfort: StomachComfort, takenG: Double = plannedG) = FuelLogEntry(
        id = "",
        date = run.date,
        durationMin = run.durationMin,
        plannedG = plannedG,
        takenG = takenG,
        comfort = comfort,
        activityId = run.activityId,
        sessionKey = run.sessionKey
    )
}

object FuelLogs {
    /** Engineering default: a run older than this is no longer offered; memory of what was taken fades. */
    const val OFFER_DAYS = 7

    /**
     * Practice runs done since the plan began against those plus the ones still planned; null without practice in the
     * plan. A run without carbohydrate, or too short to prove anything, does not count.
     */
    fun practice(inputs: FuelInputs, model: FuelScreenModel): FuelPracticeCount? {
        val plan = inputs.plan ?: return null
        val left = model.training?.steps?.size ?: return null
        val start = DateKeys.toDateKey(plan.startDate)
        val done = inputs.logs.count { it.date in start..inputs.today && it.takenG > 0 && it.durationMin >= GUT_MIN_RUN_MIN }
        return if (done + left == 0) null else FuelPracticeCount(done, done + left)
    }

    /**
     * The newest long run of the last week that has no log yet, with the amount that was planned for it: the engine's
     * rate as it stood that morning. Null when there is none, or when fuel numbers are hidden.
     */
    fun draft(inputs: FuelInputs, runs: List<FuelledRun>): FuelLogDraft? =
        if (FuelScreens.build(inputs).seeProfessional) null else waiting(inputs, runs).maxByOrNull { it.date }?.let { planned(inputs, it) }

    /** The same for one run, on its own page. */
    fun draftFor(inputs: FuelInputs, runs: List<FuelledRun>, activityId: Long): FuelLogDraft? =
        draft(inputs, runs.filter { it.activityId == activityId })

    /** The long runs of the last week without a log. */
    private fun waiting(inputs: FuelInputs, runs: List<FuelledRun>): List<FuelledRun> {
        val from = DateKeys.addDays(inputs.today, -OFFER_DAYS)
        val logged = inputs.logs.mapNotNull { it.activityId }.toSet()
        val loggedKeys = inputs.logs.mapNotNull { it.sessionKey }.toSet()
        return runs
            .filter { it.durationMin >= GUT_MIN_RUN_MIN && it.date in from..inputs.today }
            .filter { it.activityId !in logged && it.sessionKey !in loggedKeys }
    }

    /** [run] with what was planned for it. */
    private fun planned(inputs: FuelInputs, run: FuelledRun): FuelLogDraft {
        // What was planned that morning, whatever is on hold now.
        val then = FuelScreens.build(inputs.copy(today = run.date, logs = inputs.logs.filter { it.date < run.date }, hold = null))
        val step = then.nextRun ?: return FuelLogDraft(run, 0.0)
        val planned = if (step.step.date == run.date && step.schedule.plannedG > 0) {
            step.schedule.plannedG
        } else {
            // An unplanned long run: whole grams at the rate practice had reached.
            floor(step.step.gPerHour * run.durationMin / MINUTES_PER_HOUR)
        }
        return FuelLogDraft(run, planned)
    }

    private const val MINUTES_PER_HOUR = 60
}
