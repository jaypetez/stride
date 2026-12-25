package org.stride.core.data

import java.io.File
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
import org.stride.core.data.plan.PlanAdaptation
import org.stride.core.data.plan.PlanRequest
import org.stride.core.data.plan.PlanSaveResult
import org.stride.core.data.sync.RoomMorningReportSource
import org.stride.core.data.today.TodaySnapshot
import org.stride.core.model.CheckInSymptom
import org.stride.core.science.coach.IllnessKind
import org.stride.core.science.model.WorkoutType
import org.stride.core.science.plan.PainArea
import org.stride.core.science.plan.PainReport
import org.stride.core.science.plan.PainSeverity
import org.stride.core.science.plan.isPlannedQuality
import org.stride.core.shared.morning.MorningReport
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
        val today = env.today(adaptation)
        val report = RoomMorningReportSource(today, env.holder, env.clock)

        suspend fun settled(): TodaySnapshot = today.observe().first { it.settled }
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
        assertTrue(Screens(env).today.deleteCheckIn())
        assertEquals(IllnessKind.NONE, Screens(env).adaptation.illnessToday())

        val report = PainReport(PainArea.KNEE, PainSeverity.SEVERE, changesStride = false, note = "sore since Tuesday")
        val before = env.plans.current()?.plan
        Screens(env).today.checkInPain(report)
        val kept = assertNotNull(Screens(env).adaptation.holdToday().pain?.given?.report)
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

    private fun pain(severity: PainSeverity, stride: Boolean = false, note: String? = null) =
        PainReport(PainArea.KNEE, severity, changesStride = stride, note = note)

    /** An environment on the plan's first hard day, with the title of its hard session. */
    private suspend fun TestScope.onAHardDay(name: String, check: suspend (env: TestEnv, hard: String) -> Unit) {
        val env = env(name)
        val day = assertNotNull(env.plans.current()).plan.weeks.flatMap { it.days }.first { it.sessions.any(::isPlannedQuality) }
        env.clock.instant = Instant.parse("${day.date}T09:00:00Z")
        val hard = day.sessions.first(::isPlannedQuality).title
        assertTrue(hard in Screens(env).report.report().body, "the day starts with $hard")
        check(env, hard)
    }

    private fun MorningReport.assertNames(what: String, hard: String, case: String) {
        assertFalse(hard in body, "$case: $body")
        assertTrue(what in body, "$case: $body")
        assertEquals(what == EASY, planSession, "$case: $body")
        assertEquals(what == PAUSED, halted, case)
        assertFalse(HEALTH_WORDS.containsMatchIn("$title $body"), "$case: $title $body")
    }

    @Test
    fun theMorningReportFollowsPainAsTodayDoes() = runTest(UnconfinedTestDispatcher()) {
        val cases = listOf(
            Triple("severe", pain(PainSeverity.SEVERE), REST),
            Triple("changes the stride", pain(PainSeverity.MILD, stride = true), REST),
            Triple("moderate", pain(PainSeverity.MODERATE), REST),
            Triple("mild", pain(PainSeverity.MILD), EASY),
            Triple("red flag", pain(PainSeverity.MILD, note = "chest pain when I run"), PAUSED)
        )
        for ((case, report, what) in cases) {
            onAHardDay(case) { env, hard ->
                Screens(env).today.checkInPain(report)
                Screens(env).report.report().assertNames(what, hard, case)
                assertTrue(assertNotNull(env.plans.current()).previous == null, "$case: the plan changes only on confirmation")
            }
        }
    }

    @Test
    fun withPainAndAnIllnessTheMoreCarefulOneWins() = runTest(UnconfinedTestDispatcher()) {
        val cases = listOf(
            Triple(CheckInSymptom.SYSTEMIC, pain(PainSeverity.MILD), REST),
            Triple(CheckInSymptom.ABOVE_NECK, pain(PainSeverity.SEVERE), REST),
            Triple(CheckInSymptom.ABOVE_NECK, pain(PainSeverity.MILD), EASY),
            Triple(CheckInSymptom.CARDIAC, pain(PainSeverity.MILD), PAUSED)
        )
        for ((symptom, report, what) in cases) {
            val case = "$symptom and ${report.severity}"
            onAHardDay(case) { env, hard ->
                Screens(env).today.checkIn(symptom)
                Screens(env).today.checkInPain(report)
                Screens(env).report.report().assertNames(what, hard, case)
            }
        }
    }

    @Test
    fun painHoldsWithoutAPlanAndOnceTheEasedPlanIsSaved() = runTest(UnconfinedTestDispatcher()) {
        onAHardDay("saved") { env, hard ->
            val screens = Screens(env)
            val draft = screens.today.checkInPain(pain(PainSeverity.SEVERE))
            assertIs<PlanSaveResult.Saved>(screens.today.applyPain(draft))
            Screens(env).report.report().assertNames(REST, hard, "the eased plan is saved")

            env.plans.delete()
            // Without a plan and without runs there is nothing to suggest, so there is nothing to take back either.
            assertNull(Screens(env).settled().answer.session, "without a plan")
            val without = Screens(env).report.report()
            assertFalse(without.halted || hard in without.body || HEALTH_WORDS.containsMatchIn(without.body), without.body)
            // "No pain" today: the suggestion is back.
            Screens(env).today.checkInPain(pain(PainSeverity.NONE))
            assertFalse(Screens(env).report.report().halted)
        }
    }

    private companion object {
        const val REST = "Today: rest day."
        const val EASY = "Today: Easy run"
        const val PAUSED = "Coaching is paused today."
        val HEALTH_WORDS = Regex("(?i)\\b(ill|illness|sick|fever|symptoms?|cold|chest|clinician|doctor|pain|hurts?|knee|injur\\w*|sore)\\b")
    }
}
