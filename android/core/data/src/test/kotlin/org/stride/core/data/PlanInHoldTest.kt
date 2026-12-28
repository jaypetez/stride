package org.stride.core.data

import java.time.Instant
import java.time.LocalDate
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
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
import org.stride.core.data.plan.CheckInHoldState
import org.stride.core.data.plan.PlanRequest
import org.stride.core.data.plan.PlanResult
import org.stride.core.data.plan.planInHold
import org.stride.core.model.CheckInSymptom
import org.stride.core.science.model.PlanDay
import org.stride.core.science.model.RaceDistance
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.model.WorkoutSuggestion
import org.stride.core.science.model.WorkoutType
import org.stride.core.science.plan.TodayAdaptation
import org.stride.core.science.plan.isPlannedQuality
import org.stride.core.shared.today.NO_RACE_FOR_NOW
import org.stride.core.shared.today.NO_RACE_WHILE_PAUSED

/** The plan while a check-in holds, when today's adapted plan is missing, failed or from another revision. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PlanInHoldTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private fun PlanDay.isHard() = sessions.any(::isPlannedQuality)

    private fun TrainingPlan.days() = weeks.flatMap { it.days }

    private fun TrainingPlan.day(date: String) = days().first { it.date == date }

    private val TestEnv.today: String get() = clock.today().toString()

    private fun TestEnv.at(day: LocalDate) {
        clock.instant = Instant.parse("${day}T09:00:00Z")
    }

    private suspend fun TestEnv.shown(saved: TrainingPlan): TrainingPlan =
        adaptation.state.first()?.today.planInHold(saved, adaptation.holdToday(), today)

    /** Runs [check] on a plan's first hard day. */
    private fun onAHardDay(check: suspend TestEnv.(plan: TrainingPlan) -> Unit) = runTest(UnconfinedTestDispatcher()) {
        val env = TestEnv(this, UnconfinedTestDispatcher(testScheduler), tmp.root)
        val plan = assertIs<PlanResult.Created>(
            env.plans.create(PlanRequest(RaceDistance.HALF, env.clock.today().plusWeeks(12)))
        ).plan
        env.at(LocalDate.parse(plan.days().first { it.isHard() }.date))
        env.check(plan)
    }

    private fun assertRests(shown: TrainingPlan, day: String) =
        assertTrue(shown.day(day).sessions.all { it.type == WorkoutType.REST }, shown.day(day).sessions.toString())

    @Test
    fun withoutAViewTheHoldItselfEasesThePlan() = onAHardDay { plan ->
        val none: TodayAdaptation? = null
        assertEquals(plan, none.planInHold(plan, CheckInHoldState(), today), "no hold, no change")
        for (symptom in listOf(CheckInSymptom.ABOVE_NECK, CheckInSymptom.SYSTEMIC, CheckInSymptom.CARDIAC)) {
            adaptation.checkIn(symptom)
            val state = adaptation.holdToday()
            val shown = none.planInHold(plan, state, today)
            val until = state.hold?.until
            val held = shown.days().filter { d -> d.date.orEmpty() >= today && (until == null || d.date.orEmpty() <= until) }
            assertTrue(held.isNotEmpty() && held.none { it.isHard() }, "$symptom")
            if (symptom != CheckInSymptom.ABOVE_NECK) assertRests(shown, today)
            if (symptom == CheckInSymptom.CARDIAC) {
                assertTrue(held.flatMap { it.sessions }.all { it.type == WorkoutType.REST || it.type == WorkoutType.RACE })
            }
        }
        assertEquals(plan, plans.current()?.plan, "the saved plan never changes")
    }

    @Test
    fun anAnswerThatCannotBeReadShowsThePlanPaused() = onAHardDay { plan ->
        val shown = (null as TodayAdaptation?).planInHold(plan, CheckInHoldState(unreadable = true), today)
        assertRests(shown, today)
        assertTrue(shown.days().filter { it.date.orEmpty() >= today }.none { it.isHard() })
    }

    @Test
    fun aViewThatFailsAfterTheAnswerNeverLeavesTheHardOneFromBefore() = onAHardDay { plan ->
        val before = assertNotNull(adaptation.todayView())
        assertTrue(before.today.orEmpty().any(::isPlannedQuality), before.today.toString())
        db.openHelper.writableDatabase.execSQL("DROP TABLE daily_load")

        assertFails { adaptation.checkIn(CheckInSymptom.SYSTEMIC) }

        assertNull(adaptation.state.first()?.today, "the view from before the answer is gone")
        assertRests(shown(plan), today)
        assertRests(before.planInHold(plan, adaptation.holdToday(), today), today)
    }

    /** The answer is kept in a file of its own: a database that cannot be read does not undo it. */
    @Test
    fun aSavedNoEndsTheStopEvenWhenTheDatabaseFails() = onAHardDay {
        val question = assertNotNull(adaptation.stopForWords().question)
        assertTrue(assertNotNull(adaptation.state.first()?.today).halted)
        db.openHelper.writableDatabase.execSQL("DROP TABLE plan_progress")

        assertTrue(adaptation.denySign(question), "the no is saved")

        assertFalse(adaptation.holdToday().stopped)
        assertNull(adaptation.state.first()?.today, "the stopped view is gone")
    }

    @Test
    fun aChangedRevisionStaysHeldBeforeItsOwnViewIsIn() = onAHardDay { plan ->
        adaptation.checkIn(CheckInSymptom.SYSTEMIC)
        assertNotNull(adaptation.state.first()?.today)
        val stored = assertNotNull(plans.current())
        val next = stored.copy(plan = plan.copy(revision = (plan.revision ?: 1) + 1))
        plans.saveRevision(next)

        assertNull(adaptation.state.first()?.today, "no view of the new revision yet")
        assertTrue(next.plan.day(today).isHard())
        assertRests(shown(next.plan), today)
    }

    private fun WorkoutSuggestion.assertNoTargets(why: String) {
        assertEquals(WorkoutType.RACE, type)
        assertEquals(why, description)
        assertTrue(title.none(Char::isDigit), title)
        assertNotNull(targetDistanceM, "the race itself stays")
        val targets = listOfNotNull(targetPaceSecPerKm, targetDurationSec, targetHrZone, targetTss, steps, heat)
        assertTrue(targets.isEmpty(), targets.toString())
    }

    @Test
    fun aRaceInsideAHoldStaysInSightWithoutTargets() = onAHardDay { plan ->
        val race = plan.days().first { d -> d.sessions.any { it.type == WorkoutType.RACE } }.date.orEmpty()
        val phases = listOf(
            Triple(CheckInSymptom.ABOVE_NECK, 0L, NO_RACE_FOR_NOW),
            Triple(CheckInSymptom.SYSTEMIC, 0L, NO_RACE_FOR_NOW),
            Triple(CheckInSymptom.SYSTEMIC, 2L, NO_RACE_FOR_NOW),
            Triple(CheckInSymptom.CARDIAC, 30L, NO_RACE_WHILE_PAUSED)
        )
        for ((symptom, since, why) in phases) {
            at(LocalDate.parse(race).minusDays(since))
            adaptation.checkIn(symptom)
            at(LocalDate.parse(race))
            val state = adaptation.holdToday()
            val view = assertNotNull(adaptation.todayView())
            for (v in listOf(null, view)) v.planInHold(plan, state, today).day(race).sessions.single().assertNoTargets(why)
            // A stop has no session of today at all; the others show the race the same way on Today, the widget and the coach.
            if (symptom == CheckInSymptom.CARDIAC) assertNull(view.today) else view.today.orEmpty().single().assertNoTargets(why)
            assertTrue(if (symptom == CheckInSymptom.CARDIAC) adaptation.confirmClearedByClinician() else adaptation.deleteCheckIn())
        }
        assertNotNull(plans.current()?.plan?.day(race)?.sessions?.single()?.targetPaceSecPerKm, "the saved race keeps its targets")
    }
}
