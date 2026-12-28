package org.stride.core.shared.race

import org.stride.core.science.model.AthleteProfile
import org.stride.core.science.model.PlanProgress
import org.stride.core.science.model.PlanProgressEntry
import org.stride.core.science.model.PlanProgressSource
import org.stride.core.science.model.PlanSessionStatus
import org.stride.core.science.model.WorkoutType
import org.stride.core.science.pacing.ElevationPoint
import org.stride.core.science.plan.PlanHistoryRun
import org.stride.core.science.plan.planSessions
import org.stride.core.science.race.RaceDecider
import org.stride.core.science.vdot.PredictionContext
import org.stride.core.science.vdot.PredictionRace
import org.stride.core.science.vdot.RacePredictions
import org.stride.core.science.vdot.predictRaces
import org.stride.core.shared.plan.PlanBuildOutcome
import org.stride.core.shared.plan.PlanBuilder
import org.stride.core.shared.plan.PlanFixtures

/**
 * The race fixtures: the plan builder's plans, run as written up to a day, and a half marathon to predict from. Here and not with
 * the tests because the iOS bridge tests build them too, through the framework; never for the app.
 */
internal object RaceFixtures {
    const val MARATHON = "marathon over 24 weeks with a goal time"

    fun built(name: String): PlanBuildOutcome.Built =
        PlanBuilder.build(PlanFixtures.requests.toMap().getValue(name), PlanFixtures.context()) as PlanBuildOutcome.Built

    /** Every planned run before [today], run as planned. */
    fun runs(b: PlanBuildOutcome.Built, today: String): List<PlanHistoryRun> =
        done(b, today).mapNotNull { s -> s.session.targetDistanceM?.let { PlanHistoryRun(s.date, it, "run") } }

    fun progress(b: PlanBuildOutcome.Built, today: String) = PlanProgress(
        planId = b.plan.id,
        updatedAt = "",
        entries = done(b, today).map {
            PlanProgressEntry(
                key = it.key,
                date = it.date,
                index = it.index,
                status = PlanSessionStatus.COMPLETED,
                source = PlanProgressSource.MATCHER
            )
        },
        overrides = emptyList()
    )

    private fun done(b: PlanBuildOutcome.Built, today: String) =
        planSessions(b.plan).filter { it.date < today && it.session.type != WorkoutType.CROSS_TRAINING }

    /** Predictions from a half marathon in 1:42:30 on [raceDate]. */
    fun predictions(today: String, raceDate: String): RacePredictions = predictRaces(
        PredictionContext(
            profile = AthleteProfile(),
            raceResults = listOf(PredictionRace("7", raceDate, "Riverside Half", 21_097.5, 6150.0, 43.8, true, RaceDecider.USER)),
            asOfDate = today,
            dailyLoads = emptyList()
        )
    )

    /** A rolling course: 60 m up and down every 10 km. */
    val course = List(424) { i ->
        val into = (i * 100) % 10_000
        ElevationPoint(i * 100.0, 20.0 + if (into <= 5_000) into * 0.012 else (10_000 - into) * 0.012)
    }
}
