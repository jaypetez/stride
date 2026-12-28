package org.stride.core.shared.today

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import org.stride.core.model.CheckInSymptom
import org.stride.core.science.coach.IllnessKind
import org.stride.core.science.model.PlanSessionStatus
import org.stride.core.science.model.WorkoutSuggestion
import org.stride.core.science.model.WorkoutType
import org.stride.core.science.plan.planSessions
import org.stride.core.science.util.DateKeys
import org.stride.core.shared.metrics.SyncRecomputeGolden
import org.stride.core.shared.morning.GENERIC_TITLE
import org.stride.core.shared.morning.morningReport
import org.stride.core.shared.plan.PlanModels
import org.stride.core.shared.widget.TodayWidget
import org.stride.core.shared.widget.TodayWidgetKind
import org.stride.core.shared.widget.widget

/** Today, its widget, the Siri answer and the morning report after today's check-in (#1129, #1130). */
class TodayCheckInTest {
    private val paused = "Coaching is paused today. Open Stride to see why."

    /** The kept text after answering [symptom] on [day]. */
    private fun answered(symptom: CheckInSymptom?, day: String = TodayGolden.request().today) =
        symptom?.let { KeptCheckIn.of(null, day).answered(it) }

    private fun session(symptom: CheckInSymptom?) =
        TodaySession(TodayGolden.request().copy(checkIn = answered(symptom)), SyncRecomputeGolden.plan)

    /** As [session], before the demo runner's run today: the illness rules leave a session already run alone. */
    private fun sessionBeforeTheRun(symptom: CheckInSymptom?): TodaySession {
        val request = TodayGolden.request()
        val progress = request.progress.filterNot { it.date == request.today }
        return TodaySession(request.copy(checkIn = answered(symptom), progress = progress), SyncRecomputeGolden.plan)
    }

    private fun workout(type: WorkoutType, minutes: Int?) = WorkoutSuggestion(
        type = type,
        title = "Suggested session",
        description = "",
        rationale = "",
        targetDurationSec = minutes?.let { it * 60.0 }
    )

    @Test
    fun aCardiacStopSuggestsNoWorkoutAnywhere() {
        val stopped = session(CheckInSymptom.CARDIAC)
        val screen = stopped.screen(imperial = false)
        assertNull(screen.nextWorkout)
        val plan = assertNotNull(screen.plan)
        assertTrue(plan.halted)
        assertTrue(plan.sessions.isEmpty() && plan.planned.isEmpty())
        assertTrue(plan.reasons.any { "clinician" in it }, "${plan.reasons}")

        val widget = stopped.widget(imperial = false)
        assertEquals(TodayWidgetKind.HALTED.wire, widget.kind)
        assertTrue(widget.sessions.isEmpty() && widget.planned.isEmpty())
        assertEquals(paused, widget.answer)
        // The snapshot is on the home and lock screen and in a file: it never says what was answered.
        val snapshot = Json.encodeToString(TodayWidget.serializer(), widget).lowercase()
        val symptoms = listOf("symptom", "chest", "pain", "dizz", "faint", "heart", "clinician", "medical", "serious")
        assertEquals(emptyList(), symptoms.filter { it in snapshot })
        assertTrue(stopped.morningReport(imperial = false).body.endsWith(paused))
    }

    @Test
    fun aFeverRestsEverywhere() {
        val ill = sessionBeforeTheRun(CheckInSymptom.SYSTEMIC)
        val screen = ill.screen(imperial = false)
        assertNull(screen.nextWorkout)
        val plan = assertNotNull(screen.plan)
        assertEquals(false, plan.halted)
        assertTrue(plan.sessions.isEmpty())
        assertTrue(plan.planned.isNotEmpty())
        assertEquals(TodayWidgetKind.REST.wire, ill.widget(imperial = false).kind)
        assertTrue(ill.morningReport(imperial = false).body.endsWith("Today: rest day."))
    }

    @Test
    fun aFeverKeepsTheSessionAlreadyRunToday() {
        val ill = session(CheckInSymptom.SYSTEMIC).screen(imperial = false)
        assertNull(ill.nextWorkout)
        assertEquals(session(null).screen(imperial = false).plan?.sessions, ill.plan?.sessions)
        assertEquals(true, ill.plan?.alreadyRun, "a record, not something to do")
        assertNull(ill.plan?.noRace)
        assertEquals(false, session(null).screen(imperial = false).plan?.alreadyRun, "without a hold the card reads as before")
    }

    /** Outside the app too: said to be run, with nothing to follow, and no word of why. */
    @Test
    fun aRunBeforeTheCheckInIsNobodysNextRun() {
        val before = session(null)
        val titles = assertNotNull(before.data.plan).todaySessions.joinToString(" + ") { PlanModels.titleOf(it) }
        // The plan's own title is the steps, "7-8 × 2 min H w/1 min jg".
        assertTrue(titles.isNotEmpty() && "min" !in titles, titles)
        assertEquals(TodayWidgetKind.SESSION.wire, before.widget(imperial = false).kind)
        assertEquals(true, before.morningReport(imperial = false).planSession)
        for (symptom in listOf(CheckInSymptom.SYSTEMIC, CheckInSymptom.ABOVE_NECK)) {
            val held = session(symptom)
            val widget = held.widget(imperial = false)
            assertEquals(TodayWidgetKind.DONE.wire, widget.kind, "$symptom")
            assertEquals(emptyList(), widget.sessions, "$symptom: no pace and no steps")
            assertEquals("$titles.", widget.note, "$symptom")
            assertEquals("Already run today: $titles.", widget.answer, "$symptom")
            val report = held.morningReport(imperial = false)
            assertTrue(report.body.endsWith("sleep. Already run today: $titles."), "$symptom: ${report.body}")
            assertEquals(false, report.planSession, "$symptom")
        }
    }

    /** The demo plan's race day: the race stays in the plan, and no surface offers it while a check-in holds. */
    private fun raceDay(symptom: CheckInSymptom?, run: String? = null, share: Double = 0.45): TodaySession {
        val race = planSessions(SyncRecomputeGolden.plan).first { it.session.type == WorkoutType.RACE }
        val request = TodayGolden.request()
        val done = request.progress.first {
            it.date == request.today
        }.copy(sessionKey = race.key, date = race.date, sessionIndex = race.index, status = run.orEmpty()).let {
            // A race completed was run over its distance.
            val part = if (run == "partial") share else 1.0
            it.copy(actualDistanceM = assertNotNull(race.session.targetDistanceM) * part)
        }
        return TodaySession(
            request.copy(
                today = race.date,
                now = "${race.date}T12:00:00Z",
                checkIn = answered(symptom, race.date),
                progress = if (run != null) request.progress + done else request.progress
            ),
            SyncRecomputeGolden.plan
        )
    }

    @Test
    fun aRaceACheckInHoldsIsOfferedNowhere() {
        val offered = raceDay(null)
        assertTrue(offered.data.plan?.todaySessions.orEmpty().any { it.type == WorkoutType.RACE }, "it is race day")
        assertTrue("Do not race" !in offered.widget(imperial = false).answer + offered.morningReport(imperial = false).body)
        for (symptom in listOf(CheckInSymptom.SYSTEMIC, CheckInSymptom.ABOVE_NECK)) {
            // A warm-up jog can match the race in part: it is not the race.
            assertRaceHeld(raceDay(symptom), "$symptom")
            assertRaceHeld(raceDay(symptom, run = "partial"), "$symptom, after a warm-up")
            // Nor is a run a little short of it, whatever the matcher calls it (#1275).
            assertRaceHeld(raceDay(symptom, run = "partial", share = 0.9), "$symptom, most of the way")
        }
    }

    private fun assertRaceHeld(held: TodaySession, symptom: String) {
        val plan = assertNotNull(held.screen(imperial = false).plan)
        assertEquals(emptyList(), plan.sessions, symptom)
        assertEquals(false, plan.alreadyRun, "$symptom: nobody has run it")
        assertEquals(NO_RACE_FOR_NOW, plan.noRace, symptom)
        assertEquals(listOf("Race"), plan.planned, "$symptom: without the minutes to chase")
        val widget = held.widget(imperial = false)
        assertEquals(TodayWidgetKind.REST.wire, widget.kind, symptom)
        assertEquals(NO_RACE_FOR_NOW, widget.note, symptom)
        assertEquals("Today is a rest day. $NO_RACE_FOR_NOW", widget.answer, symptom)
        val report = held.morningReport(imperial = false)
        assertTrue(report.body.endsWith("Today: rest day. $NO_RACE_FOR_NOW"), "$symptom: ${report.body}")
        assertEquals(false, report.planSession, symptom)
    }

    @Test
    fun aRaceRunInPartIsStillHeldOnThePlanAndTheWatch() {
        val held = raceDay(CheckInSymptom.SYSTEMIC, run = "partial")
        val today = held.data.today
        val kept = KeptCheckIn.of(answered(CheckInSymptom.SYSTEMIC, today), today)
        val progress = assertNotNull(held.planProgress())
        assertTrue(progress.entries.any { it.date == today && it.status == PlanSessionStatus.PARTIAL })
        val day = assertNotNull(kept.over(SyncRecomputeGolden.plan, progress).days[today])
        assertTrue(day.now.all { it.type == WorkoutType.RACE && it.steps == null && it.targetPaceSecPerKm == null }, "${day.now}")
        assertTrue(kept.watchWeek(SyncRecomputeGolden.plan, progress).none { it.date == today })
        // An easy run cut short is a run: its day stays as it was.
        val demo = TodayGolden.request().today
        val cut = progress.copy(
            entries = progress.entries.map { if (it.date == demo) it.copy(status = PlanSessionStatus.PARTIAL) else it }
        )
        assertTrue(ranKeys(SyncRecomputeGolden.plan, cut).any { it.startsWith(demo) })
    }

    @Test
    fun aRaceAlreadyRunStaysAsItWasRun() {
        val plan = assertNotNull(raceDay(CheckInSymptom.SYSTEMIC, run = "completed").screen(imperial = false).plan)
        assertTrue(plan.alreadyRun)
        assertNull(plan.noRace)
        assertEquals(raceDay(null).screen(imperial = false).plan?.sessions, plan.sessions)
    }

    /** A race run at a low effort, or without heart rate, only matches in part: over its whole distance it is a race run. */
    @Test
    fun aRaceFinishedAtALowEffortIsARaceRun() {
        for (symptom in listOf(CheckInSymptom.SYSTEMIC, CheckInSymptom.ABOVE_NECK)) {
            val held = raceDay(symptom, run = "partial", share = 1.0)
            val plan = assertNotNull(held.screen(imperial = false).plan)
            assertTrue(plan.alreadyRun, "$symptom")
            assertNull(plan.noRace, "$symptom")
            assertEquals("Already run today: Race.", held.widget(imperial = false).answer, "$symptom")
            assertTrue(held.morningReport(imperial = false).body.endsWith("Already run today: Race."), "$symptom")
            assertRaceHeld(raceDay(symptom, run = "partial", share = 0.79), "$symptom, not finished")
        }
    }

    /** Without a distance the race's time decides, as long as the saved plan is asked: a held race has none. */
    @Test
    fun aRaceWithoutADistanceGoesByItsTime() {
        val race = workout(WorkoutType.RACE, minutes = 60)
        val entry = assertNotNull(raceDay(null, run = "partial").planProgress()).entries.first { it.status == PlanSessionStatus.PARTIAL }
        assertTrue(entry.copy(actualDurationSec = 48 * 60.0).ran(race))
        assertEquals(false, entry.copy(actualDurationSec = 47 * 60.0).ran(race))
        assertEquals(false, entry.ran(race.copy(targetDurationSec = null)))
    }

    @Test
    fun aHeldDayShowsNoReadinessAndTheMorningReportNamesNone() {
        val fine = session(null)
        assertNotNull(fine.screen(imperial = false).readiness)
        assertTrue(fine.morningReport(imperial = false).title.startsWith("Readiness "))
        val answers = listOf(CheckInSymptom.CARDIAC, CheckInSymptom.SYSTEMIC, CheckInSymptom.ABOVE_NECK).map { answered(it) } + ""
        for (text in answers) {
            val held = TodaySession(TodayGolden.request().copy(checkIn = text), SyncRecomputeGolden.plan)
            assertNull(held.screen(imperial = false).readiness, "$text")
            assertEquals(GENERIC_TITLE, held.morningReport(imperial = false).title, "$text")
        }
    }

    @Test
    fun feelingFineChangesNothing() {
        val none = session(null)
        val fine = session(CheckInSymptom.NONE)
        assertNotNull(none.screen(imperial = false).nextWorkout)
        assertEquals(none.data, fine.data)
        assertEquals(none.widget(imperial = false), fine.widget(imperial = false))
        assertEquals(none.morningReport(imperial = false), fine.morningReport(imperial = false))
    }

    @Test
    fun aStopHoldsWithoutAPlanAndOnLaterDays() {
        val request = TodayGolden.request()
        val weekAgo = DateKeys.addDays(request.today, -7)
        for (plan in listOf(SyncRecomputeGolden.plan, null)) {
            val stopped = TodaySession(request.copy(checkIn = answered(CheckInSymptom.CARDIAC, weekAgo)), plan)
            val screen = stopped.screen(imperial = false)
            assertNull(screen.nextWorkout)
            assertEquals(true, screen.plan?.halted)
            assertEquals(TodayWidgetKind.HALTED.wire, stopped.widget(imperial = false).kind)
            assertTrue(stopped.morningReport(imperial = false).body.endsWith(paused))
        }
    }

    @Test
    fun anAnswerThatCannotBeReadStopsAndAsksAgain() {
        for (text in listOf("", "{}", """{"symptom":"cardiac","answeredOn":"soon","since":"soon"}""")) {
            val lost = TodaySession(TodayGolden.request().copy(checkIn = text), SyncRecomputeGolden.plan)
            val screen = lost.screen(imperial = false)
            assertNull(screen.nextWorkout)
            assertEquals(listOf(CHECK_IN_UNREADABLE), assertNotNull(screen.plan).reasons)
            val widget = Json.encodeToString(TodayWidget.serializer(), lost.widget(imperial = false)).lowercase()
            assertEquals(false, "check-in" in widget)
        }
    }

    @Test
    fun aFeverStillHoldsAfterADayAndAHeadColdDoesNot() {
        val request = TodayGolden.request().let { r -> r.copy(progress = r.progress.filterNot { it.date == r.today }) }
        val yesterday = DateKeys.addDays(request.today, -1)
        val fine = TodaySession(request, SyncRecomputeGolden.plan).data
        val cold = TodaySession(request.copy(checkIn = answered(CheckInSymptom.ABOVE_NECK, yesterday)), SyncRecomputeGolden.plan).data
        assertEquals(fine, cold)
        val fever = TodaySession(request.copy(checkIn = answered(CheckInSymptom.SYSTEMIC, yesterday)), SyncRecomputeGolden.plan).data
        assertNull(fever.nextWorkout)
        assertEquals(emptyList(), fever.plan?.sessions)
    }

    @Test
    fun theIllnessRulesDecideWhichSuggestionStays() {
        val easy = workout(WorkoutType.EASY, 45)
        val rest = workout(WorkoutType.REST, null)
        assertTrue(IllnessKind.NONE.allows(workout(WorkoutType.TEMPO, 60)))
        assertEquals(listOf(false, false), listOf(easy, rest).map(IllnessKind.CARDIAC::allows))
        assertEquals(listOf(false, true), listOf(easy, rest).map(IllnessKind.SYSTEMIC::allows))
        val headCold = IllnessKind.ABOVE_NECK
        assertTrue(listOf(easy, rest, workout(WorkoutType.RECOVERY, 30)).all(headCold::allows))
        val tooMuch = listOf(workout(WorkoutType.EASY, 46), workout(WorkoutType.EASY, null), workout(WorkoutType.TEMPO, 20))
        assertTrue(tooMuch.none(headCold::allows))
    }
}
