package org.stride.core.shared.plan

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.stride.core.science.model.AthleteProfile
import org.stride.core.science.model.PlanPreferences
import org.stride.core.science.model.PlanProgress
import org.stride.core.science.model.PlanProgressEntry
import org.stride.core.science.model.PlanProgressSource
import org.stride.core.science.model.PlanSessionStatus
import org.stride.core.science.model.RaceDistance
import org.stride.core.science.model.RaceGoal
import org.stride.core.science.plan.AthletePlanParams
import org.stride.core.science.plan.DanielsPlanInputsParams
import org.stride.core.science.plan.GivenVdot
import org.stride.core.science.plan.PlanEditRequest
import org.stride.core.science.plan.PlanGuardrailContext
import org.stride.core.science.plan.PlanHistoryRun
import org.stride.core.science.plan.TRIMMED_DAY
import org.stride.core.science.plan.TRIMMED_NOTE
import org.stride.core.science.plan.buildAthletePlan
import org.stride.core.science.plan.danielsPlanInputs
import org.stride.core.science.plan.planSessions
import org.stride.core.science.util.DateKeys
import org.stride.core.science.vdot.TrainingDay
import org.stride.core.science.vdot.VdotResolution
import org.stride.core.science.vdot.VdotSource

/** #1323: a rebuild whose first days were cut says so in its preview and in the list of what keeps the plan safe (#1222). */
class FirstDaysToldTest {
    private val vdot = GivenVdot(55.0, VdotSource.RACE)
    private val start = "2026-03-02"
    private val today = "2026-04-27"
    private val race = DateKeys.addDays(start, 14 * 7 - 1)

    /** Six weeks of 65 km before the plan. */
    private val history = (1..42).filter { it % 7 !in listOf(0, 3) }
        .map { PlanHistoryRun(DateKeys.addDays(start, -it), (if (it % 7 == 1) 65 * 0.3 else 65 * 0.7 / 4) * 1000, "run") }

    private val plan = buildAthletePlan(
        danielsPlanInputs(DanielsPlanInputsParams(AthleteProfile(), history, DateKeys.addDays(start, -1), currentVdot = vdot)),
        AthletePlanParams(
            goal = RaceGoal(
                RaceDistance.MARATHON,
                name = "race",
                date = race,
                preferences = PlanPreferences(runDaysPerWeek = 4, longRunDay = 3)
            ),
            startDate = start,
            weeks = 14,
            asOf = start,
            planId = "p"
        )
    ).result.plan

    /** Every run before today done as planned. */
    private val inputs = planSessions(plan).filter { it.date < today && (it.session.targetDistanceM ?: 0.0) > 0 }.let { done ->
        AdaptInputs(
            profile = AthleteProfile(),
            runs = history + done.map { PlanHistoryRun(it.date, it.session.targetDistanceM ?: 0.0, "run") },
            progress = PlanProgress(
                plan.id,
                today,
                done.map {
                    PlanProgressEntry(
                        key = it.key,
                        date = it.date,
                        index = it.index,
                        status = PlanSessionStatus.COMPLETED,
                        activityId = "a-${it.key}",
                        actualDistanceM = it.session.targetDistanceM,
                        source = PlanProgressSource.MATCHER
                    )
                }
            ),
            training = done.map { TrainingDay(it.date, 1800.0) },
            resolved = VdotResolution(55.0, null, VdotSource.RACE, null, null, null, false, emptyList(), emptyList(), emptyList()),
            wellness = emptyList(),
            flags = emptyList(),
            readiness = emptyMap(),
            rampLoads = emptyList()
        )
    }

    private val stored = AdaptPlan(plan, PlanGuardrailContext())

    @Test
    fun aMovedRaceTellsWhichDaysWereCut() {
        val edit = PlanEditor.edit(stored, inputs, PlanEditRequest.Goal(date = DateKeys.addDays(race, 3)), today, imperial = false)
        val next = assertNotNull(edit.next)
        assertTrue(TRIMMED_NOTE in edit.preview.notes, "${edit.preview.notes}")
        // The preview says it at the days themselves, also when nothing was eased to make the change fit.
        val said = edit.preview.changes.filter { it.saysWhy }
        assertTrue(said.isNotEmpty() && said.all { it.reason == TRIMMED_DAY }, "${edit.preview.changes}")
        assertTrue(edit.preview.changes.none { it.reason == TRIMMED_DAY && !it.saysWhy })
        val told = assertNotNull(next.safety)
        assertTrue(told.isNotEmpty())
        for (c in told) {
            assertEquals(listOf(SafetyReason.BUILD_UP), c.reasons)
            assertTrue(assertNotNull(c.date) >= today && c.afterM < c.beforeM, "$c")
        }
        assertEquals(told.size, PlanSafety.lines(told, next.plan, imperial = false).size, "the plan holds each")
    }

    /** What both apps store: the days cut now come after what the guardrails changed before, and nothing is told twice. */
    @Test
    fun theDaysCutJoinTheListThePlanHas() {
        val before = SafetyChange(12, null, listOf(SafetyReason.BUILD_UP), beforeM = 40_000.0, afterM = 35_000.0)
        val saved = stored.copy(safety = listOf(before))
        val request = PlanEditRequest.Goal(date = DateKeys.addDays(race, 3))
        val next = assertNotNull(PlanEditor.edit(saved, inputs, request, today, imperial = false).next)
        val cut = assertNotNull(assertNotNull(PlanEditor.edit(stored, inputs, request, today, imperial = false).next).safety)
        assertEquals(listOf(before) + cut, next.stateOver(saved).safety)
        assertEquals(next.safety, next.safetyWith(cut), "once")
    }

    @Test
    fun anotherEditCutsNothingForThat() {
        val run = planSessions(plan).first { it.date > today && (it.session.targetDistanceM ?: 0.0) > 0 }
        val edit = PlanEditor.edit(stored, inputs, PlanEditRequest.Skip(run.date), today, imperial = false)
        assertTrue(TRIMMED_NOTE !in edit.preview.notes && edit.preview.changes.none { it.saysWhy })
        val next = assertNotNull(edit.next)
        assertNull(next.safety)
        assertEquals(emptyList(), next.stateOver(stored.copy(safety = emptyList())).safety, "the saved list stays")
    }
}
