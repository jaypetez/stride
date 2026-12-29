package org.stride.feature.plan

import app.cash.turbine.ReceiveTurbine
import app.cash.turbine.test
import java.time.LocalDate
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
import org.stride.core.data.plan.AdaptationKind
import org.stride.core.data.plan.PlanRequest
import org.stride.core.data.plan.PlanResult
import org.stride.core.data.plan.PlanSaveResult
import org.stride.core.data.testing.DemoDataFixture
import org.stride.core.model.CheckInSymptom
import org.stride.core.model.UnitSystem
import org.stride.core.science.model.PlanProgressAction
import org.stride.core.science.model.RaceDistance
import org.stride.core.science.model.WorkoutType
import org.stride.core.science.plan.PainArea
import org.stride.core.science.plan.PainReport
import org.stride.core.science.plan.PainSeverity
import org.stride.core.science.plan.PlanEditRequest
import org.stride.core.science.plan.isPlannedQuality
import org.stride.core.shared.plan.SessionState
import org.stride.core.testing.MainDispatcherRule

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PlanViewModelTest {
    @get:Rule
    val main = MainDispatcherRule()

    @get:Rule
    val tmp = TemporaryFolder()

    private suspend fun ReceiveTurbine<PlanUiState>.awaitWhere(predicate: (PlanUiState) -> Boolean): PlanUiState {
        var item = awaitItem()
        while (!predicate(item)) item = awaitItem()
        return item
    }

    private fun DemoDataFixture.viewModel() = main.closing(planViewModel())

    @Test
    fun todayInsideThePlanIsTheCurrentWeek() = runTest {
        val fx = DemoDataFixture(this, tmp.root)
        fx.loadDemo()
        fx.plans.create(PlanRequest(RaceDistance.TEN_K, LocalDate.parse("2027-01-31")))
        fx.clock.instant = java.time.Instant.parse("2026-11-18T07:00:00Z") // Wednesday of week 3
        fx.viewModel().uiState.test {
            val state = awaitWhere { it.plan != null }
            assertEquals(3, state.openWeek)
            assertTrue(state.weeks[2].isCurrent)
            assertEquals("2026-11-18", state.today)
            cancelAndIgnoreRemainingEvents()
        }
    }

    /** PLAN-064: mark done / skipped / unlink go through PlanProgressRepository and show as the session's status. */
    @Test
    fun markingASessionPersistsAndShowsItsStatus() = runTest {
        val fx = DemoDataFixture(this, tmp.root)
        fx.loadDemo()
        val plan = (fx.plans.create(PlanRequest(RaceDistance.TEN_K, LocalDate.parse("2027-01-31"))) as PlanResult.Created).plan
        fx.clock.instant = java.time.Instant.parse("2026-11-18T07:00:00Z")
        val day = plan.weeks[2].days.first { d -> d.sessions.any { it.type != WorkoutType.REST } }
        val index = day.sessions.indexOfFirst { it.type != WorkoutType.REST }
        val key = "${day.date}.$index"
        val vm = fx.viewModel()
        vm.uiState.test {
            awaitWhere { it.plan != null }
            vm.mark(key, PlanProgressAction.DONE)
            awaitWhere { it.session(key).state == SessionState.DONE }
            // It survives a sync: the override beats the matcher.
            fx.planProgress.refresh()
            vm.mark(key, PlanProgressAction.SKIPPED)
            awaitWhere { it.session(key).state == SessionState.SKIPPED }
            vm.mark(key, PlanProgressAction.UNLINK)
            awaitWhere { it.session(key).state != SessionState.SKIPPED }
            cancelAndIgnoreRemainingEvents()
        }
        assertTrue(fx.planProgress.progress.first()?.overrides.orEmpty().any { it.key == key && it.action == PlanProgressAction.UNLINK })
    }

    /** A pain answer that is not confirmed holds the same surfaces; confirming saves what was shown. */
    @Test
    fun painHoldsThePlanBeforeAndAfterItIsConfirmed() = runTest {
        val fx = DemoDataFixture(this, tmp.root)
        fx.loadDemo()
        val plan = (fx.plans.create(PlanRequest(RaceDistance.TEN_K, LocalDate.parse("2027-01-31"))) as PlanResult.Created).plan
        val week = plan.weeks.indexOfFirst { w -> w.days.any { d -> d.sessions.any(::isPlannedQuality) } }
        val hard = plan.weeks[week].days.first { d -> d.sessions.any(::isPlannedQuality) }.date.orEmpty()
        fx.clock.instant = java.time.Instant.parse("${hard}T07:00:00Z")
        val vm = fx.viewModel()
        vm.uiState.test {
            awaitWhere { it.plan != null }
            fx.planAdaptation().checkInPain(PainReport(PainArea.KNEE, PainSeverity.SEVERE, changesStride = false))
            val sore = awaitWhere { it.hold.pain?.eased != null }
            val rested = sore.weeks[week].days.single { it.date == hard }
            assertTrue(rested.sessions.all { it.state == SessionState.REST } && !rested.canEdit)
            assertTrue(sore.held.watchSessions().keys.none { it.startsWith(hard) })
            assertFalse(Regex("(?i)pain|hurt|knee") in assertNotNull(vm.calendarIcs(assertNotNull(sore.held), UnitSystem.METRIC)))
            assertEquals(plan, fx.plans.current()?.plan)
            vm.applyPain()
            val confirmed = awaitWhere { it.hold.pain?.inPlan == true && it.plan?.holds != null }
            assertTrue(confirmed.weeks[week].days.single { it.date == hard }.sessions.all { it.state == SessionState.REST })
            assertFalse(Regex("(?i)pain|hurt|knee") in assertNotNull(vm.calendarIcs(assertNotNull(confirmed.held), UnitSystem.METRIC)))
            cancelAndIgnoreRemainingEvents()
        }
    }

    /** A check-in eases what the page draws, exports and sends; a stop pauses it all; taking it back returns the original. */
    @Test
    fun aCheckInHoldsThePlanUntilItIsTakenBack() = runTest {
        val fx = DemoDataFixture(this, tmp.root)
        fx.loadDemo()
        val plan = (fx.plans.create(PlanRequest(RaceDistance.TEN_K, LocalDate.parse("2027-01-31"))) as PlanResult.Created).plan
        val week = plan.weeks.indexOfFirst { w -> w.days.any { d -> d.sessions.any(::isPlannedQuality) } }
        val hard = plan.weeks[week].days.first { d -> d.sessions.any(::isPlannedQuality) }.date.orEmpty()
        fx.clock.instant = java.time.Instant.parse("${hard}T07:00:00Z")
        val vm = fx.viewModel()
        vm.uiState.test {
            val before = awaitWhere { it.plan != null }
            assertTrue(before.held.watchSessions().keys.any { it.startsWith(hard) })
            vm.checkIn(CheckInSymptom.SYSTEMIC)
            val eased = awaitWhere { it.held?.until != null }
            val day = eased.weeks[week].days.single { it.date == hard }
            assertTrue(day.sessions.all { it.state == SessionState.REST } && !day.canEdit)
            assertTrue(eased.held.watchSessions().keys.none { it.startsWith(hard) })
            assertTrue(eased.held?.days.orEmpty().values.none { d -> d.now.any(::isPlannedQuality) })

            vm.takeBackCheckIn()
            assertEquals(before.weeks, awaitWhere { it.held?.until == null }.weeks)

            vm.checkIn(CheckInSymptom.CARDIAC)
            val paused = awaitWhere { it.paused }
            assertTrue(paused.held.watchSessions().isEmpty())
            assertNull(vm.calendarIcs(assertNotNull(paused.held), UnitSystem.METRIC))
            vm.replanNow()
            assertIs<PlanEffect.ReplanRefused>(vm.effects.first())
            vm.confirmCleared()
            assertEquals(before.weeks, awaitWhere { !it.paused }.weeks)
            cancelAndIgnoreRemainingEvents()
        }
        assertEquals(plan, fx.plans.current()?.plan, "the saved plan never changed")
    }

    /** The snackbar says that nothing changed and to try again. */
    @Test
    fun answersThatCouldNotBeDeletedAreStillThere() = runTest {
        val fx = DemoDataFixture(this, tmp.root)
        fx.loadDemo()
        fx.adaptation.checkIn(CheckInSymptom.SYSTEMIC)
        val vm = fx.viewModel()
        vm.effects.test {
            fx.checkInDisk.failures = 1
            vm.deleteAnswers()
            assertEquals(PlanEffect.HoldNotChanged, awaitItem())
            assertNotNull(fx.adaptation.holdToday().given)
            vm.deleteAnswers()
            // The model deletes on its own time: wait until the answer is gone.
            fx.adaptation.hold.first { it.given == null }
            expectNoEvents()
            cancelAndIgnoreRemainingEvents()
        }
    }

    /** PLAN-064: "Re-plan now" saves a revision, the banner offers Undo, and Undo restores the plan. */
    @Test
    fun replanNowThenUndo() = runTest {
        val fx = DemoDataFixture(this, tmp.root)
        fx.loadDemo()
        val plan = (fx.plans.create(PlanRequest(RaceDistance.TEN_K, LocalDate.parse("2027-01-31"))) as PlanResult.Created).plan
        fx.clock.instant = java.time.Instant.parse("2026-11-18T07:00:00Z")
        val vm = fx.viewModel()
        vm.uiState.test {
            awaitWhere { it.plan != null }
            vm.replanNow()
            val replanned = awaitWhere { it.adaptation?.canUndo == true && !it.replanning }
            assertEquals(2, replanned.plan?.revision)
            assertEquals(AdaptationKind.MANUAL, replanned.adaptation?.lastChange?.kind)
            vm.undo()
            val restored = awaitWhere { it.adaptation?.canUndo == false && !it.replanning }
            assertEquals(plan, restored.plan)
            cancelAndIgnoreRemainingEvents()
        }
        vm.effects.test {
            assertIs<PlanEffect.Replanned>(awaitItem())
            assertEquals(PlanEffect.Undone, awaitItem())
            cancelAndIgnoreRemainingEvents()
        }
    }

    /** #1336: the Undo of a re-plan already undone does not take back the change made after it, which has the same number. */
    @Test
    fun theUndoOfARePlanAlreadyUndoneLeavesTheNextChangeAlone() = runTest {
        val fx = DemoDataFixture(this, tmp.root)
        fx.loadDemo()
        val plan = (fx.plans.create(PlanRequest(RaceDistance.TEN_K, LocalDate.parse("2027-01-31"))) as PlanResult.Created).plan
        fx.clock.instant = java.time.Instant.parse("2026-11-18T07:00:00Z")
        val vm = fx.viewModel()
        vm.effects.test {
            vm.replanNow()
            val first = assertIs<PlanEffect.Replanned>(awaitItem())
            vm.undo(first.plan)
            assertEquals(PlanEffect.Undone, awaitItem())
            val editing = fx.planEditing()
            val run = plan.weeks.flatMap { it.days }.mapNotNull { it.date }.filter { it > "2026-11-18" }
                .firstNotNullOf { day -> editing.preview(PlanEditRequest.Skip(day))?.takeIf { it.preview.canApply } }
            val edited = assertIs<PlanSaveResult.Saved>(editing.apply(run)).plan
            assertEquals(first.plan.revision, edited.revision)

            vm.undo(first.plan)
            assertEquals(PlanEffect.UndoRefused, awaitItem())
            assertEquals(edited, fx.plans.current()?.plan)
            cancelAndIgnoreRemainingEvents()
        }
    }

    /** #1330: once the shorter run is done, its undo is not offered, and an old one says why nothing happens. */
    @Test
    fun aChangeOfARunThatIsDoneIsNotUndone() = runTest {
        val fx = DemoDataFixture(this, tmp.root)
        fx.loadDemo()
        val plan = (fx.plans.create(PlanRequest(RaceDistance.TEN_K, LocalDate.parse("2027-01-31"))) as PlanResult.Created).plan
        fx.clock.instant = java.time.Instant.parse("2026-11-18T07:00:00Z")
        val editing = fx.planEditing()
        val (day, shorter) = plan.weeks.flatMap { it.days }.mapNotNull { it.date }.filter { it > "2026-11-18" }
            .firstNotNullOf { day ->
                editing.preview(PlanEditRequest.Shorten(day, 20.0))?.takeIf { it.preview.canApply }?.let { day to it }
            }
        val saved = assertIs<PlanSaveResult.Saved>(editing.apply(shorter)).plan
        fx.clock.instant = java.time.Instant.parse("${day}T12:00:00Z")
        val vm = fx.viewModel()
        vm.uiState.test {
            awaitWhere { it.adaptation?.canUndo == true }
            vm.mark("$day.0", PlanProgressAction.DONE)
            awaitWhere { it.adaptation?.canUndo == false }
            vm.undo()
            val why = assertIs<PlanEffect.UndoStays>(vm.effects.first()).why
            assertTrue(why.startsWith("You already ran on "), why)
            assertEquals(saved, fx.plans.current()?.plan)
            cancelAndIgnoreRemainingEvents()
        }
    }

    /** #1277: the plan comes back, but not the hard run of a day the check-in holds, and the message says so. */
    @Test
    fun undoWhileACheckInHoldsDaysDoesNotSayAsItWas() = runTest {
        val fx = DemoDataFixture(this, tmp.root)
        fx.loadDemo()
        val plan = (fx.plans.create(PlanRequest(RaceDistance.TEN_K, LocalDate.parse("2027-01-31"))) as PlanResult.Created).plan
        val hard = plan.weeks.flatMap { it.days }.first { d -> d.sessions.any(::isPlannedQuality) }.date.orEmpty()
        fx.clock.instant = java.time.Instant.parse("${hard}T07:00:00Z")
        val vm = fx.viewModel()
        vm.uiState.test {
            awaitWhere { it.plan != null }
            vm.checkIn(CheckInSymptom.SYSTEMIC)
            awaitWhere { it.held?.until != null }
            vm.replanNow()
            awaitWhere { it.adaptation?.canUndo == true && !it.replanning }
            vm.undo()
            val restored = awaitWhere { it.adaptation?.canUndo == false && !it.replanning }
            assertTrue(restored.plan?.weeks.orEmpty().flatMap { it.days }.single { it.date == hard }.sessions.none(::isPlannedQuality))
            cancelAndIgnoreRemainingEvents()
        }
        vm.effects.test {
            assertIs<PlanEffect.Replanned>(awaitItem())
            assertEquals(PlanEffect.UndoneHeld, awaitItem())
            cancelAndIgnoreRemainingEvents()
        }
    }

    /** PLAN-064: the illness check-in; a cardiac red flag shows only the safety message and saves nothing. */
    @Test
    fun checkInDrivesTheIllnessRulesAndCardiacHalts() = runTest {
        val fx = DemoDataFixture(this, tmp.root)
        fx.loadDemo()
        val plan = (fx.plans.create(PlanRequest(RaceDistance.TEN_K, LocalDate.parse("2027-01-31"))) as PlanResult.Created).plan
        fx.clock.instant = java.time.Instant.parse("2026-11-18T07:00:00Z")
        val vm = fx.viewModel()
        vm.uiState.test {
            awaitWhere { it.plan != null }
            vm.setCheckInOpen(true)
            assertTrue(awaitWhere { it.checkIn.open }.checkIn.outcome == null)
            vm.checkIn(CheckInSymptom.SYSTEMIC)
            val ill = assertNotNull(awaitWhere { it.checkIn.outcome != null }.checkIn.outcome)
            assertFalse(ill.halted)
            assertTrue(ill.changes.isNotEmpty(), "fever rests the coming days")
            vm.checkIn(CheckInSymptom.CARDIAC)
            val stop = assertNotNull(awaitWhere { it.checkIn.outcome?.halted == true }.checkIn.outcome)
            assertTrue(stop.today.isEmpty() && stop.changes.isEmpty(), "no plan once halted")
            assertTrue(stop.reasons.any { it.contains("clinician") })
            vm.setCheckInOpen(false)
            assertNull(awaitWhere { !it.checkIn.open }.checkIn.outcome, "closing forgets the answer")
            cancelAndIgnoreRemainingEvents()
        }
        assertEquals(plan, fx.plans.current()?.plan, "a check-in is never saved")
    }

    /** AUD-032: a read error is the error state, and "Try again" reloads. */
    @Test
    fun loadErrorShowsErrorStateAndRetryRecovers() = runTest {
        val fx = DemoDataFixture(this, tmp.root)
        val (flaky, _) = fx.flakyPrefs(failures = 1)
        val vm = main.closing(fx.planViewModel(prefs = flaky))
        vm.uiState.test {
            awaitWhere { it.loadFailed }
            vm.retry()
            val state = awaitWhere { !it.loadFailed && !it.isLoading }
            assertNull(state.plan)
            cancelAndIgnoreRemainingEvents()
        }
    }

    /** AUD-031: the plan screen left open over Sunday night moves to the next week by itself. */
    @Test
    fun crossingMidnightMovesTodayAndTheCurrentWeek() = runTest {
        val fx = DemoDataFixture(this, tmp.root)
        fx.loadDemo()
        fx.plans.create(PlanRequest(RaceDistance.TEN_K, LocalDate.parse("2027-01-31")))
        fx.clock.instant = java.time.Instant.parse("2026-11-22T23:59:00Z") // Sunday of week 3
        val scheduler = testScheduler
        fx.viewModel().uiState.test {
            val before = awaitWhere { it.plan != null && it.today == "2026-11-22" }
            assertEquals(3, before.openWeek)
            fx.clock.instant = java.time.Instant.parse("2026-11-23T00:00:05Z")
            scheduler.advanceTimeBy(61_000)
            val after = awaitWhere { it.today == "2026-11-23" }
            assertEquals(4, after.openWeek)
            cancelAndIgnoreRemainingEvents()
        }
    }

    private fun PlanUiState.session(key: String) = weeks.flatMap { it.days }.flatMap { it.sessions }.first { it.key == key }

    /** Delete keeps the plan for one undo, with what was marked in it. */
    @Test
    fun deleteCanBeUndoneWithItsProgress() = runTest {
        val fx = DemoDataFixture(this, tmp.root)
        fx.loadDemo()
        val plan = (fx.plans.create(PlanRequest(RaceDistance.TEN_K, LocalDate.parse("2027-01-31"))) as PlanResult.Created).plan
        fx.clock.instant = java.time.Instant.parse("2026-11-18T07:00:00Z")
        val vm = fx.viewModel()
        vm.uiState.test {
            val first = awaitWhere { it.plan != null }
            val key = first.weeks[0].days.flatMap { it.sessions }.first { it.state != SessionState.REST }.key
            vm.mark(key, PlanProgressAction.SKIPPED)
            awaitWhere { it.plan != null && it.session(key).state == SessionState.SKIPPED }
            vm.delete()
            assertTrue(awaitWhere { it.plan == null }.weeks.isEmpty())
            vm.restore()
            val back = awaitWhere { it.plan != null && it.session(key).state == SessionState.SKIPPED }
            assertEquals(plan, back.plan)
            cancelAndIgnoreRemainingEvents()
        }
        vm.effects.test {
            assertEquals(PlanEffect.Deleted, awaitItem())
            assertEquals(PlanEffect.Restored(ok = true), awaitItem())
            cancelAndIgnoreRemainingEvents()
        }
    }

    /** The countdown and every week are the engine's; once the race is over there is no countdown. */
    @Test
    fun theHeroCountsDownToTheRace() {
        val race = screenState(AdaptSamples.plan, AdaptSamples.TODAY)
        assertEquals(64, race.countdown?.daysToGo)
        assertEquals(12, race.weeks.size)
        assertEquals(3, race.openWeek)
        assertEquals(1, screenState(AdaptSamples.plan, "2026-10-20").openWeek, "before the plan starts its first week opens")
        val late = screenState(AdaptSamples.plan, "2027-02-10")
        assertEquals(12, late.openWeek)
        assertNull(late.countdown)
    }
}
