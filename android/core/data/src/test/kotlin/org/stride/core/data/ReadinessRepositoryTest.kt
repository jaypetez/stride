package org.stride.core.data

import java.time.LocalDate
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.stride.core.data.demo.DemoMode
import org.stride.core.data.plan.PlanRequest
import org.stride.core.data.readiness.ReadinessRepository
import org.stride.core.model.CheckInSymptom
import org.stride.core.science.coach.IllnessKind
import org.stride.core.science.plan.isPlannedQuality
import org.stride.core.science.wellness.ReadinessRule
import org.stride.core.science.wellness.ReadinessSignalId
import org.stride.core.science.wellness.ReadinessSignalStatus
import org.stride.core.science.wellness.ReadinessVerdict
import org.stride.core.science.wellness.SelfReport
import org.stride.core.science.wellness.readinessV2
import org.stride.core.shared.readiness.SessionChangeKind

/** Readiness v2 and the self-report over the real repositories and the demo season. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ReadinessRepositoryTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private suspend fun TestEnv.loadDemo(d: kotlinx.coroutines.CoroutineDispatcher) =
        DemoMode(context, holder, prefs, clock, recomputer, d).load(db)

    @Test
    fun theDemoIsJudgedAndTheSelfReportEasesTheSuggestion() = runTest(UnconfinedTestDispatcher()) {
        val d = UnconfinedTestDispatcher(testScheduler)
        val env = TestEnv(this, d, tmp.root)
        env.loadDemo(d)
        val repo = ReadinessRepository(env.holder, env.clock, env.recoveries(d = d), env.adaptation, d)

        val before = repo.observe().first()
        assertEquals(5, before.signals.size)
        assertTrue(before.signals.count { it.enoughData } >= 4, before.signals.toString())
        before.signals.filter { it.enoughData }.forEach { s ->
            assertTrue(assertNotNull(s.position) in 0.0..1.0)
            assertNotNull(s.normal)
            assertTrue(s.statusWord.isNotBlank())
        }
        assertNull(before.selfReport)
        assertNull(repo.observeSelfReport().first())

        repo.saveSelfReport(energy = 1, soreness = 4, stress = 2)
        val today = env.clock.today().toString()
        assertEquals(SelfReport(today, 1, 4, 2), repo.observeSelfReport().first())
        val after = repo.observe().first()
        assertEquals(ReadinessVerdict.EASE, after.verdict)
        assertEquals(ReadinessSignalStatus.STRAINED, after.signals.single { it.id == ReadinessSignalId.SELF_REPORT }.status)
        val insights = env.insights(d).today()
        val suggested = assertNotNull(insights.suggestedWorkout)
        val eased = assertNotNull(insights.nextWorkout)
        assertTrue((eased.targetDurationSec ?: 0.0) <= (suggested.targetDurationSec ?: 0.0))
        assertTrue((eased.targetDistanceM ?: 0.0) <= (suggested.targetDistanceM ?: 0.0))

        // The day's answer is replaced, not added, and can be taken back.
        repo.saveSelfReport(energy = 4, soreness = 2, stress = 2)
        assertEquals(1, env.db.selfReportDao().all().size)
        repo.clearSelfReport()
        assertNull(repo.observeSelfReport().first())
        assertEquals(before, repo.observe().first())
        assertFailsWith<IllegalArgumentException> { repo.saveSelfReport(energy = 0, soreness = 3, stress = 3) }
    }

    @Test
    fun aSelfReportMovesAPlannedSessionButNeverBringsOneBackDuringAnIllness() = runTest(UnconfinedTestDispatcher()) {
        val d = UnconfinedTestDispatcher(testScheduler)
        val env = TestEnv(this, d, tmp.root)
        env.loadDemo(d)
        env.plans.create(PlanRequest.build(8))
        val plan = assertNotNull(env.plans.current()).plan
        val qDay = plan.weeks.flatMap { it.days }.first { day -> day.sessions.any(::isPlannedQuality) }.date!!
        env.clock.instant = LocalDate.parse(qDay).atTime(7, 0).atZone(env.clock.zone()).toInstant()
        val repo = ReadinessRepository(env.holder, env.clock, env.recoveries(d = d), env.adaptation, d)

        repo.saveSelfReport(energy = 1, soreness = 3, stress = 3)
        val moved = repo.observe().first()
        assertEquals(ReadinessRule.SELF_REPORT, readinessV2(env.insights(d).today().readinessInput).rule)
        assertTrue(moved.change.kind in setOf(SessionChangeKind.MOVED, SessionChangeKind.EASED), moved.change.toString())
        assertTrue(moved.change.byReadiness)
        assertEquals(plan, env.plans.current()?.plan, "the saved plan never changes")

        env.adaptation.checkIn(CheckInSymptom.ABOVE_NECK)
        val ill = assertNotNull(env.adaptation.state.first()?.today)
        repo.saveSelfReport(energy = 5, soreness = 1, stress = 1)
        assertEquals(IllnessKind.ABOVE_NECK, ill.illness)
        assertEquals(ill, env.adaptation.state.first()?.today, "feeling fine does not undo an illness check-in")
        assertEquals(ReadinessVerdict.EASE, repo.observe().first().verdict)
    }
}
