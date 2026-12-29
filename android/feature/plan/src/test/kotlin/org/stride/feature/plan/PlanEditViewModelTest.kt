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
import org.stride.core.science.plan.PlanEditRequest
import org.stride.core.science.plan.PlanEditStatus
import org.stride.core.shared.coach.PendingPlanPreview
import org.stride.core.shared.coach.PlanProposal
import org.stride.core.shared.coach.PlanProposalKind
import org.stride.core.shared.plan.MovedNote
import org.stride.core.shared.plan.moveRequest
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

    private fun DemoDataFixture.editViewModel(proposal: PlanProposal? = null) = main.closing(
        PlanEditViewModel(
            plans,
            planEditing(),
            planProgress,
            prefs,
            clock,
            planAdaptation(),
            PendingPlanPreview().apply { proposal?.let(::offer) }
        )
    )

    private class Env(val fx: DemoDataFixture, val plan: TrainingPlan, val vm: PlanEditViewModel)

    /** A 13-week 10K plan on its third Wednesday. */
    private suspend fun TestScope.env(proposal: PlanProposal? = null): Env {
        val fx = DemoDataFixture(this, tmp.root)
        fx.loadDemo()
        val plan = assertIs<PlanResult.Created>(fx.plans.create(PlanRequest(RaceDistance.TEN_K, LocalDate.parse("2027-01-31")))).plan
        fx.clock.instant = Instant.parse("2026-11-18T07:00:00Z")
        return Env(fx, plan, fx.editViewModel(proposal))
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
            val applied = assertIs<PlanEditEffect.Applied>(vm.effects.first())
            assertEquals(preview.title, applied.title)
            assertNull(awaitWhere { it.preview == null && !it.applying }.preview)
            val saved = assertNotNull(env.fx.plans.current()).plan
            val off = saved.weeks.flatMap { it.days }.filter { it.date.orEmpty() in "2026-11-28".."2026-12-03" }
            assertTrue(off.isNotEmpty() && off.all { d -> d.sessions.all { it.type == WorkoutType.REST } }, "no run in the break")

            vm.undo(applied.plan)
            assertEquals(PlanEditEffect.Undone, vm.effects.first())
            assertEquals(env.plan, env.fx.plans.current()?.plan)
            cancelAndIgnoreRemainingEvents()
        }
    }

    /** #1336: an undo gives the revision number back, so the next change has the same one. The first Undo is not for it. */
    @Test
    fun theUndoOfAChangeAlreadyUndoneLeavesTheNextOneAlone() = runTest {
        val env = env()
        val vm = env.vm
        vm.uiState.test {
            awaitWhere { it.hasPlan }
            val first = timeOffUntil("2026-12-03", vm)
            vm.undo(first.plan)
            assertEquals(PlanEditEffect.Undone, vm.effects.first())
            val second = timeOffUntil("2026-12-02", vm)
            assertEquals(first.plan.revision, second.plan.revision)

            vm.undo(first.plan)
            assertEquals(PlanEditEffect.UndoRefused, vm.effects.first())
            assertEquals(second.plan, env.fx.plans.current()?.plan)

            vm.undo(second.plan)
            assertEquals(PlanEditEffect.Undone, vm.effects.first())
            assertEquals(env.plan, env.fx.plans.current()?.plan)
            cancelAndIgnoreRemainingEvents()
        }
    }

    private suspend fun ReceiveTurbine<PlanEditUiState>.timeOffUntil(last: String, vm: PlanEditViewModel): PlanEditEffect.Applied {
        vm.edit { it.copy(timeOffFrom = LocalDate.parse("2026-11-28"), timeOffTo = LocalDate.parse(last)) }
        vm.previewTimeOff()
        val preview = assertNotNull(awaitWhere { it.preview != null }.preview)
        assertTrue(preview.canApply, preview.message)
        vm.apply()
        val applied = assertIs<PlanEditEffect.Applied>(vm.effects.first())
        awaitWhere { it.preview == null && !it.applying }
        return applied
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
            awaitWhere { it.preview?.canApply == true && it.preview?.title != preview.title }
            vm.apply()
            assertIs<PlanEditEffect.Applied>(vm.effects.first())
            assertTrue(awaitWhere { it.tuneUps.isEmpty() }.tuneUps.isEmpty())
            cancelAndIgnoreRemainingEvents()
        }
    }

    /** Moving a race is one change: one preview, one revision, and one undo brings the plan back as it was. */
    @Test
    fun aTuneUpRaceMovesInOneStepAndOneUndo() = runTest {
        val env = env()
        val vm = env.vm
        vm.uiState.test {
            awaitWhere { it.hasPlan }
            vm.edit { it.copy(tuneUpDate = LocalDate.parse("2026-12-27"), tuneUpName = "Park 5K") }
            vm.previewTuneUp()
            awaitWhere { it.preview?.canApply == true }
            vm.apply()
            assertIs<PlanEditEffect.Applied>(vm.effects.first())
            awaitWhere { it.tuneUps.isNotEmpty() && it.preview == null }
            val added = assertNotNull(env.fx.plans.current()).plan

            vm.previewMoveTuneUp("2026-12-27", LocalDate.parse("2027-01-03"))
            val preview = assertNotNull(awaitWhere { it.preview != null }.preview)
            assertTrue(preview.canApply, preview.message)
            assertEquals(added, env.fx.plans.current()?.plan, "a preview saves nothing")
            vm.apply()
            val moved = assertIs<PlanEditEffect.Applied>(vm.effects.first())
            assertEquals(
                listOf(TuneUpRow("2027-01-03", "Park 5K", 5_000.0)),
                awaitWhere { s -> s.tuneUps.any { it.date == "2027-01-03" } }.tuneUps
            )
            assertEquals((added.revision ?: 1) + 1, env.fx.plans.current()?.plan?.revision)

            vm.undo(moved.plan)
            assertEquals(PlanEditEffect.Undone, vm.effects.first())
            assertEquals(added, env.fx.plans.current()?.plan)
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
        val vm = fx.editViewModel()
        vm.uiState.test {
            assertFalse(awaitWhere { !it.isLoading }.hasPlan)
            cancelAndIgnoreRemainingEvents()
        }
    }

    /** The coach only suggests: its change opens as a preview, and nothing is saved until the athlete applies it. */
    @Test
    fun aCoachSuggestionIsOnlyAPreview() = runTest {
        val env = env(PlanProposal(PlanProposalKind.BLOCK_DAY, "2026-11-29"))
        env.vm.uiState.test {
            val preview = assertNotNull(awaitWhere { it.preview != null }.preview)
            assertTrue(preview.canApply, preview.message)
            assertEquals(env.plan, env.fx.plans.current()?.plan)
            env.vm.apply()
            assertIs<PlanEditEffect.Applied>(env.vm.effects.first())
            assertTrue(env.plan != env.fx.plans.current()?.plan)
            cancelAndIgnoreRemainingEvents()
        }
    }

    /** Saved elsewhere since the preview: nothing is overwritten, and a new preview says so. */
    @Test
    fun aPlanThatChangedMeanwhileGetsANewPreview() = runTest {
        val env = env()
        env.vm.uiState.test {
            awaitWhere { it.hasPlan }
            env.vm.edit { it.copy(timeOffFrom = LocalDate.parse("2026-12-05"), timeOffTo = LocalDate.parse("2026-12-06")) }
            env.vm.previewTimeOff()
            assertFalse(awaitWhere { it.preview != null }.previewIsNew)

            val other = env.fx.planEditing()
            other.apply(assertNotNull(other.preview(PlanEditRequest.TimeOff("2026-12-13", "2026-12-13"))))
            val between = env.fx.plans.current()?.plan
            env.vm.apply()
            val again = awaitWhere { it.previewIsNew }
            assertNotNull(again.preview)
            assertEquals(between, env.fx.plans.current()?.plan, "nothing was saved by itself")
            env.vm.apply()
            assertIs<PlanEditEffect.Applied>(env.vm.effects.first())
            cancelAndIgnoreRemainingEvents()
        }
    }

    /** A tap right after typing asks for what was typed, also when the screen's state has not caught up with it. */
    @Test
    fun aGoalJustTypedIsTheOnePreviewed() = runTest {
        val vm = env().vm
        // Nobody collects the state yet, so it is still the first one.
        vm.edit { it.copy(goalTime = "50:00") }
        vm.previewRace()
        vm.uiState.test {
            val preview = awaitWhere { it.preview != null }.preview
            assertTrue(preview?.canApply == true, "$preview")
            cancelAndIgnoreRemainingEvents()
        }
    }

    /** A rebuild loses moved runs: a move says so, and so does a later change that rebuilds the plan. */
    @Test
    fun movedRunsAreSaidToGoBack() = runTest {
        val env = env()
        val vm = env.vm
        vm.uiState.test {
            val week = assertNotNull(awaitWhere { it.week != null }.week)
            val days = week.days.filter { it.canEdit }
            val pairs = days.flatMap { a -> days.map { b -> a.date to b.date } }.filter { it.first != it.second }
            val editing = env.fx.planEditing()
            val (from, to) = pairs.first { (a, b) -> editing.preview(moveRequest(env.plan, a, b))?.preview?.canApply == true }
            vm.move(from, to)
            assertEquals(MovedNote.UNTIL_REBUILD, awaitWhere { it.preview != null }.movedNote)
            vm.apply()
            val moved = assertIs<PlanEditEffect.Applied>(vm.effects.first())
            assertTrue(assertNotNull(env.fx.planAdaptation().state.first()).movedDays.contains(to))

            awaitWhere { it.preview == null && !it.applying }
            vm.edit { it.copy(goalTime = "50:00") }
            vm.previewRace()
            val rebuilt = awaitWhere { it.preview != null }
            assertTrue(rebuilt.preview?.canApply == true, "$from to $to, then the goal: ${rebuilt.preview}")
            assertEquals(MovedNote.GOES_BACK, rebuilt.movedNote)
            vm.cancel()
            vm.undo(moved.plan)
            assertEquals(PlanEditEffect.Undone, vm.effects.first())
            assertTrue(assertNotNull(env.fx.planAdaptation().state.first()).movedDays.isEmpty(), "undone, so nothing is moved")
            cancelAndIgnoreRemainingEvents()
        }
    }
}
