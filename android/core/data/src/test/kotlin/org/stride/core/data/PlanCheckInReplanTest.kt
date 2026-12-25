package org.stride.core.data

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import java.io.File
import java.time.Instant
import java.time.LocalDate
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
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
import org.stride.core.data.plan.AdaptationKind
import org.stride.core.data.plan.ManualReplanResult
import org.stride.core.data.plan.PlanAdaptation
import org.stride.core.data.plan.PlanProgressRepository
import org.stride.core.data.plan.PlanRepository
import org.stride.core.data.plan.PlanRequest
import org.stride.core.data.plan.PlanResult
import org.stride.core.data.plan.UndoResult
import org.stride.core.data.plan.checkInNote
import org.stride.core.database.toEntity
import org.stride.core.model.CheckInSymptom
import org.stride.core.science.coach.IllnessKind
import org.stride.core.science.coach.classifyIllness
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.plan.neverAddsLoad
import org.stride.core.science.plan.validatePlan

/**
 * PLAN-064: the illness check-in and "Re-plan now" over the real repositories (in-memory Room, temp-file DataStores)
 * and a fake clock. Every plan starts Monday 2026-11-02 (created on Sunday 2026-11-01).
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PlanCheckInReplanTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private suspend fun TestEnv.planRunUntil(before: String, today: String): TrainingPlan {
        clock.instant = PLAN_CREATED_AT
        val plan = assertIs<PlanResult.Created>(plans.create(PlanRequest.build(8))).plan
        db.activityDao().upsert(planRuns(plan, LocalDate.parse(before)).map { it.toEntity(clock.zone()) })
        clock.instant = Instant.parse("${today}T18:00:00Z")
        progress.refresh()
        return plan
    }

    @Test
    fun eachNeckCheckAnswerReachesItsIllnessRule() {
        assertEquals(IllnessKind.NONE, classifyIllness(checkInNote(CheckInSymptom.NONE)))
        assertEquals(IllnessKind.ABOVE_NECK, classifyIllness(checkInNote(CheckInSymptom.ABOVE_NECK)))
        assertEquals(IllnessKind.SYSTEMIC, classifyIllness(checkInNote(CheckInSymptom.SYSTEMIC)))
        assertEquals(IllnessKind.CARDIAC, classifyIllness(checkInNote(CheckInSymptom.CARDIAC)))
    }

    @Test
    fun aCardiacCheckInShowsOnlyTheSafetyMessageAndSavesNothing() = runTest(UnconfinedTestDispatcher()) {
        val env = TestEnv(this, UnconfinedTestDispatcher(testScheduler), tmp.root)
        val plan = env.planRunUntil(before = "2026-11-11", today = "2026-11-11")
        val before = env.plans.current()

        val outcome = assertNotNull(env.adaptation.checkIn(CheckInSymptom.CARDIAC))
        assertTrue(outcome.halted)
        assertTrue(outcome.today.isEmpty(), "no plan once halted")
        assertTrue(outcome.changes.isEmpty())
        assertTrue(outcome.reasons.any { it.contains("clinician") }, outcome.reasons.toString())
        assertEquals(before, env.plans.current(), "a check-in never changes the plan")
        assertEquals(plan, env.plans.current()?.plan)
        // The plan screen and Today read the halted view from the shared state.
        assertTrue(assertNotNull(env.adaptation.state.first()?.today).halted)
    }

    @Test
    fun aSystemicCheckInRestsTodayReadOnlyAndNeverAddsLoad() = runTest(UnconfinedTestDispatcher()) {
        val env = TestEnv(this, UnconfinedTestDispatcher(testScheduler), tmp.root)
        val plan = env.planRunUntil(before = "2026-11-11", today = "2026-11-11")

        val outcome = assertNotNull(env.adaptation.checkIn(CheckInSymptom.SYSTEMIC))
        assertFalse(outcome.halted)
        assertTrue(outcome.today.isEmpty(), "no running while ill: ${outcome.today}")
        assertTrue(outcome.changes.isNotEmpty())
        assertTrue(outcome.changes.all { it.date >= "2026-11-11" }, "only today on changes")
        assertTrue(outcome.reasons.first().startsWith("Fever, chest"), outcome.reasons.toString())
        assertEquals(plan, env.plans.current()?.plan, "a check-in never changes the plan")
        val view = assertNotNull(env.adaptation.state.first()?.today)
        assertEquals(IllnessKind.SYSTEMIC, view.illness)
        assertTrue(neverAddsLoad(plan, assertNotNull(view.plan), env.progress.progress.first(), "2026-11-11"))

        // "I feel fine" does not end a fever's recovery days; taking a mistaken answer back does.
        val fine = assertNotNull(env.adaptation.checkIn(CheckInSymptom.NONE))
        assertTrue(fine.today.isEmpty(), fine.today.toString())
        assertTrue(env.adaptation.takeBackCheckIn())
        assertEquals(IllnessKind.NONE, env.adaptation.state.first()?.today?.illness)
    }

    @Test
    fun aSyncKeepsACardiacStopThroughMilderAnswersAndDaysUntilClearance() = runTest(UnconfinedTestDispatcher()) {
        // The loop after a sync published today's view without the check-in: a cardiac STOP went back to the session.
        val env = TestEnv(this, UnconfinedTestDispatcher(testScheduler), tmp.root)
        env.planRunUntil(before = "2026-11-11", today = "2026-11-11")

        suspend fun haltedAfterASync(): Boolean {
            env.adaptation.afterSync()
            // The morning report and a reopened Today read the second one.
            val shown = assertNotNull(env.adaptation.state.first()?.today).halted
            assertEquals(shown, assertNotNull(env.adaptation.todayView()).halted)
            return shown
        }

        assertTrue(assertNotNull(env.adaptation.checkIn(CheckInSymptom.CARDIAC)).halted)
        assertTrue(haltedAfterASync(), "still halted after a sync")
        for (milder in listOf(CheckInSymptom.SYSTEMIC, CheckInSymptom.NONE)) {
            assertNotNull(env.adaptation.checkIn(milder))
            assertTrue(haltedAfterASync(), "$milder does not lift a cardiac stop")
        }
        env.clock.instant = Instant.parse("2026-11-12T18:00:00Z")
        assertTrue(haltedAfterASync(), "nor does a new day")

        assertTrue(env.adaptation.confirmClearedByClinician())
        assertFalse(haltedAfterASync(), "a clinician's clearance does")
    }

    @Test
    fun aSyncKeepsAFeverUntilItsDaysAreOver() = runTest(UnconfinedTestDispatcher()) {
        val env = TestEnv(this, UnconfinedTestDispatcher(testScheduler), tmp.root)
        env.planRunUntil(before = "2026-11-11", today = "2026-11-11")
        assertNotNull(env.adaptation.checkIn(CheckInSymptom.SYSTEMIC))
        env.adaptation.afterSync()
        assertEquals(IllnessKind.SYSTEMIC, env.adaptation.state.first()?.today?.illness)
        env.clock.instant = Instant.parse("2026-12-01T18:00:00Z")
        env.adaptation.afterSync()
        assertEquals(IllnessKind.NONE, env.adaptation.state.first()?.today?.illness)
    }

    @Test
    fun replanNowSavesARevisionThatUndoRestoresExactly() = runTest(UnconfinedTestDispatcher()) {
        val env = TestEnv(this, UnconfinedTestDispatcher(testScheduler), tmp.root)
        val plan = env.planRunUntil(before = "2026-11-16", today = "2026-11-18")

        val r = assertIs<ManualReplanResult.Replanned>(env.adaptation.replanNow())
        assertEquals(AdaptationKind.MANUAL, r.change.kind)
        assertEquals(2, r.change.revision)
        val stored = assertNotNull(env.plans.current())
        assertEquals(r.plan, stored.plan)
        assertTrue(validatePlan(stored.plan, stored.context).valid, "a re-plan passes the guardrails")
        assertEquals(plan, stored.previous?.plan, "the previous revision is kept for undo")
        assertEquals(r.change, stored.adaptation?.lastChange)
        assertNull(stored.adaptation?.lastAppliedOn, "a manual re-plan is not an automatic one")
        // Days before today are kept byte for byte.
        val past = { p: TrainingPlan -> p.weeks.flatMap { it.days }.filter { (it.date ?: "") < "2026-11-18" } }
        assertEquals(past(plan), past(stored.plan))
        val state = assertNotNull(env.adaptation.state.first())
        assertTrue(state.canUndo)
        assertEquals(AdaptationKind.MANUAL, state.lastChange?.kind)

        assertIs<UndoResult.Restored>(env.adaptation.undo())
        val restored = assertNotNull(env.plans.current())
        assertEquals(plan, restored.plan)
        assertNull(restored.previous)
        assertFalse(assertNotNull(env.adaptation.state.first()).canUndo, "one level of undo")
    }

    @Test
    fun replanNowNeedsADanielsPlan() = runTest(UnconfinedTestDispatcher()) {
        val dispatcher = UnconfinedTestDispatcher(testScheduler)
        val env = TestEnv(this, dispatcher, tmp.root)
        assertEquals(ManualReplanResult.NoPlan, env.adaptation.replanNow())
        assertNull(env.adaptation.checkIn(CheckInSymptom.ABOVE_NECK), "no plan, no check-in")

        val store = PreferenceDataStoreFactory.create(scope = backgroundScope) { File(tmp.root, "legacy-replan.preferences_pb") }
        store.edit { it[stringPreferencesKey("plan_json")] = LEGACY_PLAN_JSON }
        val plans = PlanRepository(store, env.holder, env.prefs, env.clock, env.recomputer, dispatcher)
        val progress = PlanProgressRepository(plans, env.holder, env.clock, env.recomputer, dispatcher)
        val adaptation = PlanAdaptation(plans, progress, env.holder, env.clock, env.recomputer, dispatcher)
        val legacy = assertNotNull(plans.current())
        assertEquals(ManualReplanResult.Legacy, adaptation.replanNow())
        assertEquals(legacy, plans.current())
    }
}
