package org.stride.core.data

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
import org.stride.core.data.demo.DemoMode
import org.stride.core.data.plan.PlanDayLog
import org.stride.core.data.plan.PlanRequest
import org.stride.core.data.plan.PlanResult
import org.stride.core.database.toEntity
import org.stride.core.model.CheckInSymptom
import org.stride.core.science.model.PlanProgressAction
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.plan.PlanWeekState
import org.stride.core.science.plan.WeeksOnPlan
import org.stride.core.science.plan.planSessions

/**
 * #1114: the weeks on plan over the real repositories. The rule is the engine's (weeks-on-plan.json); this is what the
 * app keeps for it when the plan changes, the runner is ill or nothing was synced. Plans start Monday 2026-11-02.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class WeeksOnPlanTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private fun test(body: suspend TestEnv.() -> Unit) = runTest(UnconfinedTestDispatcher()) {
        TestEnv(this, UnconfinedTestDispatcher(testScheduler), tmp.root).body()
    }

    private fun TestEnv.at(date: String) {
        clock.instant = Instant.parse("${date}T18:00:00Z")
    }

    private suspend fun TestEnv.makePlan(): TrainingPlan =
        assertIs<PlanResult.Created>(plans.create(PlanRequest.build(8))).plan

    private suspend fun TestEnv.firstPlan(): TrainingPlan {
        clock.instant = PLAN_CREATED_AT
        return makePlan()
    }

    /** A sync on [date] brings in the planned runs before it, but for the days in [without]. */
    private suspend fun TestEnv.sync(plan: TrainingPlan, date: String, without: ClosedRange<String>? = null) {
        at(date)
        val left = planSessions(plan).filter { it.date < date }.map { without == null || it.date !in without }
        val runs = planRuns(plan, LocalDate.parse(date)).filterIndexed { i, _ -> left[i] }
        db.activityDao().upsert(runs.map { it.toEntity(clock.zone()) })
        progress.refresh()
        adaptation.afterSync()
    }

    private suspend fun TestEnv.weeks(): WeeksOnPlan? = progress.weeksOnPlan.first()

    private suspend fun TestEnv.states() = assertNotNull(weeks()).weeks.map { it.state }

    /** Two sessions or more: leaving them out ends the run of weeks. */
    private fun TrainingPlan.asksEnough(days: ClosedRange<String>) =
        assertTrue(planSessions(this).count { it.date in days } >= 2, "the fixture needs two sessions in $days")

    @Test
    fun countsTheWeeksThatAreOver() = test {
        assertNull(weeks(), "no plan, nothing to say")
        val plan = firstPlan()
        at("2026-11-04")
        assertEquals(WeeksOnPlan("2026-11-04", 0, 0, inProgress = true, waiting = false, weeks = emptyList()), weeks())
        sync(plan, "2026-11-17")
        assertEquals(listOf(PlanWeekState.KEPT, PlanWeekState.KEPT), states())
        assertEquals(2, weeks()?.current)
    }

    @Test
    fun aWeekThatWasNotSyncedWaits() = test {
        val plan = firstPlan()
        sync(plan, "2026-11-10")
        at("2026-11-17")
        // A mark matches the plan again without a sync: what it calls missed may only not have arrived.
        progress.mark(planSessions(plan).first().key, PlanProgressAction.DONE)
        val waiting = assertNotNull(weeks())
        assertTrue(waiting.waiting)
        assertEquals(1, waiting.current)
        sync(plan, "2026-11-17")
        assertEquals(2, weeks()?.current)
    }

    @Test
    fun aNewPlanKeepsTheWeeksOfTheOldOne() = test {
        val old = firstPlan()
        old.asksEnough(WEEK_TWO)
        sync(old, "2026-11-17", without = WEEK_TWO)
        assertEquals(listOf(PlanWeekState.KEPT, PlanWeekState.NOT_KEPT), states())
        val new = makePlan()
        assertTrue(new.id != old.id)
        assertEquals(listOf(PlanWeekState.KEPT, PlanWeekState.NOT_KEPT), states().take(2), "a new plan repairs and breaks nothing")
        plans.delete()
        assertNull(weeks(), "no plan, nothing to say")
        at("2026-12-08")
        makePlan()
        assertEquals(1, weeks()?.total, "weeks without a plan leave the count as it was")
    }

    @Test
    fun aDeletedPlanThatIsBroughtBackAskedNothingInBetween() = test {
        val plan = firstPlan()
        plan.asksEnough("2026-11-10".."2026-11-15")
        sync(plan, "2026-11-10")
        assertTrue(plans.deleteForUndo())
        at("2026-11-16")
        assertNotNull(plans.restoreDeleted())
        sync(plan, "2026-11-18", without = "2026-11-10".."2026-11-15")
        assertEquals(listOf(PlanWeekState.KEPT, PlanWeekState.KEPT), states())
    }

    @Test
    fun daysHeldForIllnessAskNothingAlsoWhenTheAppStaysClosed() = test {
        val plan = firstPlan()
        plan.asksEnough(WEEK_TWO)
        sync(plan, "2026-11-09")
        adaptation.checkIn(CheckInSymptom.CARDIAC)
        sync(plan, "2026-11-17", without = WEEK_TWO)
        assertEquals(listOf(PlanWeekState.KEPT, PlanWeekState.KEPT), states())
        // Cleared again: the days stay excused, and what is kept does not say why.
        adaptation.confirmClearedByClinician()
        assertEquals(2, weeks()?.current)
        val stored = planStore.data.first().asMap().entries.first { it.key.name == "plan_days" }.value.toString()
        assertFalse(Regex("ill|sick|pain|cardiac", RegexOption.IGNORE_CASE).containsMatchIn(stored), stored)
    }

    @Test
    fun aDayIsRestedOrEasedAsTodayShowedIt() = test {
        val plan = firstPlan()
        val day = planSessions(plan).first().date
        at(day)
        val view = assertNotNull(adaptation.todayView())
        val asked = assertNotNull(view.planned)
        val none = PlanDayLog()
        assertEquals(none, none.noting(view.copy(today = asked), emptyList()))
        assertEquals(none.copy(eased = setOf(day)), none.noting(view.copy(today = asked.map { it.copy(title = "Easy") }), emptyList()))
        assertEquals(none.copy(rested = setOf(day)), none.noting(view.copy(today = emptyList()), emptyList()))
        assertEquals(none.copy(rested = setOf(day)), none.noting(view.copy(today = null, halted = true), emptyList()))
    }

    @Test
    fun demoDaysNeverReachTheStoreAndWipingLeavesNone() = test {
        val plan = firstPlan()
        sync(plan, "2026-11-17")
        plans.delete()
        val kept = planStore.data.first()
        assertTrue(kept.asMap().isNotEmpty())
        val demo = DemoMode(context, holder, prefs, clock, recomputer, UnconfinedTestDispatcher(scheduler))
        demo.enter()
        makePlan()
        at("2026-12-01")
        assertNotNull(weeks())
        plans.delete()
        assertEquals(kept, planStore.data.first())
        demo.exit()
        plans.wipe()
        assertTrue(planStore.data.first().asMap().isEmpty())
    }

    private companion object {
        val WEEK_TWO = "2026-11-09".."2026-11-15"
    }
}
