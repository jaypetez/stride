package org.stride.core.shared.today

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant
import kotlinx.datetime.TimeZone
import org.stride.core.model.UnitSystem
import org.stride.core.science.calendar.weekStartOf
import org.stride.core.science.coach.IllnessKind
import org.stride.core.science.model.PlanProgress
import org.stride.core.science.model.PlanProgressEntry
import org.stride.core.science.model.PlanProgressSource
import org.stride.core.science.model.PlanSessionStatus
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.model.WorkoutType
import org.stride.core.science.plan.PainArea
import org.stride.core.science.plan.PainReport
import org.stride.core.science.plan.PainSeverity
import org.stride.core.science.plan.PlanDayRecord
import org.stride.core.science.plan.PlanWeekOutcome
import org.stride.core.science.plan.PlanWeekState
import org.stride.core.science.plan.PlannedSession
import org.stride.core.science.plan.planSessions
import org.stride.core.science.util.DateKeys
import org.stride.core.shared.metrics.PlanProgressRow
import org.stride.core.shared.plan.AdaptRows
import org.stride.core.shared.plan.AdaptState
import org.stride.core.shared.plan.NotJudged
import org.stride.core.shared.plan.PlanDayLog
import org.stride.core.shared.plan.SessionState
import org.stride.core.shared.plan.fair
import org.stride.core.shared.plan.forRuns
import org.stride.core.shared.review.ReviewRequest
import org.stride.core.shared.review.ReviewSession
import org.stride.core.shared.runs.RunDetailRows
import org.stride.core.shared.runs.RunDetails
import org.stride.core.shared.runs.RunsListRequest
import org.stride.core.shared.runs.fair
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

    /** Run 77 did a part of [session]. */
    private fun partly(session: PlannedSession) = PlanProgress(
        plan.id,
        updatedAt = "",
        entries = listOf(
            PlanProgressEntry(
                session.key,
                session.date,
                session.index,
                PlanSessionStatus.PARTIAL,
                activityId = "77",
                source = PlanProgressSource.MATCHER
            )
        )
    )

    /** What the week review of [ranToday] says of today's session and of its run; null when it does not name the session. */
    private var reviewed: List<String?>? = null

    /** #1320: today was eased by [c], the runner did the shorter run and synced: what Plan, the runs list and the run page say. */
    private fun ranToday(c: Case, before: PlanDayLog = PlanDayLog()): List<Any?> {
        val session = planSessions(plan).first { it.date == DAY }
        val run = rows.activities.last { it.sport.isRun }.copy(id = 77, startEpochSec = Instant.parse("${DAY}T06:00:00Z").epochSeconds)
        val entry = short.copy(sessionKey = session.key, date = DAY, sessionIndex = session.index, activityId = "77")
        val log = read(PlanDayLog(), c.steps, rows = rowsOf(c)).noted(before)
        val synced = rowsOf(c).let { it.copy(activities = it.activities + run, entries = it.entries + entry) }
        val request = RunsListRequest(synced.activities, progress = synced.entries, zone = "UTC")
        val answers = kept(c.steps)
        val list = runsList(request, plan) { answers.forRuns(it, log, DAY, request.activities, TimeZone.UTC) }
        val progress = partly(session)
        val not = answers.notJudged(log, DAY, request.activities, TimeZone.UTC)
        val page = RunDetailRows(run, TimeZone.UTC, plan = plan, progress = progress).fair(not, log, DAY)
        val model = RunDetails.build(page, UnitSystem.METRIC)
        assertEquals(model.session == null, model.execution == null)
        val state = read(log, c.steps, rows = synced).planSession(session.key)?.state
        val day = DayRequest(stateJson, synced, DAY, "${DAY}T07:00:00Z", "UTC")
        val review = ReviewSession(ReviewRequest(day), AdaptState(), plan, answers, imperial = false, log)
        review.addRun(run.id, streams = null, laps = emptyList())
        val row = review.week(null).review.keySessions.firstOrNull { it.key == session.key }
        reviewed = row?.let { listOf(it.stateText, it.resultStatusText) }
        return listOf(state, list.rows.first { it.id == 77L }.session, model.session?.statusText)
    }

    @Test
    fun aRunOfTodayIsNotHeldAgainstTheHarderSessionOfAnEasedDay() {
        val partly = "Partly done"
        assertEquals(listOf(SessionState.PARTLY_DONE, partly, partly), ranToday(cases.getValue("a normal day")), "an ordinary day")
        assertEquals(partly, reviewed?.first())
        assertNotNull(reviewed?.last(), "how the run went")
        for (name in listOf("a hard day eased by the readings", "a head cold", "mild pain and tired")) {
            assertEquals(listOf(SessionState.DONE, null, null), ranToday(cases.getValue(name)), name)
            assertTrue(reviewed == null || reviewed == listOf("Done", null), "$name: $reviewed")
        }
        // Eased this morning, and nothing eases it any more: the review names the hard session again.
        val noted = PlanDayLog(excused = setOf(DAY))
        assertEquals(listOf(SessionState.DONE, null, null), ranToday(cases.getValue("a normal day"), noted))
        assertEquals(listOf("Done", null), reviewed)
    }

    /** A warm-up on the day of a held race must not read as the race being run. */
    @Test
    fun aRaceRunInPartOnAHeldDayIsNotDone() {
        val race = planSessions(plan).first { it.session.type == WorkoutType.RACE }
        val progress = partly(race)
        val not = NotJudged.of(setOf(race.date), race.date, mapOf("77" to race.date))
        assertEquals(progress, progress.fair(not, PlanDayLog(), race.date, plan))
        assertEquals(emptyList(), progress.forRuns(not, PlanDayLog(), race.date).entries)
        // The day is not over: the week review does not leave it out yet.
        assertTrue(progress.entries.single() !in not)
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

    /** Both apps note the days first when the answers are deleted: the week is over and synced, and is judged for good then. */
    @Test
    fun deletingTheAnswersDoesNotMakeTheDaysTheyHeldMissed() {
        val days = DateKeys.eachDay("2026-11-30", "2026-12-06").map {
            PlanDayRecord(it, missed = if (it in "2026-12-01".."2026-12-02") 1 else 0, open = 0)
        }
        val log = PlanDayLog(days = days, since = "2026-09-01", syncedOn = DAY)
        fun PlanDayLog.deleted() = forgetting(null, null, DAY, emptySet(), all = true)
        val stopped = PainReport(PainArea.KNEE, PainSeverity.MILD, changesStride = false, note = "severe pain at night")
        val answers = mapOf(
            "fever" to CheckInAnswers().ill(IllnessKind.SYSTEMIC, "2026-12-01", at = 0),
            "pain" to CheckInAnswers().sore(stopped, "2026-11-30")
        )
        for ((name, kept) in answers) {
            // Of the week only how it went is left. This week's dates stay, as the question before deleting says: the stop holds
            // until the next answer, the fever was over by then.
            val thisWeek = if (name == "pain") DateKeys.eachDay("2026-12-07", "2026-12-09").toSet() else emptySet()
            val left = log.copy(days = emptyList(), excused = thisWeek, weeks = listOf(week(PlanWeekState.KEPT)))
            assertEquals(left, kept.heldInto(log, DAY).deleted(), name)
        }
        assertEquals(listOf(week(PlanWeekState.NOT_KEPT)), log.deleted().weeks, "without an answer")
    }

    private fun week(state: PlanWeekState) = PlanWeekOutcome("2026-11-30", state)
}
