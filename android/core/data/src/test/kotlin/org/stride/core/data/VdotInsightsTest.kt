package org.stride.core.data

import java.time.LocalDate
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.stride.core.data.demo.DemoMode
import org.stride.core.data.metrics.resolve
import org.stride.core.data.metrics.toScience
import org.stride.core.data.plan.PlanRequest
import org.stride.core.data.plan.PlanResult
import org.stride.core.database.toModel
import org.stride.core.science.model.RaceDistance
import org.stride.core.science.plan.fitnessSeed
import org.stride.core.science.pmc.toDailyLoads
import org.stride.core.science.vdot.PredictionContext
import org.stride.core.science.vdot.PredictionRace
import org.stride.core.science.vdot.ResolveVdotInput
import org.stride.core.science.vdot.VdotEvidenceKind
import org.stride.core.science.vdot.VdotProfileInput
import org.stride.core.science.vdot.VdotRaceInput
import org.stride.core.science.vdot.predictRaces
import org.stride.core.science.vdot.resolveCurrentVdot
import org.stride.core.science.vdot.toTrainingDay

/**
 * PLAN-065: Fitness takes its current VDOT from the resolver (PLAN-004), its race estimates from the fused predictions
 * (PLAN-005) and its chart from the VDOT history (PLAN-045), all over the same inputs the TS surfaces gather.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class VdotInsightsTest {
    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun fitnessUsesTheResolverVdotAndTheFusedRanges() = runTest(UnconfinedTestDispatcher()) {
        val env = TestEnv(this, UnconfinedTestDispatcher(testScheduler), tmp.root)
        DemoMode(env.context, env.holder, env.prefs, env.clock, env.recomputer, UnconfinedTestDispatcher(testScheduler)).load(env.db)
        val fitness = env.insights(UnconfinedTestDispatcher(testScheduler)).fitness()

        val today = env.clock.today().toString()
        val profile = env.recomputer.resolvedProfile()
        val sci = env.db.activityDao().allChronological().map { it.toModel().toScience(null, env.clock.zone()) }
        val races = resolve(env.db.raceDao().allResults(), env.db.raceDao().allOverrides())
        assertTrue(races.any { it.isRace }, "the demo has races")
        val loads = toDailyLoads(sci, profile)
        val resolution = resolveCurrentVdot(
            ResolveVdotInput(
                asOf = today,
                races = races.map { VdotRaceInput(it.activityId, it.date, it.distance, it.movingTime, it.vdot, it.isRace) },
                profile = profile.vdot?.let { VdotProfileInput(it, profile.anchorsUpdatedAt) },
                trainingVdot = fitnessSeed(sci, today)?.vdot,
                dailyLoads = loads.map { it.toTrainingDay() }
            )
        )
        assertEquals(assertNotNull(resolution.vdot), fitness.currentVdot)

        val predicted = predictRaces(
            PredictionContext(
                profile,
                races.map { PredictionRace(it.activityId, it.date, it.name, it.distance, it.movingTime, it.vdot, it.isRace, it.decidedBy) },
                today,
                loads
            )
        )
        assertEquals(4, fitness.predictions.size)
        fitness.predictions.zip(predicted.predictions).forEach { (row, p) ->
            val range = assertNotNull(p.range)
            assertEquals(range.medianSec, row.timeSec)
            assertEquals(range.lowSec, row.lowSec)
            assertEquals(range.highSec, row.highSec)
            assertTrue(range.lowSec < range.medianSec && range.medianSec < range.highSec, "a range, not a point: ${row.label}")
        }

        // No plan and no race goal: the history has steps on evidence but no band.
        val history = assertNotNull(fitness.vdotHistory)
        assertTrue(history.steps.isNotEmpty())
        assertTrue(history.steps.drop(1).all { s -> s.evidence.any { it.kind != VdotEvidenceKind.START } }, "steps only on evidence")
        assertNull(history.band)
        assertEquals("No goal race: no band to race day.", history.bandReason)
    }

    @Test
    fun aRacePlanGoalAddsThePredictionAndTheBandToRaceDay() = runTest(UnconfinedTestDispatcher()) {
        val env = TestEnv(this, UnconfinedTestDispatcher(testScheduler), tmp.root)
        DemoMode(env.context, env.holder, env.prefs, env.clock, env.recomputer, UnconfinedTestDispatcher(testScheduler)).load(env.db)
        val race = LocalDate.parse("2027-02-28")
        assertIs<PlanResult.Created>(env.plans.create(PlanRequest(RaceDistance.HALF, race, goalTimeSec = 6000.0)))

        val history = assertNotNull(env.insights(UnconfinedTestDispatcher(testScheduler)).fitness().vdotHistory)
        val goal = assertNotNull(history.goal)
        assertEquals(21_097.5, goal.distanceM)
        assertEquals(race.toString(), goal.date)
        assertEquals(6000.0, goal.goalTimeSec)
        assertNotNull(history.prediction)
        val band = assertNotNull(history.band)
        assertEquals(race.toString(), band.raceDate)
        assertEquals(race.toString(), band.points.last().date)
        // The band widens monotonically toward race day.
        band.points.zipWithNext().forEach { (a, b) -> assertTrue(b.highSec - b.lowSec >= a.highSec - a.lowSec) }
        assertNotNull(history.axis).ticks.forEach { assertNotNull(it.goalTimeSec, "the end axis labels goal times") }
    }
}
