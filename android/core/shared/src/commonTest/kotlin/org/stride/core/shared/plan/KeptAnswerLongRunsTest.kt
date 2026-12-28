package org.stride.core.shared.plan

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.datetime.TimeZone
import org.stride.core.science.model.PlanPreferences
import org.stride.core.science.model.RaceDistance
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.plan.ExtraLongRunRefusal
import org.stride.core.science.plan.PainArea
import org.stride.core.science.plan.PainReport
import org.stride.core.science.plan.PainSeverity
import org.stride.core.science.plan.PlanGuardrailContext
import org.stride.core.shared.today.CheckInAnswers
import org.stride.core.shared.today.heldTo
import org.stride.core.shared.today.lastHeldDay
import org.stride.core.shared.today.spell

/**
 * A kept pain answer and the longer marathon long runs (#1219), from stored rows, step by step as the iPhone's bridge does it:
 * the twin of `PlanBuilderBridgeTests.longerLongRunsWaitAfterAKeptPainAnswer`, with the same runner, days and answers.
 */
class KeptAnswerLongRunsTest {
    private val none = CheckInAnswers()
    private val fine = none.knee(PainSeverity.MODERATE, "2026-12-10").knee(PainSeverity.NONE, "2026-12-12")

    private fun CheckInAnswers.knee(severity: PainSeverity, day: String) =
        sore(PainReport(PainArea.KNEE, severity, changesStride = false), day, emptyList()).answers

    /** Four weeks of 70 km up to Sunday 2026-12-13, at [secPerKm]. */
    private fun build(secPerKm: Int, kept: CheckInAnswers, before: TrainingPlan? = null): PlanBuildOutcome.Built {
        val rows = RUNS.map { (day, km) ->
            PlanActivityRow(day, "2026-$day", "RUN", distanceM = km * 1000, durationSec = km * secPerKm)
        }
        val request = PlanFormRequest(
            distance = RaceDistance.MARATHON,
            raceDate = "2027-04-18",
            preferences = PlanPreferences(extraLongRuns = true)
        )
        val context = PlanBuildContext(today = TODAY, createdAt = "${TODAY}T08:00:00Z", planId = "p", activities = rows)
        val held = kept.heldDays(TODAY, before)
        val easedUntil = (held.map { it.to } + listOfNotNull(kept.lastHeldDay(TODAY))).maxOrNull()
        val built = PlanBuilder.build(request, context, ReplacedPlan(before, null, easedUntil))
        return assertIs<PlanBuildOutcome.Built>(built.easedOn(held, before, TODAY, easedUntil))
    }

    private fun adapt(plan: TrainingPlan, kept: CheckInAnswers, log: AdaptationLog? = null): AdaptDecision {
        val stored = AdaptPlan(plan, PlanGuardrailContext(), log)
        val inputs = PlanAdapt.inputs(plan, AdaptRows().sources(plan, TODAY, TimeZone.UTC), TODAY, "${TODAY}T12:00:00Z")
        val hold = kept.on(TODAY, stored)
        val spell = hold.spell()
        val known = stored.heldTo(kept.lastHeldDay(TODAY))
        return PlanAdapt.decide(known, inputs, spell.note, TODAY, spell.hold, alsoHeld = hold.pain?.unsavedDays.orEmpty())
    }

    @Test
    fun theyWaitAfterAKeptPainAnswer() {
        val plan = build(285, none).plan
        assertTrue(plan.weeks.any { it.extraLongRun == true })
        assertNull(plan.longRunsNotUntil)
        for (before in listOf(null, plan)) assertEquals("2026-12-24", build(285, fine, before).plan.longRunsNotUntil)

        // The plan already saved learns it too, also when the loop ran before that answer on the same day.
        assertEquals("2026-12-10", adapt(plan, fine).log.easedUntil)
        val checked = adapt(plan, none)
        assertNull(checked.log.easedUntil)
        val told = adapt(plan, fine, checked.log)
        assertEquals("2026-12-10", told.log.easedUntil)
        assertFalse(adapt(plan, fine, told.log).logChanged)
    }

    /** 28 km would take this runner more than 3 hours: no longer long runs, so no day to keep for them. */
    @Test
    fun aRunnerWhoCannotHaveThemKeepsNoDay() {
        val built = build(330, none)
        assertEquals(ExtraLongRunRefusal.OVER_TIME, assertNotNull(built.extraLongRuns).refusal)
        assertTrue(built.plan.weeks.none { it.extraLongRun == true })
        assertNull(adapt(built.plan, fine).log.easedUntil)
    }

    private companion object {
        const val TODAY = "2026-12-13"
        val RUNS = listOf(
            "11-17" to 17.5, "11-19" to 17.5, "11-20" to 14.0, "11-22" to 21.0,
            "11-24" to 17.5, "11-26" to 17.5, "11-27" to 14.0, "11-29" to 21.0,
            "12-01" to 17.5, "12-03" to 17.5, "12-04" to 14.0, "12-06" to 21.0,
            "12-08" to 17.5, "12-10" to 17.5, "12-11" to 14.0, "12-13" to 21.0
        )
    }
}
