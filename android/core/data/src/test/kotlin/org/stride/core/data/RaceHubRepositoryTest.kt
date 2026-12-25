package org.stride.core.data

import java.time.Instant
import java.time.LocalDate
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.stride.core.data.demo.DemoMode
import org.stride.core.data.export.DataExporter
import org.stride.core.data.fuel.FuelRepository
import org.stride.core.data.plan.PlanRequest
import org.stride.core.data.race.FuelHubRepository
import org.stride.core.data.race.RaceHub
import org.stride.core.data.race.RaceHubRepository
import org.stride.core.data.repository.RaceCockpitRepository
import org.stride.core.data.repository.RacePlanRepository
import org.stride.core.data.repository.RaceRepository
import org.stride.core.science.model.RaceDistance
import org.stride.core.science.pacing.ElevationPoint
import org.stride.core.science.plan.RaceWeekPhase
import org.stride.core.shared.race.ExpectedConditions
import org.stride.core.shared.race.RaceOutcome
import org.stride.core.shared.race.RacePlanInputs

/** The race hub over the demo store: no race, before it, race day and after it; and the stored race plan. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class RaceHubRepositoryTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private class Setup(val env: TestEnv, val racePlans: RacePlanRepository, val hub: RaceHubRepository, val exporter: DataExporter) {
        suspend fun ahead() = assertIs<RaceHub.Ahead>(hub.observe().first())

        suspend fun passed() = assertIs<RaceHub.Passed>(hub.observe().first())
    }

    private suspend fun TestScope.demo(): Setup {
        val d = UnconfinedTestDispatcher(testScheduler)
        val env = TestEnv(this, d, tmp.root)
        DemoMode(env.context, env.holder, env.prefs, env.clock, env.recomputer, d).load(env.db)
        val racePlans = RacePlanRepository(env.holder, d)
        val fuel = FuelRepository(env.holder, env.clock, d)
        val fuelHub = FuelHubRepository(env.holder, env.prefs, env.clock, env.plans, env.progress, fuel, racePlans, d)
        val cockpits = RaceCockpitRepository(env.holder, env.prefs, env.clock, env.recomputer, env.plans, env.progress, d)
        val races = RaceRepository(env.holder, env.clock, d)
        val hub = RaceHubRepository(
            env.holder,
            env.prefs,
            env.clock,
            env.plans,
            env.progress,
            cockpits,
            racePlans,
            races,
            env.insights(d),
            fuel,
            fuelHub,
            d
        )
        return Setup(env, racePlans, hub, DataExporter(env.holder, env.prefs, env.clock, env.plans, env.progress, d))
    }

    private suspend fun Setup.marathon() =
        env.plans.create(PlanRequest(RaceDistance.MARATHON, LocalDate.parse(RACE), goalTimeSec = 12_600.0))

    @Test
    fun withoutAPlanThereIsNoRace() = runTest(UnconfinedTestDispatcher()) {
        assertEquals(RaceHub.NoRace(hasPlan = false), demo().hub.observe().first())
    }

    @Test
    fun aheadOfTheRaceTheRunnersEntriesReachTheSplits() = runTest(UnconfinedTestDispatcher()) {
        val s = demo()
        s.marathon()
        val first = s.ahead()
        assertEquals(12_600.0, first.pacing?.targetSec)
        assertEquals(RaceWeekPhase.BEFORE, first.week.week.phase)
        val course = listOf(ElevationPoint(0.0, 12.5), ElevationPoint(21_000.0, 60.0), ElevationPoint(42_195.0, 10.0))
        s.racePlans.update(RACE) {
            it.copy(
                targetSec = 13_000.0,
                negativeSplit = true,
                conditions = ExpectedConditions(22.0, 16.0),
                course = course,
                courseName = "c.gpx",
                mileSplits = true
            )
        }
        val changed = s.ahead()
        assertEquals(course, changed.inputs.course)
        val pacing = assertNotNull(changed.pacing)
        assertEquals("negative", pacing.strategy)
        assertEquals(27, pacing.splits.size)
        assertTrue(pacing.targetSec > 13_000.0, "slowed for the heat")
        assertEquals(pacing.targetSec, pacing.splits.last().cumulativeSec, 1.0)
        assertNotNull(pacing.course)
    }

    @Test
    fun raceDayTurnsToRecoveryOnceItIsOver() = runTest(UnconfinedTestDispatcher()) {
        val s = demo()
        s.marathon()
        s.env.clock.instant = Instant.parse("${RACE}T07:00:00Z")
        assertEquals(RaceWeekPhase.RACE_DAY, s.ahead().week.week.phase)
        s.racePlans.update(RACE) { it.copy(outcome = RaceOutcome.FINISHED) }
        val passed = s.passed()
        assertEquals(RaceOutcome.FINISHED, passed.outcome)
        assertNull(passed.recovery, "the block starts tomorrow")
    }

    @Test
    fun afterTheRaceItAsksAndOnlyAFinishStartsABlockByItself() = runTest(UnconfinedTestDispatcher()) {
        val s = demo()
        s.marathon()
        s.env.clock.instant = Instant.parse("2027-02-02T07:00:00Z")
        val unknown = s.passed()
        assertNull(unknown.outcome)
        assertNull(unknown.recovery)

        s.racePlans.update(RACE) { it.copy(outcome = RaceOutcome.FINISHED) }
        assertEquals(2, assertNotNull(s.passed().recovery).dayNumber)
        s.racePlans.update(RACE) { it.copy(recoveryWanted = false) }
        assertNull(s.passed().recovery)

        s.racePlans.update(RACE) { it.copy(outcome = RaceOutcome.NOT_FINISHED, recoveryWanted = null) }
        assertNull(s.passed().recovery, "a choice, never automatic")
        s.racePlans.update(RACE) { it.copy(recoveryWanted = true) }
        assertNotNull(s.passed().recovery)

        s.racePlans.update(RACE) { it.copy(outcome = RaceOutcome.NOT_STARTED) }
        assertNull(s.passed().recovery)
    }

    @Test
    fun theRacePlanIsInTheExportOnlyWhenThereIsOne() = runTest(UnconfinedTestDispatcher()) {
        val s = demo()
        assertTrue("racePlans" !in s.exporter.exportJson())
        s.racePlans.update(RACE) { it.copy(startTime = "09:30") }
        s.racePlans.update(RACE) { it.copy(startedAt = "2027-01-31T09:31:00Z", recoveryWanted = false) }
        val saved = RacePlanInputs(RACE, startTime = "09:30", startedAt = "2027-01-31T09:31:00Z", recoveryWanted = false)
        assertEquals(listOf(saved), s.exporter.export(s.env.db).racePlans)
    }

    private companion object {
        const val RACE = "2027-01-31"
    }
}
