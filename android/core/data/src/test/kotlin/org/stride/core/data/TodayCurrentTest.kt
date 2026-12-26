package org.stride.core.data

import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.stride.core.common.StrideClock
import org.stride.core.data.demo.DemoMode
import org.stride.core.data.metrics.ScienceMetricsRecomputer
import org.stride.core.data.plan.PlanAdaptation
import org.stride.core.data.plan.PlanRequest
import org.stride.core.data.plan.PlanResult
import org.stride.core.data.plan.SavedPlan
import org.stride.core.data.today.TodaySnapshot
import org.stride.core.science.model.RaceDistance
import org.stride.core.science.plan.PainSeverity
import org.stride.core.shared.today.TodayAnswerKind

/** Today read once, for the widget, the report and the coach, never waits for good, and with a pain answer it offers no run. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class TodayCurrentTest : PainAppCase() {
    private suspend fun PainApp.assertPainHolds(case: String) {
        adaptation.checkInPain(pain(PainSeverity.SEVERE))
        val rest = today()
        assertTrue(rest.settled, case)
        assertNull(rest.answer.session, case)
        assertTrue(rest.answer.kind in setOf(TodayAnswerKind.REST, TodayAnswerKind.NONE), "$case: ${rest.answer.kind}")
        adaptation.checkInPain(pain(PainSeverity.MILD, note = "severe pain"))
        assertEquals(TodayAnswerKind.HALTED, today().answer.kind, case)
    }

    @Test
    fun withoutAPlanAPainAnswerHolds() = test { app ->
        assertEquals(SavedPlan.None, app.env.plans.saved.first())
        app.assertPainHolds("no plan")
    }

    @Test
    fun withAPlanThatCannotBeReadAPainAnswerHolds() = test { app ->
        app.plan()
        app.env.planStore.edit { it[stringPreferencesKey("plan_json")] = "not a plan" }
        assertIs<SavedPlan.Unreadable>(app.env.plans.saved.first())
        app.assertPainHolds("unreadable plan")
    }

    /** There is a plan, but today's session cannot be worked out from it. */
    @Test
    fun aViewOfThePlanThatFailsIsNotWaitedFor() = test { app ->
        app.plan()
        app.at(DAY.plusDays(1))
        val env = app.env
        val broken = object : StrideClock by env.clock {
            override fun now(): Instant = error("no view today")

            override fun today(): LocalDate = error("no view today")
        }
        val dispatcher = UnconfinedTestDispatcher(testScheduler)
        val recomputer = ScienceMetricsRecomputer(env.holder, env.prefs, broken, dispatcher)
        val adaptation = PlanAdaptation(env.plans, env.progress, env.holder, env.clock, recomputer, dispatcher, app.store)
        val today = env.today(adaptation)
        assertFailsWith<IllegalStateException>("nothing is guessed") { today.current() }

        app.adaptation.checkInPain(pain(PainSeverity.SEVERE))
        val held = today.current().answer
        assertEquals(TodayAnswerKind.REST, held.kind)
        assertEquals("No run today", held.change?.word)
    }

    /**
     * #1187: Today is open while the phone lands past midnight, and then flies back. On real timers, so the 15 minute check
     * of the date never comes: only the clock's own signal can bring the new day.
     */
    @Test
    fun aNewTimeZoneWhileTodayIsOpenBringsTheNewDaysSessionAtOnce() = runTest(UnconfinedTestDispatcher()) {
        val env = TestEnv(this, Dispatchers.Default, tmp.root)
        DemoMode(env.context, env.holder, env.prefs, env.clock, env.recomputer, Dispatchers.Default).load(env.db)
        assertIs<PlanResult.Created>(env.plans.create(PlanRequest(RaceDistance.HALF, DAY.plusWeeks(12))))
        env.clock.instant = Instant.parse("${DAY.plusDays(3)}T12:00:00Z")
        val seen = MutableStateFlow<TodaySnapshot?>(null)
        val open = launch(Dispatchers.Default) { env.today().observe().collect { seen.value = it } }
        suspend fun assertShows(day: LocalDate) = withContext(Dispatchers.Default) {
            val now = withTimeout(30.seconds) { seen.filterNotNull().first { it.settled && it.data.today == day.toString() } }
            assertEquals(day.toString(), assertNotNull(now.shownView).date)
            assertTrue(now.answer.kind != TodayAnswerKind.WAITING)
        }
        assertShows(DAY.plusDays(3))
        env.clock.moveTo(ZoneId.of("Pacific/Auckland"))
        assertShows(DAY.plusDays(4))
        env.clock.moveTo(ZoneId.of("America/Los_Angeles"))
        assertShows(DAY.plusDays(3))
        open.cancelAndJoin()
    }
}
