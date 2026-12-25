package org.stride.feature.widget

import java.time.Duration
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
import org.stride.core.data.testing.DemoDataFixture
import org.stride.core.data.testing.InMemoryDataStore
import org.stride.core.data.testing.flakyPreferences
import org.stride.core.datastore.UserPreferences
import org.stride.core.model.CheckInSymptom
import org.stride.core.model.RaceGoal
import org.stride.core.science.model.RaceDistance
import org.stride.core.science.model.WorkoutType
import org.stride.core.science.plan.isPlannedQuality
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
        val adaptation = PlanAdaptation(data.plans, data.planProgress, data.holder, data.clock, data.recomputer, data.dispatcher)

        fun source(prefs: UserPreferences = data.prefs) = RoomWidgetSource(
            data.insights,
            adaptation,
            data.plans,
            data.planProgress,
            data.holder,
            prefs,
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
    fun unreadableSettingsNeverDrawTheSetUpText() = test { env ->
        env.loadAsOwn()
        val (unread, _) = flakyPreferences(InMemoryDataStore(), failures = Int.MAX_VALUE)
        val updater = WidgetUpdater(env.source(unread), env.triggers, env.host, env.data.clock)
        updater.refresh()
        assertNull(updater.current())
        assertEquals(0, env.host.redraws, "the widget keeps what it shows")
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
    fun aCardiacStopShowsNoWorkoutAfterASync() = test { env ->
        env.loadAsOwn()
        env.savePlan()
        assertEquals(true, env.adaptation.checkIn(CheckInSymptom.CARDIAC)?.halted)
        env.assertHalted(env.source().snapshot(), "after the check-in")
        env.adaptation.afterSync()
        env.assertHalted(env.source().snapshot(), "after a sync")
    }

    private fun Env.assertHalted(snapshot: WidgetSnapshot?, whenever: String) {
        assertEquals(TodayWidgetKind.HALTED, snapshot?.kind, whenever)
        assertTrue(snapshot?.today?.sessions.orEmpty().isEmpty(), "a halted plan must show no workout $whenever")
        assertNull(snapshot?.readiness, whenever)
        assertEquals(true, snapshot?.race?.halted, whenever)
        assertEquals(WidgetLinks.TODAY, WidgetLinks.today(snapshot), whenever)
    }

    @Test
    fun anIllnessShowsNoWorkoutItRulesOutAfterASync() = test { env ->
        env.loadAsOwn()
        env.savePlan()
        env.goToASessionDay()
        assertEquals(TodayWidgetKind.SESSION, env.source().snapshot()?.kind)

        env.adaptation.checkIn(CheckInSymptom.SYSTEMIC)
        env.assertResting(env.source().snapshot(), "after the check-in")
        env.adaptation.afterSync()
        env.assertResting(env.source().snapshot(), "after a sync")

        env.adaptation.checkIn(CheckInSymptom.NONE)
        env.assertResting(env.source().snapshot(), "feeling fine does not end the recovery days")
        assertTrue(env.adaptation.takeBackCheckIn())
        assertEquals(TodayWidgetKind.SESSION, env.source().snapshot()?.kind, "the answer was a mistake")
    }

    /** The same hard day as a fever's last rest day, its first and last easy day, and the day after it. */
    @Test
    fun aFeversEasyDaysOfferAnEasyRunAndNeverAHardOne() = test { env ->
        env.loadAsOwn()
        env.savePlan()
        val plan = assertNotNull(env.data.plans.current()).plan
        val hard = plan.weeks.flatMap { it.days }.first { d -> d.sessions.any(::isPlannedQuality) }
        val titles = hard.sessions.filter(::isPlannedQuality).map { it.title }
        val noon = Instant.parse("${hard.date}T12:00:00Z")
        for (since in 1L..4L) {
            env.data.clock.instant = noon.minus(Duration.ofDays(since))
            env.adaptation.checkIn(CheckInSymptom.SYSTEMIC)
            env.data.clock.instant = noon
            val snapshot = env.source().snapshot()
            val shown = snapshot?.today?.sessions.orEmpty().map { it.title }
            when (since) {
                1L -> env.assertResting(snapshot, "on the last rest day")
                4L -> assertTrue(shown.any { it in titles }, "the day after: $shown")
                else -> assertTrue(shown.any { it.startsWith("Easy") } && shown.none { it in titles }, "$since days on: $shown")
            }
            env.adaptation.deleteCheckIn()
        }
    }

    /** Moves the clock to the plan's first day with a session: on a rest day nothing would have to change. */
    private suspend fun Env.goToASessionDay() {
        val day = assertNotNull(data.plans.current()).plan.weeks.flatMap { it.days }
            .first { d -> d.sessions.any { it.type != WorkoutType.REST } && assertNotNull(d.date) > today }
        data.clock.instant = Instant.parse("${day.date}T09:00:00Z")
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
        assertEquals(TodayWidgetKind.HALTED, env.source().snapshot()?.kind)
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
    fun noCheckInPutsASymptomOnTheHomeScreen() = test { env ->
        env.loadAsOwn()
        env.savePlan()
        env.goToASessionDay()
        for (symptom in listOf(CheckInSymptom.CARDIAC, CheckInSymptom.SYSTEMIC, CheckInSymptom.ABOVE_NECK)) {
            env.adaptation.checkIn(symptom)
            val snapshot = assertNotNull(env.source().snapshot())
            // Everything the widgets draw or speak; the note is never read (WidgetContentTest).
            val texts = snapshot.copy(today = snapshot.today?.copy(note = null)).toString()
            assertFalse(SYMPTOM_WORDS.containsMatchIn(texts), "$symptom: $texts")
        }
    }

    private companion object {
        val SYMPTOM_WORDS = Regex(
            "\\b(chest|pain|dizz\\w*|faint\\w*|palpitation\\w*|heart|fever|cold|ill|illness|sick|symptom\\w*|clinician|doctor)\\b",
            RegexOption.IGNORE_CASE
        )
    }
}
