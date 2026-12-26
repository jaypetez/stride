package org.stride.feature.today

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import app.cash.turbine.ReceiveTurbine
import app.cash.turbine.test
import java.io.File
import java.time.Instant
import java.time.LocalDate
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.stride.core.data.plan.PlanAdaptation
import org.stride.core.data.plan.PlanRepository
import org.stride.core.data.plan.PlanRequest
import org.stride.core.data.plan.PlanResult
import org.stride.core.data.testing.DemoDataFixture
import org.stride.core.data.today.TodaySnapshot
import org.stride.core.model.UnitSystem
import org.stride.core.science.model.RaceDistance
import org.stride.core.shared.today.TodayAnswerKind
import org.stride.core.testing.FakeStrideClock

/**
 * Today is put together from parts that learn of midnight and of a new plan one at a time. Here one part is kept behind on
 * purpose: until all are about the same day and plan, Today waits and never offers the suggestion on a day of the plan.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class TodayPartsOrderTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val sunday = Instant.parse("2026-11-01T07:00:00Z")

    /** The first day of the plan made on [sunday], which itself is before the plan. */
    private val monday = Instant.parse("2026-11-02T00:00:05Z")

    private suspend fun TestScope.demoWithPlan() = DemoDataFixture(this, tmp.root).also {
        it.loadDemo()
        it.plans.make()
    }

    private suspend fun PlanRepository.make(race: RaceDistance = RaceDistance.TEN_K, date: String = "2027-01-31") {
        assertIs<PlanResult.Created>(create(PlanRequest(race, LocalDate.parse(date))))
    }

    /** The plan's view of today by a clock, or over a plan store, of its own. */
    private fun DemoDataFixture.adaptation(at: FakeStrideClock = clock, plans: PlanRepository = this.plans) =
        PlanAdaptation(plans, planProgress, holder, at, recomputer, dispatcher, checkIns)

    /**
     * Nothing is answered for [day] while a part is behind. Each change of the units goes through every part, so a wrong
     * answer from the ones that are there cannot stay unseen.
     */
    private suspend fun ReceiveTurbine<TodaySnapshot>.assertWaits(fx: DemoDataFixture, day: String) {
        for (units in listOf(UnitSystem.IMPERIAL, UnitSystem.METRIC, UnitSystem.IMPERIAL)) {
            fx.prefs.setUnitSystem(units)
            do {
                val now = awaitItem()
                if (now.data.today == day) {
                    assertEquals(TodayAnswerKind.WAITING, now.answer.kind)
                    assertFalse(now.settled)
                }
            } while (now.data.today != day || now.settings.unitSystem != units)
        }
    }

    private suspend fun ReceiveTurbine<TodaySnapshot>.awaitSettled(): TodaySnapshot {
        var now = awaitItem()
        while (!now.settled) now = awaitItem()
        return now
    }

    @Test
    fun theTrainingDataReachesTheNewDayBeforeThePlansView() = runTest {
        val fx = demoWithPlan()
        val behind = FakeStrideClock(sunday)
        val adaptation = fx.adaptation(behind)
        val before = assertNotNull(adaptation.todayView())
        assertEquals("2026-11-01", before.date)
        assertNull(before.today, "the plan has not started")
        fx.clock.instant = monday
        val today = fx.todayRepository(adaptation = adaptation)
        // What the widget, the morning notification and the coach read.
        val once = async { today.current() }
        today.observe().test {
            assertWaits(fx, "2026-11-02")
            assertFalse(once.isCompleted, "nothing reads half a day")

            behind.instant = monday
            val whole = awaitSettled()
            assertEquals("2026-11-02", whole.answer.date)
            assertTrue(whole.answer.kind in setOf(TodayAnswerKind.SESSION, TodayAnswerKind.REST), "${whole.answer.kind}")
            assertEquals(whole.answer.kind, once.await().answer.kind)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun thePlansViewReachesTheNewDayBeforeTheTrainingData() = runTest {
        val fx = demoWithPlan()
        val ahead = fx.adaptation(FakeStrideClock(monday))
        assertEquals("2026-11-02", ahead.todayView()?.date)
        fx.todayRepository(adaptation = ahead).observe().test {
            assertWaits(fx, "2026-11-01")
            fx.clock.instant = monday
            assertEquals("2026-11-02", awaitSettled().answer.date)
            cancelAndIgnoreRemainingEvents()
        }
    }

    /** The saved plan and the view of it can arrive in either order after a new plan. */
    @Test
    fun aViewOfAnotherPlanIsNotTodays() = runTest {
        val fx = DemoDataFixture(this, tmp.root)
        fx.loadDemo()
        fx.clock.instant = monday
        val store = PreferenceDataStoreFactory.create(scope = backgroundScope) { File(tmp.root, "other.preferences_pb") }
        val other = PlanRepository(store, fx.holder, fx.prefs, fx.clock, fx.recomputer, fx.dispatcher)
        other.make(RaceDistance.HALF, "2027-02-14")
        val adaptation = fx.adaptation(plans = other)
        assertNotNull(adaptation.todayView())
        val today = fx.todayRepository(adaptation = adaptation)
        assertNull(fx.plans.plan.first())
        today.observe().test {
            assertWaits(fx, "2026-11-02")
            cancelAndIgnoreRemainingEvents()
        }
        fx.plans.make()
        fx.prefs.setUnitSystem(UnitSystem.METRIC)
        today.observe().test {
            assertWaits(fx, "2026-11-02")
            cancelAndIgnoreRemainingEvents()
        }
    }
}
