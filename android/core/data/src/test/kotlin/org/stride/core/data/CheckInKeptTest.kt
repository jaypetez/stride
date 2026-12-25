package org.stride.core.data

import java.time.Instant
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.stride.core.data.demo.DemoMode
import org.stride.core.data.plan.DayCheckIn
import org.stride.core.data.plan.PlanAdaptation
import org.stride.core.data.plan.PlanRequest
import org.stride.core.data.plan.PlanResult
import org.stride.core.data.plan.PrefsCheckInStore
import org.stride.core.data.sync.RoomMorningReportSource
import org.stride.core.model.CheckInSymptom
import org.stride.core.science.coach.IllnessKind
import org.stride.core.science.model.RaceDistance
import org.stride.core.science.model.WorkoutType
import org.stride.core.shared.morning.GENERIC_TITLE
import org.stride.core.shared.morning.MorningReport

/** A check-in holds for its day, over a sync and a new process, and the morning report names no workout it rules out. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class CheckInKeptTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val TestEnv.today: String get() = clock.today().toString()

    /** As a new process has it: only what is on disk survives. */
    private fun TestEnv.newProcess(scope: TestScope) =
        PlanAdaptation(plans, progress, holder, clock, recomputer, UnconfinedTestDispatcher(scope.testScheduler), PrefsCheckInStore(prefs))

    private suspend fun TestEnv.report(adaptation: PlanAdaptation): MorningReport =
        RoomMorningReportSource(insights(), adaptation, holder, prefs, clock).report()

    private fun test(block: suspend TestScope.(TestEnv) -> Unit) = runTest(UnconfinedTestDispatcher()) {
        val dispatcher = UnconfinedTestDispatcher(testScheduler)
        val env = TestEnv(this, dispatcher, tmp.root)
        DemoMode(env.context, env.holder, env.prefs, env.clock, env.recomputer, dispatcher).load(env.db)
        block(env)
    }

    /** A plan, on its first day with a session. */
    private suspend fun TestEnv.planOnASessionDay() {
        val plan = assertIs<PlanResult.Created>(plans.create(PlanRequest(RaceDistance.HALF, clock.today().plusWeeks(10)))).plan
        val day = plan.weeks.flatMap { it.days }.first { d ->
            d.sessions.any { it.type != WorkoutType.REST } &&
                assertNotNull(d.date) > today
        }
        clock.instant = Instant.parse("${day.date}T09:00:00Z")
    }

    @Test
    fun anIllnessHoldsOverASyncAndANewProcess() = test { env ->
        env.planOnASessionDay()
        val adaptation = env.newProcess(this)
        assertTrue(env.report(adaptation).planSession)

        assertNotNull(adaptation.checkIn(CheckInSymptom.SYSTEMIC))
        adaptation.afterSync()
        listOf(adaptation, env.newProcess(this)).forEach { a ->
            assertEquals(IllnessKind.SYSTEMIC, a.illnessToday())
            assertEquals(IllnessKind.SYSTEMIC, a.todayView()?.illness)
            val report = env.report(a)
            assertFalse(report.planSession, "no button to a session the illness rules out")
            assertFalse(report.halted)
            assertEquals(GENERIC_TITLE, report.title, "no readiness score to run on")
            assertTrue("rest day" in report.body, report.body)
        }

        adaptation.checkIn(CheckInSymptom.NONE)
        assertTrue(env.report(env.newProcess(this)).planSession, "feeling fine again")
    }

    @Test
    fun aCardiacStopHoldsOverASyncAndANewProcessUntilMidnight() = test { env ->
        env.planOnASessionDay()
        val adaptation = env.newProcess(this)
        assertEquals(true, adaptation.checkIn(CheckInSymptom.CARDIAC)?.halted)
        adaptation.afterSync()
        listOf(adaptation, env.newProcess(this)).forEach { a ->
            val report = env.report(a)
            assertTrue(report.halted)
            assertFalse(report.planSession)
            assertEquals(GENERIC_TITLE, report.title)
        }
        env.clock.instant = env.clock.instant.plusSeconds(24 * 3600)
        assertEquals(IllnessKind.NONE, env.newProcess(this).illnessToday())
    }

    @Test
    fun withoutAPlanTheSuggestionGoesToo() = test { env ->
        val adaptation = env.newProcess(this)
        assertTrue("Today:" in env.report(adaptation).body)
        assertNull(adaptation.checkIn(CheckInSymptom.ABOVE_NECK), "no plan, nothing to show")
        assertFalse("Today:" in env.report(env.newProcess(this)).body)
        adaptation.checkIn(CheckInSymptom.CARDIAC)
        assertTrue(env.report(env.newProcess(this)).halted)
    }

    @Test
    fun demoModeKeepsItsOwnAnswerAndDeletingEverythingForgetsIt() = test { env ->
        val store = PrefsCheckInStore(env.prefs)
        store.write(DayCheckIn(env.today, CheckInSymptom.CARDIAC), demo = true)
        assertNull(store.read(demo = false))
        assertEquals(CheckInSymptom.CARDIAC, store.read(demo = true)?.symptom)
        env.prefs.wipe()
        assertNull(store.read(demo = true))
    }
}
