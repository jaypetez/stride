package org.stride.core.shared.race

import kotlin.test.Test
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.stride.core.shared.golden.checkKotlinGolden
import org.stride.core.shared.golden.kotlinGoldenJson

/**
 * `race-cockpit.json` and `race-day.json`: the race screens' models, Kotlin-generated (no TypeScript twin). The numbers
 * under them have their own goldens (pacing, heat, long-runs, predictions, taper); these pin the text and the shape.
 */
class RaceGoldenTest {
    private fun case(name: String, fn: String, input: JsonObject, output: JsonElement) = buildJsonObject {
        put("name", name)
        put("fn", fn)
        put("input", input)
        put("output", output)
    }

    private fun document(description: String, cases: List<JsonObject>) = buildJsonObject {
        put(
            "meta",
            buildJsonObject {
                put("generator", "android/core/shared RaceGoldenTest (Kotlin; no TypeScript twin)")
                put("update", "./android/gradlew -p android :core:shared:jvmTest -PupdateGoldens=true")
                put("description", description)
            }
        )
        put("cases", JsonArray(cases))
    }

    private fun cockpit(c: RaceGoldenScenarios.Cockpit): JsonObject = case(
        c.name,
        "raceCockpit",
        buildJsonObject {
            put("plan", c.plan)
            put("today", c.today)
            put("imperial", c.imperial)
            put("halfMarathonOn", c.race)
            put("tempC", c.weather?.tempC)
            put("dewPointC", c.weather?.dewPointC)
        },
        kotlinGoldenJson.encodeToJsonElement(RaceCockpit.serializer(), c.build())
    )

    @Test
    fun raceCockpitGolden() {
        checkKotlinGolden(
            "race-cockpit.json",
            document(
                "The race cockpit (RaceCockpits.build) for plan-builder.json's plans, run as written up to `today`, with " +
                    "predictions from a 1:42:30 half marathon on `halfMarathonOn`.",
                RaceGoldenScenarios.cockpits.map(::cockpit)
            )
        )
    }

    private fun evidence(c: RaceGoldenScenarios.Evidence): JsonObject {
        val shown = c.build()
        return case(
            c.name,
            "racePrediction",
            buildJsonObject {
                put("distanceM", c.distanceM)
                put("raceDaysAgo", c.raceDaysAgo)
                put("raceM", c.raceM)
                put("weeklyKm", c.weeklyKm)
                c.timeTrial?.let { put("timeTrial", "${it.distanceM.toInt()} m in ${it.timeSec.toInt()} s on ${it.date}") }
            },
            buildJsonObject {
                put("confidence", shown.confidence)
                put("rangeText", shown.prediction.rangeText)
                put("basisText", shown.prediction.basisText)
                put("evidenceText", shown.prediction.evidenceText)
            }
        )
    }

    @Test
    fun raceEvidenceGolden() {
        checkKotlinGolden(
            "race-evidence.json",
            document(
                "What the race page says about how much a prediction rests on (thinEvidenceText): words only when the engine's own " +
                    "confidence is low. VDOT 43.8 on 2027-03-14, from a race `raceDaysAgo` or, without one, the saved fitness number.",
                RaceGoldenScenarios.evidence.map(::evidence)
            )
        )
    }

    private fun raceDay(c: RaceGoldenScenarios.RaceDay): JsonObject = case(
        c.name,
        "raceDay",
        buildJsonObject {
            val r = c.request
            put("distance", r.goal.distance.wire)
            put("targetSec", r.targetSec)
            put("imperial", r.imperial)
            put("strategy", r.strategy.wire)
            put("rollingCourse", c.course)
            put("tempC", r.conditions?.tempC)
            put("dewPointC", r.conditions?.dewPointC)
        },
        kotlinGoldenJson.encodeToJsonElement(RaceDayModel.serializer(), c.build())
    )

    @Test
    fun raceDayGolden() {
        checkKotlinGolden(
            "race-day.json",
            document(
                "Race-day splits (RaceDays.build). The marathon cases carry form from CTL 62, ATL 58 on 2027-05-25 through the " +
                    "plan and compare the target with the prediction from a 1:42:30 half marathon.",
                RaceGoldenScenarios.raceDays().map(::raceDay)
            )
        )
    }
}
