package org.stride.feature.plan

import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import app.cash.turbine.ReceiveTurbine
import app.cash.turbine.test
import java.time.DayOfWeek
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
import org.stride.core.data.plan.UnreadablePlanReason
import org.stride.core.data.testing.DemoDataFixture
import org.stride.core.model.CheckInSymptom
import org.stride.core.model.RaceGoal
import org.stride.core.science.model.PlanKind
import org.stride.core.science.model.PlanMethodology
import org.stride.core.science.model.PlanPreferences
import org.stride.core.science.model.PlanProgressAction
import org.stride.core.science.model.PlanSessionStatus
import org.stride.core.science.model.RaceDistance
import org.stride.core.science.model.WorkoutType
import org.stride.core.science.plan.validatePlan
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

    private fun DemoDataFixture.viewModel() =
        PlanViewModel(plans, planProgress, prefs, clock, PlanCalendarExporter(context, dispatcher), planAdaptation())

    @Test
    fun createShowsAPlanThatPassedTheGuardrailsThenDeleteReturnsToTheForm() = runTest {
        val fx = DemoDataFixture(this, tmp.root)
        fx.loadDemo()
        val vm = fx.viewModel()
        vm.uiState.test {
            val form = awaitWhere { !it.isLoading }
            assertNull(form.plan)
            assertEquals(LocalDate.parse("2026-11-08"), form.earliestRaceDate)

            vm.setDistance(RaceDistance.HALF)
            vm.setRaceDate(LocalDate.parse("2027-02-28"))
            vm.setGoalTime("1:50:00")
            vm.create()
            val shown = awaitWhere { it.plan != null }
            val plan = assertNotNull(shown.plan)
            assertTrue(validatePlan(plan, assertNotNull(fx.plans.stored.first()).context).valid, "every displayed plan passed validatePlan")
            assertEquals(RaceDistance.HALF, plan.goal.distance)
            assertEquals(6_600.0, plan.goal.goalTimeSec)
            assertEquals("2026-11-02", plan.startDate)
            assertEquals(17, plan.weeks.size, "2 Nov through the race week ending 28 Feb")
            assertEquals(PlanMethodology.DANIELS, plan.methodology, "PLAN-049: the Daniels builder made it")
            assertTrue(shown.violations.isEmpty())

            vm.delete()
            assertNull(awaitWhere { it.plan == null }.plan)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun anUnreadablePlanIsShownAsOneAndItsCopyCanBeSaved() = runTest {
        val fx = DemoDataFixture(this, tmp.root)
        fx.plansStore.edit { it[stringPreferencesKey("plan_json")] = "not a plan" }
        val vm = fx.viewModel()
        vm.uiState.test {
            val state = awaitWhere { !it.isLoading }
            assertNull(state.plan)
            assertEquals(UnreadablePlanReason.UNDECODABLE, state.unreadable)

            val copy = java.io.File(tmp.root, "copy.json")
            vm.saveUnreadableCopy(android.net.Uri.fromFile(copy))
            assertEquals(PlanEffect.UnreadableCopySaved(ok = true), vm.effects.first())
            assertEquals("not a plan", copy.readText())

            vm.setKind(PlanKind.BUILD)
            vm.create()
            assertNull(awaitWhere { it.plan != null }.unreadable)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun todayInsideThePlanIsTheCurrentWeek() = runTest {
        val fx = DemoDataFixture(this, tmp.root)
        fx.loadDemo()
        fx.plans.create(PlanRequest(RaceDistance.TEN_K, LocalDate.parse("2027-01-31")))
        fx.clock.instant = java.time.Instant.parse("2026-11-18T07:00:00Z") // Wednesday of week 3
        fx.viewModel().uiState.test {
            val state = awaitWhere { it.plan != null }
            assertEquals(2, state.currentWeekIndex)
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
            val done = awaitWhere { sessionStatus(it.progress, day.date, index) == SessionStatus.COMPLETED }
            assertEquals(PlanSessionStatus.COMPLETED, done.progress?.entries?.single { it.key == key }?.status)
            // It survives a sync: the override beats the matcher.
            fx.planProgress.refresh()
            vm.mark(key, PlanProgressAction.SKIPPED)
            awaitWhere { sessionStatus(it.progress, day.date, index) == SessionStatus.SKIPPED }
            vm.mark(key, PlanProgressAction.UNLINK)
            awaitWhere { sessionStatus(it.progress, day.date, index) != SessionStatus.SKIPPED }
            cancelAndIgnoreRemainingEvents()
        }
        assertTrue(fx.planProgress.progress.first()?.overrides.orEmpty().any { it.key == key && it.action == PlanProgressAction.UNLINK })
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
        val (flaky, _) = fx.flakyPrefs(failures = 2)
        val vm =
            PlanViewModel(fx.plans, fx.planProgress, flaky, fx.clock, PlanCalendarExporter(fx.context, fx.dispatcher), fx.planAdaptation())
        vm.uiState.test {
            awaitWhere { it.loadFailed }
            vm.retry()
            val state = awaitWhere { !it.loadFailed && !it.isLoading }
            assertNull(state.plan)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun badGoalTimeIsAnErrorAndSavesNothing() = runTest {
        val fx = DemoDataFixture(this, tmp.root)
        val vm = fx.viewModel()
        vm.uiState.test {
            awaitWhere { !it.isLoading }
            vm.setGoalTime("fast")
            vm.create()
            val state = awaitWhere { it.error != null }
            assertNull(state.plan)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun formIsPrefilledFromTheProfileRaceGoal() = runTest {
        val fx = DemoDataFixture(this, tmp.root)
        fx.prefs.updateProfile(fx.prefs.current().profile.copy(raceGoal = RaceGoal(42_195.0, "2027-04-18", 12_600.0)))
        fx.viewModel().uiState.test {
            val state = awaitWhere { it.form.distance == RaceDistance.MARATHON }
            assertEquals(LocalDate.parse("2027-04-18"), state.form.raceDate)
            assertEquals("3:30:00", state.form.goalTime)
            cancelAndIgnoreRemainingEvents()
        }
    }

    /** MVP-026: build mode needs no race date, shows the seed and creates a no-race fitness build. */
    @Test
    fun buildModeCreatesASeededFitnessBuild() = runTest {
        val fx = DemoDataFixture(this, tmp.root)
        fx.loadDemo()
        val goalBefore = fx.prefs.current().profile.raceGoal
        val vm = fx.viewModel()
        vm.uiState.test {
            val seeded = awaitWhere { !it.isLoading && it.seed != null }
            assertEquals(fx.plans.fitnessSeed(), seeded.seed)

            vm.setKind(PlanKind.BUILD)
            vm.setBuildWeeks(2)
            assertEquals(4, awaitWhere { it.form.kind == PlanKind.BUILD && it.form.buildWeeks == 4 }.form.buildWeeks)
            vm.setBuildWeeks(40)
            awaitWhere { it.form.buildWeeks == 16 }
            vm.setBuildWeeks(6)
            awaitWhere { it.form.buildWeeks == 6 }
            vm.setGoalTime("not a time") // ignored in build mode
            vm.create()
            val shown = awaitWhere { it.plan != null }
            val plan = assertNotNull(shown.plan)
            assertEquals(PlanKind.BUILD, plan.kind)
            assertEquals(6, plan.weeks.size)
            assertEquals("2026-11-02", plan.startDate)
            assertTrue(plan.weeks.flatMap { w -> w.days.flatMap { it.sessions } }.none { it.type == WorkoutType.RACE })
            assertTrue(validatePlan(plan, assertNotNull(fx.plans.stored.first()).context).valid)
            assertNull(shown.error)
            cancelAndIgnoreRemainingEvents()
        }
        assertEquals(goalBefore, fx.prefs.current().profile.raceGoal, "a build plan leaves the race goal alone")
    }

    /** PLAN-050: run days and the long-run day reach the Daniels builder and are kept on the plan's goal. */
    @Test
    fun runDaysAndLongRunDayShapeThePlan() = runTest {
        val fx = DemoDataFixture(this, tmp.root)
        fx.loadDemo()
        val vm = fx.viewModel()
        vm.uiState.test {
            val form = awaitWhere { !it.isLoading }.form
            assertEquals(5, form.runDays, "the builder's default")
            assertEquals(7, form.longRunDay, "Sunday by default")
            vm.setRunDays(9)
            awaitWhere { it.form.runDays == 7 }
            vm.setRunDays(1)
            awaitWhere { it.form.runDays == 3 }
            vm.setRunDays(4)
            vm.setLongRunDay(6)
            awaitWhere { it.form.runDays == 4 && it.form.longRunDay == 6 }
            vm.setRaceDate(LocalDate.parse("2027-02-28"))
            vm.create()
            val plan = assertNotNull(awaitWhere { it.plan != null }.plan)
            assertEquals(PlanPreferences(runDaysPerWeek = 4, longRunDay = 6), plan.goal.preferences)
            val longRuns = plan.weeks.flatMap { w -> w.days.flatMap { d -> d.sessions.filter { it.type == WorkoutType.LONG } } }
            assertTrue(longRuns.isNotEmpty())
            assertTrue(
                longRuns.all { LocalDate.parse(it.date!!).dayOfWeek == DayOfWeek.SATURDAY },
                "every long run is on Saturday: ${longRuns.map { it.date }}"
            )
            val runDays = plan.weeks.dropLast(1).map { w -> w.days.count { d -> d.sessions.any { it.type != WorkoutType.REST } } }
            assertTrue(runDays.all { it <= 4 }, "at most 4 run days a week before race week: $runDays")
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun noRecentRunsMeansNoSeed() = runTest {
        val fx = DemoDataFixture(this, tmp.root)
        val vm = fx.viewModel()
        vm.uiState.test {
            val state = awaitWhere { !it.isLoading }
            assertNull(state.seed)
            vm.setKind(PlanKind.BUILD)
            assertEquals(PlanKind.BUILD, awaitWhere { it.form.kind == PlanKind.BUILD }.form.kind)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun goalTimeParsing() {
        assertEquals(6_300.0, parseGoalTime("1:45:00"))
        assertEquals(2_730.0, parseGoalTime("45:30"))
        assertEquals(2_700.0, parseGoalTime("45"))
        assertNull(parseGoalTime("1:75:00"))
        assertNull(parseGoalTime("abc"))
        assertNull(parseGoalTime("0:00"))
        assertEquals("1:45:00", formatGoalTime(6_300.0))
        assertEquals(RaceDistance.HALF, raceDistanceFor(21_097.0))
        assertNull(raceDistanceFor(15_000.0))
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
            assertEquals(2, before.currentWeekIndex)
            fx.clock.instant = java.time.Instant.parse("2026-11-23T00:00:05Z")
            scheduler.advanceTimeBy(61_000)
            val after = awaitWhere { it.today == "2026-11-23" }
            assertEquals(3, after.currentWeekIndex)
            assertEquals(LocalDate.parse("2026-12-06"), after.earliestRaceDate)
            cancelAndIgnoreRemainingEvents()
        }
    }
}
