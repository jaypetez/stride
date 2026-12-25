package org.stride.core.data

import java.io.File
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
import org.stride.core.data.plan.PrefsCheckInStore
import org.stride.core.data.readiness.ReadinessRepository
import org.stride.core.data.repository.ActivityRepository
import org.stride.core.data.repository.WellnessRepository
import org.stride.core.data.sync.RoomMorningReportSource
import org.stride.core.data.today.TodayRepository
import org.stride.core.data.today.TodaySnapshot
import org.stride.core.model.CheckInSymptom
import org.stride.core.science.coach.IllnessKind
import org.stride.core.science.plan.PainArea
import org.stride.core.science.plan.PainReport
import org.stride.core.science.plan.PainSeverity
import org.stride.core.shared.today.TodayAnswerKind

/** A session a check-in ruled out stays away through a sync, a restart and a deleted plan, until the day is over. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class DayCheckInTest {
    @get:Rule
    val tmp = TemporaryFolder()

    /** The repositories a new process builds over the same files: nothing in memory is carried over. */
    private inner class Process(val env: TestEnv) {
        private val dispatcher = UnconfinedTestDispatcher(env.scheduler)
        val adaptation = PlanAdaptation(
            env.plans,
            env.progress,
            env.holder,
            env.clock,
            env.recomputer,
            dispatcher,
            PrefsCheckInStore(env.prefs)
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
        return env
    }

    @Test
    fun aStopHoldsThroughASyncARestartAndADeletedPlan() = runTest(UnconfinedTestDispatcher()) {
        val env = env("stop")
        val first = Process(env)
        assertTrue(first.today.checkIn(CheckInSymptom.CARDIAC).halted)
        first.adaptation.afterSync()
        assertEquals(TodayAnswerKind.HALTED, first.settled().answer.kind)

        val restarted = Process(env)
        assertEquals(TodayAnswerKind.HALTED, restarted.settled().answer.kind)
        assertTrue("paused" in restarted.report.report().body)
        assertTrue(assertNotNull(restarted.adaptation.adapt()).halted)

        env.plans.delete()
        val without = Process(env).settled()
        assertEquals(TodayAnswerKind.HALTED, without.answer.kind)
        assertNull(without.answer.session)
        assertTrue(without.answer.messages.isNotEmpty())

        env.clock.instant = env.clock.instant.plusSeconds(SECONDS_PER_DAY)
        assertEquals(IllnessKind.NONE, Process(env).adaptation.illnessToday(), "an answer is for its day only")
    }

    @Test
    fun anIllnessAndPainHoldThroughARestartAndFeelingFineLiftsTheIllness() = runTest(UnconfinedTestDispatcher()) {
        val env = env("ill")
        assertFalse(Process(env).today.checkIn(CheckInSymptom.SYSTEMIC).halted)
        val ill = Process(env).settled()
        assertEquals(TodayAnswerKind.REST, ill.answer.kind)
        assertNull(ill.data.nextWorkout)
        Process(env).today.checkIn(CheckInSymptom.NONE)
        assertEquals(IllnessKind.NONE, Process(env).adaptation.illnessToday())

        val report = PainReport(PainArea.KNEE, PainSeverity.SEVERE, changesStride = false, note = "sore since Tuesday")
        val before = env.plans.current()?.plan
        Process(env).today.checkInPain(report)
        val kept = assertNotNull(env.plans.pain.first()?.report)
        assertNull(kept.note, "the athlete's own words are never stored")
        val sore = Process(env).settled()
        assertEquals(TodayAnswerKind.REST, sore.answer.kind)
        assertEquals(before, env.plans.current()?.plan, "the plan changes only on confirmation")
        assertTrue(sore.shownPlan != before, "the other days follow the advice too")
    }

    @Test
    fun aRedFlagInAPainNoteIsACardiacStop() = runTest(UnconfinedTestDispatcher()) {
        val env = env("flag")
        val note = "chest pain when I run"
        Process(env).today.checkInPain(PainReport(PainArea.OTHER, PainSeverity.MILD, changesStride = false, note = note))
        assertEquals(TodayAnswerKind.HALTED, Process(env).settled().answer.kind)
    }

    private companion object {
        const val SECONDS_PER_DAY = 86_400L
    }
}
