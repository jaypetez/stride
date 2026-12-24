package org.stride.feature.plan

import app.cash.turbine.ReceiveTurbine
import app.cash.turbine.test
import java.time.Instant
import java.time.LocalDate
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.stride.core.data.plan.PlanRequest
import org.stride.core.data.plan.PlanResult
import org.stride.core.data.testing.DemoDataFixture
import org.stride.core.science.model.RaceDistance
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.model.WorkoutType
import org.stride.core.science.plan.PlanEditStatus
import org.stride.core.testing.MainDispatcherRule

/** Every change is previewed, saved only on confirmation, and undone. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PlanEditViewModelTest {
    @get:Rule
    val main = MainDispatcherRule()

    @get:Rule
    val tmp = TemporaryFolder()

    private suspend fun ReceiveTurbine<PlanEditUiState>.awaitWhere(predicate: (PlanEditUiState) -> Boolean): PlanEditUiState {
        var item = awaitItem()
        while (!predicate(item)) item = awaitItem()
        return item
    }

    private class Env(val fx: DemoDataFixture, val plan: TrainingPlan, val vm: PlanEditViewModel)

    /** A 13-week 10K plan on its third Wednesday. */
    private suspend fun TestScope.env(): Env {
        val fx = DemoDataFixture(this, tmp.root)
        fx.loadDemo()
        val plan = assertIs<PlanResult.Created>(fx.plans.create(PlanRequest(RaceDistance.TEN_K, LocalDate.parse("2027-01-31")))).plan
        fx.clock.instant = Instant.parse("2026-11-18T07:00:00Z")
        return Env(fx, plan, PlanEditViewModel(fx.plans, fx.planEditing(), fx.planProgress, fx.prefs, fx.clock))
    }

    @Test
    fun aBreakIsPreviewedThenSavedThenUndone() = runTest {
        val env = env()
        val vm = env.vm
        vm.uiState.test {
            val open = awaitWhere { !it.isLoading && it.hasPlan }
            assertEquals(3, open.week?.weekNumber)
            assertEquals(3 to 13, open.firstWeek to open.lastWeek)
            assertEquals(LocalDate.parse("2027-01-31"), open.raceDate)

            vm.edit { it.copy(timeOffFrom = LocalDate.parse("2026-11-28"), timeOffTo = LocalDate.parse("2026-12-03")) }
            vm.previewTimeOff()
            val preview = assertNotNull(awaitWhere { it.preview != null }.preview)
            assertTrue(preview.canApply, preview.message)
            assertEquals(env.plan, env.fx.plans.current()?.plan, "a preview saves nothing")

            vm.apply()
            assertEquals(PlanEditEffect.Applied(preview.title), vm.effects.first())
            assertNull(awaitWhere { it.preview == null && !it.applying }.preview)
            val saved = assertNotNull(env.fx.plans.current()).plan
            val off = saved.weeks.flatMap { it.days }.filter { it.date.orEmpty() in "2026-11-28".."2026-12-03" }
            assertTrue(off.isNotEmpty() && off.all { d -> d.sessions.all { it.type == WorkoutType.REST } }, "no run in the break")

            vm.undo()
            assertEquals(PlanEditEffect.Undone, vm.effects.first())
            assertEquals(env.plan, env.fx.plans.current()?.plan)
            cancelAndIgnoreRemainingEvents()
        }
    }

    /** A day in the past cannot change; the refusal says why and nothing can be applied. */
    @Test
    fun aRefusalSaysWhyAndSavesNothing() = runTest {
        val env = env()
        val vm = env.vm
        vm.uiState.test {
            awaitWhere { it.hasPlan }
            vm.move("2026-11-10", "2026-11-20")
            val refused = assertNotNull(awaitWhere { it.preview != null }.preview)
            assertEquals(PlanEditStatus.REFUSED, refused.status)
            assertTrue(refused.message.isNotBlank())
            assertFalse(refused.canApply)
            vm.apply()
            assertEquals(env.plan, env.fx.plans.current()?.plan)
            vm.cancel()
            assertNull(awaitWhere { it.preview == null }.preview)
            cancelAndIgnoreRemainingEvents()
        }
    }

    /** What is typed is checked before the engine is asked, and only what changed is asked for. */
    @Test
    fun theRaceKeepsWhatWasNotChanged() = runTest {
        val env = env()
        val vm = env.vm
        vm.uiState.test {
            awaitWhere { it.hasPlan }
            vm.edit { it.copy(goalTime = "soon") }
            vm.previewRace()
            assertEquals(R.string.plan_error_goal_time, awaitWhere { it.error != null }.error?.res)
            vm.edit { it.copy(goalTime = "48:00") }
            vm.previewRace()
            val preview = assertNotNull(awaitWhere { it.preview != null }.preview)
            assertTrue(preview.canApply, preview.message)
            vm.apply()
            assertIs<PlanEditEffect.Applied>(vm.effects.first())
            val goal = assertNotNull(env.fx.plans.current()).plan.goal
            assertEquals(2_880.0, goal.goalTimeSec)
            assertEquals(RaceDistance.TEN_K, goal.distance)
            assertEquals("2027-01-31", goal.date?.take(10))
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun aTuneUpRaceIsAddedAndTakenOut() = runTest {
        val env = env()
        val vm = env.vm
        vm.uiState.test {
            awaitWhere { it.hasPlan }
            vm.edit { it.copy(tuneUpDate = LocalDate.parse("2026-12-27"), tuneUpDistance = RaceDistance.FIVE_K, tuneUpName = " Park 5K ") }
            vm.previewTuneUp()
            val preview = assertNotNull(awaitWhere { it.preview != null }.preview)
            assertTrue(preview.canApply, preview.message)
            vm.apply()
            assertIs<PlanEditEffect.Applied>(vm.effects.first())
            assertEquals(listOf(TuneUpRow("2026-12-27", "Park 5K", 5_000.0)), awaitWhere { it.tuneUps.isNotEmpty() }.tuneUps)

            vm.previewRemoveTuneUp("2026-12-27")
            awaitWhere { it.preview?.canApply == true }
            vm.apply()
            assertIs<PlanEditEffect.Applied>(vm.effects.first())
            assertTrue(awaitWhere { it.tuneUps.isEmpty() }.tuneUps.isEmpty())
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun theBreakIsNeverBackwardsNorTooLong() = runTest {
        val vm = env().vm
        vm.uiState.test {
            awaitWhere { it.hasPlan }
            val from = LocalDate.parse("2026-12-10")
            vm.edit { it.copy(timeOffFrom = from, timeOffTo = from.minusDays(3)) }
            assertEquals(1, awaitWhere { it.form.timeOffFrom == from }.form.timeOffDays)
            vm.edit { it.copy(timeOffTo = from.plusDays(90)) }
            assertEquals(MAX_TIME_OFF_DAYS, awaitWhere { it.form.timeOffTo != from }.form.timeOffDays)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun withoutAPlanThereIsNothingToChange() = runTest {
        val fx = DemoDataFixture(this, tmp.root)
        val vm = PlanEditViewModel(fx.plans, fx.planEditing(), fx.planProgress, fx.prefs, fx.clock)
        vm.uiState.test {
            assertFalse(awaitWhere { !it.isLoading }.hasPlan)
            cancelAndIgnoreRemainingEvents()
        }
    }
}
