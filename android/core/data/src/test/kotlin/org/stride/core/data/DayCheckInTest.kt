package org.stride.core.data

import java.io.File
import java.time.Instant
import kotlin.test.assertEquals
import kotlin.test.assertFalse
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
import org.stride.core.data.plan.PlanAdaptation
import org.stride.core.data.plan.PlanEditing
import org.stride.core.data.plan.PlanRequest
import org.stride.core.data.readiness.ReadinessRepository
import org.stride.core.data.repository.ActivityRepository
import org.stride.core.data.repository.WellnessRepository
import org.stride.core.data.sync.RoomMorningReportSource
import org.stride.core.data.today.TodayRepository
import org.stride.core.data.today.TodaySnapshot
import org.stride.core.model.CheckInSymptom
import org.stride.core.science.coach.IllnessKind
import org.stride.core.science.model.WorkoutType
import org.stride.core.science.plan.PainArea
import org.stride.core.science.plan.PainReport
import org.stride.core.science.plan.PainSeverity
import org.stride.core.shared.readiness.SessionChangeKind
import org.stride.core.shared.today.TodayAnswerKind

/** A session a check-in ruled out stays away through a sync, on every screen, and when the plan is deleted. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class DayCheckInTest {
    @get:Rule
    val tmp = TemporaryFolder()

    /** The repositories over the app's one plan store and check-in store: a new one has no view of the plan yet. */
    private inner class Screens(val env: TestEnv) {
        private val dispatcher = UnconfinedTestDispatcher(env.scheduler)
        val adaptation = PlanAdaptation(
            env.plans,
            env.progress,
            env.holder,
            env.clock,
            env.recomputer,
            dispatcher,
            env.checkIns
        )
        private val insights = env.insights()
        val today = TodayRepository(
            insights,
            ActivityRepository(env.holder),
            WellnessRepository(env.holder),
            env.prefs,
            adaptation,
            env.plans,
            env.progress,
            ReadinessRepository(env.holder, env.clock, insights, adaptation, dispatcher),
            PlanEditing(env.plans, adaptation, env.progress, env.prefs, env.clock, dispatcher),
            dispatcher
        )
        val report = RoomMorningReportSource(insights, adaptation, env.holder, env.prefs, env.clock)

        suspend fun settled(): TodaySnapshot = today.observe().first { it.answer.kind != TodayAnswerKind.WAITING }
    }

    private suspend fun TestScope.env(name: String): TestEnv {
        val env = TestEnv(this, UnconfinedTestDispatcher(testScheduler), File(tmp.root, name).apply { mkdirs() })
        env.plans.create(PlanRequest.build(10))
        // A day the plan has a session on, so there is one to rule out.
        val day = assertNotNull(env.plans.current()).plan.weeks.flatMap { it.days }
            .first { d -> d.sessions.any { it.type != WorkoutType.REST } && assertNotNull(d.date) > env.clock.today().toString() }
        env.clock.instant = Instant.parse("${day.date}T09:00:00Z")
        return env
    }

    @Test
    fun aStopHoldsThroughASyncAndADeletedPlan() = runTest(UnconfinedTestDispatcher()) {
        val env = env("stop")
        val first = Screens(env)
        assertTrue(first.today.checkIn(CheckInSymptom.CARDIAC).halted)
        first.adaptation.afterSync()
        assertEquals(TodayAnswerKind.HALTED, first.settled().answer.kind)

        val again = Screens(env)
        assertEquals(TodayAnswerKind.HALTED, again.settled().answer.kind)
        assertTrue("paused" in again.report.report().body)
        assertTrue(assertNotNull(again.adaptation.adapt()).halted)

        env.plans.delete()
        val without = Screens(env).settled()
        assertEquals(TodayAnswerKind.HALTED, without.answer.kind)
        assertNull(without.answer.session)
        assertTrue(without.answer.messages.isNotEmpty())
        assertEquals(SessionChangeKind.STOPPED, without.readiness.change.kind, "the readiness page stops too")
    }

    @Test
    fun anIllnessAndPainHoldAndFeelingFineDoesNotLiftTheFever() = runTest(UnconfinedTestDispatcher()) {
        val env = env("ill")
        assertFalse(Screens(env).today.checkIn(CheckInSymptom.SYSTEMIC).halted)
        val ill = Screens(env).settled()
        assertEquals(TodayAnswerKind.REST, ill.answer.kind)
        assertNull(ill.data.nextWorkout)
        Screens(env).today.checkIn(CheckInSymptom.NONE)
        assertEquals(TodayAnswerKind.REST, Screens(env).settled().answer.kind, "feeling fine does not end its recovery days")
        assertTrue(Screens(env).adaptation.deleteCheckIn())
        assertEquals(IllnessKind.NONE, Screens(env).adaptation.illnessToday())

        val report = PainReport(PainArea.KNEE, PainSeverity.SEVERE, changesStride = false, note = "sore since Tuesday")
        val before = env.plans.current()?.plan
        Screens(env).today.checkInPain(report)
        val kept = assertNotNull(env.plans.pain.first()?.report)
        assertNull(kept.note, "the athlete's own words are never kept")
        val sore = Screens(env).settled()
        assertEquals(TodayAnswerKind.REST, sore.answer.kind)
        assertEquals(before, env.plans.current()?.plan, "the plan changes only on confirmation")
        assertTrue(sore.shownPlan != before, "the other days follow the advice too")
    }

    @Test
    fun aRedFlagInAPainNoteIsACardiacStop() = runTest(UnconfinedTestDispatcher()) {
        val env = env("flag")
        val note = "chest pain when I run"
        Screens(env).today.checkInPain(PainReport(PainArea.OTHER, PainSeverity.MILD, changesStride = false, note = note))
        assertEquals(TodayAnswerKind.HALTED, Screens(env).settled().answer.kind)
    }
}
