package org.stride.core.shared.race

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
import org.stride.core.shared.metrics.confidenceLevelAt
import org.stride.core.shared.plan.PlanFixtures

/**
 * The cases of race-cockpit.json, race-day.json and race-evidence.json by name, for the golden test and for the iOS bridge tests
 * through the framework. Never for the app.
 */
internal object RaceGoldenScenarios {
    class Cockpit(
        val name: String,
        val plan: String,
        val today: String,
        val imperial: Boolean,
        /** The day of the half marathon to predict from. */
        val race: String?,
        val weather: ExpectedConditions? = null
    ) {
        fun build(): RaceCockpit {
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
            return checkNotNull(model)
        }
    }

    val cockpits = listOf(
        Cockpit("marathon, 11 weeks out", RaceFixtures.MARATHON, "2027-03-14", false, "2027-02-28"),
        Cockpit(
            "marathon, race week in miles with a warm forecast",
            RaceFixtures.MARATHON,
            "2027-05-25",
            true,
            "2027-04-18",
            ExpectedConditions(22.0, 15.0)
        ),
        Cockpit("5K without a goal time or a prediction", "5K race in 9 weeks", PlanFixtures.TODAY, false, null)
    )

    class RaceDay(val name: String, val request: RaceDayRequest, val course: Boolean = false) {
        fun build(): RaceDayModel = (RaceDays.build(request) as RaceDayOutcome.Ready).model
    }

    fun raceDays(): List<RaceDay> {
        val b = RaceFixtures.built(RaceFixtures.MARATHON)
        val marathon = b.plan.goal
        val prediction = predictionRangeAt(RaceFixtures.predictions("2027-05-25", "2027-04-18"), 42_195.0)
        val form = PmcPoint("2027-05-25", 62.0, 58.0, 4.0)
        return listOf(
            RaceDay(
                "marathon in 3:30, even, km",
                RaceDayRequest(marathon, 12_600.0, imperial = false, plan = b.plan, form = form, prediction = prediction)
            ),
            RaceDay(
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
            RaceDay(
                "marathon in 3:30, on race morning",
                RaceDayRequest(
                    marathon,
                    12_600.0,
                    imperial = false,
                    plan = b.plan,
                    form = PmcPoint(checkNotNull(marathon.date), 60.0, 40.0, 18.0),
                    prediction = prediction
                )
            ),
            RaceDay("10K in 45:00, km", RaceDayRequest(RaceGoal(distance = RaceDistance.TEN_K), 2700.0, imperial = false)),
            RaceDay(
                "10K, too hot to pace",
                RaceDayRequest(
                    RaceGoal(distance = RaceDistance.TEN_K),
                    2700.0,
                    imperial = false,
                    conditions = ExpectedConditions(36.0, 30.0)
                )
            )
        )
    }

    /** The race page's prediction for [distanceM] from one effort, old or recent, or from a saved fitness number alone. */
    class Evidence(
        val name: String,
        val distanceM: Double,
        val raceDaysAgo: Int?,
        val raceM: Double = 21_097.5,
        val weeklyKm: Double = 60.0,
        val timeTrial: VdotTimeTrial? = null
    ) {
        class Shown(val confidence: String, val prediction: CockpitPrediction)

        fun build(): Shown {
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
                    dailyLoads = (1..56).map { DateKeys.addDays(today, -it) }.reversed().map {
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
            val goal = RaceGoal(distance = RaceDistance.CUSTOM, customDistanceM = distanceM, date = "2027-05-30")
            val plan = RaceFixtures.built(RaceFixtures.MARATHON).plan.copy(goal = goal)
            val cockpit = RaceCockpits.build(RaceCockpitRequest(plan, today, imperial = false, predictions = predictions))
            return Shown(checkNotNull(confidenceLevelAt(predictions, distanceM)), checkNotNull(cockpit?.prediction))
        }
    }

    val evidence = listOf(
        Evidence("marathon from a fresh half", 42_195.0, 10),
        Evidence("marathon from a half ten weeks ago", 42_195.0, 70),
        Evidence("marathon from a fresh 5K", 42_195.0, 10, 5_000.0),
        Evidence("marathon from an old 5K", 42_195.0, 100, 5_000.0),
        Evidence("marathon from an old 5K on few kilometres", 42_195.0, 100, 5_000.0, weeklyKm = 20.0),
        Evidence("5K from an old marathon", 5_000.0, 100, 42_195.0),
        Evidence("10K from a fitness number without a date", 10_000.0, null),
        Evidence("marathon from a fitness number on few kilometres", 42_195.0, null, weeklyKm = 20.0),
        Evidence(
            "marathon from a 5K time trial, newer and faster than the race",
            42_195.0,
            70,
            timeTrial = VdotTimeTrial("tt", "2027-01-17", 5_000.0, 1_290.0)
        )
    )
}
