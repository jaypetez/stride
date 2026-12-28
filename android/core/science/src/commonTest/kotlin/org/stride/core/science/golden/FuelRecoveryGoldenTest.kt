package org.stride.core.science.golden

import kotlin.test.Test
import kotlin.test.assertTrue
import kotlinx.serialization.Serializable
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
import org.stride.core.science.model.PlanProgress
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.plan.PlanToIcsOptions
import org.stride.core.science.plan.RACE_CHECKLIST
import org.stride.core.science.plan.asShown
import org.stride.core.science.plan.planFuelRuns
import org.stride.core.science.plan.planRaceMinutes
import org.stride.core.science.plan.planToIcs
import org.stride.core.science.plan.raceWeekView
import org.stride.core.science.plan.recoveryBlock
import org.stride.core.science.plan.recoveryBlockDays
import org.stride.core.science.plan.recoveryConflicts
import org.stride.core.science.plan.usualWeeklyMinutes
import org.stride.core.science.plan.validateRecoveryBlock

/** fuelling.json, race-week.json, plan-shown.json and recovery.json, replayed on the JVM and the iOS simulator. */
class FuelRecoveryGoldenTest {
    @Serializable
    private data class VisibilityInput(val healthFlags: List<String>, val halted: Boolean)

    @Test
    fun fuellingGolden() {
        val checked = runGoldenFile(
            "fuelling.json",
            mapOf(
                "carbRange" runs { c -> encode(carbRange(c.arg("durationMin"))) },
                "fuelVisibility" runs { c ->
                    val i = c.arg<VisibilityInput>("input")
                    encode(fuelVisibility(i.healthFlags.isNotEmpty(), i.halted))
                },
                "gutTrainingPlan" runs { c -> encode(gutTrainingPlan(c.arg("p"))) },
                "toleratedGPerHour" runs { c -> encode(toleratedGPerHour(c.arg<List<FuelPractice>>("logs"), c.arg("asOf"))) },
                "practiceLimitGPerHour" runs { c ->
                    encode(practiceLimitGPerHour(c.arg<List<FuelPractice>>("logs"), c.arg("asOf")))
                },
                "raceFuel" runs { c -> encode(raceFuel(c.arg("p"))) },
                "fuelSchedule" runs { c -> encode(fuelSchedule(c.arg("p"))) },
                "sweatLoss" runs { c -> encode(sweatLoss(c.arg("t"))) },
                "hydrationGuide" runs { c -> encode(hydrationGuide(c.arg("measuredMlPerHour"))) },
                "planFuelRuns" runs { c -> encode(planFuelRuns(c.arg("plan"), c.arg("asOf"))) },
                "planRaceMinutes" runs { c -> encode(planRaceMinutes(c.arg("plan"))) }
            )
        )
        assertTrue(checked >= 50, "got $checked cases")
    }

    @Test
    fun raceWeekGolden() {
        runGoldenFile(
            "race-week.json",
            mapOf(
                "RACE_CHECKLIST" runs { _ -> encode(RACE_CHECKLIST) },
                "raceWeekView" runs { c -> encode(raceWeekView(c.arg("p"))) }
            )
        )
    }

    @Test
    fun planShownGolden() {
        val checked = runGoldenFile(
            "plan-shown.json",
            mapOf(
                "planAsShown" runs { c -> encode(c.arg<TrainingPlan>("plan").asShown(c.arg<PlanProgress?>("progress"))) },
                "planToIcs" runs { c -> encode(planToIcs(c.arg("plan"), PlanToIcsOptions(progress = c.arg("progress")))) },
                "raceWeekView" runs { c -> encode(raceWeekView(c.arg("p"))) }
            )
        )
        assertTrue(checked >= 13, "got $checked cases")
    }

    @Test
    fun recoveryGolden() {
        val checked = runGoldenFile(
            "recovery.json",
            mapOf(
                "recoveryBlockDays" runs { c -> encode(recoveryBlockDays(c.arg("raceDistanceM"))) },
                "usualWeeklyMinutes" runs { c -> encode(usualWeeklyMinutes(c.arg("p"))) },
                "recoveryBlock" runs { c -> encode(recoveryBlock(c.arg("p"))) },
                "validateRecoveryBlock" runs { c -> encode(validateRecoveryBlock(c.arg("block"), c.arg("usualWeeklyMin"))) },
                "recoveryConflicts" runs { c -> encode(recoveryConflicts(c.arg("block"), c.arg("plan"))) }
            )
        )
        assertTrue(checked >= 25, "got $checked cases")
    }
}
