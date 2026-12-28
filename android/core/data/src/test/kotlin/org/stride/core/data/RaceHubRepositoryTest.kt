package org.stride.core.data

import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import kotlin.math.roundToInt
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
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
import org.stride.core.data.plan.PlanSaveResult
import org.stride.core.data.race.FuelHubRepository
import org.stride.core.data.race.RaceHubRepository
import org.stride.core.data.repository.ActivityRepository
import org.stride.core.data.repository.RaceCockpitRepository
import org.stride.core.data.repository.RacePlanRepository
import org.stride.core.data.repository.WellnessRepository
import org.stride.core.data.today.TodayRepository
import org.stride.core.database.entity.SelfReportEntity
import org.stride.core.database.toEntity
import org.stride.core.model.CheckInSymptom
import org.stride.core.model.DailyWellness
import org.stride.core.science.fuel.FuelVisibility
import org.stride.core.science.model.RaceDistance
import org.stride.core.science.model.ReadinessLevel
import org.stride.core.science.model.WorkoutType
import org.stride.core.science.pacing.ElevationPoint
import org.stride.core.science.plan.PAIN_EASE_SHARE
import org.stride.core.science.plan.PainArea
import org.stride.core.science.plan.PainReport
import org.stride.core.science.plan.PainSeverity
import org.stride.core.science.plan.RACE_WEEK_DAYS
import org.stride.core.science.plan.RaceWeekPhase
import org.stride.core.science.plan.RecoveryStatus
import org.stride.core.science.plan.planSessions
import org.stride.core.science.wellness.readinessV2
import org.stride.core.shared.fuel.RecoveryModel
import org.stride.core.shared.race.ExpectedConditions
import org.stride.core.shared.race.RaceHub
import org.stride.core.shared.race.RaceOutcome
import org.stride.core.shared.race.RacePlanInputs
import org.stride.core.shared.race.RaceTargetSource
import org.stride.core.shared.today.AfterDeleting
import org.stride.core.shared.today.TodayAnswerKind

/** [page] has the days behind today as [block] has them, none ahead longer than there, and none to run through [restUntil]. */
private fun assertDaysHeld(page: RecoveryModel, block: RecoveryModel, restUntil: String?, why: String) {
    val today = assertNotNull(page.today).date
    val (behind, ahead) = page.block.days.partition { it.date < today }
    assertEquals(block.block.days.filter { it.date < today }, behind, why)
    val most = block.block.days.associate { it.date to it.maxMinutes }
    assertTrue(ahead.all { it.maxMinutes <= most.getValue(it.date) }, why)
    assertTrue(ahead.none { restUntil != null && it.date <= restUntil && it.maxMinutes > 0 }, why)
}

/** Today has the minutes the day before [promised], give or take the engine's rounding, and rests only if that said so. */
private fun assertAsPromised(promised: Int, minutes: Int, why: String) {
    assertEquals(promised.toDouble(), minutes.toDouble(), 1.0, "$why, as the day before said")
    assertEquals(promised == 0, minutes == 0, "$why, rest or a run as the day before said")
}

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
        val recoveries = env.recoveries(d = d)
        val today = TodayRepository(
            recoveries,
            ActivityRepository(env.holder),
            WellnessRepository(env.holder),
            env.prefs,
            env.adaptation,
            env.plans,
            env.progress,
            PlanEditing(env.plans, env.adaptation, env.progress, env.prefs, env.clock, d),
            d
        )
        val hub = RaceHubRepository(
            env.prefs,
            env.clock,
            env.plans,
            env.progress,
            cockpits,
            racePlans,
            fuel,
            fuelHub,
            env.adaptation,
            recoveries,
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
        val s = demo()
        assertEquals(RaceHub.NoRace(hasPlan = false), s.hub.observe().first())
        s.env.adaptation.checkIn(CheckInSymptom.SYSTEMIC)
        assertEquals(RaceHub.NoRace(hasPlan = false), s.hub.observe().first(), "a fever stops nothing for good")
        s.env.adaptation.checkIn(CheckInSymptom.CARDIAC)
        assertEquals(RaceHub.NoRace(hasPlan = false, halted = true), s.hub.observe().first())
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

    // ---- Race week by the phone's own calendar (#1091) ----

    private suspend fun Setup.at(local: String, zone: String) {
        env.clock.zoneId = ZoneId.of(zone)
        env.clock.instant = LocalDateTime.parse(local).atZone(env.clock.zoneId).toInstant()
    }

    /** The phase the race page shows, with the days to the race. */
    private suspend fun Setup.stage(): Pair<RaceWeekPhase, Int?> = when (val now = hub.observe().first()) {
        is RaceHub.Ahead -> now.week.week.let { it.phase to it.daysToRace }
        is RaceHub.Passed -> RaceWeekPhase.AFTER to null
        is RaceHub.NoRace -> error("the plan has a race")
    }

    /** Race week starts as the day seven days out does, and ends with the race day, by the clock on the wall in [zone]. */
    private suspend fun Setup.assertRaceWeek(race: String, zone: String) {
        val day = LocalDate.parse(race)
        val expected = listOf(
            "${day.minusDays(8)}T23:59" to (RaceWeekPhase.BEFORE to 8),
            "${day.minusDays(7)}T00:01" to (RaceWeekPhase.RACE_WEEK to 7),
            "${day.minusDays(1)}T23:59" to (RaceWeekPhase.RACE_WEEK to 1),
            "${day}T00:01" to (RaceWeekPhase.RACE_DAY to 0),
            "${day}T23:59" to (RaceWeekPhase.RACE_DAY to 0),
            "${day.plusDays(1)}T00:01" to (RaceWeekPhase.AFTER to null)
        )
        for ((local, stage) in expected) {
            at(local, zone)
            assertEquals(stage, stage(), "$local in $zone")
        }
    }

    @Test
    fun raceWeekFollowsTheDayInTheRunnersOwnTimeZone() = runTest(UnconfinedTestDispatcher(), timeout = 5.minutes) {
        val s = demo()
        s.marathon()
        for (zone in listOf("Pacific/Kiritimati", "Asia/Kolkata", "America/Los_Angeles", "Pacific/Pago_Pago")) s.assertRaceWeek(RACE, zone)
    }

    /** The clocks change on race day itself (Berlin forward, Auckland back) or six days before it (New York). */
    @Test
    fun aClockChangeNeitherAddsNorDropsADayOfRaceWeek() = runTest(UnconfinedTestDispatcher(), timeout = 5.minutes) {
        val s = demo()
        val start = s.env.clock.instant
        val races = listOf("2027-03-28" to "Europe/Berlin", "2027-04-04" to "Pacific/Auckland", "2027-03-20" to "America/New_York")
        for ((race, zone) in races) {
            s.env.clock.instant = start
            s.env.clock.zoneId = ZoneId.of(zone)
            s.env.plans.delete()
            s.env.plans.create(PlanRequest(RaceDistance.MARATHON, LocalDate.parse(race), goalTimeSec = 12_600.0))
            s.assertRaceWeek(race, zone)
        }
    }

    /** A flight over the date line moves the phone's date, and race week with it, both ways. */
    @Test
    fun raceWeekFollowsARunnerAcrossTheDateLine() = runTest(UnconfinedTestDispatcher(), timeout = 5.minutes) {
        val s = demo()
        s.marathon()
        s.at("2027-01-24T08:00", "Pacific/Auckland")
        assertEquals(RaceWeekPhase.RACE_WEEK to 7, s.stage())
        s.env.clock.zoneId = ZoneId.of("America/Los_Angeles")
        assertEquals(RaceWeekPhase.BEFORE to 8, s.stage(), "landed the day before")
        s.at("2027-01-24T00:01", "America/Los_Angeles")
        assertEquals(RaceWeekPhase.RACE_WEEK to 7, s.stage())

        s.at("2027-01-30T18:00", "America/Los_Angeles")
        assertEquals(RaceWeekPhase.RACE_WEEK to 1, s.stage())
        s.env.clock.zoneId = ZoneId.of("Pacific/Auckland")
        assertEquals(RaceWeekPhase.RACE_DAY to 0, s.stage(), "landed on race day")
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

    private suspend fun Setup.assertNoTargets(why: String) {
        val ahead = ahead()
        assertEquals(true, ahead.hold?.coversRace, why)
        assertTrue(!ahead.halted, why)
        assertNull(ahead.outcome, why)
        assertNull(ahead.target, why)
        assertNull(ahead.week.fuel, why)
        assertNull(ahead.fuel.model.race, why)
        val race = ahead.sessions[RACE].orEmpty().filter { it.type == "race" }
        assertTrue(race.all { it.steps.isEmpty() && it.paceText == null }, why)
        if (env.clock.today().toString() != RACE) return
        val answer = today.observe().first { it.settled }.answer
        assertEquals("No racing today", answer.change?.word, "$why: Today says the same")
    }

    /** The race pages show no target on a race day Today calls "No racing today": a head cold that morning, or pain. */
    @Test
    fun aHeadColdOnRaceMorningTakesEveryTargetAway() = runTest(UnconfinedTestDispatcher()) {
        val s = demo()
        s.marathon()
        s.on("2027-01-30")
        s.env.adaptation.checkIn(CheckInSymptom.ABOVE_NECK)
        assertNotNull(s.ahead().target, "the day before it says nothing of the race")
        s.on(RACE)
        assertNotNull(s.ahead().target)
        s.env.adaptation.checkIn(CheckInSymptom.ABOVE_NECK)
        s.assertNoTargets("a head cold")
        s.env.adaptation.deleteCheckIn()
        assertNotNull(s.ahead().target)
    }

    @Test
    fun aPainStageOnRaceDayTakesEveryTargetAway() = runTest(UnconfinedTestDispatcher(), timeout = 3.minutes) {
        val s = demo()
        val start = s.env.clock.instant
        for ((severity, day) in listOf(PainSeverity.MILD to "2027-01-30", PainSeverity.SEVERE to "2027-01-28")) {
            s.env.clock.instant = start
            s.marathon()
            s.on(day)
            assertNotNull(s.ahead().target, "$severity")
            val draft = s.today.checkInPain(PainReport(PainArea.KNEE, severity, changesStride = false))
            s.assertNoTargets("$severity, not saved")
            assertIs<PlanSaveResult.Saved>(s.today.applyPain(draft), "$severity")
            s.assertNoTargets("$severity, saved")
            s.on(RACE)
            s.assertNoTargets("$severity, race day")
            s.today.deletePain()
            s.assertNoTargets("$severity, the answer deleted")
        }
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
        assertEquals(TodayAnswerKind.REST, s.today.observe().first { it.settled }.answer.kind)
        val sore = s.ahead()
        assertEquals(emptyList(), runs(sore))
        assertEquals(listOf("Rest day"), sore.sessions.getValue(day).map { it.title })
        assertNotNull(sore.todayWas, "it says what was planned")
        assertTrue(!sore.halted)

        s.today.applyPain(draft)
        assertEquals(emptyList(), runs(s.ahead()))
    }

    /** Low readiness and mild pain that is not saved: race week gives the run Today gives, never a longer one. */
    @Test
    fun raceWeekIsNoLongerThanTodayAfterABadMorningAndPain() = runTest(UnconfinedTestDispatcher(), timeout = 3.minutes) {
        val s = demo()
        s.marathon()
        val saved = assertNotNull(s.env.plans.current()).plan
        var shortened = 0
        val week = planSessions(saved).filter { it.date < RACE && it.date >= after(-RACE_WEEK_DAYS) && it.session.type != WorkoutType.REST }
        for ((day, planned) in week.map { it.date to it.session }) {
            s.on(day)
            s.badMornings()
            s.env.adaptation.todayView()
            assertEquals(ReadinessLevel.LOW, s.env.adaptation.inputs(saved).readiness[day]?.level, day)
            s.today.checkInPain(PainReport(PainArea.KNEE, PainSeverity.MILD, changesStride = false))
            val run = s.today.current().answer.session?.session?.targetDurationSec
            val minutes = run?.let { (it / 60).roundToInt() } ?: 0
            val page = s.ahead().sessions.getValue(day).mapNotNull { it.totalsText }
            assertEquals(listOfNotNull("$minutes min".takeIf { minutes > 0 }), page.map { it.substringBefore(" ·") }, day)
            // Pain alone leaves more of this one.
            if (minutes > 0 && (planned.targetDurationSec ?: 0.0) * PAIN_EASE_SHARE > (minutes + 1) * 60) shortened++
            s.env.adaptation.deleteAnswers()
        }
        assertTrue(shortened > 0, "low readiness shortened no run")
    }

    /** Six usual weeks, then a bad morning today and on the two days before it: readiness is low. */
    private suspend fun Setup.badMornings() {
        val mornings = (0L..42L).map { ago ->
            val usual = if (ago % 2 == 0L) 47 else 49
            DailyWellness(env.clock.today().minusDays(ago).toString(), restingHr = if (ago < 3) BAD_RESTING_HR else usual)
        }
        env.db.wellnessDao().upsert(mornings.map { it.toEntity() })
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
        assertTrue(s.passed().halted)
        assertTrue(s.env.adaptation.confirmClearedByClinician())
        assertTrue(!s.passed().halted, "the block is back once the runner is cleared")
    }

    /** The block's day on the race page is what Today and the morning report offer; both read it after the plan is over. */
    private suspend fun Setup.assertTodayFollowsTheBlock(why: String): RecoveryModel {
        val page = assertNotNull(passed().recovery, why)
        val day = assertNotNull(page.today, why)
        val now = today.current()
        val next = now.shownData.nextWorkout
        if (day.type == WorkoutType.REST) {
            assertEquals(TodayAnswerKind.REST, now.answer.kind, why)
            assertNull(now.answer.session, why)
            assertTrue(next == null || next.type == WorkoutType.REST, "$why: $next")
        } else {
            assertEquals(TodayAnswerKind.SUGGESTED, now.answer.kind, why)
            val run = assertNotNull(now.answer.session, why).session
            assertTrue(run.type == WorkoutType.EASY || run.type == WorkoutType.RECOVERY, "$why: ${run.title}")
            assertEquals((assertNotNull(run.targetDurationSec) / 60).toInt(), day.maxMinutes, "$why: ${run.title}")
            assertEquals(run.copy(rationale = ""), next?.copy(rationale = ""), why)
        }
        return page
    }

    private suspend fun Setup.afterRace(distance: RaceDistance) {
        env.plans.create(PlanRequest(distance, LocalDate.parse(RACE)))
        on(after(1))
        racePlans.update(RACE) { it.copy(outcome = RaceOutcome.FINISHED) }
    }

    private fun after(days: Int): String = LocalDate.parse(RACE).plusDays(days.toLong()).toString()

    private fun recoveryTest(distance: RaceDistance, block: suspend Setup.() -> Unit) = runTest(UnconfinedTestDispatcher(), 5.minutes) {
        demo().apply { afterRace(distance) }.block()
    }

    private suspend fun Setup.everyDayFollows() {
        val length = assertNotNull(passed().recovery).totalDays
        for (n in 1..length) {
            on(after(n))
            assertTodayFollowsTheBlock("day $n of $length")
        }
        on(after(length + 1))
        val over = assertNotNull(passed().recovery)
        assertEquals(RecoveryStatus.DONE, over.block.status)
        assertEquals(env.insights().today().nextWorkout, today.current().data.nextWorkout, "over: as without a block")
    }

    @Test
    fun todayFollowsTheBlockAfterATenK() = recoveryTest(RaceDistance.TEN_K) { everyDayFollows() }

    @Test
    fun todayFollowsTheBlockAfterAHalf() = recoveryTest(RaceDistance.HALF) { everyDayFollows() }

    @Test
    fun todayFollowsTheBlockAfterAMarathon() = recoveryTest(RaceDistance.MARATHON) { everyDayFollows() }

    @Test
    fun aBlockTheRunnerSwitchedOffChangesNothing() = recoveryTest(RaceDistance.MARATHON) {
        assertEquals(TodayAnswerKind.REST, today.current().answer.kind)
        racePlans.update(RACE) { it.copy(recoveryWanted = false) }
        assertEquals(env.insights().today().nextWorkout, today.current().data.nextWorkout)
    }

    /** The fever's days still count once its hold is over, and so do the days of a kept pain answer until it is deleted. */
    @Test
    fun aFeverAndPainRestTheirDaysOnTodayAndLengthenTheBlock() = recoveryTest(RaceDistance.MARATHON) {
        for (n in 3..6) {
            on(after(n))
            env.adaptation.checkIn(CheckInSymptom.SYSTEMIC)
            assertTodayFollowsTheBlock("fever, day $n")
        }
        val until = LocalDate.parse(assertNotNull(env.adaptation.hold.first().hold?.until))
        val sick = (until.toEpochDay() - LocalDate.parse(after(3)).toEpochDay()).toInt() + 1
        val well = 3 + sick
        for (n in 7..well) {
            on(after(n))
            assertTodayFollowsTheBlock("after the fever, day $n")
        }
        val longer = assertTodayFollowsTheBlock("well again").block
        assertEquals(sick, longer.extendedByDays, "every day of the hold")
        assertTrue(!longer.seeProfessional)

        for (n in 0..2) {
            on(after(well + n))
            env.adaptation.checkInPain(ache(since = well + n))
            val block = assertTodayFollowsTheBlock("pain, day $n").block
            assertEquals(sick + n + 1, block.extendedByDays)
            assertEquals(n == 2, block.seeProfessional, "the third day it hurt")
        }
        env.adaptation.deletePain()
        val forgotten = assertTodayFollowsTheBlock("deleted").block
        assertEquals(sick to false, forgotten.extendedByDays to forgotten.seeProfessional)
    }

    /** Feeling fine, a clearance and a newer answer end a hold, never the days it covered; deleting forgets them. */
    @Test
    fun theDaysOfAnEndedIllnessStillLengthenTheBlock() = recoveryTest(RaceDistance.MARATHON) {
        on(after(3))
        env.adaptation.checkIn(CheckInSymptom.CARDIAC)
        on(after(21))
        assertTrue(env.adaptation.confirmClearedByClinician())
        val cleared = assertTodayFollowsTheBlock("cleared").block
        assertEquals(RecoveryStatus.ACTIVE to 18, cleared.status to cleared.extendedByDays, "days 3 to 20")

        env.adaptation.checkIn(CheckInSymptom.SYSTEMIC)
        on(after(30))
        val over = assertTodayFollowsTheBlock("the fever is over").block.extendedByDays
        assertTrue(over > 18)
        env.adaptation.checkIn(CheckInSymptom.NONE)
        assertEquals(over, assertTodayFollowsTheBlock("fine").block.extendedByDays)
        assertEquals(AfterDeleting.RECOVERY_CHANGES, env.adaptation.holdToday().deletable?.today)
        env.adaptation.checkIn(CheckInSymptom.ABOVE_NECK)
        assertEquals(over + 1, assertTodayFollowsTheBlock("a cold").block.extendedByDays)

        assertTrue(env.adaptation.deleteAnswers())
        // Without those days the block has been over for a while by day 30, so there is no day of it to compare.
        val plain = assertNotNull(passed().recovery, "deleted")
        assertNull(plain.today, "deleted")
        assertEquals(0, plain.block.extendedByDays)
    }

    /**
     * Each pain level and a fever, answered on day 6: the page is Today's day. The days behind it are the block's
     * own, and the ones ahead are what Today shows once they come (#1271).
     */
    private suspend fun Setup.pageFollowsEveryCheckIn() {
        for (severity in listOf(PainSeverity.MILD, PainSeverity.MODERATE, PainSeverity.SEVERE, null)) {
            on(after(6))
            if (severity == null) {
                env.adaptation.checkIn(CheckInSymptom.SYSTEMIC)
            } else {
                env.adaptation.checkInPain(ache(since = 6).copy(severity = severity))
            }
            var limited = 0
            var promised: Int? = null
            for (n in 6..assertNotNull(passed().recovery).totalDays) {
                on(after(n))
                val why = "${severity ?: "fever"}, day $n"
                val page = assertTodayFollowsTheBlock(why)
                val block = assertNotNull(env.recoveries().observe().first(), why)
                val (shown, own) = assertNotNull(page.today) to assertNotNull(block.today)
                assertTrue(shown.maxMinutes <= own.maxMinutes, why)
                if (shown.maxMinutes < own.maxMinutes) limited++
                assertEquals(block.block, page.block.copy(days = block.block.days), why)
                assertDaysHeld(page, block, env.adaptation.holdToday().hold?.restUntil, why)
                // A day of a fever moves the block on, so only pain lets yesterday's page be compared with today.
                if (severity != null) promised?.let { assertAsPromised(it, shown.maxMinutes, why) }
                promised = page.block.days.firstOrNull { it.date == after(n + 1) }?.maxMinutes
            }
            if (severity != null) assertTrue(limited > 0, "$severity limits a day the block alone would run")
            env.adaptation.deleteAnswers()
            on(after(6))
            assertEquals(0, assertTodayFollowsTheBlock("deleted").block.extendedByDays)
        }
    }

    @Test
    fun thePageFollowsEveryCheckInAfterATenK() = recoveryTest(RaceDistance.TEN_K) { pageFollowsEveryCheckIn() }

    @Test
    fun thePageFollowsEveryCheckInAfterAHalf() = recoveryTest(RaceDistance.HALF) { pageFollowsEveryCheckIn() }

    @Test
    fun thePageFollowsEveryCheckInAfterAMarathon() = recoveryTest(RaceDistance.MARATHON) { pageFollowsEveryCheckIn() }

    private fun ache(since: Int) = PainReport(PainArea.KNEE, PainSeverity.MILD, changesStride = false, since = after(since))

    /** Nearly everyone aches after a marathon: the easy days that follow one answer are not days of pain. */
    @Test
    fun oneMildAnswerNeverSendsTheRunnerToAProfessional() = recoveryTest(RaceDistance.MARATHON) {
        on(after(2))
        env.adaptation.checkInPain(ache(since = 2))
        for (n in 2..assertNotNull(passed().recovery).totalDays) {
            on(after(n))
            val block = assertTodayFollowsTheBlock("day $n").block
            assertEquals(1 to false, block.extendedByDays to block.seeProfessional, "day $n")
        }
    }

    /** A stop for pain counts every day until the next answer, and still does after it. */
    @Test
    fun theDaysOfAStopForPainOutliveTheNextAnswer() = recoveryTest(RaceDistance.MARATHON) {
        on(after(3))
        env.adaptation.checkInPain(ache(since = 3).copy(note = "severe pain"))
        on(after(9))
        assertEquals(7, assertNotNull(passed().recovery).block.extendedByDays, "days 3 to 9")
        on(after(10))
        env.adaptation.checkInPain(ache(since = 10))
        assertEquals(8, assertNotNull(passed().recovery).block.extendedByDays, "and day 10")
        on(after(12))
        assertEquals(8, assertNotNull(passed().recovery).block.extendedByDays)
    }

    /** "No pain" today does not undo the days before it: the block goes on from where it was, also after a stop. */
    @Test
    fun noPainDoesNotMoveTheBlockAhead() = recoveryTest(RaceDistance.MARATHON) {
        for (note in listOf(null, "severe pain")) {
            on(after(3))
            env.adaptation.checkInPain(ache(since = 2).copy(note = note))
            on(after(9))
            val before = assertNotNull(passed().recovery).block
            env.adaptation.checkInPain(ache(since = 9).copy(severity = PainSeverity.NONE))
            assertNull(env.adaptation.holdToday().painPhase, "nothing is held")
            val fine = assertTodayFollowsTheBlock("no pain, $note").block
            val days = if (note == null) 2 else 7
            assertEquals(days, fine.extendedByDays, "day 2 to 3, or to 8 after a stop")
            // Today itself no longer hurts; only the open stop counted it.
            assertEquals(before.extendedByDays - (if (note == null) 0 else 1), fine.extendedByDays)
            on(after(12))
            assertEquals(days, assertTodayFollowsTheBlock("later, $note").block.extendedByDays)

            assertEquals(AfterDeleting.RECOVERY_CHANGES, env.adaptation.holdToday().deletable?.today, "the dialog says so")
            assertTrue(env.adaptation.deleteAnswers())
            assertEquals(0, assertTodayFollowsTheBlock("deleted").block.extendedByDays)
        }
    }

    /** Days before the race lengthen no block, and neither do any once the block must be over. */
    @Test
    fun deletingOtherDaysChangesNoRun() = recoveryTest(RaceDistance.MARATHON) {
        on(after(-3))
        env.adaptation.checkInPain(ache(since = -3))
        on(after(1))
        env.adaptation.checkInPain(ache(since = 1).copy(severity = PainSeverity.NONE))
        assertEquals(0, assertNotNull(passed().recovery).block.extendedByDays)
        assertEquals(AfterDeleting.SAME_RUNS, env.adaptation.holdToday().deletable?.today)
        on(after(5))
        env.adaptation.checkInPain(ache(since = 5))
        on(after(6))
        env.adaptation.checkInPain(ache(since = 6).copy(severity = PainSeverity.NONE))
        assertEquals(AfterDeleting.RECOVERY_CHANGES, env.adaptation.holdToday().deletable?.today)
        on(after(57))
        assertEquals(AfterDeleting.SAME_RUNS, env.adaptation.holdToday().deletable?.today)
    }

    @Test
    fun anOnsetThreeDaysBackDoes() = recoveryTest(RaceDistance.MARATHON) {
        on(after(5))
        env.adaptation.checkInPain(ache(since = 2))
        assertTrue(assertNotNull(passed().recovery).block.seeProfessional)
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

        /** Far above the demo season's mornings. */
        const val BAD_RESTING_HR = 64
    }
}
