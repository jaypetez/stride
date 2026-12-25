package org.stride.core.science.plan

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.stride.core.science.model.PlanDay
import org.stride.core.science.model.PlanPhase
import org.stride.core.science.model.PlanWeek
import org.stride.core.science.model.RaceDistance
import org.stride.core.science.model.RaceGoal
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.model.WorkoutSuggestion
import org.stride.core.science.model.WorkoutType
import org.stride.core.science.util.DateKeys

/** What a saved plan may keep of a broken limit ([acceptedFindings]), as in plan-accepted.guardrail.test.ts. */
class PlanAcceptedTest {
    private class Run(val type: WorkoutType, val min: Double)

    private val easy = Run(WorkoutType.EASY, 40.0)
    private val hard = Run(WorkoutType.THRESHOLD, 40.0)
    private fun long(min: Double) = Run(WorkoutType.LONG, min)

    /** One week from Monday; a day without a run rests. */
    private fun plan(vararg days: Run?) = TrainingPlan(
        id = "plan-1",
        createdAt = "${START}T00:00:00Z",
        startDate = START,
        goal = RaceGoal(distance = RaceDistance.TEN_K, date = "2026-11-29"),
        weeks = listOf(
            PlanWeek(
                weekNumber = 1,
                phase = PlanPhase.BASE,
                focus = "",
                days = (0 until 7).map { i ->
                    val run = days.getOrNull(i) ?: Run(WorkoutType.REST, 0.0)
                    PlanDay(
                        day = i + 1,
                        sessions = listOf(
                            WorkoutSuggestion(
                                date = DateKeys.addDays(START, i),
                                type = run.type,
                                title = "",
                                description = "",
                                rationale = "",
                                targetDurationSec = run.min * 60,
                                targetDistanceM = run.min * 200,
                                targetTss = run.min
                            )
                        )
                    )
                }
            )
        )
    )

    private fun accepted(after: TrainingPlan, before: TrainingPlan?, ctx: PlanGuardrailContext = PlanGuardrailContext()) =
        acceptedFindings(after, null, TODAY, ctx, before)

    @Test
    fun aFindingThePlanAlreadyHadOnTheSameDaysIsKept() {
        val before = plan(hard, hard, null, easy, easy, easy)
        val after = plan(hard, hard, null, easy, null, easy)
        val kept = accepted(after, before)
        assertEquals(listOf(AcceptedFinding("back_to_back_hard", 1)), kept)
        assertTrue(validatePlan(after, PlanGuardrailContext(accepted = kept)).valid)
    }

    @Test
    fun theSameRuleBrokenAnewOnDaysAheadIsRefused() {
        val before = plan(hard, hard, null, easy, easy, easy)
        assertNull(accepted(plan(hard, hard, null, easy, hard, hard), before))
    }

    @Test
    fun aKnownFindingWhoseDayGotHeavierIsRefused() {
        val before = plan(easy, easy, null, hard, hard, easy)
        assertEquals(1, accepted(before, before)?.size)
        assertNull(accepted(plan(easy, easy, null, hard, Run(WorkoutType.THRESHOLD, 50.0), easy), before))
        val overShare = plan(easy, null, null, long(80.0), null, easy)
        assertNull(accepted(plan(easy, null, null, long(90.0), null, Run(WorkoutType.EASY, 30.0)), overShare))
    }

    @Test
    fun aLongRunAlreadyDoneNeverHidesOneAhead() {
        val before = plan(long(70.0), null, null, easy, null, easy, easy)
        val kept = listOf(AcceptedFinding("long_run_cap", 1))
        assertEquals(kept, accepted(plan(long(70.0), null, null, easy, null, null, easy), before))
        val moved = plan(long(70.0), null, null, long(68.0))
        assertNull(accepted(moved, before))
        assertNull(accepted(moved, null))
        // The same run left alone while the rest of the week went is still an eased plan.
        val full = plan(long(42.0), null, null, easy, null, easy, easy)
        assertEquals(kept, accepted(plan(long(42.0), null, null, easy), full))
    }

    @Test
    fun whatAnEarlierEditHadAcceptedIsIgnored() {
        val p = plan(easy, easy, null, hard, hard, easy)
        val ctx = PlanGuardrailContext(accepted = listOf(AcceptedFinding("back_to_back_hard", 1)))
        assertTrue(validatePlan(p, ctx).valid)
        assertNull(accepted(p, null, ctx))
    }

    private companion object {
        const val START = "2026-11-02"

        /** Wednesday: days 1 and 2 are over. */
        const val TODAY = "2026-11-04"
    }
}
