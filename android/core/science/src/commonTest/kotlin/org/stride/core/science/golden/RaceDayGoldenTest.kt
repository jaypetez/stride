package org.stride.core.science.golden

import kotlin.test.Test
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import org.stride.core.science.coach.RedFlagInput
import org.stride.core.science.coach.applyHeatToWorkout
import org.stride.core.science.coach.detectRedFlags
import org.stride.core.science.heat.heatAdjustPace
import org.stride.core.science.heat.heatAdjustmentPct
import org.stride.core.science.model.HeatAdjustment
import org.stride.core.science.model.PmcPoint
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.model.WorkoutSuggestion
import org.stride.core.science.pacing.ElevationPoint
import org.stride.core.science.pacing.PacingInput
import org.stride.core.science.pacing.pacingInputError
import org.stride.core.science.pacing.pacingPlan
import org.stride.core.science.pacing.parseGpxProfile
import org.stride.core.science.pacing.raceDayReadiness
import org.stride.core.science.pacing.resampleProfile
import org.stride.core.science.plan.LongRunProgressInput
import org.stride.core.science.plan.longRunProgress
import org.stride.core.science.plan.longRunReadiness
import org.stride.core.science.plan.longRunThresholdM
import org.stride.core.science.plan.validateNextWorkoutHeat

/** pacing.json (RACE-015), heat.json (RACE-022) and long-runs.json: race-day pacing, heat and long-run progress. */
class RaceDayGoldenTest {
    @Test
    fun pacingGolden() {
        runGoldenFile(
            "pacing.json",
            mapOf(
                "pacingPlan" runs { c -> encode(pacingPlan(c.arg<PacingInput>("input"))) },
                "pacingInputError" runs { c -> pacingInputError(c.arg<PacingInput>("input"))?.let(::JsonPrimitive) ?: JsonNull },
                "resampleProfile" runs { c -> encode(resampleProfile(c.arg<List<ElevationPoint>>("profile"), c.arg("stepM"))) },
                "parseGpxProfile" runs { c -> encode(parseGpxProfile(c.arg("xml"))) },
                "raceDayReadiness" runs { c -> encode(raceDayReadiness(c.arg<TrainingPlan>("plan"), c.arg<List<PmcPoint>>("pmc"))) }
            )
        )
    }

    @Test
    fun heatGolden() {
        runGoldenFile(
            "heat.json",
            mapOf(
                "heatAdjustmentPct" runs { c -> encode(heatAdjustmentPct(c.arg("tempC"), c.arg("dewPointC"))) },
                "heatAdjustPace" runs { c -> encode(heatAdjustPace(c.arg("paceSecPerKm"), c.arg("tempC"), c.arg("dewPointC"))) },
                "applyHeatToWorkout" runs { c ->
                    encode(applyHeatToWorkout(c.arg<WorkoutSuggestion>("suggestion"), c.arg<HeatAdjustment?>("heat")))
                },
                "validateNextWorkoutHeat" runs { c ->
                    encode(validateNextWorkoutHeat(c.arg<WorkoutSuggestion>("suggestion"), c.arg<HeatAdjustment?>("heat")))
                },
                "detectRedFlags" runs { c -> encode(detectRedFlags(c.arg<RedFlagInput>("input"))) }
            )
        )
    }

    @Test
    fun longRunsGolden() {
        runGoldenFile(
            "long-runs.json",
            mapOf(
                "longRunThresholdM" runs { c -> JsonPrimitive(longRunThresholdM(c.arg("distanceM"))) },
                "longRunProgress" runs { c -> encode(longRunProgress(c.arg<LongRunProgressInput>("input"))) },
                "longRunReadiness" runs { c -> longRunReadiness(c.arg<LongRunProgressInput>("input"))?.let { encode(it) } ?: JsonNull }
            )
        )
    }
}
