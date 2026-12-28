package org.stride.core.shared.today

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.stride.core.model.CheckInSymptom
import org.stride.core.science.coach.IllnessKind
import org.stride.core.science.coach.makeSession
import org.stride.core.science.model.PlanDay
import org.stride.core.science.model.PlanPhase
import org.stride.core.science.model.PlanProgress
import org.stride.core.science.model.PlanProgressEntry
import org.stride.core.science.model.PlanProgressSource
import org.stride.core.science.model.PlanSessionStatus
import org.stride.core.science.model.PlanWeek
import org.stride.core.science.model.RaceDistance
import org.stride.core.science.model.RaceGoal
import org.stride.core.science.model.RepeatStep
import org.stride.core.science.model.SimpleStep
import org.stride.core.science.model.StepIntensity
import org.stride.core.science.model.StepKind
import org.stride.core.science.model.StepPaceRange
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.model.WorkoutSuggestion
import org.stride.core.science.model.WorkoutType
import org.stride.core.science.plan.PainArea
import org.stride.core.science.plan.PainReport
import org.stride.core.science.plan.PainSeverity
import org.stride.core.science.plan.planDayDate
import org.stride.core.science.vdot.danielsPaces
import org.stride.core.science.wellness.ReadinessV2Input
import org.stride.core.shared.morning.morningReport
import org.stride.core.shared.plan.HeldDay
import org.stride.core.shared.plan.HeldPlan
import org.stride.core.shared.plan.PlanEditor
import org.stride.core.shared.plan.PlanModels
import org.stride.core.shared.readiness.SessionChange
import org.stride.core.shared.readiness.SessionChangeKind
import org.stride.core.shared.readiness.inPlainWords
import org.stride.core.shared.readiness.readinessScreen
import org.stride.core.shared.session.SessionScreenState
import org.stride.core.shared.session.SessionScreens
import org.stride.core.shared.session.SessionSource

/** RVP-020/022: Today has one answer, the session page repeats it, and a safety stop hides every workout. */
class TodayAnswerTest {
    private val day = "2026-12-24"
    private val easy = workout(WorkoutType.EASY, "Easy 8 km", 8_000.0, 2_700.0)
    private val tempo = workout(WorkoutType.TEMPO, "Threshold 3 × 2 km", 11_200.0, 3_480.0).copy(
        steps = listOf(
            SimpleStep(StepKind.WARMUP, StepIntensity.E, distanceM = 2_000.0, paceRange = StepPaceRange(320.0, 360.0)),
            RepeatStep(
                3,
                listOf(
                    SimpleStep(StepKind.WORK, StepIntensity.T, distanceM = 2_000.0, paceRange = StepPaceRange(252.0, 260.0)),
                    SimpleStep(StepKind.RECOVERY, StepIntensity.JOG, durationSec = 120.0)
                )
            ),
            SimpleStep(StepKind.COOLDOWN, StepIntensity.E, distanceM = 2_000.0, paceRange = StepPaceRange(320.0, 360.0))
        )
    )
    private val rest = workout(WorkoutType.REST, "Rest", null, null)

    private fun workout(type: WorkoutType, title: String, metres: Double?, seconds: Double?) = WorkoutSuggestion(
        type = type,
        title = title,
        description = "$title.",
        targetDistanceM = metres,
        targetDurationSec = seconds,
        rationale = "Why $title."
    )

    private fun data(plan: TodayPlan?, next: WorkoutSuggestion? = easy, hasPlan: Boolean = plan != null) = TodayData(
        today = day, isEmpty = false, form = null, band = null, acwr = null, acwrFlag = null, lastRun = null,
        thisWeek = TodayVolume(31_000.0, 10_000.0, 200.0, 3), lastWeek = TodayVolume(42_100.0, 13_000.0, 280.0, 4),
        wellness = null, nextWorkout = next, readiness = null, hasPlan = hasPlan, plan = plan
    )

    private fun planned(vararg sessions: WorkoutSuggestion, halted: Boolean = false, scheduled: Boolean = true) = TodayPlan(
        date = day, sessions = sessions.map { it.title }, planned = emptyList(), deferredTitle = null, deferredTo = null,
        reasons = if (halted) listOf("Stop and see a clinician.") else emptyList(), halted = halted,
        todaySessions = sessions.toList(), scheduled = scheduled
    )

    private fun progress(vararg entries: Pair<Int, PlanSessionStatus>) = PlanProgress(
        planId = "p",
        updatedAt = "",
        entries = entries.map { (i, status) ->
            val ran = status == PlanSessionStatus.COMPLETED || status == PlanSessionStatus.PARTIAL
            PlanProgressEntry(
                "$day.$i", day, i, status, activityId = "7$i".takeIf { ran }, actualDistanceM = 8_130.0.takeIf { ran },
                actualDurationSec = 2_720.0.takeIf { ran }, actualPaceSecPerKm = 334.6.takeIf { ran }, source = PlanProgressSource.MATCHER
            )
        }
    )

    private fun answer(data: TodayData, progress: PlanProgress? = null, change: SessionChange? = null) =
        todayAnswer(data, progress, change, imperial = false)

    private val eased =
        SessionChange(SessionChangeKind.EASED, "Made easier", "Tempo became easy.", "Threshold 3 × 2 km", "Easy 8 km", null, true)

    /** The target pace beside what was run would read as how it went. */
    @Test
    fun aRunWithoutItsPaceShowsNone() {
        val done = progress(0 to PlanSessionStatus.COMPLETED)
        val without = done.copy(entries = done.entries.map { it.copy(actualPaceSecPerKm = null) })
        assertNotNull(answer(data(planned(tempo)), done).session?.paceText)
        val s = assertNotNull(answer(data(planned(tempo)), without).session)
        assertTrue(s.done && s.number == "8.1" && s.durationText != null)
        assertNull(s.paceText)
    }

    @Test
    fun thePlansSessionBeatsTheSuggestion() {
        val a = answer(data(planned(tempo), next = easy))
        assertEquals(TodayAnswerKind.SESSION, a.kind)
        val s = assertNotNull(a.session)
        assertEquals("Tempo run", s.title)
        assertEquals("11.2" to "km", s.number to s.unit)
        assertEquals("58m", s.durationText)
        assertTrue(s.isHard)
        assertTrue(s.steps.any { it.isWork } && s.steps.any { !it.isWork })
        assertEquals("Why Threshold 3 × 2 km.", a.why)
        assertNull(a.change)
    }

    /** The plan keeps a race inside a hold, but Today never sends an ill runner to it. */
    @Test
    fun aRaceIsNotOfferedWhileACheckInHolds() {
        val race = workout(WorkoutType.RACE, "Race", 10_000.0, null)
        assertEquals(TodayAnswerKind.RACE, answer(data(planned(race))).kind)
        for (illness in listOf(IllnessKind.SYSTEMIC, IllnessKind.ABOVE_NECK)) {
            val held = answer(data(planned(race)).copy(illness = illness))
            assertEquals(TodayAnswerKind.REST, held.kind)
            assertNull(held.session)
            assertEquals("No racing today", held.change?.word)
        }
        // The eased plan is saved: it still has the race, with its targets.
        val pain = todayAnswer(data(planned(race)), null, null, imperial = false, painHeld = true)
        assertEquals(TodayAnswerKind.REST, pain.kind)
        assertNull(pain.session)
        assertEquals("No racing today" to NO_RACE_ASK_FIRST, pain.change?.let { it.word to it.sentence })
        val ran = todayAnswer(data(planned(race)), progress(0 to PlanSessionStatus.COMPLETED), null, imperial = false, painHeld = true)
        assertEquals(TodayAnswerKind.DONE, ran.kind, "a race already run stays run")
    }

    /** A 10-minute warm-up can match a race in part: with a check-in on the day, the race is still not to be run. */
    @Test
    fun aRaceMatchedInPartIsNotARaceRun() {
        val race = data(planned(workout(WorkoutType.RACE, "Race", 21_097.5, null)))
        val part = progress(0 to PlanSessionStatus.PARTIAL)
        val without = answer(race, part)
        assertEquals(TodayAnswerKind.DONE, without.kind, "without a check-in nothing changes")
        assertEquals(without, afterPain(without, PainSeverity.NONE))
        val held = listOf(
            answer(race.copy(illness = IllnessKind.SYSTEMIC), part),
            todayAnswer(race, part, null, imperial = false, painHeld = true),
            afterPain(without, PainSeverity.MILD),
            afterPain(without, PainSeverity.SEVERE)
        )
        for (a in held) {
            assertEquals(TodayAnswerKind.REST, a.kind)
            assertTrue(a.noRacing)
            assertNull(a.session)
        }
        // The same run over a 10 km race is 81% of it: finished, at an effort too low to match the race in full.
        val short = data(planned(workout(WorkoutType.RACE, "Race", 10_000.0, null)))
        val finished = listOf(
            answer(short.copy(illness = IllnessKind.SYSTEMIC), part),
            todayAnswer(short, part, null, imperial = false, painHeld = true),
            afterPain(answer(short, part), PainSeverity.MILD),
            afterPain(answer(short, part), PainSeverity.SEVERE)
        )
        for (a in finished) assertEquals(TodayAnswerKind.DONE, a.kind)
        val easyCut = answer(data(planned(easy)).copy(illness = IllnessKind.ABOVE_NECK), part)
        assertEquals(TodayAnswerKind.DONE, easyCut.kind, "an easy run cut short was run")
    }

    /** An easy run shows the whole easy range that Paces shows, not only its slow end. */
    @Test
    fun anEasyRunShowsItsWholeRange() {
        val easyPaces = danielsPaces(45.0).easy
        val run = makeSession(WorkoutType.LONG, 84.0, 3.7, vdot = 45.0).copy(vdot = 45.0)
        fun text(s: WorkoutSuggestion, imperial: Boolean) = sessionView(s, 0, null, imperial).paceText
        fun label(secPerKm: Double) = TodayFormat.paceFromSecPerKm(secPerKm, false)
        assertEquals("${label(easyPaces.slow.secPerKm)}–${label(easyPaces.fast.secPerKm)} /km", text(run, imperial = false))
        assertTrue(assertNotNull(text(run, imperial = true)).endsWith(" /mi"))
        val tempo = makeSession(WorkoutType.TEMPO, 40.0, 3.7)
        assertFalse("–" in assertNotNull(text(tempo, imperial = false)), "one target pace stays one")
    }

    @Test
    fun aHaltHasOnlyTheMessageAndTheSessionPageHidesEveryDay() {
        val a = answer(data(planned(halted = true)), change = eased)
        assertEquals(TodayAnswer(TodayAnswerKind.HALTED, day, messages = listOf("Stop and see a clinician.")), a)
        for (date in listOf(day, "2026-12-26")) {
            val page = SessionScreens.build(date, 0, day, a, plan(), null, imperial = false)
            assertEquals(SessionScreenState.Halted(listOf("Stop and see a clinician.")), page)
        }
    }

    private fun afterPain(answer: TodayAnswer, severity: PainSeverity, note: String? = null, changesStride: Boolean = false) =
        answerAfterPain(
            answer,
            PlanEditor.painWithoutPlan(PainReport(PainArea.KNEE, severity, changesStride, note = note), day),
            imperial = false
        )

    /** Stop rules: a red flag beats everything, "do not run" beats any session, and nothing is ever added. */
    @Test
    fun painTakesRunningAwayAndNeverAdds() {
        val suggested = answer(data(plan = null, next = tempo))
        val planned = answer(data(planned(tempo)))
        val done = answer(data(planned(tempo)), progress(0 to PlanSessionStatus.COMPLETED))
        for (before in listOf(suggested, planned, done, answer(data(planned())))) {
            val halted = afterPain(before, PainSeverity.MILD, note = "chest pain when I run")
            assertEquals(TodayAnswerKind.HALTED, halted.kind)
            assertTrue(halted.session == null && halted.others.isEmpty() && halted.messages.isNotEmpty())
            assertEquals(before, afterPain(before, PainSeverity.NONE))
        }
        for (before in listOf(suggested, planned)) {
            for (rest in listOf(
                afterPain(before, PainSeverity.SEVERE),
                afterPain(before, PainSeverity.MODERATE),
                afterPain(before, PainSeverity.MILD, changesStride = true)
            )) {
                assertEquals(TodayAnswerKind.REST, rest.kind)
                assertNull(rest.session)
                // A planned session is named as planned; a suggestion that is ruled out is not named.
                assertEquals("Tempo run".takeIf { before == planned }, rest.change?.planned)
            }
        }
        for (before in listOf(suggested, planned)) {
            val eased = assertNotNull(afterPain(before, PainSeverity.MILD).session)
            assertFalse(eased.isHard)
            assertTrue(assertNotNull(eased.session.targetDurationSec) < assertNotNull(tempo.targetDurationSec))
        }
    }

    /** An easy stage leaves no race either, and pain that rules out running says what to do about it. */
    @Test
    fun painLeavesNoRaceToday() {
        val race = answer(data(planned(workout(WorkoutType.RACE, "Race", 10_000.0, null))))
        assertEquals(race, afterPain(race, PainSeverity.NONE))
        for (severity in listOf(PainSeverity.MILD, PainSeverity.MODERATE, PainSeverity.SEVERE)) {
            val held = afterPain(race, severity)
            assertEquals(TodayAnswerKind.REST, held.kind, "$severity")
            assertTrue(held.session == null && held.others.isEmpty(), "$severity")
            assertEquals("No racing today", held.change?.word, "$severity")
            assertEquals("Race", held.change?.planned, "$severity")
            assertEquals(severity == PainSeverity.MILD, held.change?.sentence == NO_RACE_ASK_FIRST, "$severity: ${held.change?.sentence}")
        }
    }

    /** Under the shortest session nothing is left of a suggestion: a rest day, not a suggested rest. */
    @Test
    fun aShortSuggestionEasedAwayIsARestDay() {
        val short = answer(data(plan = null, next = makeSession(WorkoutType.EASY, 10.0, 3.7)))
        val eased = afterPain(short, PainSeverity.MILD)
        assertEquals(TodayAnswerKind.REST, eased.kind)
        assertNull(eased.session)
        assertNull(eased.change?.planned)
    }

    /** What an illness rules out is never named, whatever the caller left in nextWorkout, and the hero says why. */
    @Test
    fun anIllnessLeavesNoForbiddenSuggestion() {
        fun ill(illness: IllnessKind, next: WorkoutSuggestion?) = answer(data(plan = null, next = next).copy(illness = illness))
        for (illness in listOf(IllnessKind.SYSTEMIC, IllnessKind.CARDIAC, IllnessKind.ABOVE_NECK)) {
            val none = ill(illness, tempo)
            assertEquals(TodayAnswerKind.REST, none.kind)
            assertNull(none.session)
            assertEquals("No run today", none.change?.word)
            assertTrue(assertNotNull(none.change).sentence.isNotBlank())
            assertNull(none.change?.planned)
            assertNull(none.why)
            assertEquals(none, ill(illness, null))
            assertEquals(SessionScreenState.None(day), SessionScreens.build(day, 0, day, none, null, null, imperial = false))
        }
        assertEquals(TodayAnswerKind.REST, ill(IllnessKind.SYSTEMIC, rest).kind)
        val headCold = ill(IllnessKind.ABOVE_NECK, easy.copy(targetDurationSec = 2_400.0))
        assertEquals(TodayAnswerKind.SUGGESTED, headCold.kind)
        assertNotNull(headCold.change)
        assertTrue(stoppedToday(day).halted && stoppedToday(day).reasons.isNotEmpty())
        assertTrue(checkInWithoutPlan(CheckInSymptom.CARDIAC).halted)
        assertTrue(checkInWithoutPlan(CheckInSymptom.NONE).reasons.isEmpty())
    }

    /** The quality pace is for its part of the run, never for all of it. */
    @Test
    fun theQualityPaceNamesItsPart() {
        val pace = StepPaceRange(290.0, 300.0)
        val easyPace = StepPaceRange(350.0, 380.0)
        val warmup = SimpleStep(StepKind.WARMUP, StepIntensity.E, durationSec = 600.0, paceRange = easyPace)
        val steady = SimpleStep(StepKind.WORK, StepIntensity.T, durationSec = 1_200.0, paceRange = pace)
        val rep = SimpleStep(StepKind.WORK, StepIntensity.T, distanceM = 1_000.0, paceRange = pace)
        assertEquals("20 min", sessionView(tempo.copy(steps = listOf(warmup, steady)), 0, null, imperial = false).workText)
        assertEquals(
            "3.0 km",
            sessionView(tempo.copy(steps = listOf(warmup, RepeatStep(3, listOf(rep)))), 0, null, imperial = false).workText
        )
        assertEquals(null, sessionView(easy.copy(steps = listOf(warmup)), 0, null, imperial = false).workText)
    }

    /** Readiness speaks of "Threshold run", not of the engine's title. */
    @Test
    fun readinessNamesSessionsInPlainWords() {
        val hard = tempo.copy(title = "20 min steady T")
        val short = easy.copy(title = "Easy run (40 min)")
        val input = ReadinessV2Input(day, emptyList(), emptyList())
        val change = readinessScreen(input, null, hard, short).inPlainWords(listOf(hard, short)).change
        assertEquals("${PlanModels.titleOf(hard)} became ${PlanModels.titleOf(short)}.", change.sentence)
        assertEquals(PlanModels.titleOf(hard), change.planned)
        val shorter = readinessScreen(input, null, easy, short).inPlainWords(listOf(easy, short)).change
        assertEquals("Easy run, but shorter than planned.", shorter.sentence)
    }

    /** Other days follow the check-ins too: a day either plan rests is a rest day, and nothing can be moved onto it. */
    @Test
    fun aDayACheckInRestsOffersNoSession() {
        val saved = plan()
        fun rested(only: Set<String>) = saved.copy(
            weeks = saved.weeks.map { w ->
                w.copy(
                    days = w.days.map { d ->
                        val off = planDayDate(saved, w, d) in only
                        if (off) d.copy(sessions = listOf(rest.copy(rationale = "Rest while it hurts."))) else d
                    }
                )
            }
        )
        val shown = assertNotNull(planAfterCheckIns(saved, rested(setOf("2026-12-26")), ill = false))
        assertEquals(shown, planAfterCheckIns(rested(setOf("2026-12-26")), saved, ill = true))
        assertEquals(saved, planAfterCheckIns(saved, null, ill = false))
        val answer = answer(data(planned(tempo)))
        val page = SessionScreens.build("2026-12-26", 0, day, answer, shown, null, imperial = false, saved = saved)
        assertEquals(SessionScreenState.None("2026-12-26", "Rest while it hurts."), page)
        val today = SessionScreens.build(day, 0, day, answer, shown, null, imperial = false, saved = saved) as SessionScreenState.Session
        assertFalse(today.model.moveDays.any { it.date == "2026-12-26" })
    }

    /** A halt from another check-in is never lifted by an answer about pain. */
    @Test
    fun painNeverLiftsAHalt() {
        val halted = answer(data(planned(halted = true)))
        PainSeverity.entries.forEach { assertEquals(halted, afterPain(halted, it)) }
    }

    @Test
    fun aPlanNotWorkedOutYetWaitsInsteadOfShowingTheSuggestion() {
        assertEquals(TodayAnswer(TodayAnswerKind.WAITING, day), answer(data(plan = null, hasPlan = true)))
    }

    /** Past midnight the plan's view can be a moment behind: "nothing planned" was yesterday's, so it says nothing of today. */
    @Test
    fun aPlansViewOfAnotherDayWaits() {
        val waiting = TodayAnswer(TodayAnswerKind.WAITING, day)
        for (date in listOf("2026-12-23", "2026-12-25")) {
            assertEquals(waiting, answer(data(planned(scheduled = false).copy(date = date))))
            assertEquals(waiting, answer(data(planned(tempo).copy(date = date))))
            assertEquals(TodayAnswerKind.HALTED, answer(data(planned(halted = true).copy(date = date))).kind, "a stop holds")
        }
    }

    @Test
    fun theOtherKinds() {
        assertEquals(TodayAnswerKind.RACE, answer(data(planned(workout(WorkoutType.RACE, "Race", 21_097.5, null)))).kind)
        assertEquals(TodayAnswerKind.RECOVERY, answer(data(planned(workout(WorkoutType.RECOVERY, "Recovery", 5_000.0, 1_900.0)))).kind)
        assertEquals(TodayAnswerKind.REST, answer(data(planned())).kind)
        assertEquals(TodayAnswerKind.SUGGESTED, answer(data(plan = null)).kind)
        assertEquals(TodayAnswerKind.REST, answer(data(plan = null, next = rest)).kind)
        assertEquals(TodayAnswerKind.NONE, answer(data(plan = null, next = null)).kind)
    }

    /** Before the plan starts, or after it ends, the suggestion answers, on Today and in the morning report alike. */
    @Test
    fun aPlanThatDoesNotCoverTodayLeavesItToTheSuggestion() {
        val outside = data(planned(scheduled = false))
        assertEquals(TodayAnswerKind.SUGGESTED, answer(outside).kind)
        val report = morningReport(outside, emptyList(), imperial = false)
        assertTrue("Easy 8 km" in report.body, report.body)
        assertFalse("rest" in report.body.lowercase(), report.body)
    }

    @Test
    fun aChangeIsSaidOnlyWhenARuleChangedToday() {
        assertEquals(eased, answer(data(planned(easy)), change = eased).change)
        assertNull(answer(data(planned(easy)), change = eased.copy(kind = SessionChangeKind.KEPT)).change)
        assertNull(answer(data(planned(easy)), progress(0 to PlanSessionStatus.COMPLETED), eased).change, "it is done")
    }

    @Test
    fun aDoneSessionShowsWhatWasRunAndTheNextOneLeads() {
        val done = answer(data(planned(easy)), progress(0 to PlanSessionStatus.COMPLETED))
        assertEquals(TodayAnswerKind.DONE, done.kind)
        assertEquals("8.1", done.session?.number)
        assertEquals(70L, done.session?.runId)
        val double = answer(data(planned(easy, tempo)), progress(0 to PlanSessionStatus.COMPLETED))
        assertEquals(TodayAnswerKind.SESSION, double.kind)
        assertEquals(1, double.session?.index)
        assertEquals(listOf(0), double.others.map { it.index })
    }

    @Test
    fun aSkippedSessionIsNotAskedForAgain() {
        assertEquals(TodayAnswerKind.SKIPPED, answer(data(planned(tempo)), progress(0 to PlanSessionStatus.SKIPPED)).kind)
        val oneLeft = answer(data(planned(tempo, easy)), progress(0 to PlanSessionStatus.SKIPPED))
        assertEquals(TodayAnswerKind.SESSION to 1, oneLeft.kind to oneLeft.session?.index)
    }

    private fun plan() = TrainingPlan(
        id = "p",
        createdAt = "2026-12-20T00:00:00Z",
        goal = RaceGoal(distance = RaceDistance.HALF, date = "2027-02-28"),
        startDate = "2026-12-21",
        weeks = listOf(
            PlanWeek(
                weekNumber = 1,
                phase = PlanPhase.BASE,
                focus = "Build the base",
                days = (1..7).map { d ->
                    PlanDay(
                        d,
                        "2026-12-${20 + d}",
                        listOf(
                            if (d == 4) {
                                tempo
                            } else if (d % 2 == 0) {
                                easy
                            } else {
                                rest
                            }
                        )
                    )
                }
            )
        )
    )

    @Test
    fun theWeekMarksEachDayAndTodayFollowsTheHero() {
        val d = data(planned(tempo))
        val stored = PlanProgress(
            "p",
            "",
            listOf(PlanProgressEntry("2026-12-22.0", "2026-12-22", 0, PlanSessionStatus.COMPLETED, source = PlanProgressSource.MATCHER))
        )
        val week = todayWeek(d, answer(d), plan(), stored, imperial = false)
        assertEquals(1 to 1, week.weekNumber to week.weekCount)
        // The runs of the calendar week, also one the plan has no session for.
        assertEquals("31.0 km", week.doneText)
        val marks = week.days.map { it.mark }
        assertEquals(7, marks.size)
        assertEquals(listOf(TodayDayMark.REST, TodayDayMark.DONE, TodayDayMark.REST, TodayDayMark.PLANNED), marks.take(4))
        assertTrue(week.days[3].isToday && week.days[3].isHard)
        val easedDay = data(planned(easy))
        assertFalse(todayWeek(easedDay, answer(easedDay), plan(), null, imperial = false).days[3].isHard, "today was eased")
        val none = todayWeek(d, answer(d), null, null, imperial = false)
        assertEquals("31.0 km" to "42.1 km", none.doneText to none.lastWeekText)
        assertTrue(none.days.isEmpty() && none.fraction == null)
    }

    @Test
    fun theSessionPageShowsTodaysAnswerAndThePlansOtherDays() {
        // Readiness eased today: the page shows the eased run, not the plan's stored tempo.
        val a = answer(data(planned(easy)), change = eased)
        val today = SessionScreens.build(day, 0, day, a, plan(), null, imperial = false) as SessionScreenState.Session
        assertEquals("Easy run", today.model.session.title)
        assertEquals("Easy run", today.model.detail.title)
        assertEquals(eased, today.model.change)
        assertEquals("$day.0", today.model.key)

        val saturday = SessionScreens.build("2026-12-26", 0, day, a, plan(), null, imperial = false) as SessionScreenState.Session
        assertEquals("Easy run", saturday.model.session.title)
        assertNull(saturday.model.change)
        assertFalse(saturday.model.isToday || saturday.model.isPast)

        for ((date, index) in listOf("2026-12-25" to 0, "2026-12-26" to 3, "2027-05-01" to 0, day to 4)) {
            val page = SessionScreens.build(date, index, day, a, plan(), null, imperial = false)
            assertEquals(SessionScreenState.None(date), page)
        }
    }

    @Test
    fun theStepsKeepTheirRepeatsAmountsAndPaces() {
        val a = answer(data(planned(tempo)))
        val page = SessionScreens.build(day, 0, day, a, plan(), null, imperial = false) as SessionScreenState.Session
        val steps = page.model.detail.steps
        assertEquals(listOf(1, 3, 1), steps.map { it.repeat })
        val work = steps[1].parts
        assertEquals(listOf("2 km", "2 min"), work.map { it.amountText })
        assertEquals("4:20–4:12/km", work[0].paceText)
        assertNull(work[1].paceText)
        // 58 minutes can be cut to these; 20 is the shortest.
        assertEquals(listOf(50, 40, 30, 20), page.model.shorterMinutes)
    }

    @Test
    fun aSessionMovesOnlyToDaysStillAhead() {
        val a = answer(data(planned(tempo)))
        val page = SessionScreens.build(day, 0, day, a, plan(), null, imperial = false) as SessionScreenState.Session
        val days = page.model.moveDays
        assertEquals(listOf("2026-12-25", "2026-12-26", "2026-12-27"), days.map { it.date })
        assertEquals(listOf(false, true, false), days.map { it.taken })
    }

    @Test
    fun nothingMovesOntoADayACheckInHolds() {
        val a = answer(data(planned(tempo)))
        fun days(vararg held: String): List<String> {
            val under = HeldPlan(plan(), until = held.last(), days = held.associateWith { HeldDay(it, emptyList(), emptyList()) })
            val page = SessionScreens.build(day, 0, day, a, plan(), null, imperial = false, held = under)
            return (page as SessionScreenState.Session).model.moveDays.map { it.date }
        }
        assertEquals(listOf("2026-12-27"), days("2026-12-25", "2026-12-26"))
        assertEquals(emptyList(), days("2026-12-25", "2026-12-26", "2026-12-27"))
        assertEquals(emptyList(), days(day), "nor off one")
    }

    @Test
    fun aSuggestionHasNothingToMark() {
        val a = answer(data(plan = null))
        val page = SessionScreens.build(day, 0, day, a, null, null, imperial = false) as SessionScreenState.Session
        assertEquals(SessionSource.SUGGESTION, page.model.source)
        assertNull(page.model.key)
        assertTrue(page.model.detail.actions.isEmpty() && page.model.moveDays.isEmpty() && page.model.shorterMinutes.isEmpty())
        assertNull(page.model.status)
    }
}
