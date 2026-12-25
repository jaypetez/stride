package org.stride.core.shared.fuel

import kotlinx.serialization.Serializable
import org.stride.core.science.coach.resolveRaceDistanceM
import org.stride.core.science.fuel.FuelPractice
import org.stride.core.science.fuel.FuelProduct
import org.stride.core.science.fuel.FuelSchedule
import org.stride.core.science.fuel.FuelScheduleParams
import org.stride.core.science.fuel.FuelVisibility
import org.stride.core.science.fuel.GutStep
import org.stride.core.science.fuel.GutTrainingParams
import org.stride.core.science.fuel.GutTrainingPlan
import org.stride.core.science.fuel.HydrationGuide
import org.stride.core.science.fuel.RaceFuel
import org.stride.core.science.fuel.RaceFuelParams
import org.stride.core.science.fuel.StomachComfort
import org.stride.core.science.fuel.fuelSchedule
import org.stride.core.science.fuel.fuelVisibility
import org.stride.core.science.fuel.gutTrainingPlan
import org.stride.core.science.fuel.hydrationGuide
import org.stride.core.science.fuel.practiceLimitGPerHour
import org.stride.core.science.fuel.raceFuel
import org.stride.core.science.fuel.toleratedGPerHour
import org.stride.core.science.model.PlanKind
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.plan.planFuelRuns
import org.stride.core.science.plan.planRaceMinutes
import org.stride.core.shared.race.RaceHold

/** One logged fuelled run, as stored and exported. */
@Serializable
data class FuelLogEntry(
    val id: String,
    /** YYYY-MM-DD. */
    val date: String,
    val durationMin: Double,
    /** Carbohydrate planned and taken over the whole run, grams. */
    val plannedG: Double,
    val takenG: Double,
    val comfort: StomachComfort,
    val note: String? = null,
    /** The run it belongs to, when known. */
    val activityId: Long? = null,
    /** The planned session it belongs to (`<date>.<index>`), when known. */
    val sessionKey: String? = null,
    /** Measured by weighing before and after (`sweatLoss`), when the runner did. */
    val sweatLossMlPerHour: Int? = null
) {
    fun toPractice() = FuelPractice(date, durationMin, takenG, comfort)
}

/** What the fuel screens read: the saved plan and the runner's own entries. */
data class FuelInputs(
    /** The local day (YYYY-MM-DD). */
    val today: String,
    val plan: TrainingPlan? = null,
    val products: List<FuelProduct> = emptyList(),
    val logs: List<FuelLogEntry> = emptyList(),
    /** The runner answered yes to a health-screening question. */
    val hasHealthFlags: Boolean = false,
    /** A STOP red flag halts coaching right now. */
    val halted: Boolean = false,
    /** A check-in's hold: practice waits until it ends, and a race inside it has no fuel targets. */
    val hold: RaceHold? = null,
    /** The predicted race time, when the caller has one; default the goal time, else the plan's race session. */
    val raceDurationMin: Double? = null,
    /** The race rate the runner chose, g/h; null for the low end of the range. */
    val chosenGPerHour: Double? = null
)

/** Fuel for one planned run: how much, and when. */
@Serializable
data class FuelSessionModel(val step: GutStep, val schedule: FuelSchedule)

/**
 * The Fuel screen. With [visibility] other than OK every target ([race], [raceSchedule], [training], [nextRun] and the
 * hydration ceiling) is empty and the screen points to a doctor or dietitian; the runner's own log stays.
 */
@Serializable
data class FuelScreenModel(
    val visibility: FuelVisibility,
    val race: RaceFuel? = null,
    val raceSchedule: FuelSchedule? = null,
    val training: GutTrainingPlan? = null,
    /** The next run that carries practice. */
    val nextRun: FuelSessionModel? = null,
    /** Drink to thirst, always with the over-drinking warning. */
    val hydration: HydrationGuide,
    val products: List<FuelProduct>,
    /** Newest first. */
    val log: List<FuelLogEntry>,
    /** No practice run was comfortable yet and one upset the stomach: [race] starts below the usual first rate. */
    val startsLowerAfterUpset: Boolean = false
) {
    val seeProfessional: Boolean get() = visibility != FuelVisibility.OK
}

object FuelScreens {
    fun build(inputs: FuelInputs): FuelScreenModel {
        val visibility = fuelVisibility(inputs.hasHealthFlags, inputs.halted)
        val log = inputs.logs.sortedWith(compareByDescending<FuelLogEntry> { it.date }.thenBy { it.id })
        if (visibility != FuelVisibility.OK) {
            return FuelScreenModel(visibility, hydration = hydrationGuide(emptyList()), products = inputs.products, log = log)
        }
        val racePlan = inputs.plan?.takeIf { it.kind != PlanKind.BUILD }
        val raceMinutes = inputs.raceDurationMin ?: racePlan?.let(::planRaceMinutes)
        val practice = inputs.logs.map { it.toPractice() }
        val tolerated = toleratedGPerHour(practice, inputs.today)
        val race = raceMinutes?.takeIf { inputs.hold?.coversRace != true }?.let {
            raceFuel(RaceFuelParams(it, inputs.chosenGPerHour, tolerated, practiceLimitGPerHour(practice, inputs.today)))
        }
        val training = if (race == null || inputs.plan == null) null else gutTraining(inputs, practice, race.goalGPerHour)
        return FuelScreenModel(
            visibility = visibility,
            race = race,
            raceSchedule = race?.let {
                val distance = racePlan?.goal?.let(::resolveRaceDistanceM)
                fuelSchedule(FuelScheduleParams(raceMinutes, it.raceGPerHour, inputs.products, distance))
            },
            training = training,
            nextRun = training?.steps?.firstOrNull()?.let { session(it, inputs.products) },
            hydration = hydrationGuide(inputs.logs.mapNotNull { it.sweatLossMlPerHour?.toDouble() }),
            products = inputs.products,
            log = log,
            // Without a comfortable run, only one that upset the stomach puts the limit below the first rate.
            startsLowerAfterUpset = race?.limitedByPractice == true && tolerated == null &&
                inputs.logs.any { it.comfort == StomachComfort.BAD && it.takenG > 0 && it.date <= inputs.today }
        )
    }

    /** Fuel for the planned run [sessionKey] (`<date>.<index>`); null when it carries no practice or targets are hidden. */
    fun forSession(model: FuelScreenModel, sessionKey: String): FuelSessionModel? =
        model.training?.steps?.firstOrNull { it.key == sessionKey }?.let { session(it, model.products) }

    private fun session(step: GutStep, products: List<FuelProduct>) =
        FuelSessionModel(step, fuelSchedule(FuelScheduleParams(step.durationMin, step.gPerHour, products)))

    private fun gutTraining(inputs: FuelInputs, practice: List<FuelPractice>, goalGPerHour: Double): GutTrainingPlan? =
        inputs.plan?.let { plan ->
            // A run logged today is done: practice starts again tomorrow.
            val logged = inputs.logs.mapNotNull { it.sessionKey }.toSet()
            val runs = planFuelRuns(plan, inputs.today)
                .filter { it.key !in logged && (inputs.hold == null || it.date > inputs.hold.until) }
            gutTrainingPlan(GutTrainingParams(runs, goalGPerHour, practice, inputs.today, plan.goal.date))
        }
}
