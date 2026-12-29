package org.stride.feature.today

import app.cash.turbine.ReceiveTurbine
import app.cash.turbine.test
import java.time.Instant
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.stride.core.data.plan.KeptCheckIn
import org.stride.core.data.plan.PlanRequest
import org.stride.core.data.plan.over
import org.stride.core.data.sync.SyncFailure
import org.stride.core.data.sync.SyncPhase
import org.stride.core.data.sync.SyncProgress
import org.stride.core.data.testing.DemoDataFixture
import org.stride.core.data.today.TodayRepository
import org.stride.core.model.CheckInSymptom
import org.stride.core.science.model.PlanProgressAction
import org.stride.core.science.model.RaceDistance
import org.stride.core.science.model.WorkoutType
import org.stride.core.science.plan.PainArea
import org.stride.core.science.plan.PainLevel
import org.stride.core.science.plan.PainReport
import org.stride.core.science.plan.PainSeverity
import org.stride.core.science.strength.StrengthStatus
import org.stride.core.science.wellness.ReadinessVerdict
import org.stride.core.shared.readiness.SessionChangeKind
import org.stride.core.shared.session.SessionScreenState
import org.stride.core.shared.session.SessionScreens
import org.stride.core.shared.today.CheckInPhase
import org.stride.core.shared.today.TodayAnswerKind
import org.stride.core.testing.MainDispatcherRule
import org.stride.core.ui.checkin.PainDuration

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class TodayViewModelTest {
    @get:Rule
    val main = MainDispatcherRule()

    @get:Rule
    val tmp = TemporaryFolder()

    private fun DemoDataFixture.viewModel(today: TodayRepository = this.today) =
        main.closing(TodayViewModel(today, sync, clock, readiness, strength))

    private suspend fun ReceiveTurbine<TodayUiState>.awaitUntil(done: (TodayUiState) -> Boolean): TodayUiState {
        var state = awaitItem()
        while (!done(state)) state = awaitItem()
        return state
    }

    private suspend fun ReceiveTurbine<TodayUiState>.awaitLoaded() = awaitUntil { !it.isLoading }

    @Test
    fun withoutAPlanTheSuggestionIsTheAnswer() = runTest {
        val fx = DemoDataFixture(this, tmp.root)
        fx.loadDemo()
        val expected = fx.insights.today()
        val newestRun = fx.activities.observeActivities().first().filter { it.activity.sport.isRun }.maxBy { it.activity.startEpochSec }

        fx.viewModel().uiState.test {
            val state = awaitLoaded()
            val content = assertNotNull(state.content)
            assertTrue(state.demoMode)
            assertEquals(TodayAnswerKind.SUGGESTED, content.answer.kind)
            assertEquals(expected.nextWorkout, content.answer.session?.session)
            assertEquals(newestRun.activity.id, content.screen.lastRun?.activityId)
            assertTrue(assertNotNull(content.screen.wellness).tiles.isNotEmpty())
            assertFalse(content.hasPlan)
            cancelAndIgnoreRemainingEvents()
        }
    }

    /** RACE-024, RVP-050: a raised resting HR and no energy make today easier, with the reason, and never harder. */
    @Test
    fun strainedSignalsEaseTodayAndSayWhy() = runTest {
        val fx = DemoDataFixture(this, tmp.root)
        fx.loadDemo()
        fx.elevateRestingHr()

        fx.viewModel().uiState.test {
            val state = awaitUntil { it.content?.readiness?.verdict == ReadinessVerdict.EASE }
            val content = assertNotNull(state.content)
            assertTrue(content.readiness.reasons.isNotEmpty())
            val type = content.answer.session?.session?.type
            assertTrue(type == null || type == WorkoutType.EASY || type == WorkoutType.RECOVERY, "got $type")
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun theSelfReportIsSavedAndRunDownAnswersEaseAPlannedHardSession() = runTest {
        val fx = DemoDataFixture(this, tmp.root)
        fx.openPlanDay(::isQuality)
        val vm = fx.viewModel()
        vm.uiState.test {
            val before = awaitUntil { it.content?.answer?.kind == TodayAnswerKind.SESSION }
            assertTrue(assertNotNull(before.content?.answer?.session).isHard)
            assertNull(before.content?.selfReport)
            vm.saveSelfReport(energy = 1, soreness = 5, stress = 5)
            val after = awaitUntil { it.content?.selfReport != null && it.content?.answer?.change != null }
            val answer = assertNotNull(after.content).answer
            assertFalse(answer.session?.isHard ?: false, "the hard session is gone")
            assertNotNull(answer.change?.planned)
            assertFalse(after.selfReportFailed)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun anUnmatchedRunAsksBeforeASecondOneIsOffered() = runTest {
        val fx = DemoDataFixture(this, tmp.root)
        fx.openPlanDay(ranToday = true, wanted = ::isQuality)
        val vm = fx.viewModel()
        vm.uiState.test {
            assertEquals(TodayAnswerKind.SESSION, awaitUntil { it.content?.askIfDone == true }.content?.answer?.kind)
            vm.answerRunReplacedSession(replaced = false)
            val kept = awaitUntil { it.content?.askIfDone == false }
            assertEquals(TodayAnswerKind.SESSION, kept.content?.answer?.kind, "still to do")
            vm.answerRunReplacedSession(replaced = true)
            val done = assertNotNull(awaitUntil { it.content?.answer?.kind == TodayAnswerKind.DONE }.content)
            assertFalse(done.askIfDone)
            assertEquals(done.screen.lastRun?.activityId, done.answer.session?.runId, "done as today's run")
            cancelAndIgnoreRemainingEvents()
        }
    }

    /** The day's strength session is offered, and a check-in for illness, pain or a stop takes it away like the run. */
    @Test
    fun strengthFollowsTheCheckIns() = runTest {
        val fx = DemoDataFixture(this, tmp.root)
        fx.openStrengthDay()
        val vm = fx.viewModel()
        vm.uiState.test {
            assertEquals(StrengthStatus.PLANNED, awaitUntil { it.content?.strength != null }.content?.strength?.day?.status)
            vm.checkInPain(PainReport(PainArea.KNEE, PainSeverity.MODERATE, changesStride = false), PainDuration.TODAY)
            awaitUntil { it.content != null && it.content.strength == null }
            vm.checkInPain(PainReport(PainArea.KNEE, PainSeverity.NONE, changesStride = false), PainDuration.TODAY)
            awaitUntil { it.content?.strength != null }
            vm.checkIn(CheckInSymptom.SYSTEMIC)
            awaitUntil { it.content != null && it.content.strength == null }
            vm.deleteCheckIn()
            awaitUntil { it.content?.strength != null }
            vm.checkIn(CheckInSymptom.CARDIAC)
            awaitUntil { it.content?.halted == true && it.content.strength == null }
            cancelAndIgnoreRemainingEvents()
        }
    }

    /** "Do not run" is today's answer at once; the plan changes only when the athlete says so. */
    @Test
    fun painRestsTodayAndEasesThePlanOnConfirmation() = runTest {
        val fx = DemoDataFixture(this, tmp.root)
        fx.openPlanDay(::isQuality)
        val vm = fx.viewModel()
        vm.uiState.test {
            awaitUntil { it.content?.answer?.kind == TodayAnswerKind.SESSION }
            val before = fx.plans.current()?.plan
            vm.checkInPain(PainReport(PainArea.KNEE, PainSeverity.SEVERE, changesStride = false), PainDuration.TODAY)
            val state = awaitUntil { it.pain.advice != null && it.content?.answer?.kind == TodayAnswerKind.REST }
            assertNull(assertNotNull(state.content).answer.session)
            val advice = assertNotNull(state.pain.advice)
            assertEquals(PainLevel.STOP, advice.level)
            assertTrue(advice.canApply)
            assertEquals(before, fx.plans.current()?.plan)
            vm.applyPain()
            awaitUntil { it.pain.applied }
            assertTrue(fx.plans.current()?.plan != before)
            cancelAndIgnoreRemainingEvents()
        }
    }

    /** A red flag in the note stops everything, with a plan and without one, until a clinician has cleared the athlete. */
    @Test
    fun aRedFlagInThePainNoteHaltsWithAndWithoutAPlan() = runTest {
        for ((i, withPlan) in listOf(true, false).withIndex()) {
            val fx = DemoDataFixture(this, tmp.newFolder("halt$i"))
            if (withPlan) fx.openPlanDay(::isQuality) else fx.loadDemo()
            val vm = fx.viewModel()
            vm.uiState.test {
                awaitUntil { it.content?.answer?.session != null }
                val report = PainReport(PainArea.OTHER, PainSeverity.MILD, changesStride = false, note = "chest pain when I run")
                vm.checkInPain(report, PainDuration.TODAY)
                awaitUntil { it.pain.asking != null && it.content?.halted == true }
                vm.answerSign(had = true)
                val state = awaitUntil { it.pain.asking == null && it.pain.advice != null && it.content?.halted == true }
                assertEquals(PainLevel.HALT, state.pain.advice?.level)
                val answer = assertNotNull(state.content).answer
                assertNull(answer.session)
                assertTrue(answer.messages.isNotEmpty())
                if (withPlan) {
                    assertTrue(assertNotNull(fx.adaptation.state.first()?.today).halted, "the plan, the widget and the coach stop too")
                    vm.checkIn(CheckInSymptom.NONE)
                    assertTrue(fx.settled().hold.stopped, "feeling fine is not clearance")
                    vm.confirmCleared()
                    awaitUntil { it.content?.answer?.session != null }
                }
                cancelAndIgnoreRemainingEvents()
            }
        }
    }

    /** "No" sets today free and the pain eases it; the sheet closed instead keeps the stop. */
    @Test
    fun onlyANoToTheQuestionEndsTheStop() = runTest {
        val fx = DemoDataFixture(this, tmp.root)
        fx.openPlanDay(::isQuality)
        val vm = fx.viewModel()
        val report = PainReport(PainArea.KNEE, PainSeverity.MILD, changesStride = false, note = "sore knee, no chest pain")
        vm.uiState.test {
            awaitUntil { it.content?.answer?.session != null }
            vm.setCheckInOpen(true)
            vm.checkInPain(report, PainDuration.TODAY)
            val asked = awaitUntil { it.pain.asking != null && it.content?.halted == true }
            assertTrue("chest pain" in assertNotNull(asked.pain.asking).question)
            vm.painNote.text = "sore knee, no chest pain"
            vm.answerSign(had = false)
            val free = awaitUntil { it.pain.advice?.level == PainLevel.EASE && it.content?.halted == false }
            assertFalse(free.hold.stopped)
            assertEquals("", vm.painNote.text, "the denied words are not offered again")

            vm.checkInPain(report, PainDuration.TODAY)
            awaitUntil { it.pain.asking != null }
            vm.painNote.text = "sore knee, no chest pain"
            vm.setCheckInOpen(false)
            assertEquals("", vm.painNote.text, "a closed sheet keeps no words")
            vm.answerSign(had = false)
            assertTrue(fx.settled().hold.stopped, "closed without an answer")
            cancelAndIgnoreRemainingEvents()
        }
    }

    /** The "no" that ends a stop counts only once it is saved: until then the stop and the question stay, and it can be said again. */
    @Test
    fun aNoThatIsNotSavedIsAskedAgain() = runTest {
        val fx = DemoDataFixture(this, tmp.root)
        fx.openPlanDay(::isQuality)
        val vm = fx.viewModel()
        val report = PainReport(PainArea.KNEE, PainSeverity.MILD, changesStride = false, note = "sore knee, no chest pain")
        vm.uiState.test {
            awaitUntil { it.content?.answer?.session != null }
            vm.setCheckInOpen(true)
            vm.checkInPain(report, PainDuration.TODAY)
            val asked = awaitUntil { it.pain.asking != null && it.content?.halted == true }.pain.asking
            fx.checkInDisk.failures = 1
            vm.answerSign(had = false)
            assertEquals(asked, awaitUntil { it.pain.signFailed && !it.pain.running }.pain.asking)
            assertTrue(fx.settled().hold.stopped, "not saved")
            vm.answerSign(had = false)
            val free = awaitUntil { it.pain.advice?.level == PainLevel.EASE && it.content?.halted == false }
            assertFalse(free.hold.stopped || free.pain.signFailed)
            cancelAndIgnoreRemainingEvents()
        }
    }

    /** #1322: a stop the disk did not take is in force, says so, and can be saved from its card. */
    @Test
    fun aStopThatIsNotSavedCanBeSavedFromItsCard() = runTest {
        val fx = DemoDataFixture(this, tmp.root)
        fx.openPlanDay(::isQuality)
        val vm = fx.viewModel()
        vm.uiState.test {
            awaitUntil { it.content?.answer?.session != null }
            fx.checkInDisk.full = true
            vm.checkIn(CheckInSymptom.CARDIAC)
            awaitUntil { it.hold.stopped && it.hold.unsaved }
            fx.checkInDisk.full = false
            vm.saveAnswers()
            assertTrue(awaitUntil { !it.hold.unsaved }.hold.stopped)
            assertFalse(fx.adaptation.stopUnsaved())
            cancelAndIgnoreRemainingEvents()
        }
    }

    /** #1322: the pain tab has what it needs to say that the answer is not saved, and to save it. */
    @Test
    fun painThatIsNotSavedCanBeSavedFromTheSheet() = runTest {
        val fx = DemoDataFixture(this, tmp.root)
        fx.openPlanDay(::isQuality)
        val vm = fx.viewModel()
        vm.uiState.test {
            awaitUntil { it.content?.answer?.session != null }
            vm.setCheckInOpen(true)
            fx.checkInDisk.full = true
            vm.checkInPain(PainReport(PainArea.KNEE, PainSeverity.MODERATE, changesStride = false), PainDuration.TODAY)
            // It holds all the same.
            awaitUntil { it.pain.failed && it.hold.painUnsaved && it.hold.pain?.hold != null }
            fx.checkInDisk.full = false
            vm.saveAnswers()
            val saved = awaitUntil { !it.hold.painUnsaved && !it.pain.failed }
            assertTrue(saved.checkIn.open)
            assertNotNull(saved.hold.pain?.hold)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun noDataIsTheEmptyState() = runTest {
        val fx = DemoDataFixture(this, tmp.root)
        fx.viewModel().uiState.test {
            val state = awaitLoaded()
            assertNull(state.content)
            assertFalse(state.demoMode)
            cancelAndIgnoreRemainingEvents()
        }
    }

    /** AUD-032: a repository error becomes the error state instead of crashing; "Try again" reloads. */
    @Test
    fun loadErrorShowsErrorStateAndRetryRecovers() = runTest {
        val fx = DemoDataFixture(this, tmp.root)
        fx.loadDemo()
        val (flaky, store) = fx.flakyPrefs(failures = 1)
        val vm = fx.viewModel(fx.todayRepository(flaky))
        vm.uiState.test {
            assertNull(awaitUntil { it.loadFailed }.content)
            vm.retry()
            assertTrue(awaitUntil { !it.loadFailed && it.content != null }.demoMode)
            assertEquals(0, store.failures)
            cancelAndIgnoreRemainingEvents()
        }
    }

    /** AUD-032: after process death the in-memory status is Idle; the persisted failure still shows. */
    @Test
    fun persistedSyncFailureShowsAfterProcessDeath() = runTest {
        val fx = DemoDataFixture(this, tmp.root)
        fx.prefs.setLastSyncFailure(SyncFailure.OFFLINE.name)
        fx.viewModel().uiState.test {
            assertEquals(SyncProgress.Failed(SyncFailure.OFFLINE), awaitLoaded().sync)
            cancelAndIgnoreRemainingEvents()
        }
    }

    /** AUD-032: demo mode never syncs, so a failure persisted by a real sync is not shown there. */
    @Test
    fun persistedSyncFailureIsHiddenInDemoMode() = runTest {
        val fx = DemoDataFixture(this, tmp.root)
        fx.prefs.setLastSyncFailure(SyncFailure.KEY_INVALID.name)
        fx.prefs.setDemoMode(true)
        fx.viewModel().uiState.test {
            assertEquals(SyncProgress.Idle, awaitUntil { it.demoMode }.sync)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun pullToRefreshRequestsASyncAndShowsProgress() = runTest {
        val fx = DemoDataFixture(this, tmp.root)
        fx.loadDemo()
        val vm = fx.viewModel()
        vm.uiState.test {
            assertFalse(awaitLoaded().isRefreshing)
            vm.refresh()
            assertEquals(1, fx.sync.syncRequests)
            fx.sync.state.value = SyncProgress.Running(SyncPhase.IMPORTING, 3, 10)
            awaitUntil { it.isRefreshing }
            fx.sync.state.value = SyncProgress.Succeeded(atEpochSec = 1L, newActivities = 2)
            awaitUntil { !it.isRefreshing }
            cancelAndIgnoreRemainingEvents()
        }
    }

    /** AUD-031: Today left open past midnight moves to the new day without user action. */
    @Test
    fun crossingMidnightUpdatesToday() = runTest {
        val fx = DemoDataFixture(this, tmp.root)
        fx.loadDemo()
        fx.clock.instant = Instant.parse("2026-11-01T23:59:00Z")
        val scheduler = testScheduler
        fx.viewModel().uiState.test {
            awaitUntil { it.content?.answer?.date == "2026-11-01" }
            fx.clock.instant = Instant.parse("2026-11-02T00:00:05Z")
            scheduler.advanceTimeBy(61_000)
            awaitUntil { it.content?.answer?.date == "2026-11-02" }
            cancelAndIgnoreRemainingEvents()
        }
    }

    /** PLAN-064: a cardiac check-in leaves only the safety message: no session, no change, no other answer. */
    @Test
    fun theCardiacCheckInHaltsEverything() = runTest {
        val fx = DemoDataFixture(this, tmp.root)
        fx.openPlanDay(::isQuality)
        val vm = fx.viewModel()
        vm.uiState.test {
            awaitUntil { it.content?.answer?.kind == TodayAnswerKind.SESSION }
            vm.setCheckInOpen(true)
            vm.checkIn(CheckInSymptom.CARDIAC)
            val state = awaitUntil { it.checkIn.outcome != null && it.content?.halted == true }
            assertTrue(assertNotNull(state.checkIn.outcome).halted)
            val answer = assertNotNull(state.content).answer
            assertNull(answer.session)
            assertNull(answer.change)
            assertTrue(answer.others.isEmpty())
            assertTrue(answer.messages.any { it.contains("clinician") })
            assertNull(state.content?.race?.goalTimeText)
            cancelAndIgnoreRemainingEvents()
        }
    }

    /** #1134: feeling fine does not end a cardiac stop; clearance, or taking a slip back, does. */
    @Test
    fun aStopEndsOnlyWithClearanceOrAsAMistake() = runTest {
        val fx = DemoDataFixture(this, tmp.root)
        fx.openPlanDay(::isQuality)
        val vm = fx.viewModel()
        vm.uiState.test {
            awaitUntil { it.content?.answer?.kind == TodayAnswerKind.SESSION }
            vm.checkIn(CheckInSymptom.CARDIAC)
            assertTrue(awaitUntil { it.content?.halted == true }.hold.stopped)
            vm.checkIn(CheckInSymptom.NONE)
            vm.deleteCheckIn()
            assertTrue(fx.settled().hold.stopped, "still stopped")
            vm.takeBackCheckIn()
            awaitUntil { it.content?.answer?.kind == TodayAnswerKind.SESSION }
            vm.checkIn(CheckInSymptom.CARDIAC)
            awaitUntil { it.content?.halted == true }
            vm.confirmCleared()
            val cleared = awaitUntil { it.content?.answer?.kind == TodayAnswerKind.SESSION }
            assertNull(cleared.hold.hold)
            cancelAndIgnoreRemainingEvents()
        }
    }

    /** As the plan screen does: a deletion that did not work is never silent. */
    @Test
    fun aFailedDeletionIsSaid() = runTest {
        val fx = DemoDataFixture(this, tmp.root)
        fx.openPlanDay(::isQuality)
        val vm = fx.viewModel()
        vm.holdFailures.test {
            fx.adaptation.checkIn(CheckInSymptom.SYSTEMIC)
            fx.settled()
            // Nothing was deleted, and it can be tried again.
            fx.checkInDisk.failures = 1
            vm.deleteAnswers()
            awaitItem()
            assertNotNull(fx.adaptation.holdToday().given)
            vm.deleteAnswers()
            // The model deletes on its own time: wait until the answer is gone.
            fx.adaptation.hold.first { it.given == null }
            expectNoEvents()
            // Nothing is left to delete.
            vm.deleteCheckIn()
            awaitItem()
            cancelAndIgnoreRemainingEvents()
        }
    }

    /**
     * The same hard day as a fever's last rest day, its first and last easy day and the day after: Today, the readiness
     * page and the session page agree, and nothing asks for more than the day allows.
     */
    @Test
    fun aFeversDaysAreRestThenEasyThenThePlanAgain() = runTest {
        val fx = DemoDataFixture(this, tmp.root)
        val date = fx.openPlanDay(::isQuality)
        val morning = fx.clock.instant
        val hard = assertNotNull(fx.settled().answer.session).title
        for (since in 1L..4L) {
            fx.clock.instant = morning.minus(since, ChronoUnit.DAYS)
            fx.adaptation.checkIn(CheckInSymptom.SYSTEMIC)
            fx.clock.instant = morning
            fx.adaptation.todayView()
            val now = fx.settled()
            val why = "$since days on: ${now.answer}"
            val session = now.answer.session
            val held = now.plan?.let { now.hold.over(it, now.ran, date, now.shownPlan) }
            val page = SessionScreens.build(
                date, session?.index ?: 0, date, now.answer, now.shownPlan, now.progress, now.imperial, now.plan, held
            )
            val until = now.hold.hold?.until ?: ""
            val heldDays = assertNotNull(todayContent(now)).week.days.filter { it.date in date..until }
            assertTrue(heldDays.none { it.isHard }, "$why: the week shows no hard day while the check-in holds, $heldDays")
            when (since) {
                1L -> {
                    assertEquals(TodayAnswerKind.REST, now.answer.kind, why)
                    assertNull(session, why)
                    assertIs<SessionScreenState.None>(page, why)
                    assertEquals(CheckInPhase.REST, now.hold.hold?.phase)
                    assertEquals(ReadinessVerdict.EASE, now.readiness.verdict)
                }

                2L, 3L -> {
                    assertEquals(WorkoutType.EASY, assertNotNull(session, why).session.type, why)
                    assertFalse(session.isHard, why)
                    assertTrue(now.answer.others.none { it.isHard }, why)
                    val model = assertIs<SessionScreenState.Session>(page, why).model
                    assertEquals(WorkoutType.EASY, model.session.session.type)
                    assertTrue(model.moveDays.isEmpty() && model.shorterMinutes.isEmpty(), "the eased session is not the plan's to edit")
                    assertEquals(CheckInPhase.EASY, now.hold.hold?.phase)
                    assertEquals(ReadinessVerdict.EASE, now.readiness.verdict)
                }

                else -> {
                    assertEquals(hard, session?.title, why)
                    assertNull(now.hold.hold, why)
                    assertIs<SessionScreenState.Session>(page, why)
                }
            }
            fx.adaptation.deleteCheckIn()
        }
    }

    /**
     * Another plan under the same id and revision (an edit after an undo, another demo): the hero, the week and the session
     * page leave the old plan's day behind.
     */
    @Test
    fun anotherPlanWithTheSameRevisionReplacesTodaysSession() = runTest {
        val fx = DemoDataFixture(this, tmp.root)
        val date = fx.openPlanDay(::isQuality)
        fx.settled()
        val stored = assertNotNull(fx.plans.current())
        val weeks = stored.plan.weeks.map { week ->
            week.copy(
                days = week.days.map { day ->
                    if (day.date == date) day.copy(sessions = day.sessions.map { it.copy(title = "Another run") }) else day
                }
            )
        }
        fx.plans.save(stored.copy(plan = stored.plan.copy(weeks = weeks)))
        val now = fx.settled()
        assertEquals("Another run", now.answer.session?.session?.title)
        val shown = assertNotNull(now.shownPlan).weeks.flatMap { it.days }.single { it.date == date }
        assertEquals("Another run", shown.sessions.first().title)
    }

    /** An answer that cannot be read stops training until the runner answers again. */
    @Test
    fun anUnreadableCheckInStopsUntilItIsAnsweredAgain() = runTest {
        val fx = DemoDataFixture(this, tmp.root)
        val date = fx.openPlanDay(::isQuality)
        fx.checkIns.write(KeptCheckIn.Unreadable, demo = fx.holder.isDemo)
        fx.adaptation.todayView()
        val now = fx.settled()
        assertTrue(now.hold.unreadable)
        assertEquals(TodayAnswerKind.HALTED, now.answer.kind)
        assertNull(now.answer.session)
        assertEquals(SessionChangeKind.STOPPED, now.readiness.change.kind)
        val page = SessionScreens.build(date, 0, date, now.answer, now.shownPlan, now.progress, now.imperial, now.plan)
        assertIs<SessionScreenState.Halted>(page)
        fx.adaptation.checkIn(CheckInSymptom.NONE)
        assertEquals(TodayAnswerKind.SESSION, fx.settled().answer.kind)
    }

    /** A check-in before the first sync stops training too: Today says so instead of "no runs yet". */
    @Test
    fun aStopIsShownWithoutAnyData() = runTest {
        val fx = DemoDataFixture(this, tmp.root)
        val vm = fx.viewModel()
        vm.uiState.test {
            assertNull(awaitLoaded().content)
            vm.checkIn(CheckInSymptom.CARDIAC)
            awaitUntil { it.content?.halted == true && it.hold.stopped }
            cancelAndIgnoreRemainingEvents()
        }
    }

    /** A plan made before the first run is synced is Today's to show, not "no runs yet". */
    @Test
    fun aPlanIsShownWithoutAnyRuns() = runTest {
        val fx = DemoDataFixture(this, tmp.root)
        fx.viewModel().uiState.test {
            assertNull(awaitLoaded().content)
            fx.plans.create(PlanRequest(RaceDistance.TEN_K, LocalDate.parse("2027-01-31")))
            val shown = awaitUntil { it.content?.hasPlan == true && it.content?.answer?.kind != TodayAnswerKind.WAITING }
            assertNull(shown.content?.screen?.lastRun)
            cancelAndIgnoreRemainingEvents()
        }
    }

    /** #910: a plan made while Today is open takes over from the suggestion, and a new day moves its session on. */
    @Test
    fun aPlanMadeWhileTodayIsOpenTakesOverAndANewDayMovesItOn() = runTest {
        val fx = DemoDataFixture(this, tmp.root)
        fx.loadDemo()
        val scheduler = testScheduler
        fx.viewModel().uiState.test {
            assertFalse(assertNotNull(awaitLoaded().content).hasPlan)
            fx.plans.create(PlanRequest(RaceDistance.TEN_K, LocalDate.parse("2027-01-31")))
            val waited = awaitUntil { it.content?.hasPlan == true && it.content?.answer?.kind != TodayAnswerKind.WAITING }
            assertEquals("2026-11-01", waited.content?.answer?.date)

            fx.clock.instant = Instant.parse("2026-11-02T00:00:05Z")
            scheduler.advanceTimeBy(16 * 60_000L)
            val next = awaitUntil { it.content?.answer?.date == "2026-11-02" && it.content?.answer?.kind != TodayAnswerKind.WAITING }
            assertTrue(assertNotNull(next.content).hasPlan)
            assertTrue(next.content?.answer?.kind != TodayAnswerKind.SUGGESTED, "the plan covers today")
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun skippingTodaysSessionStopsAskingForIt() = runTest {
        val fx = DemoDataFixture(this, tmp.root)
        val date = fx.openPlanDay(::isQuality)
        fx.viewModel().uiState.test {
            val session = awaitUntil { it.content?.answer?.kind == TodayAnswerKind.SESSION }.content?.answer?.session
            fx.planProgress.mark("$date.${assertNotNull(session).index}", PlanProgressAction.SKIPPED)
            awaitUntil { it.content?.answer?.kind == TodayAnswerKind.SKIPPED }
            cancelAndIgnoreRemainingEvents()
        }
    }
}
