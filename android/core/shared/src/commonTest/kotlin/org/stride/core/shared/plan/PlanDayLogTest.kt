package org.stride.core.shared.plan

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.stride.core.science.plan.PlanDayRecord
import org.stride.core.science.plan.PlanGuardrailContext
import org.stride.core.science.plan.WeeksOnPlan
import org.stride.core.science.plan.WeeksOnPlanInput
import org.stride.core.science.plan.weeksOnPlan
import org.stride.core.shared.golden.TS_TOLERANCE
import org.stride.core.shared.golden.goldenDiff
import org.stride.core.shared.golden.readGoldenText

/** Every case of weeks-on-plan.json as an app holds it: the day log, the breaks in the plan's own log, and the days with a run. */
class PlanDayLogTest {
    private val json = Json {
        explicitNulls = false
        encodeDefaults = true
    }

    private class Kept(val log: PlanDayLog, val saved: AdaptPlan?, val input: WeeksOnPlanInput)

    private fun kept(input: WeeksOnPlanInput) = Kept(
        // Without a day the golden knows every day; the log always has its first one.
        PlanDayLog(input.earlier, input.excusedDates, input.settled, input.syncedOn, since = input.easingKnownFrom ?: "2000-01-01"),
        input.plan?.let { p ->
            AdaptPlan(p, PlanGuardrailContext(), AdaptationLog(applied = input.breaks.map { "gap:${it.firstDay}:${it.lastDay}" }))
        },
        input
    )

    @Test
    fun theWeeksAreTheGoldens() {
        val cases = json.parseToJsonElement(readGoldenText("weeks-on-plan.json")).jsonObject.getValue("cases").jsonArray.map {
            it.jsonObject
        }
        var checked = 0
        for (c in cases) {
            val case = kept(json.decodeFromJsonElement(WeeksOnPlanInput.serializer(), c.getValue("input").jsonObject["input"] ?: continue))
            val i = case.input
            val name = c.getValue("name").jsonPrimitive.content
            val expected = c["output"] ?: JsonNull
            val output = when (c.getValue("fn").jsonPrimitive.content) {
                "weeksOnPlan" -> weeksOnPlan(case.log.input(case.saved, i.progress, i.asOf, i.runDates))
                    ?.let { json.encodeToJsonElement(WeeksOnPlan.serializer(), it) } ?: JsonNull

                else -> {
                    val days = case.log.leaving(checkNotNull(case.saved), i.progress, i.asOf, i.runDates).days
                    json.encodeToJsonElement(ListSerializer(PlanDayRecord.serializer()), days)
                }
            }
            assertEquals(emptyList(), goldenDiff(expected, output, tolerance = TS_TOLERANCE), name)
            checked++
        }
        assertTrue(checked > 40, "$checked")
    }
}
