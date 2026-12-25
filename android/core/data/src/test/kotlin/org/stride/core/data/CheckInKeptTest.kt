package org.stride.core.data

import java.time.Duration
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
import org.stride.core.data.plan.InMemoryCheckInStore
import org.stride.core.data.plan.KeptCheckIn
import org.stride.core.data.plan.PlanAdaptation
import org.stride.core.data.plan.PlanRequest
import org.stride.core.data.plan.PlanResult
import org.stride.core.data.sync.RoomMorningReportSource
import org.stride.core.model.CheckInSymptom
import org.stride.core.science.coach.IllnessKind
import org.stride.core.science.model.RaceDistance
import org.stride.core.science.model.WorkoutType
import org.stride.core.science.plan.ILLNESS_ABOVE_NECK_MAX_MIN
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

        env.clock.instant = env.clock.instant.plus(Duration.ofDays(1))
        env.adaptation.adaptIfNewDay()
        val next = env.report()
        assertFalse(next.planSession, "nor the day after")
        next.namesNoSymptom()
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

        env.clock.instant = env.clock.instant.plus(Duration.ofDays(9))
        env.adaptation.adaptIfNewDay()
        val later = env.report()
        assertTrue(later.halted, "until a clinician has cleared the runner")
        later.namesNoSymptom()
    }

    @Test
    fun withoutAPlanAHeadColdLeavesOnlyAnEasyRun() = test { env ->
        assertTrue("Today:" in env.report().body)
        val before = assertNotNull(env.insights().today().nextWorkout)
        assertNull(env.adaptation.checkIn(CheckInSymptom.ABOVE_NECK), "no plan, nothing to show")

        val report = env.report()
        val minutes = assertNotNull(EASY_TODAY.find(report.body), report.body).groupValues[1].toInt()
        assertTrue(minutes <= ILLNESS_ABOVE_NECK_MAX_MIN, report.body)
        assertTrue(minutes * 60 <= assertNotNull(before.targetDurationSec) + 30, "no longer than suggested: ${report.body}")
        assertFalse(report.halted)
        report.namesNoSymptom()
    }

    @Test
    fun withoutAPlanAFeversRestDaysNameNoWorkout() = test { env ->
        env.adaptation.checkIn(CheckInSymptom.SYSTEMIC)
        repeat(2) { day ->
            val report = env.report()
            assertFalse("Today:" in report.body, "day $day: ${report.body}")
            assertFalse(report.planSession)
            report.namesNoSymptom()
            env.clock.instant = env.clock.instant.plus(Duration.ofDays(1))
        }
    }

    @Test
    fun withoutAPlanAStopOrAnUnreadableAnswerNamesNoWorkout() = test { env ->
        env.adaptation.checkIn(CheckInSymptom.CARDIAC)
        val store = InMemoryCheckInStore().apply { write(KeptCheckIn.Unreadable, demo = false) }
        val dispatcher = UnconfinedTestDispatcher(testScheduler)
        val unreadable = PlanAdaptation(env.plans, env.progress, env.holder, env.clock, env.recomputer, dispatcher, store)
        for (adaptation in listOf(env.adaptation, unreadable)) {
            val report = RoomMorningReportSource(env.insights(), adaptation, env.holder, env.prefs, env.clock).report()
            assertTrue(report.halted, report.body)
            assertFalse(report.planSession)
            assertFalse("Today:" in report.body, report.body)
            assertTrue(report.body.endsWith("Coaching is paused today. Open Stride to see why."), report.body)
            report.namesNoSymptom()
        }
    }

    private companion object {
        /** The easy run in the report's text, with its minutes. */
        val EASY_TODAY = Regex("""Today: (?:Easy|Recovery) run \((\d+) min\)""")
        val SYMPTOM_WORDS = Regex(
            "\\b(chest|pain|dizz\\w*|faint\\w*|palpitation\\w*|heart|fever|cold|ill|illness|sick|symptom\\w*|clinician|doctor)\\b",
            RegexOption.IGNORE_CASE
        )
    }
}
