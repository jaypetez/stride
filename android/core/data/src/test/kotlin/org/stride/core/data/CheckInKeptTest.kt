package org.stride.core.data

import java.time.Instant
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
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
import org.stride.core.data.plan.InMemoryCheckInStore
import org.stride.core.data.plan.PlanRequest
import org.stride.core.data.plan.PlanResult
import org.stride.core.data.sync.RoomMorningReportSource
import org.stride.core.model.CheckInSymptom
import org.stride.core.science.coach.IllnessKind
import org.stride.core.science.model.RaceDistance
import org.stride.core.science.model.WorkoutType
import org.stride.core.shared.morning.GENERIC_TITLE
import org.stride.core.shared.morning.MorningReport

/** A check-in holds over a sync, and the morning report names no workout it rules out and no reason. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class CheckInKeptTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val TestEnv.today: String get() = clock.today().toString()

    private suspend fun TestEnv.report(): MorningReport =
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

    /** No reason may reach a notification, which shows on the lock screen. */
    private fun MorningReport.namesNoSymptom() = assertFalse(SYMPTOM_WORDS.containsMatchIn("$title $body"), "$title $body")

    @Test
    fun anIllnessHoldsOverASync() = test { env ->
        env.planOnASessionDay()
        assertTrue(env.report().planSession)
        assertNotNull(env.adaptation.checkIn(CheckInSymptom.SYSTEMIC))
        env.adaptation.afterSync()
        assertEquals(IllnessKind.SYSTEMIC, env.adaptation.illnessToday())
        assertEquals(IllnessKind.SYSTEMIC, env.adaptation.state.first()?.today?.illness)
        val report = env.report()
        assertFalse(report.planSession, "no button to a session the illness rules out")
        assertFalse(report.halted)
        assertEquals(GENERIC_TITLE, report.title, "no readiness score to run on")
        assertTrue("rest day" in report.body, report.body)
        report.namesNoSymptom()

        env.adaptation.checkIn(CheckInSymptom.NONE)
        assertTrue(env.report().planSession, "feeling fine again")
    }

    @Test
    fun aCardiacStopHoldsOverASync() = test { env ->
        env.planOnASessionDay()
        assertEquals(true, env.adaptation.checkIn(CheckInSymptom.CARDIAC)?.halted)
        env.adaptation.afterSync()
        val report = env.report()
        assertTrue(report.halted)
        assertFalse(report.planSession)
        assertEquals(GENERIC_TITLE, report.title)
        assertTrue(report.body.endsWith("Coaching is paused today. Open Stride to see why."), report.body)
        report.namesNoSymptom()
    }

    @Test
    fun withoutAPlanTheSuggestionGoesToo() = test { env ->
        assertTrue("Today:" in env.report().body)
        assertNull(env.adaptation.checkIn(CheckInSymptom.ABOVE_NECK), "no plan, nothing to show")
        assertFalse("Today:" in env.report().body)
        env.adaptation.checkIn(CheckInSymptom.CARDIAC)
        assertTrue(env.report().halted)
    }

    @Test
    fun demoModeKeepsItsOwnAnswer() = test {
        val store = InMemoryCheckInStore()
        store.write(DayCheckIn("2026-11-01", CheckInSymptom.CARDIAC), demo = true)
        assertNull(store.read(demo = false))
        assertEquals(CheckInSymptom.CARDIAC, store.read(demo = true)?.symptom)
        store.clear()
        assertNull(store.read(demo = true))
    }

    private companion object {
        val SYMPTOM_WORDS = Regex(
            "\\b(chest|pain|dizz\\w*|faint\\w*|palpitation\\w*|heart|fever|cold|ill|illness|sick|symptom\\w*|clinician|doctor)\\b",
            RegexOption.IGNORE_CASE
        )
    }
}
