package org.stride.core.data

import java.time.Instant
import java.time.LocalDate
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
import org.stride.core.data.plan.PlanRequest
import org.stride.core.data.plan.PlanResult
import org.stride.core.data.plan.planInHold
import org.stride.core.data.sync.RoomMorningReportSource
import org.stride.core.data.sync.toTodayData
import org.stride.core.model.CheckInSymptom
import org.stride.core.science.model.PlanDay
import org.stride.core.science.model.RaceDistance
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.model.WorkoutSuggestion
import org.stride.core.science.model.WorkoutType
import org.stride.core.science.plan.isPlannedQuality
import org.stride.core.shared.morning.morningReport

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
        val shown = view.planInHold(plan).day(day)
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
