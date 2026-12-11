package org.stride.feature.coach

import java.time.ZoneId
import java.time.ZoneOffset
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.datetime.TimeZone
import org.junit.Test
import org.stride.core.model.UnitSystem
import org.stride.core.shared.coach.DANIELS_NARRATION_RULE
import org.stride.core.shared.coach.TrendInputs
import org.stride.core.shared.coach.WeekTotals
import org.stride.core.shared.coach.buildActivityFacts as sharedActivityFacts
import org.stride.core.shared.coach.buildPlanFacts
import org.stride.core.shared.coach.buildTrendFacts as sharedTrendFacts

/**
 * The Android side of the coach facts: the thin wrappers over core:shared (IOS-013) and the prompts that carry the
 * facts. The builders themselves are tested in core:shared (CoachFactsTest, NumberCheckTest, the coach-facts golden).
 */
class CoachPromptTest {
    @Test
    fun trendWrapperMapsTodayInsightsFieldForField() {
        val t = Samples.today
        val inputs = TrendInputs(
            today = t.today,
            form = t.form,
            band = t.band,
            acwr = t.acwr,
            acwrFlag = t.acwrFlag,
            thisWeek = WeekTotals(t.thisWeek.distanceM, t.thisWeek.durationSec, t.thisWeek.load, t.thisWeek.runs),
            lastWeek = WeekTotals(t.lastWeek.distanceM, t.lastWeek.durationSec, t.lastWeek.load, t.lastWeek.runs)
        )
        assertEquals(inputs, t.toTrendInputs())
        assertEquals(sharedTrendFacts(inputs, 48.27, UnitSystem.IMPERIAL), buildTrendFacts(t, 48.27, UnitSystem.IMPERIAL))
    }

    @Test
    fun activityWrapperPassesTheJavaZoneThrough() {
        assertEquals(
            sharedActivityFacts(Samples.detail, UnitSystem.METRIC, TimeZone.UTC),
            buildActivityFacts(Samples.detail, UnitSystem.METRIC, ZoneOffset.UTC)
        )
        val noZone = Samples.detail.copy(activity = Samples.activity.copy(timeZone = null))
        assertEquals("2026-10-31", buildActivityFacts(noZone, UnitSystem.METRIC, ZoneId.of("Pacific/Honolulu")).activity?.date)
    }

    @Test
    fun planPromptPutsTheDanielsRuleBeforeTheFactsAndKeepsTheSystemPrompt() {
        val facts = buildPlanFacts(Samples.danielsPlan, PLAN_TODAY, UnitSystem.METRIC, Samples.vdotResolution)
        val prompt = coachUserPrompt(facts)
        assertTrue(prompt.contains(DANIELS_NARRATION_RULE))
        assertTrue(prompt.endsWith("FACTS:\n${facts.toJson()}"))
        // Same wording as the TS plan-summary prompt (packages/core/src/coach/prompts.ts, PLAN-027).
        assertTrue(DANIELS_NARRATION_RULE.startsWith("Name the Daniels phases (I-IV) and what each is for"))
        assertFalse(COACH_SYSTEM_PROMPT.contains("Daniels"), "the system prompt is unchanged")
    }

    @Test
    fun userPromptCarriesTheFactsJson() {
        val facts = buildTrendFacts(Samples.today, null, UnitSystem.METRIC)
        val prompt = coachUserPrompt(facts)
        assertTrue(prompt.startsWith("FACTS:\n${facts.toJson()}"))
    }
}
