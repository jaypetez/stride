package org.stride.core.data

import java.io.File
import java.io.IOException
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.job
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
import org.stride.core.data.plan.CheckInStore
import org.stride.core.data.plan.InMemoryPlanDays
import org.stride.core.data.plan.ManualReplanResult
import org.stride.core.data.plan.PlanAdaptation
import org.stride.core.data.plan.PlanDayLog
import org.stride.core.data.plan.PlanDays
import org.stride.core.data.plan.PlanProgressRepository
import org.stride.core.data.plan.PlanRepository
import org.stride.core.data.plan.PlanRequest
import org.stride.core.data.plan.PlanResult
import org.stride.core.data.plan.SavedPlanDays
import org.stride.core.data.plan.planDaysDataStore
import org.stride.core.database.toEntity
import org.stride.core.model.CheckInSymptom
import org.stride.core.science.calendar.weekStartOf
import org.stride.core.science.model.PlanPreferences
import org.stride.core.science.model.PlanProgressAction
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.plan.PainArea
import org.stride.core.science.plan.PainReport
import org.stride.core.science.plan.PainSeverity
import org.stride.core.science.plan.PlanDayRecord
import org.stride.core.science.plan.PlanWeekOutcome
import org.stride.core.science.plan.PlanWeekState
import org.stride.core.science.plan.WeeksOnPlan
import org.stride.core.science.plan.planSessions
import org.stride.core.science.util.DateKeys

/**
 * #1114: the weeks on plan over the real repositories. The rule is the engine's (weeks-on-plan.json); this is what the
 * app keeps for it when the plan changes, the runner is ill or nothing was synced. Plans start Monday 2026-11-02.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class WeeksOnPlanTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private fun test(body: suspend TestEnv.() -> Unit) = runTest(UnconfinedTestDispatcher()) {
        TestEnv(this, UnconfinedTestDispatcher(testScheduler), tmp.root).body()
    }

    private fun TestEnv.at(date: String) {
        clock.instant = Instant.parse("${date}T18:00:00Z")
    }

    private suspend fun TestEnv.makePlan(): TrainingPlan =
        assertIs<PlanResult.Created>(plans.create(PlanRequest.build(8))).plan

    private suspend fun TestEnv.firstPlan(): TrainingPlan {
        clock.instant = PLAN_CREATED_AT
        return makePlan()
    }

    /** A sync on [date] brings in the planned runs before it, but for the days in [without]. */
    private suspend fun TestEnv.sync(plan: TrainingPlan, date: String, without: ClosedRange<String>? = null) {
        at(date)
        val left = planSessions(plan).filter { it.date < date }.map { without == null || it.date !in without }
        val runs = planRuns(plan, LocalDate.parse(date)).filterIndexed { i, _ -> left[i] }
        db.activityDao().upsert(runs.map { it.toEntity(clock.zone()) })
        progress.refresh()
        adaptation.afterSync()
    }

    private suspend fun TestEnv.weeks(): WeeksOnPlan? = progress.weeksOnPlan.first()

    private suspend fun TestEnv.states() = assertNotNull(weeks()).weeks.map { it.state }

    /** Two sessions or more: leaving them out ends the run of weeks. */
    private fun TrainingPlan.asksEnough(days: ClosedRange<String>) =
        assertTrue(planSessions(this).count { it.date in days } >= 2, "the fixture needs two sessions in $days")

    @Test
    fun countsTheWeeksThatAreOver() = test {
        assertNull(weeks(), "no plan, nothing to say")
        val plan = firstPlan()
        at("2026-11-04")
        assertEquals(WeeksOnPlan("2026-11-04", 0, 0, inProgress = true, waiting = false, weeks = emptyList()), weeks())
        sync(plan, "2026-11-17")
        assertEquals(listOf(PlanWeekState.KEPT, PlanWeekState.KEPT), states())
        assertEquals(2, weeks()?.current)
    }

    @Test
    fun aWeekThatWasNotSyncedWaits() = test {
        val plan = firstPlan()
        sync(plan, "2026-11-10")
        at("2026-11-17")
        // A mark matches the plan again without a sync: what it calls missed may only not have arrived.
        progress.mark(planSessions(plan).first().key, PlanProgressAction.DONE)
        val waiting = assertNotNull(weeks())
        assertTrue(waiting.waiting)
        assertEquals(1, waiting.current)
        sync(plan, "2026-11-17")
        assertEquals(2, weeks()?.current)
    }

    @Test
    fun aNewPlanKeepsTheWeeksOfTheOldOne() = test {
        val old = firstPlan()
        old.asksEnough(WEEK_TWO)
        sync(old, "2026-11-17", without = WEEK_TWO)
        assertEquals(listOf(PlanWeekState.KEPT, PlanWeekState.NOT_KEPT), states())
        val new = makePlan()
        assertTrue(new.id != old.id)
        assertEquals(listOf(PlanWeekState.KEPT, PlanWeekState.NOT_KEPT), states().take(2), "a new plan repairs and breaks nothing")
        plans.delete()
        assertNull(weeks(), "no plan, nothing to say")
        at("2026-12-08")
        makePlan()
        assertEquals(1, weeks()?.total, "weeks without a plan leave the count as it was")
    }

    @Test
    fun aDeletedPlanThatIsBroughtBackAskedNothingInBetween() = test {
        val plan = firstPlan()
        plan.asksEnough("2026-11-10".."2026-11-15")
        sync(plan, "2026-11-10")
        assertTrue(plans.deleteForUndo())
        at("2026-11-16")
        assertNotNull(plans.restoreDeleted())
        sync(plan, "2026-11-18", without = "2026-11-10".."2026-11-15")
        assertEquals(listOf(PlanWeekState.KEPT, PlanWeekState.KEPT), states())
    }

    @Test
    fun daysHeldForIllnessAskNothingAlsoWhenTheAppStaysClosed() = test {
        val plan = firstPlan()
        plan.asksEnough(WEEK_TWO)
        sync(plan, "2026-11-09")
        adaptation.checkIn(CheckInSymptom.CARDIAC)
        sync(plan, "2026-11-17", without = WEEK_TWO)
        assertEquals(listOf(PlanWeekState.KEPT, PlanWeekState.KEPT), states())
        adaptation.confirmClearedByClinician()
        assertEquals(2, weeks()?.current, "the days stay excused")
    }

    /** Next to the plan, the excused days would tell of an illness or pain answer. */
    @Test
    fun theExcusedDaysAreInNoExportAndNotInThePlansFile() = test {
        val plan = firstPlan()
        sync(plan, "2026-11-17", without = WEEK_TWO)
        val exporter = DataExporter(holder, prefs, clock, plans, progress, UnconfinedTestDispatcher(scheduler))
        val export = exporter.exportJson()
        val stored = planStore.data.first()
        plans.noteDays { it.copy(excused = it.excused + DateKeys.eachDay("2026-11-09", "2026-11-15")) }
        assertEquals(listOf(PlanWeekState.KEPT, PlanWeekState.KEPT), states())
        assertEquals(export, exporter.exportJson(), "a held week and any other export the same")
        assertEquals(stored, planStore.data.first())
        val days = plans.dayLog.first()
        makePlan()
        assertTrue(plans.dayLog.first().days.size > days.days.size)
        assertFalse("planDays" in exporter.exportJson())
    }

    /** ADR 0011: deleting the answers takes the days they held with them. The weeks stay as they were judged. */
    @Test
    fun deletingTheAnswersForgetsTheDaysAndKeepsTheWeeks() = test {
        val plan = firstPlan()
        sync(plan, "2026-11-09")
        adaptation.checkIn(CheckInSymptom.SYSTEMIC)
        sync(plan, "2026-11-17", without = WEEK_TWO)
        plans.noteDays { it.copy(excused = it.excused + DateKeys.eachDay("2026-11-09", "2026-11-15")) }
        assertTrue(adaptation.deleteAnswers())
        assertTrue(plans.dayLog.first().excused.none { it < "2026-11-16" })
        assertEquals(listOf(PlanWeekState.KEPT, PlanWeekState.KEPT), states())
    }

    /** A day the app was not opened on is only in the answer: it is noted before the answer goes, or it would count as missed. */
    @Test
    fun deletingTheAnswersDoesNotMakeTheirDaysMissed() {
        val stopped = PainReport(PainArea.KNEE, PainSeverity.MILD, changesStride = false, note = "severe pain at night")
        val answers = mapOf<String, suspend TestEnv.() -> Unit>(
            "none" to {},
            "fever" to { adaptation.checkIn(CheckInSymptom.SYSTEMIC) },
            "pain" to { adaptation.checkInPain(stopped) },
            // The first of the two to be deleted settles the week for both.
            "both" to {
                adaptation.checkInPain(stopped)
                adaptation.checkIn(CheckInSymptom.ABOVE_NECK)
            }
        )
        for ((name, answer) in answers) {
            tmp.root.listFiles().orEmpty().forEach { it.deleteRecursively() }
            test {
                val plan = firstPlan()
                val held = "2026-11-10".."2026-11-12"
                plan.asksEnough(held)
                sync(plan, "2026-11-09")
                answer()
                sync(plan, "2026-11-17", without = held)
                plans.noteDays { it.copy(excused = emptySet()) }
                assertEquals(name != "none", adaptation.deleteAnswers(), name)
                assertNull(adaptation.holdToday().given, name)
                assertNull(adaptation.holdToday().pain?.given, name)
                assertTrue(plans.dayLog.first().excused.none { it < "2026-11-16" }, name)
                val second = if (name == "none") PlanWeekState.NOT_KEPT else PlanWeekState.KEPT
                assertEquals(listOf(PlanWeekState.KEPT, second), states(), name)
            }
        }
    }

    /** A week that waits for the next sync keeps its held days; a runner who never synced waits for none. */
    @Test
    fun deletingTheAnswersTakesTheDaysOfAWeekNoSyncWillSettle() {
        for (synced in listOf(false, true)) {
            tmp.root.listFiles().orEmpty().forEach { it.deleteRecursively() }
            test {
                val plan = firstPlan()
                plan.asksEnough("2026-11-11".."2026-11-15")
                if (synced) sync(plan, "2026-11-10")
                at("2026-11-17")
                plans.noteDays { it.copy(excused = it.excused + "2026-11-10") }
                plans.forgetEasedDays(all = true)
                assertEquals(if (synced) setOf("2026-11-10") else emptySet(), plans.dayLog.first().excused, "synced $synced")
            }
        }
    }

    @Test
    fun easedDaysAreForgottenAfterEightWeeks() = test {
        val plan = firstPlan()
        sync(plan, "2026-11-17", without = WEEK_TWO)
        plans.noteDays { it.copy(excused = it.excused + DateKeys.eachDay("2026-11-09", "2026-11-15")) }
        sync(plan, "2027-01-20", without = WEEK_TWO)
        assertTrue(plans.dayLog.first().excused.none { it < "2026-11-25" }, plans.dayLog.first().toString())
        assertEquals(listOf(PlanWeekState.KEPT, PlanWeekState.KEPT), states().take(2))
        plans.delete()
        at("2027-04-01")
        plans.forgetEasedDays()
        val log = plans.dayLog.first()
        assertTrue(log.days.isEmpty() && log.excused.isEmpty())
        makePlan()
        assertEquals(log.weeks.count { it.state == PlanWeekState.KEPT }, weeks()?.total)
    }

    @Test
    fun daysFromBeforeTheLogWasKeptBreakNothing() = test {
        val plan = firstPlan()
        // As after an update or on a new phone: the plan is there, the log is not.
        plans.noteDays { PlanDayLog() }
        sync(plan, "2026-11-17", without = WEEK_TWO)
        assertEquals(listOf(PlanWeekState.KEPT, PlanWeekState.NOT_COUNTED), states())
        assertEquals(1, weeks()?.current)
    }

    @Test
    fun theLogSurvivesARestartAndADamagedFile() = runTest(UnconfinedTestDispatcher()) {
        val file = File(tmp.root, "days.preferences_pb")
        val log = PlanDayLog(
            days = listOf(PlanDayRecord("2026-11-02", 1, 0)),
            excused = setOf("2026-11-03"),
            weeks = listOf(PlanWeekOutcome("2026-10-26", PlanWeekState.KEPT)),
            syncedOn = "2026-11-09",
            since = "2026-10-20"
        )
        val first = CoroutineScope(UnconfinedTestDispatcher(testScheduler) + Job())
        SavedPlanDays(planDaysDataStore(first) { file }).save(log)
        first.coroutineContext.job.cancelAndJoin()
        val second = CoroutineScope(UnconfinedTestDispatcher(testScheduler) + Job())
        assertEquals(log, SavedPlanDays(planDaysDataStore(second) { file }).log.first())
        second.coroutineContext.job.cancelAndJoin()
        file.writeText("not a store")
        val days = SavedPlanDays(planDaysDataStore(backgroundScope) { file })
        assertEquals(PlanDayLog(), days.log.first())
        days.save(log)
        days.clear()
        assertEquals(PlanDayLog(), days.log.first())
    }

    @Test
    fun aDayIsExcusedOnceTodayShowedItEasedRestedOrStopped() = test {
        val plan = firstPlan()
        val day = planSessions(plan).first().date
        at(day)
        val view = assertNotNull(adaptation.todayView())
        val asked = assertNotNull(view.planned)
        val none = PlanDayLog()
        assertEquals(none, none.noting(view.copy(today = asked), emptyList()))
        assertEquals(none.copy(excused = setOf(day)), none.noting(view.copy(today = asked.map { it.copy(title = "Easy") }), emptyList()))
        assertEquals(none.copy(excused = setOf(day)), none.noting(view.copy(today = emptyList()), emptyList()))
        assertEquals(none.copy(excused = setOf(day)), none.noting(view.copy(today = null, halted = true), emptyList()))
    }

    @Test
    fun demoDaysNeverReachTheStoreAndWipingLeavesNone() = test {
        val plan = firstPlan()
        sync(plan, "2026-11-17")
        plans.delete()
        val kept = plans.dayLog.first()
        assertTrue(kept.days.isNotEmpty())
        val demo = DemoMode(context, holder, prefs, clock, recomputer, UnconfinedTestDispatcher(scheduler))
        demo.enter()
        makePlan()
        at("2026-12-01")
        assertNotNull(weeks())
        plans.delete()
        assertTrue(plans.dayLog.first() != kept, "the demo has its own")
        demo.exit()
        assertEquals(kept, plans.dayLog.first())
        plans.wipe()
        assertTrue(planStore.data.first().asMap().isEmpty())
        assertEquals(PlanDayLog(), plans.dayLog.first())
    }

    /** The runs of [plan] on the days [on] accepts, in place of any run there was; ids apart from those of [sync]. */
    private suspend fun TestEnv.run(plan: TrainingPlan, before: String, on: (String) -> Boolean) {
        val runs = planRuns(plan, LocalDate.parse(before)).map { it.copy(id = it.id + 1000) }.map { it.toEntity(clock.zone()) }
        db.activityDao().upsert(runs.filter { on(it.localDate) })
        progress.refresh()
        adaptation.afterSync()
    }

    /** #1206: today's view eases a break that is still going on, and that alone excuses nothing. */
    @Test
    fun aRunnerWhoStopsRunningGainsNoWeeks() = test {
        val plan = firstPlan()
        sync(plan, "2026-11-16")
        assertEquals(2, weeks()?.total)
        for (date in DateKeys.eachDay("2026-11-17", "2026-12-15")) {
            sync(plan, date, without = "2026-11-16".."2026-12-31")
            assertNotNull(adaptation.todayView())
            assertTrue(assertNotNull(weeks()).total <= 2, "a week without running counted by $date: ${weeks()}")
        }
        plan.asksEnough("2026-11-16".."2026-11-22")
        assertEquals(0, weeks()?.current)
        assertTrue(states().drop(2).all { it == PlanWeekState.NOT_KEPT }, states().toString())
    }

    /** #1206: the days of a comeback are saved into the plan, so today's view does not ease them any more. */
    private suspend fun TestEnv.weekAfterAShortBreak(leftOut: (List<String>) -> List<String>): PlanWeekState {
        val week = "2026-11-23".."2026-11-29"
        val plan = firstPlan()
        sync(plan, "2026-11-16")
        val back = planSessions(plan).first { it.date >= "2026-11-20" }.date
        at(back)
        run(plan, DateKeys.addDays(back, 1)) { it == back }
        val eased = assertNotNull(plans.current())
        assertTrue(eased.adaptation?.applied.orEmpty().any { it.startsWith("gap:") }, "no comeback was saved: ${eased.adaptation}")
        val asked = planSessions(eased.plan).map { it.date }.filter { it in week }
        assertTrue(asked.size > 2, "the fixture needs a run beside the two left out: $asked")
        assertTrue(asked[1] <= DateKeys.addDays(back, 6), "both must be easy days of the comeback: $back, $asked")
        val over = DateKeys.addDays(week.endInclusive, 1)
        at(over)
        run(eased.plan, over) { it > back && it !in leftOut(asked) }
        assertTrue(plans.dayLog.first().excused.none { it in week }, "the plan's own log knows them")
        return assertNotNull(weeks()).weeks.last().state
    }

    @Test
    fun theEasedDaysAfterAShortBreakCanBeLeftOut() = test {
        assertEquals(PlanWeekState.KEPT, weekAfterAShortBreak { it.take(2) })
    }

    @Test
    fun oneRunAfterAShortBreakIsNoComeback() = test {
        assertEquals(PlanWeekState.NOT_KEPT, weekAfterAShortBreak { it })
    }

    /**
     * Back after 11 days. The eased plan is saved days later, as it breaks a guardrail at first, and rests the week after;
     * with [legacy], a plan from before the Daniels builder, it never is, and only Today's view is eased.
     */
    private suspend fun TestEnv.backAfterElevenDays(legacy: Boolean, runs: (List<String>) -> List<String>): PlanWeekState {
        val made = firstPlan()
        val plan = if (legacy) made.copy(methodology = null) else made
        plans.save(assertNotNull(plans.current()).copy(plan = plan))
        sync(plan, "2026-11-16")
        val back = planSessions(plan).first { it.date >= "2026-11-26" }.date
        val ran = listOf(back) + runs(planSessions(plan).map { it.date }.filter { it in "2026-11-30".."2026-12-06" })
        for (date in DateKeys.eachDay(back, "2026-12-07")) {
            at(date)
            run(plan, DateKeys.addDays(date, 1)) { it in ran }
        }
        assertEquals(legacy, plan == plans.current()?.plan, "only the newer plan is eased")
        return assertNotNull(weeks()).weeks.last().state
    }

    @Test
    fun aWeekAComebackEmptiedIsNotCounted() = test {
        assertEquals(PlanWeekState.NOT_COUNTED, backAfterElevenDays(legacy = false) { emptyList() })
        assertTrue(planSessions(assertNotNull(plans.current()).plan).none { it.date in "2026-11-30".."2026-12-06" })
    }

    /** A run on each day [on] accepts, counted from the first session, synced daily: each gap is a break Stride eases the plan for. */
    private suspend fun TestEnv.runSeldom(atMost: Int = 1, on: (Long) -> Boolean) {
        clock.instant = PLAN_CREATED_AT
        val plan = assertIs<PlanResult.Created>(plans.create(PlanRequest.build(16))).plan
        val run = planRuns(plan, LocalDate.parse("2026-11-09")).first()
        val first = LocalDate.parse(planSessions(plan).first().date)
        val totals = mutableListOf<Int>()
        for (day in 0L until 16 * 7) {
            val date = first.plusDays(day)
            at(date.toString())
            if (on(day)) {
                db.activityDao().upsert(
                    listOf(run.copy(id = 8000 + day, startEpochSec = run.startEpochSec + day * 86_400).toEntity(clock.zone()))
                )
            }
            progress.refresh()
            adaptation.afterSync()
            totals += weeks()?.total ?: 0
        }
        assertTrue(totals.max() <= atMost, "the count climbed: ${weeks()}")
    }

    @Test
    fun oneRunAWeekDoesNotMakeTheCountClimb() = test { runSeldom { it % 7 == 0L } }

    // Two and four weeks of 16 count: a break empties the week of the return, so that one run is all but all it still asks for.
    @Test
    fun oneRunEveryTenDaysHardlyMakesTheCountClimb() = test { runSeldom(atMost = 2) { it % 10 == 0L } }

    @Test
    fun oneRunEveryTwoWeeksHardlyMakesTheCountClimb() = test { runSeldom(atMost = 4) { it % 14 == 0L } }

    /**
     * Known and accepted (#1206): the return from twelve days off is all but empty, so the two runs are what the plan still
     * asks for in their week. Those weeks count, 7 of 16; the weeks without a run never do.
     */
    @Test
    fun twoRunsEverySecondWeekCountAtMostEverySecondWeek() = test { runSeldom(atMost = 7) { it % 14 < 2 } }

    /** Every session of the plan as it is that day, but one midweek each week, synced daily for 12 weeks. */
    private suspend fun TestEnv.leaveOutOneMidweek(runDays: Int) {
        clock.instant = PLAN_CREATED_AT
        val request = PlanRequest.build(16, PlanPreferences(runDaysPerWeek = runDays))
        val plan = assertIs<PlanResult.Created>(plans.create(request)).plan
        val run = planRuns(plan, LocalDate.parse("2026-11-09")).first()
        val monday = LocalDate.parse("2026-11-02")
        val left = planSessions(plan).map { it.date }.groupBy { weekStartOf(it) }.values.mapTo(mutableSetOf()) { it[it.size - 2] }
        for (day in 0L..12 * 7) {
            val date = monday.plusDays(day).toString()
            at(date)
            val session = planSessions(assertNotNull(plans.current()).plan).firstOrNull { it.date == date }?.session
            if (session != null && date !in left) {
                val seconds = session.targetDurationSec ?: 1800.0
                val today = run.copy(
                    id = 8000 + day,
                    startEpochSec = monday.plusDays(day).atTime(7, 0).toEpochSecond(ZoneOffset.UTC),
                    durationSec = seconds,
                    movingTimeSec = seconds,
                    distanceM = session.targetDistanceM ?: (seconds * 2.8)
                )
                db.activityDao().upsert(listOf(today.toEntity(clock.zone())))
            }
            progress.refresh()
            adaptation.afterSync()
        }
        assertEquals(List(12) { PlanWeekState.KEPT }, states(), "breaks: ${plans.current()?.adaptation?.applied}")
    }

    @Test
    fun oneSessionLeftOutAWeekKeepsTheCountGoingWithFourRuns() = test { leaveOutOneMidweek(4) }

    @Test
    fun oneSessionLeftOutAWeekKeepsTheCountGoingWithThreeRuns() = test { leaveOutOneMidweek(3) }

    @Test
    fun theDaysOnlyTodayEasedAfterABreakCanBeLeftOut() = test {
        assertEquals(PlanWeekState.KEPT, backAfterElevenDays(legacy = true) { it.drop(2) })
    }

    @Test
    fun oneRunAfterALongBreakIsNoComeback() = test {
        assertEquals(PlanWeekState.NOT_KEPT, backAfterElevenDays(legacy = true) { emptyList() })
    }

    /** A plan rebuilt while an answer holds days: the answer excuses them, also once they are in the plan. */
    @Test
    fun daysHeldInAReplanCanBeLeftOut() = test {
        val plan = firstPlan()
        sync(plan, "2026-11-09")
        adaptation.checkIn(CheckInSymptom.ABOVE_NECK)
        val until = assertNotNull(adaptation.holdToday().hold?.until)
        val next = assertIs<ManualReplanResult.Replanned>(adaptation.replanNow()).plan
        at("2026-11-17")
        run(next, "2026-11-17") { it > until }
        assertEquals(listOf(PlanWeekState.KEPT, PlanWeekState.KEPT), states())
    }

    /** ADR 0011: the dates go first, so an answer is never deleted while the days it held stay. */
    @Test
    fun anAnswerIsNotDeletedWhileItsDaysCannotBe() = test {
        val days = FailingDays()
        val plans = PlanRepository(planStore, holder, prefs, clock, recomputer, UnconfinedTestDispatcher(scheduler), days)
        val progress = PlanProgressRepository(plans, holder, clock, recomputer, UnconfinedTestDispatcher(scheduler))
        val adaptation = PlanAdaptation(plans, progress, holder, clock, recomputer, UnconfinedTestDispatcher(scheduler), checkIns)
        clock.instant = PLAN_CREATED_AT
        plans.create(PlanRequest.build(8))
        at("2026-11-10")
        adaptation.checkIn(CheckInSymptom.SYSTEMIC)
        adaptation.checkInPain(PainReport(PainArea.KNEE, PainSeverity.SEVERE, changesStride = false))
        at("2026-11-17")
        progress.refresh()
        adaptation.afterSync()
        days.full = true
        assertFailsWith<IOException> { adaptation.deleteCheckIn() }
        assertFailsWith<IOException> { adaptation.deletePain() }
        assertFailsWith<IOException> { adaptation.deleteAnswers() }
        assertNotNull(adaptation.holdToday().given, "still there to delete")
        assertNotNull(adaptation.holdToday().pain?.given, "still there to delete")
        days.full = false
        assertTrue(adaptation.deleteAnswers())
        assertNull(adaptation.holdToday().given)
        assertTrue(plans.dayLog.first().excused.none { it < "2026-11-16" })
    }

    /** Runs [meanwhile] while the second read of the check-in, the one behind the day log, is under way. */
    private fun TestEnv.interrupted(meanwhile: suspend () -> Unit): PlanAdaptation {
        var reads = 0
        val store = object : CheckInStore by checkIns {
            override fun kept(demo: Boolean) = flow {
                if (++reads == 2) meanwhile()
                emitAll(checkIns.kept(demo))
            }
        }
        return PlanAdaptation(plans, progress, holder, clock, recomputer, UnconfinedTestDispatcher(scheduler), store)
    }

    @Test
    fun aViewInFlightWritesNothingAfterDeleteAllData() = test {
        firstPlan()
        at("2026-11-10")
        adaptation.checkIn(CheckInSymptom.SYSTEMIC)
        assertTrue("2026-11-10" in plans.dayLog.first().excused)
        interrupted { plans.wipe() }.todayView()
        assertEquals(PlanDayLog(), plans.dayLog.first())
    }

    @Test
    fun aDemoViewInFlightNeverReachesTheRealLog() = test {
        val demo = DemoMode(context, holder, prefs, clock, recomputer, UnconfinedTestDispatcher(scheduler))
        demo.enter()
        makePlan()
        adaptation.checkIn(CheckInSymptom.SYSTEMIC)
        interrupted { demo.exit() }.todayView()
        assertEquals(PlanDayLog(), plans.dayLog.first())
    }

    @Test
    fun theLimitOfEightWeeksHoldsInDemoModeToo() = test {
        firstPlan()
        plans.noteDays { it.copy(excused = setOf("2026-11-09")) }
        val demo = DemoMode(context, holder, prefs, clock, recomputer, UnconfinedTestDispatcher(scheduler))
        demo.enter()
        at("2027-02-01")
        adaptation.adaptIfNewDay()
        demo.exit()
        assertTrue(plans.dayLog.first().excused.isEmpty())
    }

    @Test
    fun weeksSettledWhileTheClockWasWrongAreJudgedAgain() = test {
        val plan = firstPlan()
        plan.asksEnough(WEEK_TWO)
        sync(plan, "2026-11-10")
        at("2027-03-01")
        plans.forgetEasedDays()
        at("2026-11-10")
        plans.forgetEasedDays()
        assertTrue(plans.dayLog.first().weeks.none { it.weekStart >= "2026-11-09" }, plans.dayLog.first().toString())
        sync(plan, "2026-11-17", without = WEEK_TWO)
        assertEquals(listOf(PlanWeekState.KEPT, PlanWeekState.NOT_KEPT), states())
    }

    @Test
    fun aCheckInTakenBackHoldsTodayNoMore() = test {
        val plan = firstPlan()
        val day = planSessions(plan).first { it.date > "2026-11-09" }.date
        sync(plan, day)
        adaptation.checkIn(CheckInSymptom.SYSTEMIC)
        assertTrue(day in plans.dayLog.first().excused)
        assertTrue(adaptation.takeBackCheckIn())
        assertFalse(day in plans.dayLog.first().excused)
    }

    private class FailingDays(private val days: PlanDays = InMemoryPlanDays()) : PlanDays by days {
        var full = false

        override suspend fun save(log: PlanDayLog) = if (full) throw IOException("disk full") else days.save(log)
    }

    private companion object {
        val WEEK_TWO = "2026-11-09".."2026-11-15"
    }
}
