package org.stride.core.shared.coach

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.datetime.TimeZone
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.stride.core.model.UnitSystem

/** The "What Stride sends" lines and the shared prompts (IOS-051): the list shows only what the request carries. */
class CoachFactLinesTest {
    private val activity = buildActivityFacts(Samples.detail, UnitSystem.METRIC, TimeZone.UTC)
    private val trend = buildTrendFacts(Samples.today, 48.27, UnitSystem.IMPERIAL)
    private val plan = buildPlanFacts(Samples.danielsPlan, PLAN_TODAY, UnitSystem.METRIC, Samples.vdotResolution)

    private fun primitives(e: JsonElement): List<String> = when (e) {
        is JsonObject -> e.values.flatMap(::primitives)
        is JsonArray -> e.flatMap(::primitives)
        is JsonPrimitive -> listOf(e.content)
    }

    @Test
    fun activityLinesInAndroidsOrder() {
        assertEquals(
            listOf(
                CoachFactLine("date", listOf("2026-11-01")),
                CoachFactLine("sport", listOf("Run")),
                CoachFactLine("distance", listOf("10.01", "km")),
                CoachFactLine("duration", listOf("50.0")),
                CoachFactLine("avg_pace", listOf("5:00", "km")),
                CoachFactLine("avg_hr", listOf("151.4")),
                CoachFactLine("load", listOf("68.4", "rTSS (pace)")),
                CoachFactLine("intensity", listOf("0.83")),
                CoachFactLine("zone_minutes", listOf("2.0", "25.0", "18.0", "5.0", "0.0")),
                CoachFactLine("vdot", listOf("48.3")),
                CoachFactLine("efficiency", listOf("1.32")),
                CoachFactLine("decoupling", listOf("3.8"))
            ),
            coachFactLines(activity)
        )
    }

    @Test
    fun trendLines() {
        val lines = coachFactLines(trend)
        assertEquals(
            listOf("date", "ctl", "atl", "tsb", "acwr", "this_week", "last_week", "vdot"),
            lines.map { it.key }
        )
        assertEquals(listOf("-8.7", "Neutral"), lines.first { it.key == "tsb" }.values)
        assertEquals(listOf("20.13", "mi", "4", "210.5"), lines.first { it.key == "this_week" }.values)
    }

    @Test
    fun planLines() {
        val lines = coachFactLines(plan)
        assertEquals(listOf("date", "plan_week", "plan_vdot", "paces", "today"), lines.map { it.key })
        assertEquals(listOf("5", "12", "Phase II (early quality)"), lines.first { it.key == "plan_week" }.values)
        assertEquals(listOf("46.2", "profile", "45.0"), lines.first { it.key == "plan_vdot" }.values)
        assertEquals("/km", lines.first { it.key == "paces" }.values.last())
        val planFacts = assertNotNull(plan.plan)
        val withoutCurrent = plan.copy(plan = planFacts.copy(vdot = planFacts.vdot?.copy(current = null)))
        assertEquals(listOf("45.0"), coachFactLines(withoutCurrent).first { it.key == "plan_vdot_only" }.values)
        val adapted = plan.copy(plan = planFacts.copy(adaptations = listOf("Re-planned after 5 days off")))
        assertEquals(listOf("Re-planned after 5 days off"), coachFactLines(adapted).last().values)
    }

    @Test
    fun everyValueShownIsInTheFacts() {
        for (facts in listOf(activity, trend, plan)) {
            val sent = primitives(Json.parseToJsonElement(facts.toJson())).toSet()
            val sentNumbers = sent.mapNotNull { it.toDoubleOrNull() }.toSet()
            for (line in coachFactLines(facts)) {
                for (value in line.values) {
                    val number = value.toDoubleOrNull()
                    val shown = if (number != null) number in sentNumbers else value in sent || paceOrUnit(value, sent)
                    assertTrue(shown, "${line.key}: '$value' is not in the FACTS")
                }
            }
        }
    }

    /** A paces value joins a FACTS zone and pace ("E 6:03–5:23"); units are the FACTS' own. */
    private fun paceOrUnit(value: String, sent: Set<String>): Boolean = value.split(' ').all { it in sent }

    @Test
    fun factsJsonRoundTripsAndPromptsMatch() {
        for (facts in listOf(activity, trend, plan)) {
            val json = facts.toJson()
            assertEquals(json, decodeCoachFacts(json).toJson())
            assertEquals(coachUserPrompt(facts), coachUserPrompt(json))
            assertTrue(coachUserPrompt(json).contains(json))
        }
        assertFalse(COACH_SYSTEM_PROMPT.contains("Daniels"), "the system prompt never changes per subject")
        assertTrue(coachUserPrompt(plan).contains(DANIELS_NARRATION_RULE))
    }
}
