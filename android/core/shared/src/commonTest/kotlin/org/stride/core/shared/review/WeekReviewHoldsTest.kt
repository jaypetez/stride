package org.stride.core.shared.review

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.stride.core.model.UnitSystem
import org.stride.core.science.coach.IllnessKind
import org.stride.core.science.coach.makeSession
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.model.WorkoutType
import org.stride.core.science.plan.planDayDate
import org.stride.core.science.plan.planSessions
import org.stride.core.science.util.DateKeys
import org.stride.core.shared.metrics.SyncRecomputeGolden
import org.stride.core.shared.plan.AdaptationKind
import org.stride.core.shared.plan.AdaptationLog
import org.stride.core.shared.plan.AppliedAdaptation
import org.stride.core.shared.plan.HeldPlan
import org.stride.core.shared.plan.heldPlan
import org.stride.core.shared.today.CheckInEnd
import org.stride.core.shared.today.CheckInHold
import org.stride.core.shared.today.CheckInPhase
import org.stride.core.shared.today.NO_RACE_FOR_NOW
import org.stride.core.shared.today.NO_RUNNING_FOR_NOW
import org.stride.core.shared.today.PAUSED_FOR_NOW

/** #1226: what is still to come is the plan as the check-ins leave it; what is over stays as it was. */
class WeekReviewHoldsTest {
    private val today = SyncRecomputeGolden.TODAY
    private val thisWeek = "2026-12-07"
    private val lastWeek = "2026-11-30"
    private val nextMonday = DateKeys.addDays(thisWeek, 7)
    private val nextWeek = nextMonday..DateKeys.addDays(nextMonday, 6)

    /** Rest through [until], for an illness. */
    private fun resting(until: String, plan: TrainingPlan = ReviewSamples.plan): HeldPlan {
        val hold = CheckInHold(IllnessKind.SYSTEMIC, today, today, CheckInPhase.REST, until, until, CheckInEnd.DATE)
        return heldPlan(plan, ReviewSamples.progress, hold, stopped = false, today = today)
    }

    private val stopped = heldPlan(ReviewSamples.plan, ReviewSamples.progress, hold = null, stopped = true, today = today)

    private fun review(weekStart: String, held: HeldPlan?, plan: TrainingPlan = ReviewSamples.plan) =
        WeekReviews.build(ReviewSamples.weekRows(weekStart).copy(plan = plan, held = held), UnitSystem.METRIC)

    @Test
    fun aHeldDayOfNextWeekIsNotNamed() {
        val saved = review(thisWeek, null)
        val first = saved.nextSessions.first().date
        val held = resting(until = first)
        val review = review(thisWeek, held)
        assertTrue(review.nextSessions.isNotEmpty() && review.nextSessions.none { it.date <= first }, "$review")
        assertNotEquals(saved.nextWeekDistanceText, review.nextWeekDistanceText)
        assertNull(review.nextWeekNote)
        val shown = planSessions(held.plan).associate { it.key to it.session.title }
        review.nextSessions.forEach { assertEquals(shown[it.key], it.title) }
    }

    @Test
    fun aNextWeekWithoutAnyRunLeftSaysSo() {
        val review = review(thisWeek, resting(until = nextWeek.endInclusive))
        assertEquals(emptyList(), review.nextSessions)
        assertEquals(NO_RUNNING_FOR_NOW, review.nextWeekNote)
    }

    /** The race stays in the plan, as on the Plan tab, and nobody is sent to it. */
    @Test
    fun aRaceOnAHeldDaySaysNotToRunIt() {
        val day = planSessions(ReviewSamples.plan).first { it.date in nextWeek }.date
        val race = makeSession(WorkoutType.RACE, 22.0, 3.5, date = day)
        val plan = ReviewSamples.plan.let { p ->
            p.copy(
                weeks = p.weeks.map { w ->
                    w.copy(
                        days = w.days.map { d ->
                            if (planDayDate(p, w, d) == day) d.copy(sessions = listOf(race)) else d
                        }
                    )
                }
            )
        }
        assertEquals("Race day", review(thisWeek, null, plan).nextSessions.single { it.date == day }.whyText)
        val held = review(thisWeek, resting(until = nextWeek.endInclusive, plan), plan).nextSessions.single()
        assertEquals(day to NO_RACE_FOR_NOW, held.date to held.whyText)
        assertTrue("min" !in held.title && "min" !in held.detailText.orEmpty(), "no time to chase: $held")
    }

    @Test
    fun nothingToComeWhileTrainingIsStopped() {
        for (week in listOf(thisWeek, lastWeek)) {
            val review = review(week, stopped)
            assertEquals(emptyList(), review.nextSessions, week)
            assertNull(review.nextWeekDistanceText, week)
            assertEquals(PAUSED_FOR_NOW, review.nextWeekNote, week)
        }
        val now = review(thisWeek, stopped)
        assertTrue(now.keySessions.none { it.stateText == ReviewSessionState.TO_COME.text }, "${now.keySessions}")
        assertTrue(now.tiles.all { it.plannedText == null && it.fraction == null })
    }

    /** Whatever holds now: the week that is over, and one whose next week is over too, are as they were. */
    @Test
    fun whatIsOverStaysAsItWas() {
        val saved = review(lastWeek, null)
        for (held in listOf(resting(until = nextWeek.endInclusive), stopped)) {
            fun WeekReviewModel.past() = copy(nextSessions = emptyList(), nextWeekDistanceText = null, nextWeekNote = null)
            assertEquals(saved.past(), review(lastWeek, held).past())
            assertEquals(review("2026-11-23", null), review("2026-11-23", held))
        }
    }

    @Test
    fun aChangeForPainIsListedWithoutThePain() {
        val change = AppliedAdaptation("a", AdaptationKind.MANUAL, "2026-12-01", 2, listOf("Knee pain check-in"))
        val rows = ReviewSamples.weekRows(lastWeek).copy(adaptation = AdaptationLog(lastChange = change))
        assertEquals(listOf("Check-in"), WeekReviews.build(rows, UnitSystem.METRIC).planChanges.map { it.text })
    }

    /** Why the plan changed is about the runs to come, so a day without running keeps only that it did. */
    @Test
    fun aRestDayDoesNotSayHowThePlanGoesOn() {
        val why = listOf("The first week back runs at about 80% of the plan.")
        val raise = AppliedAdaptation("a", AdaptationKind.EASED, "2026-12-01", 2, why)
        val rows = ReviewSamples.weekRows(lastWeek).copy(adaptation = AdaptationLog(lastChange = raise))
        assertEquals(why, WeekReviews.build(rows, UnitSystem.METRIC).planChanges.map { it.text })
        val resting = WeekReviews.build(rows.copy(resting = true), UnitSystem.METRIC).planChanges
        assertEquals(listOf(ReviewPlanChange("2026-12-01", "Your plan changed.")), resting)
    }
}
