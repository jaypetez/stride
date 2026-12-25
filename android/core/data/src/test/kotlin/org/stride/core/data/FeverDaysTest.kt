package org.stride.core.data

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.stride.core.data.demo.DemoMode
import org.stride.core.data.metrics.toScience
import org.stride.core.data.plan.CheckInHoldState
import org.stride.core.data.plan.PlanRequest
import org.stride.core.data.plan.PlanResult
import org.stride.core.data.plan.checkInNote
import org.stride.core.data.plan.inHold
import org.stride.core.data.plan.planInHold
import org.stride.core.data.plan.toAdapt
import org.stride.core.data.sync.RoomMorningReportSource
import org.stride.core.data.sync.toTodayData
import org.stride.core.model.Activity
import org.stride.core.model.CheckInSymptom
import org.stride.core.model.DataSource
import org.stride.core.model.SportType
import org.stride.core.science.coach.IllnessKind
import org.stride.core.science.model.PlanDay
import org.stride.core.science.model.RaceDistance
import org.stride.core.science.model.ReadinessLevel
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.model.WorkoutSuggestion
import org.stride.core.science.model.WorkoutType
import org.stride.core.science.plan.DayReadiness
import org.stride.core.science.plan.TodayAdaptation
import org.stride.core.science.plan.isPlannedQuality
import org.stride.core.shared.morning.GENERIC_TITLE
import org.stride.core.shared.morning.morningReport
import org.stride.core.shared.plan.AdaptSources
import org.stride.core.shared.plan.PlanAdapt
import org.stride.core.shared.today.CheckInAnswer
import org.stride.core.shared.today.CheckInHold
import org.stride.core.shared.today.checkInHold

/**
 * A fever over the same hard day, answered so that the day is in turn its last rest day, its first and last easy day and
 * the day after: rest, easy, easy, then the hard session again, on every surface that reads core:data.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class FeverDaysTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private fun PlanDay.isHard() = sessions.any(::isPlannedQuality)

    private fun TrainingPlan.day(date: String) = weeks.flatMap { it.days }.first { it.date == date }

    private fun TestEnv.at(day: LocalDate) {
        clock.instant = Instant.parse("${day}T09:00:00Z")
    }

    /** Runs [check] on one hard day of a plan for each day of a fever, with the day's number since the answer. */
    private fun onAHardDay(check: suspend TestEnv.(since: Long, day: String, plan: TrainingPlan) -> Unit) =
        runTest(UnconfinedTestDispatcher()) {
            val dispatcher = UnconfinedTestDispatcher(testScheduler)
            val env = TestEnv(this, dispatcher, tmp.root)
            DemoMode(env.context, env.holder, env.prefs, env.clock, env.recomputer, dispatcher).load(env.db)
            val plan = assertIs<PlanResult.Created>(
                env.plans.create(PlanRequest(RaceDistance.HALF, env.clock.today().plusWeeks(12)))
            ).plan
            val hard = LocalDate.parse(plan.weeks.flatMap { it.days }.first { it.isHard() }.date)
            for (since in LAST_REST..AFTER) {
                env.at(hard.minusDays(since))
                env.adaptation.checkIn(CheckInSymptom.SYSTEMIC)
                env.at(hard)
                env.check(since, hard.toString(), plan)
                env.adaptation.deleteCheckIn()
            }
        }

    @Test
    fun todayAndThePlanRestThenEaseThenGoOn() = onAHardDay { since, day, plan ->
        val view = assertNotNull(adaptation.todayView())
        val shown = view.planInHold(plan, adaptation.holdToday(), day).day(day)
        val today = view.today.orEmpty()
        when (since) {
            LAST_REST -> assertTrue(today.all { it.type == WorkoutType.REST }, "$since: ${today.map { it.title }}")
            in EASY_DAYS -> assertTrue(today.any { it.type == WorkoutType.EASY } && today.none(::isPlannedQuality), "$since: $today")
            else -> assertTrue(today.any(::isPlannedQuality), "$since: ${today.map { it.title }}")
        }
        assertEquals(since == AFTER, shown.isHard(), "the plan's own day, $since days on")
        if (since < AFTER) assertEquals(today, shown.sessions, "the plan shows the day as Today does")
        assertTrue(assertNotNull(plans.current()).plan.day(day).isHard(), "the saved plan never changes")
    }

    @Test
    fun theMorningReportNamesWhatTheDayAllows() = onAHardDay { since, _, plan ->
        val report = RoomMorningReportSource(insights(), adaptation, holder, prefs, clock).report()
        val hard = plan.weeks.flatMap { it.days }.first { it.isHard() }.sessions.first(::isPlannedQuality).title
        assertEquals(since == LAST_REST, "rest day" in report.body, "$since: ${report.body}")
        assertEquals(since in EASY_DAYS, "Easy run" in report.body && hard !in report.body, "$since: ${report.body}")
        assertEquals(since == AFTER, hard in report.body, "$since: ${report.body}")
        if (since < AFTER) assertEquals(GENERIC_TITLE, report.title, "$since days on: no readiness during a hold")
        assertFalse(SYMPTOMS.containsMatchIn(report.title + report.body), report.body)
    }

    @Test
    fun theSuggestionWithoutAPlanFollowsToo() = onAHardDay { since, _, _ ->
        val hold = adaptation.hold.first()
        val data = insights().today().copy(nextWorkout = HARD).toTodayData(null, null, hold.illness, hold.hold?.phase)
        val expected = when (since) {
            LAST_REST -> null
            in EASY_DAYS -> WorkoutType.EASY
            else -> HARD.type
        }
        assertEquals(expected, data.nextWorkout?.type, "$since days on")
        val body = morningReport(data, emptyList(), imperial = false).body
        assertEquals(since == AFTER, HARD.title in body, body)
        assertFalse(SYMPTOMS.containsMatchIn(body), body)
    }

    /** One easy run on [date], as synced. */
    private fun run(date: LocalDate) = Activity(
        id = date.toEpochDay(),
        name = "Run $date",
        sport = SportType.RUN,
        startEpochSec = date.atTime(7, 0).toEpochSecond(ZoneOffset.UTC),
        timeZone = "UTC",
        durationSec = 2_700.0,
        movingTimeSec = 2_700.0,
        distanceM = 7_500.0,
        elevationGainM = 10.0,
        avgHr = null,
        maxHr = null,
        avgSpeedMps = 2.8,
        maxSpeedMps = 3.2,
        avgCadenceSpm = 170.0,
        calories = 300.0,
        source = DataSource.GARMIN
    )

    private class Missed(val name: String, val view: TodayAdaptation, val hold: CheckInHold) {
        /** The days the hold covers that hold a hard session after all. */
        fun hardDays(plan: TrainingPlan?): List<String> = plan?.weeks.orEmpty().flatMap { it.days }
            .filter { d -> d.sessions.any(::isPlannedQuality) }
            .mapNotNull { it.date }
            .filter { it >= view.date && it <= hold.until.orEmpty() }
            .map { "$name: $it" }
    }

    /** Every hard day of a plan, missed with low readiness, then seen one and two days later in each phase of a fever. */
    private fun afterLowReadiness(check: suspend TestEnv.(plan: TrainingPlan, cases: List<Missed>) -> Unit) =
        runTest(UnconfinedTestDispatcher()) {
            val env = TestEnv(this, UnconfinedTestDispatcher(testScheduler), tmp.root)
            val plan = assertIs<PlanResult.Created>(
                env.plans.create(PlanRequest(RaceDistance.HALF, env.clock.today().plusWeeks(12)))
            ).plan
            val stored = assertNotNull(env.plans.current()).toAdapt()
            val profile = env.recomputer.resolvedProfile()
            val hardDays = plan.weeks.flatMap { it.days }.filter { it.isHard() }.map { LocalDate.parse(it.date) }
            val cases = hardDays.flatMap { missed ->
                (1L..2L).flatMap { after -> (0L..EASY_DAYS.last).map { since -> Triple(missed, after, since) } }
            }.map { (missed, after, since) ->
                val today = missed.plusDays(after)
                val answered = today.minusDays(since).toString()
                val hold = assertNotNull(checkInHold(CheckInAnswer(IllnessKind.SYSTEMIC, answered, answered), today.toString()))
                val runs = (0L..40L).map(today::minusDays).filter { it != missed }.map { run(it).toScience(null, ZoneOffset.UTC) }
                val sources = AdaptSources(
                    profile = profile,
                    activities = runs.reversed(),
                    progress = null,
                    races = emptyList(),
                    wellness = emptyList(),
                    dailyLoads = emptyList(),
                    readiness = mapOf(missed.toString() to DayReadiness(ReadinessLevel.LOW))
                )
                val now = "${today}T09:00:00Z"
                val inputs = PlanAdapt.inputs(plan, sources, today.toString(), now)
                val note = checkInNote(CheckInSymptom.SYSTEMIC)
                Missed("$missed missed, $since days on", PlanAdapt.view(stored, inputs, note, today.toString(), now, hold), hold)
            }
            env.check(plan, cases)
        }

    @Test
    fun aHardSessionMissedOnLowReadinessNeverComesBackOnAHeldDay() = afterLowReadiness { plan, cases ->
        assertTrue(cases.size > 50, "${cases.size} cases")
        val shown = cases.flatMap { c ->
            val state = CheckInHoldState(hold = c.hold)
            val view = c.view.inHold(c.hold, null)
            c.hardDays(view.plan) + c.hardDays(view.planInHold(plan, state, view.date)) +
                c.hardDays(c.view.planInHold(plan, state, view.date)) +
                listOf("${c.name}: today").filter { view.today.orEmpty().any(::isPlannedQuality) }
        }
        assertEquals(emptyList(), shown, "whatever the engine's readiness rule moved")
    }

    /** The same from the shared engine alone, `adaptPlanForToday`, before core:data applies the hold to what it returns. */
    @Test
    fun theEngineItselfMovesNoMissedHardSessionOntoAHeldDay() = afterLowReadiness { _, cases ->
        assertEquals(emptyList(), cases.flatMap { it.hardDays(it.view.plan) })
    }

    private companion object {
        const val LAST_REST = 1L
        const val AFTER = 4L
        val EASY_DAYS = 2L..3L
        val HARD = WorkoutSuggestion(
            type = WorkoutType.THRESHOLD,
            title = "Threshold run",
            description = "",
            rationale = "",
            targetDurationSec = 3_600.0
        )
        val SYMPTOMS = Regex("\\b(ill|illness|sick|fever|symptom\\w*|chest|cold)\\b", RegexOption.IGNORE_CASE)
    }
}
