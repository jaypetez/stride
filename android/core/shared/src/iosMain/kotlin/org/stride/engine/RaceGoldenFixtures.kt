package org.stride.engine

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.serializer
import org.stride.core.science.fuel.FuelPractice
import org.stride.core.science.fuel.carbRange
import org.stride.core.science.fuel.fuelSchedule
import org.stride.core.science.fuel.fuelVisibility
import org.stride.core.science.fuel.gutTrainingPlan
import org.stride.core.science.fuel.hydrationGuide
import org.stride.core.science.fuel.practiceLimitGPerHour
import org.stride.core.science.fuel.raceFuel
import org.stride.core.science.fuel.sweatLoss
import org.stride.core.science.fuel.toleratedGPerHour
import org.stride.core.science.model.PmcPoint
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.pacing.ElevationPoint
import org.stride.core.science.pacing.PacingInput
import org.stride.core.science.pacing.pacingInputError
import org.stride.core.science.pacing.pacingPlan
import org.stride.core.science.pacing.parseGpxProfile
import org.stride.core.science.pacing.raceDayReadiness
import org.stride.core.science.pacing.resampleProfile
import org.stride.core.science.plan.RACE_CHECKLIST
import org.stride.core.science.plan.planFuelRuns
import org.stride.core.science.plan.planRaceMinutes
import org.stride.core.science.plan.raceWeekView
import org.stride.core.science.plan.recoveryBlock
import org.stride.core.science.plan.recoveryBlockDays
import org.stride.core.science.plan.recoveryConflicts
import org.stride.core.science.plan.usualWeeklyMinutes
import org.stride.core.science.plan.validateRecoveryBlock
import org.stride.core.shared.race.RaceGoldenScenarios

/**
 * The engine functions of pacing.json, race-week.json, recovery.json and fuelling.json, and the models of race-cockpit.json,
 * race-day.json and race-evidence.json, for the Swift bridge tests (IOS-140)
 * and never for the app, as [EngineGoldenFixtures]. The app has no call for them: its pages come whole from
 * [org.stride.core.shared.today.DayReader], which asks the check-ins first. One here would be a way around a stop.
 */
object RaceGoldenFixtures {
    /** The output of the golden function [fn] for the case's [inputJson], as JSON. */
    @Throws(Throwable::class)
    fun output(fn: String, inputJson: String): String {
        val c = Input(wireJson.parseToJsonElement(inputJson).jsonObject)
        val out = pages(fn, c) ?: pacing(fn, c) ?: raceWeek(fn, c) ?: recovery(fn, c) ?: fuel(fn, c)
        return wireJson.encodeToString(JsonElement.serializer(), requireNotNull(out) { "no golden function $fn" })
    }

    private class Input(val values: JsonObject) {
        inline fun <reified T> of(key: String): T = wireJson.decodeFromJsonElement(serializer<T>(), values[key] ?: JsonNull)
    }

    private inline fun <reified T> json(value: T): JsonElement = wireJson.encodeToJsonElement(serializer<T>(), value)

    /** The cases of race-cockpit.json, race-day.json and race-evidence.json, by name: their inputs do not say all of it. */
    private fun pages(fn: String, c: Input): JsonElement? {
        fun name(): String = c.of("name")
        return when (fn) {
            "raceCockpit" -> json(RaceGoldenScenarios.cockpits.first { it.name == name() }.build())

            "raceDay" -> json(RaceGoldenScenarios.raceDays().first { it.name == name() }.build())

            "racePrediction" -> RaceGoldenScenarios.evidence.first { it.name == name() }.build().let { shown ->
                JsonObject(mapOf("confidence" to json(shown.confidence), "prediction" to json(shown.prediction)))
            }

            else -> null
        }
    }

    private fun pacing(fn: String, c: Input): JsonElement? = when (fn) {
        "pacingPlan" -> json(pacingPlan(c.of<PacingInput>("input")))
        "pacingInputError" -> json(pacingInputError(c.of<PacingInput>("input")))
        "resampleProfile" -> json(resampleProfile(c.of<List<ElevationPoint>>("profile"), c.of("stepM")))
        "parseGpxProfile" -> json(parseGpxProfile(c.of("xml")))
        "raceDayReadiness" -> json(raceDayReadiness(c.of<TrainingPlan>("plan"), c.of<List<PmcPoint>>("pmc")))
        else -> null
    }

    private fun raceWeek(fn: String, c: Input): JsonElement? = when (fn) {
        "RACE_CHECKLIST" -> json(RACE_CHECKLIST)
        "raceWeekView" -> json(raceWeekView(c.of("p")))
        else -> null
    }

    private fun recovery(fn: String, c: Input): JsonElement? = when (fn) {
        "recoveryBlockDays" -> json(recoveryBlockDays(c.of("raceDistanceM")))
        "usualWeeklyMinutes" -> json(usualWeeklyMinutes(c.of("p")))
        "recoveryBlock" -> json(recoveryBlock(c.of("p")))
        "validateRecoveryBlock" -> json(validateRecoveryBlock(c.of("block"), c.of("usualWeeklyMin")))
        "recoveryConflicts" -> json(recoveryConflicts(c.of("block"), c.of("plan")))
        else -> null
    }

    private fun fuel(fn: String, c: Input): JsonElement? = when (fn) {
        "carbRange" -> json(carbRange(c.of("durationMin")))
        "fuelVisibility" -> visibility(Input(c.values.getValue("input").jsonObject))
        "gutTrainingPlan" -> json(gutTrainingPlan(c.of("p")))
        "toleratedGPerHour" -> json(toleratedGPerHour(c.of<List<FuelPractice>>("logs"), c.of("asOf")))
        "practiceLimitGPerHour" -> json(practiceLimitGPerHour(c.of<List<FuelPractice>>("logs"), c.of("asOf")))
        "raceFuel" -> json(raceFuel(c.of("p")))
        "fuelSchedule" -> json(fuelSchedule(c.of("p")))
        "sweatLoss" -> json(sweatLoss(c.of("t")))
        "hydrationGuide" -> json(hydrationGuide(c.of("measuredMlPerHour")))
        "planFuelRuns" -> json(planFuelRuns(c.of("plan"), c.of("asOf")))
        "planRaceMinutes" -> json(planRaceMinutes(c.of("plan")))
        else -> null
    }

    private fun visibility(c: Input): JsonElement = json(fuelVisibility(c.of<List<String>>("healthFlags").isNotEmpty(), c.of("halted")))
}
