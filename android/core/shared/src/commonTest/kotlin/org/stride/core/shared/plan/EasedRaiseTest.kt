package org.stride.core.shared.plan

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.stride.core.science.model.AthleteProfile
import org.stride.core.science.model.RaceDistance
import org.stride.core.science.model.RaceGoal
import org.stride.core.science.plan.CheckpointAction
import org.stride.core.science.plan.PlanGuardrailContext
import org.stride.core.science.plan.ReplanPast
import org.stride.core.science.plan.ReplanScenario
import org.stride.core.science.plan.ScenarioGoal
import org.stride.core.science.plan.livedPlan
import org.stride.core.science.plan.planTrainingVdot
import org.stride.core.science.util.DateKeys
import org.stride.core.science.vdot.ResolveVdotInput
import org.stride.core.science.vdot.TrainingDay
import org.stride.core.science.vdot.VdotProfileInput
import org.stride.core.science.vdot.VdotTimeTrial
import org.stride.core.science.vdot.resolveCurrentVdot

/** A VDOT raise on a plan that can only be eased: nothing says the paces went up, and the raise is still to come. */
class EasedRaiseTest {
    private val lived = livedPlan(
        ReplanScenario(
            goal = ScenarioGoal(RaceGoal(distance = RaceDistance.TEN_K, name = "10k")),
            weeks = 6,
            km = 6.0,
            vdot = 45.0,
            asOfDay = 20,
            past = ReplanPast.LAST14_MISSED,
            seeded = false,
            todayDone = false,
            raceLater = 3
        )
    )
    private val today = lived.asOf
    private val stored = AdaptPlan(lived.plan, PlanGuardrailContext())

    private fun inputs(day: String) = AdaptInputs(
        profile = AthleteProfile(),
        runs = lived.runs,
        progress = lived.progress,
        // No break on record: the raise would wait for the return from it.
        training = (lived.runs.map { it.date } + (1..14).map { DateKeys.addDays(today, -it) }).distinct().map { TrainingDay(it, 1800.0) },
        resolved = resolveCurrentVdot(
            ResolveVdotInput(
                asOf = day,
                timeTrials = listOf(VdotTimeTrial("tt1", DateKeys.addDays(today, -1), 5000.0, 1200.0)),
                profile = VdotProfileInput(45.0, "2026-03-01")
            )
        ),
        wellness = emptyList(),
        flags = emptyList(),
        readiness = emptyMap(),
        rampLoads = emptyList()
    )

    @Test
    fun anEasedPlanIsNotARaiseAndUndoLeavesTheRaiseAlone() {
        val d = PlanAdapt.decide(stored, inputs(today), null, today)
        val raise = assertNotNull(d.checkpoint)
        assertEquals(CheckpointAction.RAISE, raise.action)
        val change = assertNotNull(d.applied, "${d.pending}")
        assertEquals(AdaptationKind.EASED, change.kind)
        assertEquals(
            listOf("Your plan was made easier for now, to fit what you have been running. Your paces stay the same."),
            change.reasons
        )
        val saved = assertNotNull(d.next)
        assertNull(saved.plan.checkpoints)
        assertNull(saved.plan.replanReason)
        assertEquals(45.0, planTrainingVdot(saved.plan, today))

        // Undone: the plan is not eased again, but the raise can still come.
        val undone = stored.copy(log = d.log.afterUndo())
        assertFalse(checkpointKey(raise) in assertNotNull(undone.log).dismissed)
        val tomorrow = DateKeys.addDays(today, 1)
        val next = PlanAdapt.decide(undone, inputs(tomorrow), null, tomorrow)
        assertEquals(CheckpointAction.RAISE, next.checkpoint?.action)
        assertTrue(next.applied?.kind != AdaptationKind.EASED, "${next.applied}")
    }

    @Test
    fun rePlanNowSaysTheSame() {
        val r = assertIs<ManualReplan.Replanned>(PlanAdapt.replanNow(stored, inputs(today), null, today))
        assertEquals(AdaptationKind.MANUAL, r.change.kind)
        assertFalse(r.change.reasons.any { "VDOT" in it }, "${r.change.reasons}")
        assertNull(r.next.plan.replanReason)
    }
}
