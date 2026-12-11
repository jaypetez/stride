package org.stride.core.science.plan

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.stride.core.science.model.PlanCheckpoint
import org.stride.core.science.model.PlanCheckpointSource
import org.stride.core.science.model.PlanDay
import org.stride.core.science.model.PlanPhase
import org.stride.core.science.model.PlanWeek
import org.stride.core.science.model.RaceDistance
import org.stride.core.science.model.RaceGoal
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.model.WorkoutSuggestion
import org.stride.core.science.model.WorkoutType
import org.stride.core.science.util.DateKeys
import org.stride.core.science.vdot.ResolveVdotInput
import org.stride.core.science.vdot.VdotProfileInput
import org.stride.core.science.vdot.VdotRaceInput
import org.stride.core.science.vdot.VdotSource
import org.stride.core.science.vdot.resolveCurrentVdot

/** PLAN-032 checkpoint rules beyond the golden cases (packages/core/test/checkpoints.test.ts). */
class CheckpointsTest {
    private val start = "2026-06-01"

    private fun day(n: Int) = DateKeys.addDays(start, n)

    private fun plan(vdot: Double?, checkpoints: List<PlanCheckpoint>? = null): TrainingPlan = TrainingPlan(
        id = "cp",
        createdAt = "2026-05-31T00:00:00Z",
        goal = RaceGoal(distance = RaceDistance.TEN_K, name = "10k", date = day(41)),
        startDate = start,
        checkpoints = checkpoints,
        weeks = (0 until 6).map { w ->
            PlanWeek(
                w + 1,
                PlanPhase.BUILD,
                "",
                days = listOf(2 to WorkoutType.THRESHOLD, 6 to WorkoutType.LONG).map { (d, type) ->
                    val s = WorkoutSuggestion(type, title = "", description = "", rationale = "", date = day(w * 7 + d - 1), vdot = vdot)
                    PlanDay(d, sessions = listOf(s))
                }
            )
        }
    )

    private fun resolved(asOf: String, vararg races: Pair<String, Double>) = resolveCurrentVdot(
        ResolveVdotInput(
            asOf = asOf,
            races = races.mapIndexed { i, (date, v) -> VdotRaceInput("r$i", date, 10_000.0, 2400.0, v, true) },
            profile = VdotProfileInput(50.0, "2026-05-31")
        )
    )

    @Test
    fun legacyPlanHasNoCheckpoint() {
        val e = evaluateCheckpoint(plan(null), null, resolved(day(14)), day(14))
        assertEquals(CheckpointAction.NONE, e.action)
        assertNull(e.from)
        assertNull(checkpointFor(e, day(14)))
    }

    @Test
    fun aFasterRaceRaisesByTheCapAndASlowerOneNeverLowers() {
        val up = evaluateCheckpoint(plan(50.0), null, resolved(day(14), day(13) to 55.0), day(14))
        assertEquals(CheckpointAction.RAISE, up.action)
        assertEquals(51.5, up.to)
        val down = evaluateCheckpoint(plan(50.0), null, resolved(day(14), day(13) to 45.0), day(14))
        assertEquals(CheckpointAction.NONE, down.action)
        assertNull(down.to)
        val flagged = evaluateCheckpoint(
            plan(50.0),
            null,
            resolved(day(14), day(13) to 45.0),
            day(14),
            listOf(CheckpointFlag(day(12), CheckpointFlagKind.ILLNESS))
        )
        assertEquals(CheckpointAction.DELOAD, flagged.action)
        assertNull(checkpointFor(flagged, day(14)))
    }

    @Test
    fun checkpointVdotKeepsThePlanVdotBetweenCheckpoints() {
        val res = resolved(day(14), day(13) to 50.9)
        val e = evaluateCheckpoint(plan(50.0), null, res, day(14))
        assertEquals(CheckpointVdot(50.0, VdotSource.RACE), checkpointVdot(e, res))
    }

    @Test
    fun withCheckpointKeepsTheRecordOldestFirst() {
        val a = PlanCheckpoint(day(30), 51.5, 53.0, PlanCheckpointSource.RACE, reason = "b")
        val b = PlanCheckpoint(day(10), 50.0, 51.5, PlanCheckpointSource.RACE, reason = "a")
        assertEquals(listOf(day(10), day(30)), withCheckpoint(withCheckpoint(plan(50.0), a), b).checkpoints!!.map { it.date })
    }

    @Test
    fun applyCheckpointRepacesTheRestAndRecordsTheRaise() {
        val scenario = ReplanScenario(
            goal = ScenarioGoal(RaceGoal(distance = RaceDistance.TEN_K, name = "10k")),
            weeks = 10,
            km = 40.0,
            vdot = 45.0,
            asOfDay = 30,
            past = ReplanPast.DONE,
            seeded = false,
            todayDone = false
        )
        val lived = livedPlan(scenario)
        val e = CheckpointEvaluation(CheckpointAction.RAISE, 45.0, 46.0, PlanCheckpointSource.UNPROVEN, reason = "unproven")
        val applied = applyCheckpoint(lived.plan, lived.progress, e, scenarioOptions(scenario, lived))
        val recorded = assertNotNull(applied.result.plan.checkpoints).single()
        assertEquals(PlanCheckpoint(lived.asOf, 45.0, 46.0, PlanCheckpointSource.UNPROVEN, reason = "unproven"), recorded)
        // History keeps its paces byte for byte.
        val before = lived.plan.weeks.flatMap { w -> w.days.map { planDayDate(lived.plan, w, it) to it } }.toMap()
        for (w in applied.result.plan.weeks) {
            for (d in w.days) {
                val date = planDayDate(applied.result.plan, w, d)
                if (date < lived.asOf) assertEquals(before[date], d, date)
            }
        }
        assertTrue(applied.result.plan.weeks.flatMap { it.days }.flatMap { it.sessions }.any { it.vdot == 46.0 })
        assertFailsWith<IllegalArgumentException> {
            applyCheckpoint(lived.plan, lived.progress, e.copy(action = CheckpointAction.NONE), scenarioOptions(scenario, lived))
        }
    }
}
