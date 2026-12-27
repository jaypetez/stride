package org.stride.core.shared.plan

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.stride.core.science.model.AthleteProfile
import org.stride.core.science.model.PlanPreferences
import org.stride.core.science.model.PlanSessionStatus
import org.stride.core.science.model.RaceDistance
import org.stride.core.science.model.RaceGoal
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.plan.HeldDays
import org.stride.core.science.plan.LivedPlan
import org.stride.core.science.plan.PlanGuardrailContext
import org.stride.core.science.plan.ReplanPast
import org.stride.core.science.plan.ReplanScenario
import org.stride.core.science.plan.ScenarioGoal
import org.stride.core.science.plan.livedPlan
import org.stride.core.science.util.DateKeys
import org.stride.core.science.vdot.TrainingDay
import org.stride.core.science.vdot.VdotResolution

/** The loop takes the longer marathon long runs (#1219) out of the saved plan when the runner should not or cannot do them. */
class LongerLongRunsAdaptTest {
    private fun lived(past: ReplanPast): LivedPlan {
        val goal = RaceGoal(
            distance = RaceDistance.MARATHON,
            name = "marathon",
            preferences = PlanPreferences(runDaysPerWeek = 5, longRunDay = 7, extraLongRuns = true)
        )
        return livedPlan(ReplanScenario(ScenarioGoal(goal), 18, 75.0, 50.0, 61, past, seeded = false, todayDone = false))
    }

    private fun decide(p: LivedPlan, note: String? = null, log: AdaptationLog? = null): AdaptDecision =
        PlanAdapt.decide(AdaptPlan(p.plan, PlanGuardrailContext(), log), inputs(p), note, p.asOf)

    private fun undo(p: LivedPlan, now: AdaptPlan): UndoDecision =
        PlanAdapt.undo(now, AdaptPlan(p.plan, PlanGuardrailContext()), inputs(p), p.asOf)

    private fun inputs(p: LivedPlan): AdaptInputs {
        val ran = p.progress.entries.filter { it.status in RAN }.map { TrainingDay(it.date, 3600.0) }
        return AdaptInputs(
            profile = AthleteProfile(),
            runs = p.runs,
            progress = p.progress,
            training = ran,
            resolved = VdotResolution(null, null, null, null, null, null, false, emptyList(), emptyList(), emptyList()),
            wellness = emptyList(),
            flags = emptyList(),
            readiness = emptyMap(),
            rampLoads = emptyList()
        )
    }

    private fun marksAhead(plan: TrainingPlan) = plan.weeks.filter { it.weekNumber >= 9 && it.extraLongRun == true }.size

    @Test
    fun aRunnerWhoDidThemKeepsThem() {
        val p = lived(ReplanPast.DONE)
        assertTrue(marksAhead(p.plan) > 0)
        assertNull(decide(p).next)
    }

    @Test
    fun longRunsCutShortTakeThemOutOnce() {
        val p = lived(ReplanPast.PARTIAL)
        val d = decide(p)
        val saved = assertNotNull(d.next)
        assertEquals(0, marksAhead(saved.plan))
        val change = assertNotNull(d.applied)
        assertEquals(AdaptationKind.EASED, change.kind)
        // The limits still hold, so an undo changes nothing and says why.
        val undone = undo(p, saved)
        assertNull(undone.next)
        assertEquals(change.reasons.take(1), undone.reasons)
        // Nor does one from before keep them out of the plan.
        assertNotNull(decide(p, log = AdaptationLog(dismissed = listOf(change.key))).next)
    }

    @Test
    fun anIllnessTakesThemOut() {
        val d = decide(lived(ReplanPast.DONE), note = "fever")
        assertEquals(0, marksAhead(assertNotNull(d.next).plan))
    }

    @Test
    fun anUndoKeepsWhatIsTooSoonAfterAnIllnessOut() {
        val p = lived(ReplanPast.DONE)
        // The answer is deleted: only the log still knows its last day.
        val log =
            AdaptationLog(
                easedUntil = DateKeys.addDays(p.asOf, -2),
                lastChange = AppliedAdaptation("manual", AdaptationKind.MANUAL, p.asOf, 2, listOf("why"))
            )
        val back =
            undo(
                p,
                AdaptPlan(
                    p.plan.copy(
                        revision = 2,
                        weeks = p.plan.weeks.map {
                            it.copy(extraLongRun = null)
                        }
                    ),
                    PlanGuardrailContext(),
                    log
                )
            )
        val next = assertNotNull(back.next)
        assertEquals(1, back.reasons.size)
        assertTrue(marksAhead(next.plan) < marksAhead(p.plan))
        assertNotNull(next.plan.longRunsNotUntil)
        assertEquals(log.easedUntil, next.log?.easedUntil)
        // Nothing knows it: the plan as it was.
        assertEquals(p.plan, undo(p, AdaptPlan(p.plan.copy(revision = 2), PlanGuardrailContext(), AdaptationLog())).next?.plan)
    }

    @Test
    fun aNewPlanKeepsTheWaitOfTheOneItReplaces() {
        val p = lived(ReplanPast.DONE)
        val (plan, off) = p.plan.withoutEarlyLongRuns(null, emptyList(), p.asOf, easedUntil = DateKeys.addDays(p.asOf, -2))
        assertTrue(marksAhead(plan) < marksAhead(p.plan))
        assertNull(off)
        val start = p.plan.startDate
        val held = listOf(HeldDays(start, start, stop = true))
        assertEquals(false, p.plan.withoutEarlyLongRuns(null, held, start).second?.on)
        assertEquals(p.plan to null, p.plan.withoutEarlyLongRuns(null, emptyList(), p.asOf))
    }

    private companion object {
        val RAN = setOf(PlanSessionStatus.COMPLETED, PlanSessionStatus.PARTIAL)
    }
}
