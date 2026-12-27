package org.stride.core.shared.plan

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import org.stride.core.science.coach.IllnessKind
import org.stride.core.science.coach.makeSession
import org.stride.core.science.model.AthleteProfile
import org.stride.core.science.model.PlanDay
import org.stride.core.science.model.PlanMethodology
import org.stride.core.science.model.PlanPhase
import org.stride.core.science.model.PlanProgress
import org.stride.core.science.model.PlanProgressEntry
import org.stride.core.science.model.PlanProgressSource
import org.stride.core.science.model.PlanSessionStatus
import org.stride.core.science.model.PlanWeek
import org.stride.core.science.model.RaceDistance
import org.stride.core.science.model.RaceGoal
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.model.WorkoutType
import org.stride.core.science.plan.HeldDays
import org.stride.core.science.plan.PlanGuardrailContext
import org.stride.core.science.plan.danielsWeekTotals
import org.stride.core.science.plan.isPlannedQuality
import org.stride.core.science.plan.planDayDate
import org.stride.core.science.util.DateKeys
import org.stride.core.science.vdot.TrainingDay
import org.stride.core.science.vdot.VdotResolution
import org.stride.core.shared.today.CheckInAnswer
import org.stride.core.shared.today.checkInHold

/** A break is saved in the plan, an illness never is: the saved change must still stay off the days the illness holds. */
class PlanAdaptIllnessTest {
    private val plan = TrainingPlan(
        id = "hand",
        createdAt = "${START}T00:00:00Z",
        methodology = PlanMethodology.DANIELS,
        goal = RaceGoal(distance = RaceDistance.TEN_K, name = "10k", date = "2026-03-29"),
        startDate = START,
        endDate = "2026-03-29",
        weeks = listOf("QEEEREE", "QEEEREE", "QEEEREE", "REEEERX").mapIndexed { w, week ->
            val days = week.mapIndexed { d, c ->
                val date = DateKeys.addDays(START, w * 7 + d)
                val session = when (c) {
                    'R' -> makeSession(WorkoutType.REST, 0.0, THRESHOLD, date = date)
                    'E' -> makeSession(WorkoutType.EASY, 30.0, THRESHOLD, date = date)
                    'Q' -> makeSession(WorkoutType.THRESHOLD, 50.0, THRESHOLD, date = date)
                    else -> makeSession(WorkoutType.RACE, 40.0, THRESHOLD, date = date)
                }
                PlanDay(day = d + 1, date = date, sessions = listOf(session))
            }
            danielsWeekTotals(PlanWeek(weekNumber = w + 1, phase = PlanPhase.BUILD, focus = "test", days = days))
        }
    )

    /** Everything run but Monday and Tuesday of the second week; back on Wednesday ([TODAY]). */
    private val inputs: AdaptInputs = run {
        val past = plan.weeks.flatMap { w -> w.days.map { planDayDate(plan, w, it) to it.sessions.single() } }
            .filter { (date, s) -> date <= TODAY && s.type != WorkoutType.REST }
        val entries = past.map { (date, s) ->
            val missed = date == MONDAY || date == "2026-03-10"
            PlanProgressEntry(
                key = "$date.0",
                date = date,
                index = 0,
                status = if (missed) PlanSessionStatus.MISSED else PlanSessionStatus.COMPLETED,
                activityId = if (missed) null else "a-$date",
                actualDistanceM = s.targetDistanceM.takeIf { !missed },
                source = PlanProgressSource.MATCHER
            )
        }
        AdaptInputs(
            profile = AthleteProfile(),
            runs = emptyList(),
            progress = PlanProgress(plan.id, TODAY, entries),
            training = entries.filter { it.status == PlanSessionStatus.COMPLETED }.map { TrainingDay(it.date, 1800.0) },
            resolved = VdotResolution(null, null, null, null, null, null, false, emptyList(), emptyList(), emptyList()),
            wellness = emptyList(),
            flags = emptyList(),
            readiness = emptyMap(),
            rampLoads = emptyList()
        )
    }

    /** The hard days of this week from today on, once the loop has run and saved. */
    private fun hardDays(ill: IllnessKind?, alsoHeld: List<HeldDays> = emptyList()): List<String> {
        val hold = ill?.let { checkInHold(CheckInAnswer(it, MONDAY, MONDAY), TODAY) }
        val note = if (hold == null) null else "fever"
        val decision = PlanAdapt.decide(AdaptPlan(plan, PlanGuardrailContext()), inputs, note, TODAY, hold, alsoHeld)
        assertEquals(AdaptationKind.GAP, decision.applied?.kind, "$ill: ${decision.pending}")
        val saved = assertNotNull(decision.next).plan
        return saved.weeks[1].days.filter { it.sessions.any(::isPlannedQuality) }
            .map { planDayDate(saved, saved.weeks[1], it) }
            .filter { it >= TODAY }
    }

    @Test
    fun aMissedSessionIsNotSavedOntoAnEasyDayAfterAFever() {
        assertEquals(listOf("2026-03-12"), hardDays(null))
        // Rest on Monday and Tuesday, easy on Wednesday and Thursday: Saturday is the first day that fits.
        assertEquals(listOf("2026-03-14"), hardDays(IllnessKind.SYSTEMIC))
    }

    /** The days of another check-in that the plan does not know of, alone or with an illness: the later end counts. */
    @Test
    fun aMissedSessionIsNotSavedOntoAnyOtherHeldDay() {
        val held = listOf(HeldDays(TODAY, "2026-03-12", stop = false))
        assertEquals(listOf("2026-03-14"), hardDays(null, held))
        assertEquals(listOf("2026-03-14"), hardDays(IllnessKind.SYSTEMIC, held))
    }

    private companion object {
        const val START = "2026-03-02"
        const val MONDAY = "2026-03-09"
        const val TODAY = "2026-03-11"
        const val THRESHOLD = 3.8
    }
}
