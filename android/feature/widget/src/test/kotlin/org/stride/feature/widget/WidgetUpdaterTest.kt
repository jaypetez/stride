package org.stride.feature.widget

import java.time.Instant
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.stride.core.data.plan.PlanAdaptation
import org.stride.core.data.plan.PlanRequest
import org.stride.core.data.plan.PlanResult
import org.stride.core.data.plan.PrefsCheckInStore
import org.stride.core.data.testing.DemoDataFixture
import org.stride.core.model.CheckInSymptom
import org.stride.core.model.RaceGoal
import org.stride.core.science.coach.IllnessKind
import org.stride.core.science.model.RaceDistance
import org.stride.core.science.model.WorkoutType
import org.stride.core.shared.widget.TodayWidgetKind
import org.stride.core.testing.ScreenshotDefaults

/** The widgets' data over the real repositories, and when they are drawn again. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [ScreenshotDefaults.SDK])
class WidgetUpdaterTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private class FakeHost(var placed: Boolean = true) : WidgetHost {
        var redraws = 0
        val wakes = mutableListOf<Instant?>()

        override fun isPlaced() = placed

        override suspend fun redraw() {
            redraws++
        }

        override fun wakeAt(at: Instant?) {
            wakes += at
        }
    }

    private inner class Env(scope: TestScope, val host: FakeHost = FakeHost()) {
        val data = DemoDataFixture(scope, tmp.root)
        val adaptation = newAdaptation()

        /** As a new process has it: only what is on disk survives. */
        fun newAdaptation() = PlanAdaptation(
            data.plans,
            data.planProgress,
            data.holder,
            data.clock,
            data.recomputer,
            data.dispatcher,
            PrefsCheckInStore(data.prefs)
        )

        fun source(adaptation: PlanAdaptation = this.adaptation) = RoomWidgetSource(
            data.insights,
            adaptation,
            data.plans,
            data.planProgress,
            data.holder,
            data.prefs,
            data.clock,
            data.dispatcher
        )

        val triggers =
            WidgetTriggers(data.insights, adaptation, data.plans, data.planProgress, data.prefs)
        val updater = WidgetUpdater(source(), triggers, host, data.clock)

        val today: String get() = data.clock.today().toString()

        /** The demo season as if it were the athlete's own. */
        suspend fun loadAsOwn() {
            data.loadDemo()
            data.prefs.setDemoMode(false)
            data.prefs.completeOnboarding(data.prefs.current().profile, parqFlagged = false)
        }

        suspend fun savePlan(weeks: Int = 10) {
            assertIs<PlanResult.Created>(data.plans.create(PlanRequest(RaceDistance.HALF, data.clock.today().plusWeeks(weeks.toLong()))))
            assertNotNull(data.plans.current())
        }
    }

    private fun test(host: FakeHost = FakeHost(), block: suspend TestScope.(Env) -> Unit) =
        runTest(UnconfinedTestDispatcher()) { block(Env(this, host)) }

    /** Runs the virtual clock on until [check] holds; suspends, so Room's threads and the updater get their turn. */
    private suspend fun TestScope.eventually(message: String, check: () -> Boolean) {
        repeat(500) {
            if (check()) return
            advanceTimeBy(1_000)
            withContext(Dispatchers.Default) { delay(10) }
        }
        assertTrue(check(), message)
    }

    @Test
    fun beforeSetupThereIsNothingToRead() = test { env ->
        val snapshot = assertNotNull(env.source().snapshot())
        assertFalse(snapshot.setUp)
        assertNull(snapshot.today)
        assertNull(snapshot.race)
    }

    @Test
    fun withRunsAndNoPlanItSuggestsAndCountsToTheProfilesRace() = test { env ->
        env.loadAsOwn()
        val day = env.data.clock.today().plusDays(30).toString()
        env.data.prefs.updateProfile(env.data.prefs.current().profile.copy(raceGoal = RaceGoal(10_000.0, day)))
        val snapshot = assertNotNull(env.source().snapshot())
        assertTrue(snapshot.kind == TodayWidgetKind.SUGGESTED || snapshot.kind == TodayWidgetKind.REST, "${snapshot.kind}")
        assertEquals(30, snapshot.race?.daysToGo)
        assertEquals("10k", snapshot.race?.distance)
    }

    @Test
    fun aCardiacStopShowsNoWorkoutAfterASyncOrANewProcess() = test { env ->
        env.loadAsOwn()
        env.savePlan()
        assertEquals(true, env.adaptation.checkIn(CheckInSymptom.CARDIAC)?.halted)
        env.assertHalted(env.source().snapshot(), "after the check-in")
        env.adaptation.afterSync()
        env.assertHalted(env.source().snapshot(), "after a sync")

        val restarted = env.source(env.newAdaptation())
        env.assertHalted(restarted.snapshot(), "after a restart")
        env.data.clock.instant = env.data.clock.instant.plusSeconds(24 * 3600)
        assertTrue(restarted.snapshot()?.kind != TodayWidgetKind.HALTED, "a new day starts afresh")
    }

    private fun Env.assertHalted(snapshot: WidgetSnapshot?, whenever: String) {
        assertEquals(TodayWidgetKind.HALTED, snapshot?.kind, whenever)
        assertTrue(snapshot?.today?.sessions.orEmpty().isEmpty(), "a halted plan must show no workout $whenever")
        assertNull(snapshot?.readiness, whenever)
        assertEquals(true, snapshot?.race?.halted, whenever)
        assertEquals(WidgetLinks.TODAY, WidgetLinks.today(snapshot), whenever)
    }

    @Test
    fun anIllnessShowsNoWorkoutItRulesOutAfterASyncOrANewProcess() = test { env ->
        env.loadAsOwn()
        env.savePlan()
        // A day with a planned session, or resting would prove nothing.
        val planned = assertNotNull(env.data.plans.current()).plan.weeks.flatMap { it.days }
            .first { d -> d.sessions.any { it.type != WorkoutType.REST } && assertNotNull(d.date) > env.today }
        env.data.clock.instant = Instant.parse("${planned.date}T09:00:00Z")
        assertEquals(TodayWidgetKind.SESSION, env.source().snapshot()?.kind)

        env.adaptation.checkIn(CheckInSymptom.SYSTEMIC)
        env.assertResting(env.source().snapshot(), "after the check-in")
        env.adaptation.afterSync()
        env.assertResting(env.source().snapshot(), "after a sync")
        env.assertResting(env.source(env.newAdaptation()).snapshot(), "after a restart")

        env.adaptation.checkIn(CheckInSymptom.NONE)
        assertEquals(TodayWidgetKind.SESSION, env.source(env.newAdaptation()).snapshot()?.kind, "feeling fine again")
    }

    private fun Env.assertResting(snapshot: WidgetSnapshot?, whenever: String) {
        assertEquals(TodayWidgetKind.REST, snapshot?.kind, whenever)
        assertTrue(snapshot?.today?.sessions.orEmpty().isEmpty(), whenever)
        assertNull(snapshot?.readiness, whenever)
    }

    @Test
    fun withoutAPlanAnIllnessDropsTheSuggestionToo() = test { env ->
        env.loadAsOwn()
        env.adaptation.checkIn(CheckInSymptom.SYSTEMIC)
        assertEquals(TodayWidgetKind.EMPTY, env.source().snapshot()?.kind)
        env.adaptation.checkIn(CheckInSymptom.CARDIAC)
        assertEquals(TodayWidgetKind.HALTED, env.source(env.newAdaptation()).snapshot()?.kind)
    }

    @Test
    fun aCheckInRedrawsAPlacedWidget() = test { env ->
        env.loadAsOwn()
        env.savePlan()
        env.updater.start(backgroundScope)
        eventually("the first draw") { env.host.redraws > 0 }
        val before = env.host.redraws
        env.adaptation.checkIn(CheckInSymptom.CARDIAC)
        eventually("the stop is drawn") { env.updater.snapshots.value?.kind == TodayWidgetKind.HALTED && env.host.redraws > before }
    }

    @Test
    fun drawsAgainWhenThePlanChangesAndNotOtherwise() = test { env ->
        env.loadAsOwn()
        env.updater.start(backgroundScope)
        eventually("the first draw") { env.host.redraws > 0 }
        val before = env.host.redraws
        env.updater.refresh()
        assertEquals(before, env.host.redraws, "nothing changed")
        assertNull(env.updater.snapshots.value?.race)

        env.savePlan()
        eventually("the plan's race is drawn") { env.updater.snapshots.value?.race != null }
        eventually("and the widgets with it") { env.host.redraws > before }
    }

    @Test
    fun withNoWidgetPlacedNothingIsRead() = test(FakeHost(placed = false)) { env ->
        env.loadAsOwn()
        env.updater.start(backgroundScope)
        env.adaptation.checkIn(CheckInSymptom.CARDIAC)
        advanceTimeBy(5_000)
        env.updater.onDayChanged()
        assertEquals(0, env.host.redraws)
        assertNull(env.updater.snapshots.value)
    }

    @Test
    fun midnightReadsTheNewDayAndWaitsForTheNext() = test { env ->
        env.loadAsOwn()
        assertEquals(env.today, env.updater.current()?.date)
        env.data.clock.instant = Instant.parse("2026-11-02T00:00:05Z")
        env.updater.onDayChanged()
        assertEquals("2026-11-02", env.updater.snapshots.first()?.date)
        assertEquals(1, env.host.redraws)
        assertEquals(Instant.parse("2026-11-03T00:00:05Z"), env.host.wakes.last())
    }

    @Test
    fun aStaleSnapshotIsNeverDrawnAsToday() = test { env ->
        env.loadAsOwn()
        env.updater.current()
        env.data.clock.instant = Instant.parse("2026-11-02T06:00:00Z")
        assertEquals("2026-11-02", env.updater.current()?.date)
    }

    @Test
    fun removingTheLastWidgetCancelsTheAlarm() = test { env ->
        env.updater.onPlacementChanged()
        assertNotNull(env.host.wakes.last())
        env.host.placed = false
        env.updater.onPlacementChanged()
        assertNull(env.host.wakes.last())
    }

    @Test
    fun deletingEverythingForgetsTheCheckIn() = test { env ->
        env.loadAsOwn()
        env.adaptation.checkIn(CheckInSymptom.CARDIAC)
        env.data.prefs.wipe()
        assertEquals(IllnessKind.NONE, env.newAdaptation().illnessToday())
    }
}
