package org.stride.feature.plan

import java.time.LocalDate
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.Test
import org.stride.core.data.plan.PlanRequest
import org.stride.core.data.plan.PlanResult
import org.stride.core.data.plan.generateLegacyPlan
import org.stride.core.model.UnitSystem
import org.stride.core.science.model.AthleteProfile
import org.stride.core.science.model.RaceDistance
import org.stride.core.science.model.RaceGoal
import org.stride.core.science.model.WorkoutType
import org.stride.core.science.plan.DanielsPlanParams
import org.stride.core.science.plan.PlanGuardrailContext
import org.stride.core.science.plan.VisualZone
import org.stride.core.science.plan.buildDanielsPlan

/** PLAN-050: the plan view the Android plan screen draws, for Daniels plans and plans saved by the legacy planner. */
class PlanVisualModelTest {
    private val daniels = buildDanielsPlan(
        DanielsPlanParams(
            goal = RaceGoal(distance = RaceDistance.HALF, date = "2027-01-31", goalTimeSec = 6_300.0),
            vdot = 45.0,
            recentWeeklyKm = 40.0,
            weeks = 12,
            startDate = "2026-11-09",
            asOf = "2026-11-05T07:00:00Z",
            planId = "visuals"
        )
    ).plan

    @Test
    fun aDanielsPlanHasAStripLadderCapsAndGlyphs() {
        val v = planVisuals(daniels, "2026-11-25", UnitSystem.METRIC)
        assertEquals(12, v.strip.weeks.size)
        assertEquals(3, v.strip.todayWeek, "25 Nov is in week 3")
        assertEquals(12, v.strip.raceWeek)
        assertTrue(v.summary.startsWith("Week 3 of 12, phase "), v.summary)
        assertEquals(3, v.focusWeek)
        assertEquals(3, assertNotNull(v.focusCaps).caps.weekNumber)
        val ladder = assertNotNull(v.ladder, "Daniels sessions carry the VDOT the ladder is drawn at")
        assertEquals(listOf("E", "M", "T", "I", "R"), ladder.lanes.map { it.zone.name })
        assertEquals("/km", ladder.unit)
        assertTrue(!v.legacy)
        val runs = daniels.weeks.flatMap { w -> w.days.flatMap { d -> d.sessions.filter { it.type != WorkoutType.REST } } }
        assertEquals(runs.size, v.sessions.size, "one visual per run session")
        for (week in daniels.weeks) {
            for (day in week.days) {
                day.sessions.forEachIndexed { i, s ->
                    if (s.type == WorkoutType.REST) return@forEachIndexed
                    val visual = v.sessions.getValue(sessionKey(week.weekNumber, day.day, i))
                    val structured = !s.steps.isNullOrEmpty()
                    assertEquals(structured, visual.glyph != null, "a glyph exactly when the session has steps: ${s.title}")
                    assertEquals(structured, visual.stepsText != null)
                }
            }
        }
        assertTrue(v.sessions.values.any { it.glyph != null }, "the quality sessions are structured")
        assertTrue(v.sessions.values.any { it.quality != null }, "quality sessions carry their letter")
    }

    @Test
    fun capsPositionsSitOnTheWeeksSharedScale() {
        val caps = assertNotNull(planVisuals(daniels, "2026-12-30", UnitSystem.METRIC).focusCaps)
        assertNull(caps.positions.getValue(VisualZone.E).capPos, "E has no cap")
        val positions = caps.positions.filterKeys { it != VisualZone.E }.values
        assertTrue(positions.all { (it.capPos ?: 0.0) in 0.0..1.0 && (it.sessionPos ?: 0.0) in 0.0..1.0 })
        assertEquals(1.0, positions.maxOf { maxOf(it.capPos ?: 0.0, it.sessionPos ?: 0.0) }, "the largest value spans the bar")
    }

    @Test
    fun milesSwitchTheLadderAndSummaryUnits() {
        val v = planVisuals(daniels, "2026-11-01", UnitSystem.IMPERIAL)
        assertEquals("/mi", assertNotNull(v.ladder).unit)
        assertTrue(v.summary.startsWith("Week 1 of 12 starts 2026-11-09"), v.summary)
        assertTrue(v.summary.contains(" mi planned"), v.summary)
        assertEquals(1, v.focusWeek, "before the start the first week opens")
    }

    @Test
    fun aPlanSavedByTheLegacyPlannerStillRenders() {
        val today = LocalDate.parse("2026-11-01")
        val created = assertIs<PlanResult.Created>(
            generateLegacyPlan(
                PlanRequest(RaceDistance.TEN_K, today.plusWeeks(10)),
                AthleteProfile(),
                today,
                PlanGuardrailContext(),
                "p",
                "t"
            )
        )
        val v = planVisuals(created.plan, "2026-11-04", UnitSystem.METRIC)
        assertTrue(v.legacy, "no week has a Daniels phase")
        assertTrue(v.strip.bands.isEmpty())
        assertNull(v.ladder, "legacy sessions carry no VDOT")
        assertTrue(v.sessions.values.all { it.glyph == null && it.stepsText == null }, "no steps, so no glyphs")
        assertTrue(
            v.sessions.values.any { it.paces.size == 1 },
            "a legacy session's single target pace still shows, under its quality letter or E"
        )
        assertEquals(created.plan.weeks.size, v.strip.weeks.size)
    }
}
