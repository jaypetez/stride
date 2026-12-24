package org.stride.core.shared.race

import kotlin.test.Test
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.stride.core.science.model.PmcPoint
import org.stride.core.science.model.RaceDistance
import org.stride.core.science.model.RaceGoal
import org.stride.core.science.pacing.PacingStrategy
import org.stride.core.science.vdot.predictionRangeAt
import org.stride.core.shared.golden.checkKotlinGolden
import org.stride.core.shared.golden.kotlinGoldenJson
import org.stride.core.shared.plan.PlanFixtures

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

    @Suppress("LongParameterList") // one case's inputs
    private fun cockpit(
        name: String,
        plan: String,
        today: String,
        imperial: Boolean,
        race: String?,
        weather: ExpectedConditions? = null
    ): JsonObject {
        val b = RaceFixtures.built(plan)
        val model = RaceCockpits.build(
            RaceCockpitRequest(
                plan = b.plan,
                today = today,
                imperial = imperial,
                predictions = race?.let { RaceFixtures.predictions(today, it) },
                runs = RaceFixtures.runs(b, today),
                progress = RaceFixtures.progress(b, today),
                marathon = b.marathon,
                conditions = weather
            )
        )
        return case(
            name,
            "raceCockpit",
            buildJsonObject {
                put("plan", plan)
                put("today", today)
                put("imperial", imperial)
                put("halfMarathonOn", race)
                put("tempC", weather?.tempC)
                put("dewPointC", weather?.dewPointC)
            },
            kotlinGoldenJson.encodeToJsonElement(RaceCockpit.serializer(), assertNotNull(model))
        )
    }

    @Test
    fun raceCockpitGolden() {
        checkKotlinGolden(
            "race-cockpit.json",
            document(
                "The race cockpit (RaceCockpits.build) for plan-builder.json's plans, run as written up to `today`, with " +
                    "predictions from a 1:42:30 half marathon on `halfMarathonOn`.",
                listOf(
                    cockpit("marathon, 11 weeks out", RaceFixtures.MARATHON, "2027-03-14", false, "2027-02-28"),
                    cockpit(
                        "marathon, race week in miles with a warm forecast",
                        RaceFixtures.MARATHON,
                        "2027-05-25",
                        true,
                        "2027-04-18",
                        ExpectedConditions(22.0, 15.0)
                    ),
                    cockpit("5K without a goal time or a prediction", "5K race in 9 weeks", PlanFixtures.TODAY, false, null)
                )
            )
        )
    }

    private fun raceDay(name: String, r: RaceDayRequest, course: Boolean = false): JsonObject = case(
        name,
        "raceDay",
        buildJsonObject {
            put("distance", r.goal.distance.wire)
            put("targetSec", r.targetSec)
            put("imperial", r.imperial)
            put("strategy", r.strategy.wire)
            put("rollingCourse", course)
            put("tempC", r.conditions?.tempC)
            put("dewPointC", r.conditions?.dewPointC)
        },
        kotlinGoldenJson.encodeToJsonElement(RaceDayModel.serializer(), assertIs<RaceDayOutcome.Ready>(RaceDays.build(r)).model)
    )

    @Test
    fun raceDayGolden() {
        val b = RaceFixtures.built(RaceFixtures.MARATHON)
        val marathon = b.plan.goal
        val prediction = predictionRangeAt(RaceFixtures.predictions("2027-05-25", "2027-04-18"), 42_195.0)
        val form = PmcPoint("2027-05-25", 62.0, 58.0, 4.0)
        checkKotlinGolden(
            "race-day.json",
            document(
                "Race-day splits (RaceDays.build). The marathon cases carry form from CTL 62, ATL 58 on 2027-05-25 through the " +
                    "plan and compare the target with the prediction from a 1:42:30 half marathon.",
                listOf(
                    raceDay(
                        "marathon in 3:30, even, km",
                        RaceDayRequest(marathon, 12_600.0, imperial = false, plan = b.plan, form = form, prediction = prediction)
                    ),
                    raceDay(
                        "marathon in 3:45, negative split on a rolling course in the warm, miles",
                        RaceDayRequest(
                            marathon,
                            13_500.0,
                            imperial = true,
                            strategy = PacingStrategy.NEGATIVE,
                            profile = RaceFixtures.course,
                            conditions = ExpectedConditions(22.0, 15.0),
                            plan = b.plan,
                            form = form,
                            prediction = prediction
                        ),
                        course = true
                    ),
                    raceDay("10K in 45:00, km", RaceDayRequest(RaceGoal(distance = RaceDistance.TEN_K), 2700.0, imperial = false)),
                    raceDay(
                        "10K, too hot to pace",
                        RaceDayRequest(
                            RaceGoal(distance = RaceDistance.TEN_K),
                            2700.0,
                            imperial = false,
                            conditions = ExpectedConditions(36.0, 28.0)
                        )
                    )
                )
            )
        )
    }
}
