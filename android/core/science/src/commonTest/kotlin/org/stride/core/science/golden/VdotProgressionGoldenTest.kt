package org.stride.core.science.golden

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.jsonObject
import org.stride.core.science.model.AthleteProfile
import org.stride.core.science.model.DailyLoad
import org.stride.core.science.model.RaceGoal
import org.stride.core.science.vdot.PredictionAt
import org.stride.core.science.vdot.PredictionContext
import org.stride.core.science.vdot.PredictionRace
import org.stride.core.science.vdot.RacePredictions
import org.stride.core.science.vdot.TrainingDay
import org.stride.core.science.vdot.VdotHistoryInput
import org.stride.core.science.vdot.VdotTimeTrial
import org.stride.core.science.vdot.assessGoal
import org.stride.core.science.vdot.goalDistanceM
import org.stride.core.science.vdot.predictRaces
import org.stride.core.science.vdot.predictionRangeAt
import org.stride.core.science.vdot.riegelTimeSec
import org.stride.core.science.vdot.trainingBreaks
import org.stride.core.science.vdot.vdotHistory
import org.stride.core.science.vdot.vdotHistoryWeeks
import org.stride.core.science.vdot.vdotPredictionBand

/**
 * predictions.json (RACE-014 / PLAN-005) and vdot-history.json (PLAN-045), ported in PLAN-065 for the Android Fitness
 * VDOT chart. Part of the golden parity suite; kept in its own class (as PlanVisualsGoldenTest is) so parallel ports do
 * not edit GoldenParityTest.kt.
 */
class VdotProgressionGoldenTest {
    /** Race results in the golden carry every RaceResult field; predictions read only the PredictionRace ones. */
    private val lenient = Json { ignoreUnknownKeys = true }

    private fun predictCase(c: GoldenCase): JsonElement {
        val ctx = c.input.getValue("ctx").jsonObject
        fun given(key: String) = ctx[key]?.takeIf { it !is JsonNull }
        return encode(
            predictRaces(
                PredictionContext(
                    profile = goldenJson.decodeFromJsonElement(AthleteProfile.serializer(), ctx.getValue("profile")),
                    raceResults = given("raceResults")?.let { lenient.decodeFromJsonElement<List<PredictionRace>>(it) }.orEmpty(),
                    asOfDate = (ctx.getValue("asOfDate") as JsonPrimitive).content,
                    dailyLoads = given("dailyLoads")?.let { goldenJson.decodeFromJsonElement<List<DailyLoad>>(it) },
                    timeTrials = given("timeTrials")?.let { goldenJson.decodeFromJsonElement<List<VdotTimeTrial>>(it) }.orEmpty()
                )
            )
        )
    }

    /** #1172: a time trial among the evidence. Its own file: iOS replays predictions.json and records no time trials yet. */
    @Test
    fun timeTrialPredictionsGolden() {
        runGoldenFile("predictions-time-trials.json", mapOf("predictRaces" runs ::predictCase))
    }

    @Test
    fun predictionsGolden() {
        runGoldenFile(
            "predictions.json",
            mapOf(
                "riegelTimeSec" runs { c ->
                    JsonPrimitive(riegelTimeSec(c.arg("t1Sec"), c.arg("d1M"), c.arg("d2M"), c.arg<Double?>("exponent") ?: 1.06))
                },
                "predictRaces" runs ::predictCase,
                "assessGoal" runs { c -> encode(assessGoal(c.arg<RaceGoal?>("goal"), c.arg<RacePredictions>("predictions"))) },
                "goalDistanceM" runs { c -> JsonPrimitive(goalDistanceM(c.arg<RaceGoal>("goal"))) }
            )
        )
    }

    /**
     * predictionRangeAt has no golden of its own: these are the TS values for the "demo history" predictRaces case
     * (`predictionRangeAt(case.output, m)`), exact at a standard distance and log-log interpolated between them.
     */
    @Test
    fun predictionRangeAtMatchesTypeScript() {
        val case = loadGolden("predictions.json").first { it.fn == "predictRaces" && it.name.startsWith("demo history") }
        val ctx = case.input.getValue("ctx").jsonObject
        val predictions = predictRaces(
            PredictionContext(
                profile = goldenJson.decodeFromJsonElement(AthleteProfile.serializer(), ctx.getValue("profile")),
                raceResults = lenient.decodeFromJsonElement<List<PredictionRace>>(ctx.getValue("raceResults")),
                asOfDate = (ctx.getValue("asOfDate") as JsonPrimitive).content,
                dailyLoads = ctx["dailyLoads"]?.let { goldenJson.decodeFromJsonElement<List<DailyLoad>>(it) }
            )
        )
        val expected = mapOf(
            3000.0 to PredictionAt(719.0, 671.0, 770.0),
            5000.0 to PredictionAt(1238.0, 1156.0, 1326.0),
            15_000.0 to PredictionAt(3997.0, 3801.0, 4204.0),
            21_097.5 to PredictionAt(5760.0, 5560.0, 5967.0),
            30_000.0 to PredictionAt(8413.0, 7995.0, 8854.0),
            42_195.0 to PredictionAt(12_145.0, 11_366.0, 12_978.0),
            44_305.0 to PredictionAt(12_800.0, 11_953.0, 13_708.0),
            50_000.0 to null
        )
        expected.forEach { (m, want) -> assertEquals(want, predictionRangeAt(predictions, m), "at $m m") }
    }

    @Test
    fun vdotHistoryGolden() {
        runGoldenFile(
            "vdot-history.json",
            mapOf(
                "vdotHistoryWeeks" runs { c -> JsonPrimitive(vdotHistoryWeeks(c.arg<Double?>("weeks"))) },
                "trainingBreaks" runs { c -> encode(trainingBreaks(c.arg<List<TrainingDay>>("dailyLoads"), c.arg("from"), c.arg("asOf"))) },
                "vdotPredictionBand" runs { c ->
                    encode(vdotPredictionBand(c.arg<PredictionAt>("prediction"), c.arg("distanceM"), c.arg("asOf"), c.arg("raceDate")))
                },
                "vdotHistory" runs { c -> encode(vdotHistory(c.arg<VdotHistoryInput>("input"))) }
            )
        )
    }
}
