package org.stride.core.data

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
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
import org.stride.core.data.plan.PlanRequest
import org.stride.core.data.plan.PlanResult
import org.stride.core.data.plan.PreviousPlan
import org.stride.core.database.entity.RaceResultEntity
import org.stride.core.database.toEntity
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.plan.CheckpointAction
import org.stride.core.science.plan.planToIcs
import org.stride.core.science.plan.planTrainingVdot
import org.stride.core.science.vdot.predictRaceTimeSec

/** A plan is made on the runner's day, not on UTC's: a result of the day after is new evidence for its checkpoints. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PlanCreationDayTest {
    @get:Rule
    val tmp = TemporaryFolder()

    /** 18:00 on Sunday 1 November in Los Angeles, already 2 November in UTC. */
    private val evening = Instant.parse("2026-11-02T02:00:00Z")

    private suspend fun TestEnv.planMadeOnTheEvening(): TrainingPlan {
        clock.zoneId = ZoneId.of("America/Los_Angeles")
        clock.instant = evening
        return assertIs<PlanResult.Created>(plans.create(PlanRequest.build(8))).plan
    }

    /** What the loop decides on 4 November after a 5 km race on the 2nd, 5% faster than the plan. */
    private suspend fun TestEnv.checkpointAfterRacingTheNextDay(plan: TrainingPlan): CheckpointAction? {
        val date = "2026-11-02"
        db.activityDao().upsert(planRuns(plan, LocalDate.parse("2026-11-04")).map { it.toEntity(clock.zone()) })
        val vdot = planTrainingVdot(plan, date)!! * 1.05
        val time = predictRaceTimeSec(vdot, 5000.0)
        val run = planRuns(plan, LocalDate.parse("2026-11-04")).first()
            .copy(id = 9001L, distanceM = 5000.0, durationSec = time, movingTimeSec = time)
        db.activityDao().upsert(listOf(run.toEntity(clock.zone())))
        db.raceDao().upsertResults(
            listOf(
                RaceResultEntity(
                    activityId = 9001L, date = date, startDate = "${date}T16:00:00Z",
                    startEpochSec = LocalDate.parse(date).atTime(16, 0).toEpochSecond(ZoneOffset.UTC),
                    name = "Town 5k", sport = "RUN", distanceM = 5000.0, movingTimeSec = time, elapsedTimeSec = time,
                    vdot = vdot, score = 0.95, isRace = true, reasons = "Named as a race", detectedAt = "${date}T17:00:00Z"
                )
            )
        )
        clock.instant = Instant.parse("2026-11-04T18:00:00Z")
        progress.refresh()
        return assertNotNull(adaptation.adapt()).checkpoint?.action
    }

    @Test
    fun aFasterRaceOnTheDayAfterThePlanWasMadeCounts() = runTest(UnconfinedTestDispatcher()) {
        val env = TestEnv(this, UnconfinedTestDispatcher(testScheduler), tmp.root)
        val plan = env.planMadeOnTheEvening()

        assertEquals("2026-11-01T18:00:00-08:00", plan.createdAt)
        assertTrue("DTSTAMP:20261102T020000Z" in planToIcs(plan), "the calendar keeps the instant")
        assertEquals(CheckpointAction.RAISE, env.checkpointAfterRacingTheNextDay(plan))
    }

    @Test
    fun itCountsForAPlanAnEarlierVersionStoredInUtc() = runTest(UnconfinedTestDispatcher()) {
        val env = TestEnv(this, UnconfinedTestDispatcher(testScheduler), tmp.root)
        env.planMadeOnTheEvening()
        val made = assertNotNull(env.plans.current())
        val old = made.plan.copy(createdAt = evening.toString())
        env.plans.save(made.copy(plan = old, previous = PreviousPlan(old, made.context)))

        val read = assertNotNull(env.plans.current())
        assertEquals(made.plan, read.plan)
        assertEquals(made.plan, read.previous?.plan, "an undo brings back the right day too")
        assertEquals(CheckpointAction.RAISE, env.checkpointAfterRacingTheNextDay(read.plan))
    }

    /** Dating it later could only take a result away, and the stored text may be a runner's own day in London. */
    @Test
    fun aStoredPlanIsNeverDatedLater() = runTest(UnconfinedTestDispatcher()) {
        val env = TestEnv(this, UnconfinedTestDispatcher(testScheduler), tmp.root)
        env.planMadeOnTheEvening()
        val made = assertNotNull(env.plans.current())
        env.clock.zoneId = ZoneId.of("Pacific/Auckland")
        val stored = "2026-11-01T20:00:00Z"
        env.plans.save(made.copy(plan = made.plan.copy(createdAt = stored)))

        assertEquals(stored, env.plans.current()?.plan?.createdAt)
    }
}
