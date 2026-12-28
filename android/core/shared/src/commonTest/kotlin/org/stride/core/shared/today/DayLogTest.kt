package org.stride.core.shared.today

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.datetime.TimeZone
import org.stride.core.science.calendar.weekStartOf
import org.stride.core.science.coach.IllnessKind
import org.stride.core.science.model.PlanSessionStatus
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.plan.PainArea
import org.stride.core.science.plan.PainReport
import org.stride.core.science.plan.PainSeverity
import org.stride.core.science.plan.PlanWeekOutcome
import org.stride.core.science.plan.PlanWeekState
import org.stride.core.shared.metrics.PlanProgressRow
import org.stride.core.shared.plan.AdaptRows
import org.stride.core.shared.plan.AdaptState
import org.stride.core.shared.plan.PlanDayLog
import org.stride.core.shared.plan.SessionState
import org.stride.core.shared.runs.RunsListRequest
import org.stride.core.shared.runs.runsList

/** What the log of the plan's days does to the pages of the plan and the runs (#1311), and how a day gets into it. */
internal class DayLogTest : DayGoldenCases() {
    /** The last session done before today, now run in part, and the one before it, now missed. */
    private val short: PlanProgressRow
    private val missed: PlanProgressRow
    private val shortRows: AdaptRows

    init {
        val done = rows.entries.filter { it.activityId != null && it.date < DAY }.sortedByDescending { it.date }
        short = done[0].copy(status = PlanSessionStatus.PARTIAL.name.lowercase())
        missed = done[1].copy(status = PlanSessionStatus.MISSED.name.lowercase(), activityId = null, actualDistanceM = null)
        val changed = listOf(short, missed).associateBy { it.sessionKey }
        shortRows = rows.copy(entries = rows.entries.map { changed[it.sessionKey] ?: it })
    }

    private fun read(
        log: PlanDayLog?,
        steps: List<CheckInStep> = emptyList(),
        saved: TrainingPlan? = plan,
        today: String = DAY,
        rows: AdaptRows = shortRows
    ): DayReader {
        val answers = CheckInAnswers.read(kept(steps).stored)
        return DayReader(today, saved, answers, imperial = false) {
            DaySession(DayRequest(stateJson, rows, today, "${today}T07:00:00Z", "UTC"), AdaptState(), saved, answers, imperial = false, log)
        }
    }

    private fun DayReader.state(row: PlanProgressRow) = assertNotNull(planSession(row.sessionKey)).state

    private fun DayReader.states() = listOf(short, missed).map { state(it) }

    @Test
    fun nothingCountsAgainstTheRunnerOnAnEasedDay() {
        for (log in listOf(null, PlanDayLog())) {
            assertEquals(listOf(SessionState.PARTLY_DONE, SessionState.MISSED), read(log).states(), "$log")
        }
        val eased = read(PlanDayLog(excused = setOf(short.date, missed.date)))
        assertEquals(listOf(SessionState.DONE, SessionState.PLANNED), eased.states())
        // What was run still counts.
        val number = assertNotNull(eased.planWeek(null)).weekNumber
        for (week in 1..number) {
            assertEquals(read(null).planWeek(week)?.totals, eased.planWeek(week)?.totals, "week $week")
        }
        // The check-ins kept say so too, before any log was.
        val fever = listOf(CheckInStep(short.date, CheckInStep.Act.ILLNESS, symptom = IllnessKind.ABOVE_NECK))
        assertEquals(SessionState.DONE, read(PlanDayLog(), fever).state(short))
    }

    /** A week the log no longer tells of is not judged, whether or not a day of it was eased. */
    @Test
    fun aForgottenWeekCountsAgainstNobody() {
        val monday = weekStartOf(short.date)
        val settled = PlanDayLog(weeks = listOf(PlanWeekOutcome(monday, PlanWeekState.NOT_KEPT)))
        // Neither "Partly done" nor "Done" (#1316), and what was run still counts.
        assertEquals(SessionState.PLANNED, read(settled).state(short))
        assertEquals(short.activityId, assertNotNull(read(settled).planSession(short.sessionKey)).matchedRunId)
        for (week in 1..assertNotNull(read(settled).planWeek(null)).weekNumber) {
            assertEquals(read(null).planWeek(week)?.totals, read(settled).planWeek(week)?.totals, "week $week")
        }
    }

    @Test
    fun aRunOfAnEasedDayHasNoMarkInTheList() {
        val request = RunsListRequest(rows.activities, progress = shortRows.entries, zone = "UTC")
        fun mark(kept: CheckInAnswers, log: PlanDayLog): String? {
            val list = runsList(request, plan) { kept.forRuns(it, log, DAY, request.activities, TimeZone.UTC) }
            return list.rows.first { it.id.toString() == short.activityId }.session
        }
        assertEquals("Partly done", mark(CheckInAnswers(), PlanDayLog()))
        assertNull(mark(CheckInAnswers(), PlanDayLog(excused = setOf(short.date))))
        val settled = PlanWeekOutcome(weekStartOf(short.date), PlanWeekState.NOT_KEPT)
        assertNull(mark(CheckInAnswers(), PlanDayLog(weeks = listOf(settled))), "a week the log no longer tells of")
    }

    @Test
    fun todayIsNotedOnlyWhenItIsKnown() {
        val fever = listOf(ill(IllnessKind.SYSTEMIC))
        val log = read(PlanDayLog(), fever).noted(PlanDayLog())
        assertTrue(DAY in log.excused, "${log.excused}")
        assertEquals(DAY, log.since)
        assertEquals(log, read(log, fever).noted(log))
        assertTrue(DAY !in read(PlanDayLog()).noted(PlanDayLog()).excused)
        // Without a plan nothing was asked, and a day that cannot be worked out says nothing of one.
        assertEquals(PlanDayLog(), read(PlanDayLog(), fever, saved = null).noted(PlanDayLog()))
        assertEquals(PlanDayLog(), read(PlanDayLog(), fever, rows = rows.copy(recovery = null)).noted(PlanDayLog()))
    }

    @Test
    fun theDaysAPainAnswerHeldAreKeptBeforeItIsReplaced() {
        fun sore(severity: PainSeverity, note: String? = null) = PainReport(PainArea.KNEE, severity, changesStride = false, note = note)
        val monday = "2026-11-30"
        val rested = setOf(monday, "2026-12-01", "2026-12-02", "2026-12-03")
        val none = PlanDayLog()
        val stopped = sore(PainSeverity.MILD, note = "severe pain at night")
        // What "nothing hurts" keeps by itself: the day it hurt, and every day of a stop.
        for ((report, left) in listOf(sore(PainSeverity.SEVERE) to setOf(monday), stopped to rested)) {
            val before = CheckInAnswers().sore(report, monday)
            val log = before.heldInto(none, "2026-12-04")
            assertEquals(PlanDayLog(excused = rested, since = "2026-12-04"), log)
            assertEquals(log, before.heldInto(log, "2026-12-04"))
            assertEquals(left, before.sore(sore(PainSeverity.NONE), "2026-12-04").heldBefore("2026-12-10"))
        }
        // The day of the answer is still open, a corrected answer held no day, and the days are kept for eight weeks.
        assertEquals(none, CheckInAnswers().sore(sore(PainSeverity.SEVERE), monday).heldInto(none, monday))
        assertEquals(none, CheckInAnswers().heldInto(none, monday))
        val stop = CheckInAnswers().sore(stopped, monday)
        assertEquals("2027-01-04", stop.heldInto(none, "2027-03-01").excused.min())
    }
}
