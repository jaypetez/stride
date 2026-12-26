package org.stride.core.shared.race

import kotlin.test.Test
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.stride.core.science.model.AthleteProfile
import org.stride.core.science.model.DailyLoad
import org.stride.core.science.model.LoadMethod
import org.stride.core.science.model.PmcPoint
import org.stride.core.science.model.RaceDistance
import org.stride.core.science.model.RaceGoal
import org.stride.core.science.pacing.PacingStrategy
import org.stride.core.science.race.RaceDecider
import org.stride.core.science.util.DateKeys
import org.stride.core.science.vdot.PredictionContext
import org.stride.core.science.vdot.PredictionRace
import org.stride.core.science.vdot.VdotTimeTrial
import org.stride.core.science.vdot.predictRaceTimeSec
import org.stride.core.science.vdot.predictRaces
import org.stride.core.science.vdot.predictionRangeAt
import org.stride.core.shared.golden.checkKotlinGolden
import org.stride.core.shared.golden.kotlinGoldenJson
import org.stride.core.shared.metrics.confidenceLevelAt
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

    /** The race page's prediction for [distanceM] from one effort, old or recent, or from a saved fitness number alone. */
    private fun evidence(
        name: String,
        distanceM: Double,
        raceDaysAgo: Int?,
        raceM: Double = 21_097.5,
        weeklyKm: Double = 60.0,
        timeTrial: VdotTimeTrial? = null
    ): JsonObject {
        val today = "2027-03-14"
        val predictions = predictRaces(
            PredictionContext(
                profile = AthleteProfile(vdot = 43.8),
                raceResults = listOfNotNull(
                    raceDaysAgo?.let {
                        val sec = predictRaceTimeSec(43.8, raceM)
                        PredictionRace("7", DateKeys.addDays(today, -it), "Riverside", raceM, sec, 43.8, true, RaceDecider.USER)
                    }
                ),
                asOfDate = today,
                dailyLoads = (1..56).map { DateKeys.addDays(today, -it) }.reversed()
                    .map {
                        DailyLoad(
                            it,
                            tss = 50.0,
                            durationSec = weeklyKm * 330 / 7,
                            distanceM = weeklyKm * 1000 / 7,
                            method = LoadMethod.RTSS
                        )
                    },
                timeTrials = listOfNotNull(timeTrial)
            )
        )
        val b = RaceFixtures.built(RaceFixtures.MARATHON)
        val goal = RaceGoal(distance = RaceDistance.CUSTOM, customDistanceM = distanceM, date = "2027-05-30")
        val plan = b.plan.copy(goal = goal)
        val shown =
            assertNotNull(RaceCockpits.build(RaceCockpitRequest(plan, today, imperial = false, predictions = predictions))?.prediction)
        return case(
            name,
            "racePrediction",
            buildJsonObject {
                put("distanceM", distanceM)
                put("raceDaysAgo", raceDaysAgo)
                put("raceM", raceM)
                put("weeklyKm", weeklyKm)
                timeTrial?.let { put("timeTrial", "${it.distanceM.toInt()} m in ${it.timeSec.toInt()} s on ${it.date}") }
            },
            buildJsonObject {
                put("confidence", assertNotNull(confidenceLevelAt(predictions, distanceM)))
                put("rangeText", shown.rangeText)
                put("basisText", shown.basisText)
                put("evidenceText", shown.evidenceText)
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
                listOf(
                    evidence("marathon from a fresh half", 42_195.0, 10),
                    evidence("marathon from a half ten weeks ago", 42_195.0, 70),
                    evidence("marathon from a fresh 5K", 42_195.0, 10, 5_000.0),
                    evidence("marathon from an old 5K", 42_195.0, 100, 5_000.0),
                    evidence("marathon from an old 5K on few kilometres", 42_195.0, 100, 5_000.0, weeklyKm = 20.0),
                    evidence("5K from an old marathon", 5_000.0, 100, 42_195.0),
                    evidence("10K from a fitness number without a date", 10_000.0, null),
                    evidence("marathon from a fitness number on few kilometres", 42_195.0, null, weeklyKm = 20.0),
                    evidence(
                        "marathon from a 5K time trial, newer and faster than the race",
                        42_195.0,
                        70,
                        timeTrial = VdotTimeTrial("tt", "2027-01-17", 5_000.0, 1_290.0)
                    )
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
                    raceDay(
                        "marathon in 3:30, on race morning",
                        RaceDayRequest(
                            marathon,
                            12_600.0,
                            imperial = false,
                            plan = b.plan,
                            form = PmcPoint(assertNotNull(marathon.date), 60.0, 40.0, 18.0),
                            prediction = prediction
                        )
                    ),
                    raceDay("10K in 45:00, km", RaceDayRequest(RaceGoal(distance = RaceDistance.TEN_K), 2700.0, imperial = false)),
                    raceDay(
                        "10K, too hot to pace",
                        RaceDayRequest(
                            RaceGoal(distance = RaceDistance.TEN_K),
                            2700.0,
                            imperial = false,
                            conditions = ExpectedConditions(36.0, 30.0)
                        )
                    )
                )
            )
        )
    }
}
