package org.stride.core.science

import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.stride.core.science.model.AthleteProfile
import org.stride.core.science.model.PlanDay
import org.stride.core.science.model.PlanPhase
import org.stride.core.science.model.PlanWeek
import org.stride.core.science.model.RaceDistance
import org.stride.core.science.model.RaceGoal
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.model.Units
import org.stride.core.science.model.WorkoutSuggestion
import org.stride.core.science.model.WorkoutType
import org.stride.core.science.plan.PlanSkeletonParams
import org.stride.core.science.plan.PlanToIcsOptions
import org.stride.core.science.plan.buildPlanSkeleton
import org.stride.core.science.plan.escapeIcsText
import org.stride.core.science.plan.foldIcsLine
import org.stride.core.science.plan.planToIcs

/** PLAN-067: the Kotlin ICS writer beyond the golden (the TS twin is packages/core/test/ics.test.ts). */
class IcsTest {
    private val start = "2026-07-13"

    private fun legacyPlan(id: String = "p1", createdAt: String = "${start}T00:00:00Z"): TrainingPlan = buildPlanSkeleton(
        PlanSkeletonParams(
            AthleteProfile(thresholdSpeedMps = 3.6),
            RaceGoal(distance = RaceDistance.TEN_K, name = "Club 10k", date = "2026-09-06"),
            8,
            start,
            id,
            createdAt
        )
    )

    private fun events(ics: String): List<String> = ics.split("BEGIN:VEVENT").drop(1)

    private fun unfold(ics: String): String = ics.replace("\r\n ", "")

    private fun uids(ics: String): List<String> = unfold(ics).split("\r\n").filter { it.startsWith("UID:") }

    @Test
    fun legacyPlansWithoutStepsStillExport() {
        val plan = legacyPlan()
        assertTrue(plan.weeks.flatMap { w -> w.days.flatMap { it.sessions } }.all { it.steps == null }, "a legacy plan has no steps")
        val ics = planToIcs(plan, PlanToIcsOptions(now = "2026-07-20T06:30:00Z"))
        val runs = plan.weeks.sumOf { w -> w.days.sumOf { d -> d.sessions.count { it.type != WorkoutType.REST } } }
        assertEquals(runs, events(ics).size, "one event per scheduled session, rest days skipped")
        val text = unfold(ics)
        assertFalse(text.contains("Steps:"), "no step block without steps")
        assertTrue(text.contains("Pace: "), "the single target pace instead")
        assertTrue(text.contains("X-WR-CALNAME:Stride: Club 10k plan"))
        assertTrue(text.contains("DTSTAMP:20260720T063000Z"), "DTSTAMP comes from the injected clock")
        assertTrue(ics.endsWith("END:VCALENDAR\r\n"))
    }

    @Test
    fun uidsStayStableWhenThePlanIsRegenerated() {
        val first = legacyPlan(createdAt = "2026-07-13T00:00:00Z")
        // A re-plan keeps the plan id and the dates but changes the sessions and the clock.
        val replanned = first.copy(
            createdAt = "2026-08-01T09:00:00Z",
            weeks = first.weeks.map { w ->
                w.copy(days = w.days.map { d -> d.copy(sessions = d.sessions.map { it.copy(title = "${it.title} (revised)") }) })
            }
        )
        val a = planToIcs(first, PlanToIcsOptions(now = "2026-07-13T00:00:00Z"))
        val b = planToIcs(replanned, PlanToIcsOptions(now = "2026-08-01T09:00:00Z"))
        assertEquals(uids(a), uids(b), "calendar apps update the events instead of duplicating them")
        assertTrue(uids(a).all { Regex("^UID:p1-\\d{8}-\\d@stride$").matches(it) }, uids(a).first())
        assertEquals(uids(a).size, uids(a).toSet().size, "UIDs are unique")
        assertTrue(unfold(b).contains("DTSTAMP:20260801T090000Z"))
        assertTrue(unfold(b).contains("(revised)"))
    }

    @Test
    fun foldingNeverSplitsAUtf8Character() {
        val line = "SUMMARY:" + "5 × 1 km I – easy · café 🏃 ".repeat(12)
        val folded = foldIcsLine(line)
        val physical = folded.split("\r\n")
        assertTrue(physical.size > 1)
        physical.forEachIndexed { i, l ->
            assertTrue(l.toByteArray(Charsets.UTF_8).size <= 75, "line $i is at most 75 octets")
            if (i > 0) assertTrue(l.startsWith(" "), "continuations start with a space")
            // Every physical line is valid UTF-8 on its own: nothing was split mid-character.
            val decoder = Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
            decoder.decode(ByteBuffer.wrap(l.toByteArray(Charsets.UTF_8)))
        }
        assertEquals(line, folded.replace("\r\n ", ""))
    }

    @Test
    fun textValuesAreEscaped() {
        assertEquals("a\\\\b\\;c\\,d\\ne\\nf\\ng", escapeIcsText("a\\b;c,d\r\ne\rf\ng"))
        val session = WorkoutSuggestion(
            type = WorkoutType.EASY,
            title = "Easy, then; more",
            description = "Line one\nLine two",
            rationale = "Because",
            targetDistanceM = 8000.0
        )
        val plan = TrainingPlan(
            id = "odd id/1",
            createdAt = "2027-01-01T08:00:00.000Z",
            goal = RaceGoal(distance = RaceDistance.FIVE_K, preferences = null),
            startDate = "2027-01-04",
            weeks = listOf(PlanWeek(1, PlanPhase.BASE, "base", days = listOf(PlanDay(day = 3, sessions = listOf(session)))))
        )
        val ics = unfold(planToIcs(plan, PlanToIcsOptions(units = Units.IMPERIAL)))
        assertTrue(ics.contains("SUMMARY:Easy\\, then\\; more · 5.0 mi"), ics)
        assertTrue(ics.contains("DESCRIPTION:Line one\\nLine two\\n\\nDistance: 5.0 mi"), ics)
        assertTrue(ics.contains("UID:odd-id-1-20270106-1@stride"), "day 3 of week 1 without a date; unsafe UID characters replaced")
        assertTrue(ics.contains("DTSTAMP:20270101T080000Z"), "defaults to the plan's createdAt")
        assertTrue(ics.contains("X-WR-CALNAME:Stride: 5k plan"))
    }
}
