package org.stride.core.data

import java.time.Instant
import java.time.LocalDate
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.stride.core.data.demo.DemoMode
import org.stride.core.data.export.DataExporter
import org.stride.core.data.fuel.FuelRepository
import org.stride.core.data.plan.PlanEditing
import org.stride.core.data.plan.PlanRequest
import org.stride.core.data.race.FuelHubRepository
import org.stride.core.data.race.RaceHub
import org.stride.core.data.race.RaceHubRepository
import org.stride.core.data.readiness.ReadinessRepository
import org.stride.core.data.repository.ActivityRepository
import org.stride.core.data.repository.RaceCockpitRepository
import org.stride.core.data.repository.RacePlanRepository
import org.stride.core.data.repository.RaceRepository
import org.stride.core.data.repository.WellnessRepository
import org.stride.core.data.today.TodayRepository
import org.stride.core.database.entity.SelfReportEntity
import org.stride.core.model.CheckInSymptom
import org.stride.core.science.fuel.FuelVisibility
import org.stride.core.science.model.RaceDistance
import org.stride.core.science.model.ReadinessLevel
import org.stride.core.science.pacing.ElevationPoint
import org.stride.core.science.plan.PainArea
import org.stride.core.science.plan.PainReport
import org.stride.core.science.plan.PainSeverity
import org.stride.core.science.plan.RaceWeekPhase
import org.stride.core.science.plan.RecoveryStatus
import org.stride.core.science.plan.planSessions
import org.stride.core.science.wellness.readinessV2
import org.stride.core.shared.race.ExpectedConditions
import org.stride.core.shared.race.RaceOutcome
import org.stride.core.shared.race.RacePlanInputs
import org.stride.core.shared.race.RaceTargetSource
import org.stride.core.shared.today.TodayAnswerKind

/** The race hub over the demo store: no race, before it, race day and after it; and the stored race plan. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class RaceHubRepositoryTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private class Setup(
        val env: TestEnv,
        val today: TodayRepository,
        val racePlans: RacePlanRepository,
        val hub: RaceHubRepository,
        val exporter: DataExporter
    ) {
        suspend fun ahead() = assertIs<RaceHub.Ahead>(hub.observe().first())

        suspend fun passed() = assertIs<RaceHub.Passed>(hub.observe().first())
    }

    private suspend fun TestScope.demo(): Setup {
        val d = UnconfinedTestDispatcher(testScheduler)
        val env = TestEnv(this, d, tmp.root)
        DemoMode(env.context, env.holder, env.prefs, env.clock, env.recomputer, d).load(env.db)
        val racePlans = RacePlanRepository(env.holder, d)
        val fuel = FuelRepository(env.holder, env.clock, d)
        val cockpits = RaceCockpitRepository(env.holder, env.prefs, env.clock, env.recomputer, env.plans, env.progress, d)
        val fuelHub = FuelHubRepository(
            env.holder,
            env.prefs,
            env.clock,
            env.plans,
            env.progress,
            fuel,
            racePlans,
            cockpits,
            env.adaptation,
            d
        )
        val races = RaceRepository(env.holder, env.clock, d)
        val insights = env.insights(d)
        val today = TodayRepository(
            insights,
            ActivityRepository(env.holder),
            WellnessRepository(env.holder),
            env.prefs,
            env.adaptation,
            env.plans,
            env.progress,
            ReadinessRepository(env.holder, env.clock, insights, env.adaptation, d),
            PlanEditing(env.plans, env.adaptation, env.progress, env.prefs, env.clock, d),
            d
        )
        val hub = RaceHubRepository(
            env.holder,
            env.prefs,
            env.clock,
            env.plans,
            env.progress,
            cockpits,
            racePlans,
            races,
            insights,
            fuel,
            fuelHub,
            env.adaptation,
            today,
            d
        )
        return Setup(env, today, racePlans, hub, DataExporter(env.holder, env.prefs, env.clock, env.plans, env.progress, d))
    }

    private suspend fun Setup.marathon(goalSec: Double = 12_600.0) =
        env.plans.create(PlanRequest(RaceDistance.MARATHON, LocalDate.parse(RACE), goalTimeSec = goalSec))

    @Test
    fun aGoalWithinReachIsPacedFor() = runTest(UnconfinedTestDispatcher()) {
        val s = demo()
        s.marathon()
        val ahead = s.ahead()
        assertEquals("stretch", ahead.cockpit.goal.rating)
        assertEquals(RaceTargetSource.GOAL to false, ahead.target?.let { it.source to it.goalTooFast })
        assertEquals(12_600.0, ahead.pacing?.targetSec)
    }

    @Test
    fun withoutAPlanThereIsNoRace() = runTest(UnconfinedTestDispatcher()) {
        assertEquals(RaceHub.NoRace(hasPlan = false), demo().hub.observe().first())
    }

    @Test
    fun aheadOfTheRaceTheRunnersEntriesReachTheSplits() = runTest(UnconfinedTestDispatcher()) {
        val s = demo()
        s.marathon(goalSec = TOO_FAST_SEC)
        val first = s.ahead()
        // This goal is out of reach for now: the likely time is paced for until they pick the goal.
        assertEquals(RaceTargetSource.PREDICTION, first.target?.source)
        assertEquals(first.cockpit.prediction?.medianSec, first.pacing?.targetSec)
        s.racePlans.update(RACE) { it.copy(targetSec = TOO_FAST_SEC) }
        val picked = s.ahead()
        assertEquals(RaceTargetSource.GOAL to true, picked.target?.let { it.source to it.goalTooFast })
        assertEquals(TOO_FAST_SEC, picked.pacing?.targetSec)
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
    fun aHeartWarningSignTakesEveryTargetAway() = runTest(UnconfinedTestDispatcher()) {
        val s = demo()
        s.marathon()
        s.env.clock.instant = Instant.parse("${RACE}T07:00:00Z")
        assertNotNull(s.ahead().pacing)
        s.env.adaptation.checkIn(CheckInSymptom.CARDIAC)
        val stopped = s.ahead()
        assertTrue(stopped.halted)
        assertNull(stopped.pacing)
        assertNull(stopped.target)
        assertNull(stopped.week.fuel)
        assertEquals(FuelVisibility.STOP, stopped.fuel.model.visibility)
        s.env.adaptation.checkIn(CheckInSymptom.NONE)
        assertTrue(s.ahead().halted, "a milder answer does not lift it")
        s.env.adaptation.confirmClearedByClinician()
        assertNotNull(s.ahead().pacing, "cleared, they are back")
    }

    private suspend fun Setup.on(day: String) {
        env.clock.instant = Instant.parse("${day}T07:00:00Z")
    }

    /** Answered on the 28th, the hold's last day is race day itself. */
    @Test
    fun aFeverHoldThatReachesRaceDayTakesEveryTargetAway() = runTest(UnconfinedTestDispatcher()) {
        val s = demo()
        s.marathon()
        s.on("2027-01-28")
        assertNotNull(s.ahead().target)
        s.env.adaptation.checkIn(CheckInSymptom.SYSTEMIC)
        val kept = assertNotNull(s.env.adaptation.hold.first().hold)
        for (day in listOf("2027-01-28", RACE)) {
            s.on(day)
            val ahead = s.ahead()
            val hold = assertNotNull(ahead.hold, day)
            assertEquals(RACE to true, hold.until to hold.coversRace)
            assertEquals(kept.until, hold.until, "the check-in's own date")
            assertTrue(!ahead.halted)
            assertNull(ahead.outcome)
            assertNull(ahead.target)
            assertNull(ahead.week.fuel)
            assertNull(ahead.fuel.model.race)
            assertEquals(hold, ahead.fuel.hold)
        }
        s.env.adaptation.deleteCheckIn()
        assertNotNull(s.ahead().target, "the answer deleted, they are back")
    }

    /** Answered a day earlier, it ends the evening before the race. */
    @Test
    fun aFeverHoldThatEndsBeforeRaceDayKeepsThePagesWithANotice() = runTest(UnconfinedTestDispatcher()) {
        val s = demo()
        s.marathon()
        s.on("2027-01-27")
        s.env.adaptation.checkIn(CheckInSymptom.SYSTEMIC)
        for (day in listOf("2027-01-27", "2027-01-30")) {
            s.on(day)
            val ahead = s.ahead()
            assertEquals("2027-01-30" to false, ahead.hold?.let { it.until to it.coversRace }, day)
            assertNotNull(ahead.target)
            assertNotNull(ahead.pacing)
        }
        s.on(RACE)
        assertNull(s.ahead().hold, "over on race morning")
        assertNotNull(s.ahead().pacing)
    }

    /** Pain that rules out running rests race week too, before the runner has confirmed the eased plan and after. */
    @Test
    fun raceWeekFollowsAPainCheckInAsTodayDoes() = runTest(UnconfinedTestDispatcher()) {
        val s = demo()
        s.marathon()
        val week = planSessions(assertNotNull(s.env.plans.current()).plan).filter { it.date < RACE }.takeLast(3)
        val day = week.first().date
        s.on(day)
        fun runs(hub: RaceHub.Ahead) = hub.sessions.getValue(day).filter { it.totalsText != null }
        val before = s.ahead()
        assertTrue(runs(before).isNotEmpty(), "a run is planned on $day")

        val report = PainReport(PainArea.KNEE, PainSeverity.SEVERE, changesStride = true)
        val draft = s.today.checkInPain(report)
        assertEquals(TodayAnswerKind.REST, s.today.observe().first { it.answer.kind != TodayAnswerKind.WAITING }.answer.kind)
        val sore = s.ahead()
        assertEquals(emptyList(), runs(sore))
        assertEquals(listOf("Rest day"), sore.sessions.getValue(day).map { it.title })
        assertNotNull(sore.todayWas, "it says what was planned")
        assertTrue(!sore.halted)

        s.today.applyPain(draft)
        assertEquals(emptyList(), runs(s.ahead()))
    }

    @Test
    fun anOpenRacePageStopsAsSoonAsTheCheckInIsAnswered() = runTest(UnconfinedTestDispatcher()) {
        val s = demo()
        s.marathon()
        val seen = mutableListOf<Boolean>()
        val open = launch { s.hub.observe().collect { seen += (it as RaceHub.Ahead).halted } }
        s.hub.observe().first { !(it as RaceHub.Ahead).halted }
        s.env.adaptation.checkIn(CheckInSymptom.CARDIAC)
        s.hub.observe().first { (it as RaceHub.Ahead).halted }
        withContext(Dispatchers.Default) { withTimeout(WAIT_MS) { while (seen.lastOrNull() != true) delay(20) } }
        open.cancel()
    }

    @Test
    fun aHeartWarningSignHaltsTheRecoveryBlock() = runTest(UnconfinedTestDispatcher()) {
        val s = demo()
        s.marathon()
        s.env.clock.instant = Instant.parse("2027-02-04T07:00:00Z")
        s.racePlans.update(RACE) { it.copy(outcome = RaceOutcome.FINISHED) }
        assertEquals(RecoveryStatus.ACTIVE, s.passed().recovery?.block?.status)
        s.env.adaptation.checkIn(CheckInSymptom.CARDIAC)
        assertEquals(RecoveryStatus.HALTED, s.passed().recovery?.block?.status)
    }

    /** The same verdict as the Today card, which reads the self-report too. */
    @Test
    fun lowDaysAreReadinessV2() = runTest(UnconfinedTestDispatcher()) {
        val s = demo()
        val day = s.env.clock.today()
        val insights = s.env.insights()
        val before = insights.lowReadinessDays(day, day)
        s.env.db.selfReportDao().upsert(SelfReportEntity(day.toString(), 1, 5, 5, "2026-12-01T07:00:00Z"))
        val today = readinessV2(insights.today().readinessInput)
        assertEquals(ReadinessLevel.LOW, today.level)
        assertEquals(listOf(day.toString()), insights.lowReadinessDays(day, day), "was $before")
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

        /** 2:30:00, far beyond the demo runner. */
        const val TOO_FAST_SEC = 9_000.0
        const val WAIT_MS = 10_000L
    }
}
