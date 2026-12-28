package org.stride.core.data

import java.time.LocalDate
import java.time.ZoneOffset
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.stride.core.data.plan.PlanRequest
import org.stride.core.data.plan.PlanSaveResult
import org.stride.core.data.repository.ActivityRepository
import org.stride.core.data.repository.RaceRepository
import org.stride.core.data.repository.RunFeelRepository
import org.stride.core.data.repository.RunReviewRepository
import org.stride.core.database.toEntity
import org.stride.core.model.CheckInSymptom
import org.stride.core.model.DailyWellness
import org.stride.core.science.model.PlanSessionStatus
import org.stride.core.science.model.RaceDistance
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.model.WorkoutSuggestion
import org.stride.core.science.model.WorkoutType
import org.stride.core.science.plan.AcceptedFinding
import org.stride.core.science.plan.PainSeverity
import org.stride.core.science.plan.StepStatus
import org.stride.core.science.plan.planDayDate
import org.stride.core.science.plan.planSessions
import org.stride.core.science.plan.plannedIntensityLevel
import org.stride.core.science.plan.validatePlan
import org.stride.core.shared.plan.SessionState
import org.stride.core.shared.review.WeekReviewModel
import org.stride.core.shared.runs.RunPlanLinks
import org.stride.core.shared.today.NO_RACE_ASK_FIRST
import org.stride.core.shared.today.NO_RACE_FOR_NOW
import org.stride.core.shared.today.PAUSED_FOR_NOW

/** #1226: next week in the week review is the plan as the check-ins leave it, as the Plan tab shows it. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class WeekReviewHoldsTest : PainAppCase() {
    private fun TestScope.reviews(app: PainApp): RunReviewRepository {
        val d: CoroutineDispatcher = UnconfinedTestDispatcher(testScheduler)
        val env = app.env
        return RunReviewRepository(
            ActivityRepository(env.holder),
            RaceRepository(env.holder, env.clock, d),
            RunFeelRepository(env.holder, env.clock, d),
            env.plans,
            env.progress,
            app.adaptation,
            env.holder,
            env.prefs,
            env.clock,
            d
        )
    }

    /** The review of the week ending on [sunday]. */
    private suspend fun RunReviewRepository.week(sunday: LocalDate): WeekReviewModel = observeWeekReview(sunday.minusDays(6)).first()

    private fun TrainingPlan.titles(): Map<String, String> = planSessions(this).associate { it.key to it.session.title }

    /** Every session named for next week is one the Plan tab shows, with its title there. */
    private suspend fun PainApp.assertAsShown(review: WeekReviewModel) {
        val shown = shown().plan.titles()
        review.nextSessions.forEach { assertEquals(shown[it.key], it.title, it.date) }
    }

    /** A saved plan, on the Sunday before a week the review names sessions of. */
    private suspend fun TestScope.sunday(app: PainApp): LocalDate {
        app.plan()
        val sunday = DAY.plusWeeks(1)
        app.at(sunday)
        assertTrue(reviews(app).week(sunday).nextSessions.isNotEmpty(), "a week with sessions")
        return sunday
    }

    @Test
    fun aFeverReachesIntoNextWeek() = test { app ->
        val sunday = sunday(app)
        val before = reviews(app).week(sunday)
        app.adaptation.checkIn(CheckInSymptom.SYSTEMIC)
        assertNotEquals(app.saved().titles(), app.shown().plan.titles(), "the fever changes days of the plan")
        val review = reviews(app).week(sunday)
        app.assertAsShown(review)
        assertNotEquals(before.nextSessions, review.nextSessions)
        assertNoWords(review)
    }

    @Test
    fun painNotSavedInThePlanReachesIntoNextWeek() = test { app ->
        val sunday = sunday(app)
        app.adaptation.checkInPain(pain(PainSeverity.SEVERE).copy(since = sunday.toString()))
        val review = reviews(app).week(sunday)
        app.assertAsShown(review)
        assertNoWords(review)
    }

    @Test
    fun noSessionsWhileTrainingIsStopped() = test { app ->
        val sunday = sunday(app)
        app.adaptation.checkIn(CheckInSymptom.CARDIAC)
        assertTrue(app.shown().stopped)
        val review = reviews(app).week(sunday)
        assertEquals(emptyList(), review.nextSessions)
        assertNull(review.nextWeekDistanceText)
        assertEquals(PAUSED_FOR_NOW, review.nextWeekNote)
        assertNoWords(review)
    }

    /** Once the eased plan is saved, "What changed in your plan" does not say why either. */
    @Test
    fun painSavedInThePlanIsNotNamed() = test { app ->
        val sunday = sunday(app)
        app.adaptation.checkInPain(pain(PainSeverity.SEVERE).copy(since = sunday.toString()))
        assertIs<PlanSaveResult.Saved>(app.editing.applyKeptPain())
        val review = reviews(app).week(sunday)
        assertTrue(review.planChanges.isNotEmpty(), "the change is listed")
        app.assertAsShown(review)
        assertNoWords(review)
    }

    /**
     * #1269: a run on a day the fever held is not held against the session the runner was told not to do, once that day is
     * over: not on the run page, in the runs list, in the durability trend or in the week review.
     */
    @Test
    fun aPastHeldDayIsNotJudged() {
        for (ill in listOf(false, true)) {
            tmp.root.listFiles().orEmpty().forEach { it.deleteRecursively() }
            test { app ->
                app.plan()
                val hard = planSessions(app.saved()).first { plannedIntensityLevel(it.session) >= 1 }
                val day = LocalDate.parse(hard.date)
                app.at(day)
                if (ill) app.adaptation.checkIn(CheckInSymptom.SYSTEMIC)
                app.today()
                val runs = planRuns(app.saved(), before = day.plusDays(1))
                val id = runs.single { it.name == "Run ${hard.key}" }.id
                app.env.db.activityDao().upsert(runs.map { it.toEntity(ZoneOffset.UTC) })
                app.env.progress.refresh()
                app.at(day.plusDays(1))
                app.env.progress.refresh()

                val why = "ill $ill"
                val stored = assertNotNull(app.env.progress.progress.first()).entries.single { it.key == hard.key }
                assertEquals("$id", stored.activityId, "the match itself is kept")
                val listed = assertNotNull(app.env.progress.judged.first()).entries.map { it.key }
                assertEquals(!ill, hard.key in listed, why)
                val page = assertNotNull(reviews(app).observeRunDetail(id).first())
                assertEquals(hard.key.takeUnless { ill }, page.session?.key, why)
                assertEquals(ill, page.execution == null, why)
                val review = reviews(app).week(day.plusDays(7L - day.dayOfWeek.value))
                val row = review.keySessions.firstOrNull { it.key == hard.key }
                assertEquals(ill, row == null, why)
                assertNoWords(review)
            }
        }
    }

    /** #1320: a run cut short counts against nobody on an eased day, nor once its week is too old to know: Plan, runs, run page. */
    @Test
    fun aRunCutShortIsNotJudgedOnAnEasedDayOrLongAfter() = test { app ->
        app.plan()
        val easy = planSessions(app.saved()).first { plannedIntensityLevel(it.session) < 1 }
        val day = LocalDate.parse(easy.date)
        val run = planRuns(app.saved(), before = day.plusDays(1)).single { it.name == "Run ${easy.key}" }
        val short = run.copy(
            distanceM = run.distanceM * CUT_SHORT,
            durationSec = run.durationSec * CUT_SHORT,
            movingTimeSec = run.movingTimeSec * CUT_SHORT
        )
        app.env.db.activityDao().upsert(listOf(short.toEntity(ZoneOffset.UTC)))
        app.at(day.plusDays(1))
        app.env.progress.refresh()
        suspend fun state() = assertNotNull(app.editing.session(easy.key).first()).also { assertEquals("${run.id}", it.matchedRunId) }.state
        suspend fun mark() = RunPlanLinks.sessions(app.saved(), app.env.progress.judged.first())[run.id]?.statusText
        suspend fun page() = assertNotNull(reviews(app).observeRunDetail(run.id).first()).session?.key
        assertEquals(listOf(SessionState.PARTLY_DONE, "Partly done", easy.key), listOf(state(), mark(), page()))
        val km = assertNotNull(app.editing.week(1).first()).totals

        app.at(day.plusDays(70))
        assertEquals(listOf(SessionState.PLANNED, null, null), listOf(state(), mark(), page()), "ten weeks later")
        assertEquals(km, assertNotNull(app.editing.week(1).first()).totals, "what was run still counts")

        app.at(day.plusDays(1))
        app.env.plans.noteDays { it.copy(excused = it.excused + easy.date) }
        assertEquals(listOf(SessionState.DONE, null, null), listOf(state(), mark(), page()), "an eased day")
    }

    /** #1320: the runner did today's shorter run and opens it at once: it is not held against the longer one that is saved. */
    @Test
    fun aRunOfTodayIsNotJudgedOnceTodayWasEased() {
        for (why in listOf("an ordinary day", "readings", "a check-in")) {
            tmp.root.listFiles().orEmpty().forEach { it.deleteRecursively() }
            test { app ->
                app.plan()
                val hard = planSessions(app.saved()).first { plannedIntensityLevel(it.session) >= 1 }
                val day = LocalDate.parse(hard.date)
                app.at(day)
                when (why) {
                    "readings" -> app.env.db.wellnessDao()
                        .upsert(listOf(DailyWellness(hard.date, restingHr = 70, hrvLastNightMs = 22.0, sleepSec = 14_400).toEntity()))

                    "a check-in" -> app.adaptation.checkIn(CheckInSymptom.SYSTEMIC)
                }
                app.adaptation.afterSync()
                val run = planRuns(app.saved(), before = day.plusDays(1)).single { it.name == "Run ${hard.key}" }
                val short = run.copy(
                    distanceM = run.distanceM * CUT_SHORT,
                    durationSec = run.durationSec * CUT_SHORT,
                    movingTimeSec = run.durationSec * CUT_SHORT
                )
                app.env.db.activityDao().upsert(listOf(short.toEntity(ZoneOffset.UTC)))
                app.env.progress.refresh()
                app.adaptation.afterSync()

                val shown = assertNotNull(app.env.progress.shown.first().all).entries.single { it.key == hard.key }.status
                val mark = RunPlanLinks.sessions(app.saved(), app.env.progress.judged.first())[run.id]?.statusText
                val page = assertNotNull(reviews(app).observeRunDetail(run.id).first())
                val seen = listOf(shown, mark, page.session?.statusText, page.execution == null)
                val judged = listOf(PlanSessionStatus.PARTIAL, "Partly done", "Partly done", false)
                val open = listOf(PlanSessionStatus.COMPLETED, null, null, true)
                val ordinary = why == "an ordinary day"
                assertEquals(if (ordinary) judged else open, seen, why)
                val row = reviews(app).week(day.plusDays(7L - day.dayOfWeek.value)).keySessions.firstOrNull { it.key == hard.key }
                if (ordinary) {
                    assertEquals("Partly done", row?.stateText)
                } else {
                    assertTrue(row == null || row.stateText == "Done", "$why: $row")
                    assertNull(row?.resultText, why)
                }
            }
        }
    }

    /** #1320: long after a run done as planned its page still compares it, unless a word of that is against the runner. */
    @Test
    fun anOldRunKeepsAComparisonThatSaysNothingAgainstTheRunner() {
        for (fast in listOf(false, true)) {
            tmp.root.listFiles().orEmpty().forEach { it.deleteRecursively() }
            test { app ->
                app.plan()
                val easy = planSessions(app.saved()).first { plannedIntensityLevel(it.session) < 1 }
                val day = LocalDate.parse(easy.date)
                val asked = planRuns(app.saved(), before = day.plusDays(1)).single { it.name == "Run ${easy.key}" }
                val pace = if (fast) TOO_FAST else 1.0
                val run = asked.copy(durationSec = asked.durationSec * pace, movingTimeSec = asked.durationSec * pace)
                app.env.db.activityDao().upsert(listOf(run.toEntity(ZoneOffset.UTC)))
                app.at(day.plusDays(1))
                app.env.progress.refresh()
                suspend fun page() = assertNotNull(reviews(app).observeRunDetail(run.id).first())
                val recent = page()
                assertEquals(if (fast) StepStatus.A_LITTLE_FAST else StepStatus.ON_TARGET, recent.execution?.status)

                app.at(day.plusDays(70))
                assertEquals(if (fast) recent.copy(execution = null) else recent, page(), "fast $fast")
            }
        }
    }

    /** #1320: the app stayed closed after severe pain, and the next answer ends or replaces it before Today was opened. */
    @Test
    fun theRestDaysOfAPainAnswerAreKeptWhenItIsReplaced() {
        for (next in listOf(PainSeverity.NONE, PainSeverity.MODERATE, PainSeverity.SEVERE)) {
            tmp.root.listFiles().orEmpty().forEach { it.deleteRecursively() }
            test { app ->
                app.plan()
                app.adaptation.checkInPain(pain(PainSeverity.SEVERE))
                val day = DAY.plusDays(4)
                app.at(day)
                app.adaptation.checkInPain(pain(next).copy(since = day.toString()))
                val rested = (0L..3L).map { DAY.plusDays(it).toString() }
                val excused = app.env.plans.dayLog.first().excused
                assertTrue(excused.containsAll(rested), "$next: $excused")
            }
        }
    }

    /** Saves the plan with only this session on each of these days. */
    private suspend fun PainApp.planWith(sessions: Map<LocalDate, WorkoutSuggestion>) {
        val stored = assertNotNull(env.plans.current())
        val byDate = sessions.mapKeys { it.key.toString() }
        val weeks = stored.plan.weeks.map { week ->
            week.copy(
                days = week.days.map { day ->
                    val date = planDayDate(stored.plan, week, day)
                    byDate[date]?.let { day.copy(sessions = listOf(it.copy(date = date))) } ?: day
                }
            )
        }
        val plan = stored.plan.copy(weeks = weeks)
        // The rest of the week stays as it was, so its shares are off; that is not what is tested here.
        val accepted = validatePlan(plan, stored.context).violations.map { it.rule }.distinct().flatMap { rule ->
            plan.weeks.flatMap { w -> (listOf(null) + (1..7)).map { AcceptedFinding(rule, w.weekNumber, it) } }
        }
        env.plans.save(stored.copy(plan = plan, context = stored.context.copy(accepted = accepted)))
    }

    /**
     * #1269: Saturday's 8 km tempo was not run and Sunday's long run was held. The matcher gives Sunday's 6 km jog to the tempo,
     * but a jog on a held day is not held against it either.
     */
    @Test
    fun aJogOnAHeldDayIsNotJudgedAsTheDayBefore() {
        for (ill in listOf(false, true)) {
            tmp.root.listFiles().orEmpty().forEach { it.deleteRecursively() }
            test { app ->
                val sunday = DAY.plusWeeks(1)
                val saturday = sunday.minusDays(1)
                val plan = app.plan()
                val any = planSessions(plan).first { plannedIntensityLevel(it.session) >= 1 }.session.copy(label = null, steps = null)
                val rest = plan.weeks.flatMap { w -> w.days.flatMap { it.sessions } }.first { it.type == WorkoutType.REST }
                app.planWith(
                    mapOf(
                        saturday to any.copy(type = WorkoutType.TEMPO, targetDistanceM = 8_000.0, targetDurationSec = 2_400.0),
                        sunday to any.copy(type = WorkoutType.LONG, targetDistanceM = 16_000.0, targetDurationSec = 5_760.0),
                        sunday.plusDays(1) to rest
                    )
                )
                val runs = planRuns(app.saved(), before = saturday)
                app.env.db.activityDao().upsert(runs.map { it.toEntity(ZoneOffset.UTC) })
                app.at(sunday)
                app.env.progress.refresh()
                if (ill) app.adaptation.checkIn(CheckInSymptom.SYSTEMIC)
                app.today()
                val jog = runs.last().copy(
                    id = JOG,
                    startEpochSec = sunday.atTime(8, 0).toEpochSecond(ZoneOffset.UTC),
                    distanceM = 6_000.0,
                    durationSec = 2_160.0,
                    movingTimeSec = 2_160.0
                )
                app.env.db.activityDao().upsert(listOf(jog.toEntity(ZoneOffset.UTC)))
                app.at(sunday.plusDays(1))
                app.env.progress.refresh()

                val why = "ill $ill"
                val tempo = "$saturday.0"
                val stored = assertNotNull(app.env.progress.progress.first()).entries.single { it.activityId == "$JOG" }
                assertEquals(tempo, stored.key, "$why: the match itself is kept")
                val listed = assertNotNull(app.env.progress.judged.first()).entries.map { it.key }
                assertEquals(!ill, tempo in listed, why)
                val page = assertNotNull(reviews(app).observeRunDetail(JOG).first())
                assertEquals(tempo.takeUnless { ill }, page.session?.key, why)
                val review = reviews(app).week(sunday)
                val rows = review.keySessions.map { it.date }
                assertEquals(!ill, saturday.toString() in rows, "$why: $rows")
                assertEquals(!ill, sunday.toString() in rows, "$why: $rows")
                assertTrue("lined up" !in review.headline, "$why: ${review.headline}")
                assertNoWords(review)
            }
        }
    }

    /** An open page follows the answers: held, stopped, and as saved again. */
    @Test
    fun anOpenPageFollowsTheAnswers() = test { app ->
        val sunday = sunday(app)
        val open = MutableStateFlow<WeekReviewModel?>(null)
        val page = backgroundScope.launch { reviews(app).observeWeekReview(sunday.minusDays(6)).collect { open.value = it } }
        val saved = open.filterNotNull().first()
        app.adaptation.checkIn(CheckInSymptom.SYSTEMIC)
        open.filterNotNull().first { it.nextSessions != saved.nextSessions && it.nextWeekNote == null }
        app.adaptation.checkIn(CheckInSymptom.CARDIAC)
        open.filterNotNull().first { it.nextWeekNote == PAUSED_FOR_NOW }
        assertTrue(app.adaptation.confirmClearedByClinician())
        open.filterNotNull().first { it.nextWeekNote == null && it.nextSessions == saved.nextSessions }
        page.cancel()
    }

    /** The week that is over is the same whatever holds now. */
    @Test
    fun theWeekThatIsOverKeepsItsNumbers() = test { app ->
        val plan = app.plan()
        val sunday = DAY.plusWeeks(1)
        val monday = sunday.plusDays(1)
        app.env.db.activityDao().upsert(planRuns(plan, before = monday).map { it.toEntity(app.env.clock.zone()) })
        app.at(monday)
        app.env.progress.refresh()
        fun WeekReviewModel.past() = copy(nextSessions = emptyList(), nextWeekDistanceText = null, nextWeekNote = null)
        val before = reviews(app).week(sunday)
        assertTrue(before.keySessions.isNotEmpty() && before.tiles.any { it.plannedText != null })
        for (symptom in listOf(CheckInSymptom.SYSTEMIC, CheckInSymptom.CARDIAC)) {
            app.adaptation.checkIn(symptom)
            assertEquals(before.past(), reviews(app).week(sunday).past(), symptom.name)
        }
    }

    /** The week that is over with one run missed and the others longer than asked, on the Monday after it; and its long run. */
    private suspend fun PainApp.longWeek(): Long {
        val runs = planRuns(plan(), before = DAY.plusDays(8)).drop(1).map {
            it.copy(distanceM = it.distanceM * LONGER, durationSec = it.durationSec * LONGER, movingTimeSec = it.durationSec * LONGER)
        }
        env.db.activityDao().upsert(runs.map { it.toEntity(env.clock.zone()) })
        at(DAY.plusDays(8))
        env.progress.refresh()
        return runs.last().id
    }

    /** Last week's review, this week's, and the page of last week's long run. */
    private suspend fun TestScope.texts(app: PainApp, run: Long): List<String> = reviews(app).let { all ->
        listOf(all.week(DAY.plusDays(7)), all.week(DAY.plusDays(14)), all.observeRunDetail(run).first()?.execution).map { "$it" }
    }

    private suspend fun TestScope.assertNoAdvice(app: PainApp, answer: suspend () -> Unit) {
        val run = app.longWeek()
        val before = texts(app, run)
        for (said in listOf("The plan carries on from here", "Keep the next easy day easy.")) assertTrue(said in before[0], before[0])
        assertTrue("just starting" in before[1], before[1])
        assertTrue("Keep the next easy day easy." in before[2], before[2])
        answer()
        val now = texts(app, run)
        now.forEach { assertNull(ADVICE.find(it)?.value, it) }
        for (fact in listOf("1 session did not happen.", "Longer than planned.")) assertTrue(fact in now[0], now[0])
        assertTrue("Longer than planned." in now[2], now[2])
    }

    @Test
    fun noAdviceWhileTrainingIsStopped() = test { app ->
        assertNoAdvice(app) { app.adaptation.checkIn(CheckInSymptom.CARDIAC) }
    }

    @Test
    fun noAdviceWhileAFeverRestsToday() = test { app ->
        assertNoAdvice(app) { app.adaptation.checkIn(CheckInSymptom.SYSTEMIC) }
    }

    @Test
    fun noAdviceWhilePainRestsToday() = test { app ->
        assertNoAdvice(app) { app.adaptation.checkInPain(pain(PainSeverity.SEVERE).copy(since = app.env.clock.today().toString())) }
    }

    /** A Wednesday, with the race on the Saturday of the same week. */
    private suspend fun TestScope.raceWeek(app: PainApp, answer: suspend (wednesday: String) -> Unit): String {
        val race = LocalDate.parse("2027-01-23")
        app.env.plans.create(PlanRequest(RaceDistance.HALF, race))
        val wednesday = race.minusDays(3)
        app.at(wednesday)
        suspend fun row() = reviews(app).week(race.plusDays(1)).keySessions.single { it.date == race.toString() }
        assertEquals("Still to come", row().stateText)
        answer(wednesday.toString())
        assertTrue(app.shown().days.getValue(race.toString()).race, "the race's day is held")
        return "${row()}"
    }

    @Test
    fun aFeverHoldsTheRaceOfThisWeek() = test { app ->
        val row = raceWeek(app) { app.adaptation.checkIn(CheckInSymptom.SYSTEMIC) }
        assertTrue(NO_RACE_FOR_NOW in row && "Still to come" !in row, row)
    }

    @Test
    fun painHoldsTheRaceOfThisWeek() = test { app ->
        val row = raceWeek(app) { app.adaptation.checkInPain(pain(PainSeverity.SEVERE).copy(since = it)) }
        assertTrue(NO_RACE_ASK_FIRST in row && "Still to come" !in row, row)
    }

    @Test
    fun painSavedInThePlanHoldsTheRaceOfThisWeek() = test { app ->
        val row = raceWeek(app) {
            app.adaptation.checkInPain(pain(PainSeverity.SEVERE).copy(since = it))
            assertIs<PlanSaveResult.Saved>(app.editing.applyKeptPain())
        }
        assertTrue(NO_RACE_ASK_FIRST in row && "Still to come" !in row, row)
    }

    /** The page's own words; a plan always says some of them, but not here. */
    private fun assertNoWords(review: WeekReviewModel) {
        assertNull(HEALTH_WORDS.find(review.toString())?.value)
    }

    private companion object {
        const val LONGER = 1.5
        const val CUT_SHORT = 0.6
        const val TOO_FAST = 0.7
        const val JOG = 9_000L
        val ADVICE = Regex("carries on|next easy day|Slower is fine|good answer|just starting|steps up to|of the plan\\b")
        val HEALTH_WORDS = Regex("(?i)\\b(pain|knee|hurts?|injur\\w*|ill|illness|sick|fever|chest|cardiac|symptoms?)\\b")
    }
}
