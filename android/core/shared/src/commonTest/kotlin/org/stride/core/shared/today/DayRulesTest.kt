package org.stride.core.shared.today

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.serialization.builtins.ListSerializer
import org.stride.core.model.DailyLoadPoint
import org.stride.core.model.DailyWellness
import org.stride.core.science.coach.IllnessKind
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.model.WorkoutSuggestion
import org.stride.core.science.model.WorkoutType
import org.stride.core.science.plan.PAIN_STOP_DAYS
import org.stride.core.science.plan.PainSeverity
import org.stride.core.science.plan.PlanGuardrailContext
import org.stride.core.science.plan.TodayAdaptation
import org.stride.core.science.plan.isPlannedQuality
import org.stride.core.science.wellness.SelfReport
import org.stride.core.shared.coach.ReadinessFacts
import org.stride.core.shared.morning.MorningReport
import org.stride.core.shared.morning.morningReport
import org.stride.core.shared.plan.AdaptPlan
import org.stride.core.shared.plan.AdaptState
import org.stride.core.shared.plan.AdaptWellnessRow
import org.stride.core.shared.plan.ManualReplan
import org.stride.core.shared.plan.PlanAdapt
import org.stride.core.shared.plan.WatchSession
import org.stride.core.shared.plan.sources
import org.stride.core.shared.widget.TodayWidget
import org.stride.core.shared.widget.widget

/** What holds on every day of [DayGoldenCases]: a stop stays one, a check-in never makes a day harder, and nothing tells why. */
internal class DayRulesTest : DayGoldenCases() {
    /** The next days, a restart (every read starts from the texts), a new plan, one from an undo and no plan end no stop. */
    @Test
    fun aStopOutlastsEverythingButItsOwnEnd() {
        val stops = listOf(
            listOf(ill(IllnessKind.CARDIAC)),
            listOf(ill(IllnessKind.CARDIAC), ill(IllnessKind.NONE)),
            listOf(sore(PainSeverity.MILD, "severe pain at night")),
            listOf(CheckInStep(DAY, CheckInStep.Act.DAMAGED, stored = "not a check-in"))
        )
        val plans = listOf(plan, plan.copy(id = "new"), plan.copy(replannedFrom = DAY, replanReason = "undone"), null)
        for (steps in stops) {
            for (saved in plans) {
                for (n in listOf(0, 1, 30)) {
                    val day = read(Case(day(n), steps, selfReports = great), saved)
                    assertEquals(TodayAnswerKind.HALTED, day.report().answer.kind, "$steps, ${saved?.id}, $n days on")
                    assertStopped(day, "$steps, ${saved?.id}, $n days on", day(n))
                }
            }
        }
    }

    /**
     * "Re-plan now" under a pain answer: the saved plan gets nothing longer or hard on a held day, and the answer goes on
     * resting and easing the days of the new plan wherever it is drawn, for as long as it counts.
     */
    @Test
    fun aNewPlanEndsNoPainAnswer() {
        for (severity in listOf(PainSeverity.MILD, PainSeverity.MODERATE, PainSeverity.SEVERE)) {
            val kept = CheckInAnswers.read(kept(listOf(sore(severity))).stored)
            val stored = AdaptPlan(plan, PlanGuardrailContext())
            val inputs = PlanAdapt.inputs(plan, rows.sources(plan, DAY, TimeZone.UTC), DAY, "${DAY}T07:00:00Z")
            val held = kept.heldDays(DAY, plan)
            val new = assertIs<ManualReplan.Replanned>(PlanAdapt.replanNow(stored, inputs, null, DAY, held), "$severity").next
            val state = AdaptState(new.context, new.log)
            val day = DayReader(DAY, new.plan, kept, imperial = false) {
                DaySession(DayRequest(stateJson, rows, DAY, "${DAY}T07:00:00Z", "UTC"), state, new.plan, kept, imperial = false)
            }
            val was = golden.sessions(plan)
            val heldDates = was.keys.filter { date -> held.any { date in it.from..it.to } }
            assertTrue(heldDates.isNotEmpty(), "$severity")
            fun List<WorkoutSuggestion>.length() = sumOf { it.targetDurationSec ?: 0.0 }
            for (p in listOf(new.plan, day.plan, day.exportedPlan())) {
                val now = golden.sessions(assertNotNull(p, "$severity"))
                for (date in heldDates) {
                    assertTrue(now.getValue(date).none(::isPlannedQuality), "$severity: $date")
                    assertTrue(now.getValue(date).length() <= was.getValue(date).length(), "$severity: $date")
                }
            }
            if (severity != PainSeverity.SEVERE) continue
            assertEquals(TodayAnswerKind.REST, day.report().answer.kind)
            for (p in listOf(day.plan, day.exportedPlan())) {
                val now = golden.sessions(assertNotNull(p))
                for (n in 0 until PAIN_STOP_DAYS) assertTrue(now.getValue(day(n)).all { it.type == WorkoutType.REST }, day(n))
            }
        }
    }

    /** Good readings and a good self report change nothing a check-in holds. */
    @Test
    fun feelingGreatLiftsNoHold() {
        for ((name, c) in cases.filter { it.value.steps.isNotEmpty() }) {
            val was = read(c.copy(selfReports = emptyList()))
            val now = read(c.copy(selfReports = listOf(SelfReport(c.today, 5, 1, 1))))
            assertEquals(was.report().answer.session, now.report().answer.session, name)
            assertEquals(was.report().answer.kind, now.report().answer.kind, name)
            assertEquals(was.report().checkIn, now.report().checkIn, name)
            assertEquals(was.plan, now.plan, name)
            assertEquals(was.exportedPlan(), now.exportedPlan(), name)
            assertEquals(was.watchWeek(), now.watchWeek(), name)
        }
    }

    /** The coach's facts never hold the runner's own answers, and no readiness while a check-in counts. */
    @Test
    fun theCoachHearsNoAnswer() {
        val low = listOf(SelfReport(DAY, energy = 1, soreness = 5, stress = 5))
        val plain = read(Case(DAY))
        val told = read(Case(DAY, selfReports = low))
        assertNotNull(told.report().readiness?.selfReport)
        val facts = golden.tree(ReadinessFacts.serializer(), told.coachReadiness()).toString()
        for (word in listOf("self_report", "energy", "sore")) assertFalse(word in facts.lowercase(), facts)
        assertNotNull(plain.coachReadiness())
        for ((name, c) in cases.filter { it.value.steps.isNotEmpty() }) assertNull(read(c).coachReadiness(), name)
    }

    /** Nothing that leaves the app says what was answered (ADR 0011). */
    @Test
    fun nothingOutsideTheAppSaysWhy() {
        val words = Regex(
            """\b(pain|knee|fever|ill|illness|sick|cold|symptoms?|clinician|chest|cardiac|sore\w*|energy|hurts?)\b""",
            RegexOption.IGNORE_CASE
        )
        for ((name, c) in cases) {
            for (reports in listOf(c.selfReports, listOf(SelfReport(c.today, 1, 5, 5)))) {
                val day = read(c.copy(selfReports = reports))
                val outside = mapOf(
                    "widget" to golden.tree(TodayWidget.serializer(), day.widget()).toString(),
                    "morning report" to golden.tree(MorningReport.serializer(), day.morningReport()).toString(),
                    "calendar" to day.ics("UTC", NOW).orEmpty(),
                    "export" to golden.tree(TrainingPlan.serializer(), day.exportedPlan()).toString(),
                    "watch" to golden.tree(ListSerializer(WatchSession.serializer()), day.watchWeek()).toString(),
                    "coach" to day.coachPlanFacts()?.toJson().orEmpty()
                )
                for ((where, text) in outside) assertNull(words.find(text)?.value, "$name, $where")
            }
        }
    }

    /** No case has more or harder running today than the normal day. */
    @Test
    fun noDayIsHarderThanThePlan() {
        for ((name, c) in cases.filter { it.value.plan }) {
            val planned = golden.sessions(planOf(c))
            val day = read(c)
            val held = day.report().raceHeld || day.report().answer.kind == TodayAnswerKind.HALTED
            for ((date, now) in golden.sessions(day.plan ?: continue)) {
                val was = planned.getValue(date)
                val at = "$name: $date"
                assertTrue(runSeconds(now) <= runSeconds(was), at)
                assertTrue(now.count(::isPlannedQuality) <= was.count(::isPlannedQuality), at)
                if (was.any { it.type == WorkoutType.RACE }) assertRaceNoHarder(now, was, held, at)
            }
        }
    }

    /** Without a race's own time: a slower race takes longer, so [assertRaceNoHarder] compares its pace. */
    private fun runSeconds(sessions: List<WorkoutSuggestion>) =
        sessions.filter { it.type != WorkoutType.RACE }.sumOf { it.targetDurationSec ?: 0.0 }

    /** The same sessions, with the race over its distance and at no faster pace; without one only while a check-in or a stop holds it. */
    private fun assertRaceNoHarder(now: List<WorkoutSuggestion>, was: List<WorkoutSuggestion>, held: Boolean, at: String) {
        assertEquals(was.map { it.type }, now.map { it.type }, at)
        for ((race, saved) in now.zip(was).filter { (s, _) -> s.type == WorkoutType.RACE }) {
            val pace = race.targetPaceSecPerKm
            if (pace == null) {
                assertTrue(held, "$at: the race lost its pace")
            } else {
                assertEquals(saved.targetDistanceM, race.targetDistanceM, at)
                assertTrue(pace >= assertNotNull(saved.targetPaceSecPerKm), at)
            }
        }
    }

    /** What fails is a stop that quotes nothing, with the answers still there; a plan that fails too is not shown. */
    @Test
    fun whatFailsIsAStop() {
        val day = read(cases.getValue("a plan state that cannot be read"))
        assertEquals(listOf(DAY_UNREADABLE), day.report().answer.messages)
        assertTrue(day.report().checkIn.planUnreadable)
        assertFalse(day.report().checkIn.unreadable)
        assertNull(day.report().readiness)
        assertTrue(day.streamIds.isEmpty())
        val ill = read(cases.getValue("a plan state that cannot be read, after a fever")).report()
        assertEquals(IllnessKind.SYSTEMIC, ill.checkIn.symptom)
        assertEquals(TodayAnswerKind.HALTED, ill.answer.kind)

        val broken = plan.copy(startDate = "never", weeks = plan.weeks.map { w -> w.copy(days = w.days.map { it.copy(date = null) }) })
        val state = AdaptState()
        val none = DayReader(DAY, broken, CheckInAnswers(), imperial = false) {
            DaySession(DayRequest(null, rows, DAY, NOW, "UTC"), state, broken, CheckInAnswers(), imperial = false)
        }
        assertEquals(TodayAnswerKind.HALTED, none.report().answer.kind)
        // The rows were read, only the plan's view of today fails: a page of a past run gives no advice either.
        assertTrue(none.streamIds.isNotEmpty())
        assertStopped(none, "a plan that cannot be read")
    }

    /** A request that is half filled or about two days is a stop, not a guess. */
    @Test
    fun aRequestThatDoesNotFitIsAStop() {
        val whole = DayRequest(stateJson, rows, DAY, NOW, "UTC")
        fun read(request: DayRequest) = DayReader(DAY, plan, CheckInAnswers(), imperial = false) {
            DaySession(request, AdaptState(), plan, CheckInAnswers(), imperial = false)
        }
        assertEquals(TodayAnswerKind.SESSION, read(whole).report().answer.kind)
        val wrong = mapOf(
            "the clock is a day on" to whole.copy(now = "${day(1)}T07:00:00Z"),
            "the clock does not read" to whole.copy(now = "$DAY, early"),
            "all of it is a day on" to whole.copy(today = day(1), now = "${day(1)}T07:00:00Z"),
            "an unknown zone" to whole.copy(zone = "Mars/Olympus"),
            "no zone" to whole.copy(zone = ""),
            "no wellness days" to whole.copy(rows = rows.copy(recovery = null)),
            "no activity loads" to whole.copy(rows = rows.copy(loads = null))
        )
        for ((what, request) in wrong) {
            val day = read(request)
            assertEquals(TodayAnswerKind.HALTED, day.report().answer.kind, what)
            assertEquals(listOf(DAY_UNREADABLE), day.report().answer.messages, what)
            assertStopped(day, what)
        }
    }

    /** A bad night with a normal resting HR: iOS's Today, widget and morning report ease the day as the check-in sheet does. */
    @Test
    fun todayOnIosEasesWhatTheSheetEases() {
        val usual = assertNotNull(rows.recovery.orEmpty().last { it.date < DAY && it.restingHr != null }.restingHr)
        val night = DailyWellness(DAY, restingHr = usual, hrvLastNightMs = 25.0, sleepSec = 14_400)
        val with = rowsOf(Case(DAY, reading = night))
        val inputs = PlanAdapt.inputs(plan, with.sources(plan, DAY, TimeZone.UTC), DAY, NOW)
        val sheet = PlanAdapt.view(AdaptPlan(plan, PlanGuardrailContext()), inputs, null, DAY, NOW).today.orEmpty()
        assertTrue(sheet.none(::isPlannedQuality), "the sheet eases it")
        val session = TodaySession(
            TodayRequest(
                activities = with.activities,
                loads = with.loads.orEmpty().map { ActivityLoad(it.activityId, it.load) },
                profile = with.profile,
                dailyLoads = with.dailyLoads.map { DailyLoadPoint(it.date, it.load, it.ctl, it.atl, it.tsb) },
                wellness = with.recovery.orEmpty(),
                progress = with.entries,
                planState = stateJson,
                today = DAY,
                now = NOW,
                zone = "UTC"
            ),
            plan
        )
        val card = assertNotNull(session.data.plan)
        assertEquals(sheet, card.todaySessions)
        assertTrue(card.planned.isNotEmpty(), "and says what was planned")
        assertTrue(card.sessions.all { it in session.widget(imperial = false).answer }, session.widget(imperial = false).answer)
        assertTrue(card.sessions.all { it in session.morningReport(imperial = false).body }, session.morningReport(imperial = false).body)
    }

    /** With readings missing, the score iOS moved to never allows a run the older one did not. */
    @Test
    fun missingReadingsNeverAllowMore() {
        val season = rows.recovery.orEmpty()
        val missing: Map<String, (DailyWellness) -> DailyWellness?> = mapOf(
            "none" to { null },
            "today" to { w -> w.takeIf { it.date != DAY } },
            "resting HR" to { w -> w.copy(restingHr = null) },
            "HRV and sleep" to { w -> w.copy(hrvLastNightMs = null, hrvWeeklyAvgMs = null, sleepSec = null, sleepScore = null) },
            "all but a week" to { w -> w.takeIf { it.date > day(-7) } },
            "nothing" to { w -> w },
            "a raised resting HR alone" to { w ->
                w.copy(restingHr = if (w.date > day(-3)) 70 else w.restingHr, hrvLastNightMs = null, hrvWeeklyAvgMs = null, sleepSec = null)
            }
        )
        val stored = AdaptPlan(plan, PlanGuardrailContext())
        for ((what, keep) in missing) {
            val left = season.mapNotNull(keep)
            val old = rows.copy(
                wellness = left.mapNotNull { w -> w.restingHr?.let { AdaptWellnessRow(w.date, it) } },
                recovery = null,
                loads = null
            )
            for (n in 0..6) {
                val (v1, v2) = listOf(old, old.copy(recovery = left, loads = rows.loads)).map {
                    val inputs = PlanAdapt.inputs(plan, it.sources(plan, day(n), TimeZone.UTC), day(n), "${day(n)}T07:00:00Z")
                    PlanAdapt.view(stored, inputs, null, day(n), "${day(n)}T07:00:00Z")
                }
                val at = "$what missing, $n days on"
                fun seconds(view: TodayAdaptation) = view.today.orEmpty().sumOf { it.targetDurationSec ?: 0.0 }
                assertTrue(v2.today.orEmpty().count(::isPlannedQuality) <= v1.today.orEmpty().count(::isPlannedQuality), at)
                assertTrue(seconds(v2) <= seconds(v1) + 5, at)
                assertEquals(v1.halted, v2.halted, at)
            }
        }
    }

    /** A warm-up on race day is not the race: with a day of pain in the plan the race stays held (#1275). */
    @Test
    fun aWarmUpLeavesTheRaceHeld() {
        val race = rows.activities.last().copy(
            id = 99,
            startEpochSec = LocalDate.parse(raceDay).toEpochDays() * SECONDS_PER_DAY + 3_600,
            distanceM = 2_000.0,
            movingTimeSec = 720.0,
            durationSec = 720.0
        )
        val entry = rows.entries.last().copy(
            planId = plan.id,
            sessionKey = "$raceDay.0",
            date = raceDay,
            sessionIndex = 0,
            status = "completed",
            activityId = "99",
            actualDistanceM = 2_000.0,
            actualDurationSec = 720.0
        )
        val with = rows.copy(activities = rows.activities + race, entries = rows.entries + entry)
        for (step in listOf(ill(IllnessKind.ABOVE_NECK), sore(PainSeverity.MILD))) {
            val answers = kept(listOf(step.copy(today = raceDay)))
            val state = AdaptState()
            val day = DayReader(raceDay, plan, answers, imperial = false) {
                DaySession(DayRequest(null, with, raceDay, "${raceDay}T07:00:00Z", "UTC"), state, plan, answers, imperial = false)
            }
            val report = day.report()
            assertTrue(report.raceHeld, "$step")
            assertFalse(report.raceRun, "$step")
            assertTrue(report.noRacing, "$step")
            assertTrue(day.watchWeek().none { it.date == raceDay }, "$step")
        }
    }
}
