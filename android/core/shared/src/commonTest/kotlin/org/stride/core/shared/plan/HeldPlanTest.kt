package org.stride.core.shared.plan

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.stride.core.science.coach.IllnessKind
import org.stride.core.science.coach.makeSession
import org.stride.core.science.model.PlanProgress
import org.stride.core.science.model.PlanProgressEntry
import org.stride.core.science.model.PlanProgressSource
import org.stride.core.science.model.PlanSessionStatus
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.model.WorkoutSuggestion
import org.stride.core.science.model.WorkoutType
import org.stride.core.science.plan.ILLNESS_SYSTEMIC_EASY_MAX_MIN
import org.stride.core.science.plan.isPlannedQuality
import org.stride.core.science.plan.planDayDate
import org.stride.core.science.util.DateKeys
import org.stride.core.shared.coach.Samples
import org.stride.core.shared.session.SessionScreenState
import org.stride.core.shared.session.SessionScreens
import org.stride.core.shared.today.CheckInAnswer
import org.stride.core.shared.today.TodayAnswer
import org.stride.core.shared.today.TodayAnswerKind
import org.stride.core.shared.today.checkInHold

/** The plan as a check-in leaves it, on every screen, in the calendar file and for the watch. */
class HeldPlanTest {
    private val plan = Samples.danielsPlan

    private fun TrainingPlan.byDate() = weeks.flatMap { w -> w.days.map { planDayDate(this, w, it) to it.sessions } }.toMap()

    private fun List<WorkoutSuggestion>.hard() = any(::isPlannedQuality)

    private val hard = plan.byDate().entries.first { it.value.hard() }.key

    private fun hold(symptom: IllnessKind, answered: String, today: String) = checkInHold(CheckInAnswer(symptom, answered, answered), today)

    private fun held(symptom: IllnessKind, answered: String, today: String, view: TrainingPlan? = null, progress: PlanProgress? = null) =
        heldPlan(plan, progress, hold(symptom, answered, today), stopped = false, today = today, view = view)

    private fun ics(held: HeldPlan) = PlanCalendar.heldIcs(held, "UTC", "2026-11-01T07:00:00Z", imperial = false)?.replace("\r\n ", "")

    private fun page(date: String, today: String, held: HeldPlan) =
        SessionScreens.build(date, 0, today, TodayAnswer(TodayAnswerKind.REST, today), held.plan, null, false, plan, held)

    /** A fever answered so that the hard day is its last rest day, first and last easy day, and the day after. */
    @Test
    fun aFeverRestsThenEasesThenThePlanGoesOn() {
        val planned = PlanModels.titleOf(plan.byDate().getValue(hard).first(::isPlannedQuality))
        for (since in 1..4) {
            val answered = DateKeys.addDays(hard, -since)
            val h = held(IllnessKind.SYSTEMIC, answered, answered)
            val day = h.plan.byDate().getValue(hard)
            val event = assertNotNull(ics(h)).split("BEGIN:VEVENT").firstOrNull { "DTSTART;VALUE=DATE:${hard.replace("-", "")}" in it }
            when (since) {
                1 -> {
                    assertTrue(day.all { it.type == WorkoutType.REST }, "$since")
                    // Replaces the run in a calendar that had it.
                    assertTrue("CATEGORIES:rest" in assertNotNull(event), event)
                    val none = assertIs<SessionScreenState.None>(page(hard, answered, h))
                    assertTrue(planned in none.reason.orEmpty(), none.reason)
                }

                2, 3 -> {
                    assertTrue(day.any { it.type == WorkoutType.EASY } && !day.hard(), "$since")
                    assertTrue("CATEGORIES:easy" in assertNotNull(event) && "Planned: $planned" in event, event)
                    val model = assertIs<SessionScreenState.Session>(page(hard, answered, h)).model
                    assertEquals(planned, model.change?.planned)
                    assertTrue(model.moveDays.isEmpty())
                }

                else -> {
                    assertFalse(h.holds(hard))
                    assertEquals(plan.byDate().getValue(hard), day, "the original is back")
                }
            }
            assertFalse(SYMPTOMS.containsMatchIn(assertNotNull(event)), event)
        }
    }

    /** An easy run stays an easy run, so the page says how long it was. */
    @Test
    fun aLongerEasyRunIsShortenedAndSaysFromWhat() {
        val easy = makeSession(WorkoutType.EASY, 57.0, 3.5, date = hard)
        val long = plan.copy(
            weeks = plan.weeks.map { w ->
                w.copy(days = w.days.map { d -> if (planDayDate(plan, w, d) == hard) d.copy(sessions = listOf(easy)) else d })
            }
        )
        val answered = DateKeys.addDays(hard, -2)
        val h = heldPlan(long, null, hold(IllnessKind.SYSTEMIC, answered, hard), stopped = false, today = hard)
        val now = h.plan.byDate().getValue(hard).single()
        assertEquals(WorkoutType.EASY, now.type)
        assertTrue(assertNotNull(now.targetDurationSec) <= ILLNESS_SYSTEMIC_EASY_MAX_MIN * 60)
        assertEquals("Planned: Easy run, 57 minutes. Up to 45 minutes for now.", now.rationale)
    }

    @Test
    fun everyDayOutsideTheHoldIsTheSavedOneAndTheTotalsFollow() {
        val h = held(IllnessKind.SYSTEMIC, hard, hard)
        val saved = plan.byDate()
        for ((date, sessions) in h.plan.byDate()) {
            if (!h.holds(date)) assertEquals(saved.getValue(date), sessions, date) else assertFalse(sessions.hard(), date)
        }
        val i = plan.weeks.indexOfFirst { w -> w.days.any { planDayDate(plan, w, it) == hard } }
        assertTrue(assertNotNull(h.plan.weeks[i].targetDistanceKm) < assertNotNull(plan.weeks[i].targetDistanceKm))
        assertEquals(HeldPlan(plan), heldPlan(plan, null, null, stopped = false, today = hard))
    }

    private fun TrainingPlan.with(date: String, session: WorkoutSuggestion) = copy(
        weeks = weeks.map { w ->
            w.copy(days = w.days.map { d -> if (planDayDate(this, w, d) == date) d.copy(sessions = listOf(session)) else d })
        }
    )

    /** Without a check-in, a day another rule eased (low readiness) is drawn, exported and sent eased; a harder one is not. */
    @Test
    fun aDayTodaysRulesEasedIsShownEasedWithoutACheckIn() {
        val saved = plan.with(hard, plan.byDate().getValue(hard).first(::isPlannedQuality))
        val easy = makeSession(WorkoutType.EASY, 30.0, 3.5, date = hard)
        val h = heldPlan(saved, null, null, stopped = false, today = hard, view = saved.with(hard, easy))
        assertEquals(WorkoutType.EASY, h.plan.byDate().getValue(hard).single().type)
        assertEquals(easy.targetDurationSec, h.plan.byDate().getValue(hard).single().targetDurationSec)
        assertEquals(setOf(hard), h.days.keys)
        assertEquals(null, h.until, "no check-in holds it")

        val next = DateKeys.addDays(hard, -1)
        assertEquals(saved, heldPlan(saved, null, null, stopped = false, today = next, view = saved.with(hard, easy)).plan, "only today")
        val eased = saved.with(hard, easy)
        assertEquals(eased, heldPlan(eased, null, null, stopped = false, today = hard, view = saved).plan, "never harder")
    }

    /** Without a check-in only the same race at a slower pace is taken from today's view; a faster one never, though it is shorter. */
    @Test
    fun onlyASlowerRaceIsAnEasierOne() {
        val raceDay = assertNotNull(plan.goal.date)
        val race = plan.byDate().getValue(raceDay).single()
        assertEquals(WorkoutType.RACE, race.type)
        fun paced(by: Double) = race.copy(
            targetPaceSecPerKm = assertNotNull(race.targetPaceSecPerKm) * by,
            targetDurationSec = assertNotNull(race.targetDurationSec) * by
        )
        fun shown(view: WorkoutSuggestion) =
            heldPlan(plan, null, hold = null, stopped = false, today = raceDay, view = plan.with(raceDay, view))
        val slower = shown(paced(by = 1.05))
        assertEquals(paced(by = 1.05), slower.plan.byDate().getValue(raceDay).single())
        assertEquals(false, slower.days[raceDay]?.race, "still to be run")
        val refused = mapOf(
            "faster" to paced(by = 0.95),
            "a shorter time alone" to paced(by = 0.95).copy(targetPaceSecPerKm = race.targetPaceSecPerKm),
            "a shorter race" to paced(by = 1.05).copy(targetDistanceM = 10_000.0),
            "no pace" to race.copy(targetPaceSecPerKm = null)
        )
        for ((what, view) in refused) assertEquals(plan, shown(view).plan, what)
    }

    /** What is saved over a plan never has a longer run today than the plan showed; an illness's own limit is not written in. */
    @Test
    fun theSavedRunIsNoLongerThanTheOneShown() {
        fun easy(minutes: Double) = plan.with(hard, makeSession(WorkoutType.EASY, minutes, 3.5, date = hard))
        fun minutes(p: TrainingPlan) = assertNotNull(p.byDate().getValue(hard).single().targetDurationSec) / 60
        assertEquals(30.0, minutes(easy(50.0).noLongerThan(easy(30.0), hard, null)))
        assertEquals(easy(30.0), easy(30.0).noLongerThan(easy(50.0), hard, null))
        assertEquals(30.0, minutes(easy(60.0).noLongerThan(easy(30.0), hard, IllnessKind.ABOVE_NECK)), "shorter than the illness asks")
        assertEquals(60.0, minutes(easy(60.0).noLongerThan(easy(45.0), hard, IllnessKind.SYSTEMIC)), "the illness's own limit")
    }

    /** Today's view can only ease a held day: a hard, longer or unmeasured session in it is not taken over. */
    @Test
    fun aViewNeverMakesAHeldDayHarder() {
        val answered = DateKeys.addDays(hard, -2)
        val rule = held(IllnessKind.SYSTEMIC, answered, hard).plan.byDate().getValue(hard)
        fun with(edit: (WorkoutSuggestion) -> WorkoutSuggestion): List<WorkoutSuggestion> {
            val view = plan.copy(
                weeks = plan.weeks.map { w ->
                    w.copy(days = w.days.map { d -> if (planDayDate(plan, w, d) == hard) d.copy(sessions = rule.map(edit)) else d })
                }
            )
            return held(IllnessKind.SYSTEMIC, answered, hard, view).plan.byDate().getValue(hard)
        }
        val minutes = assertNotNull(rule.first().targetDurationSec)
        assertEquals(rule, held(IllnessKind.SYSTEMIC, answered, hard, plan).plan.byDate().getValue(hard), "the saved plan as the view")
        assertEquals(rule, with { it.copy(targetDurationSec = minutes + 60) })
        assertEquals(rule, with { it.copy(targetDurationSec = null) })
        assertEquals(minutes - 600, with { it.copy(targetDurationSec = minutes - 600) }.first().targetDurationSec)
    }

    @Test
    fun aRaceInTheHoldHasNoTargetsAndNoWorkoutToSend() {
        val race = plan.byDate().entries.last { d -> d.value.any { it.type == WorkoutType.RACE } }.key
        val h = held(IllnessKind.ABOVE_NECK, race, race)
        val s = h.plan.byDate().getValue(race).first { it.type == WorkoutType.RACE }
        assertTrue(s.steps == null && s.targetPaceSecPerKm == null && s.targetDurationSec == null)
        assertTrue(h.days.getValue(race).race)
        val held = assertIs<SessionScreenState.Session>(page(race, race, h)).model
        assertFalse(held.canSend)
        // As Today: a day without the race, with nothing of it to run or to mark.
        assertTrue(held.isHeldRace && held.key == null && held.detail.actions.isEmpty())
        assertEquals(listOf(null, null, null, null), held.session.run { listOf(number, unit, durationText, paceText) })
        assertNull(held.detail.totalsText)
        assertEquals("No racing today", held.change?.word)
    }

    @Test
    fun aRunAlreadyDoneStaysAsItWas() {
        val done = PlanProgress(
            planId = plan.id,
            updatedAt = "${hard}T10:00:00Z",
            entries = plan.byDate().getValue(hard).indices.map {
                PlanProgressEntry("$hard.$it", hard, it, PlanSessionStatus.COMPLETED, source = PlanProgressSource.MATCHER)
            }
        )
        val h = held(IllnessKind.SYSTEMIC, hard, hard, progress = done)
        assertEquals(plan.byDate().getValue(hard), h.plan.byDate().getValue(hard))
    }

    @Test
    fun aStopExportsAndShowsNothing() {
        val cardiac = held(IllnessKind.CARDIAC, hard, DateKeys.addDays(hard, 30))
        val unreadable = heldPlan(plan, null, null, stopped = true, today = hard)
        for (h in listOf(cardiac, unreadable)) {
            assertTrue(h.stopped)
            assertNull(ics(h))
            assertIs<SessionScreenState.Halted>(page(hard, hard, h))
        }
    }

    private companion object {
        val SYMPTOMS = Regex("\\b(ill|illness|sick|fever|symptom\\w*|chest|cold|heart)\\b", RegexOption.IGNORE_CASE)
    }
}
