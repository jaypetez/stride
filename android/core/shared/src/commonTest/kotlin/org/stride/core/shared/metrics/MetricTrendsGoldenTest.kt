package org.stride.core.shared.metrics

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.stride.core.science.pmc.SportLoad
import org.stride.core.science.pmc.splitLoads
import org.stride.core.shared.golden.TS_TOLERANCE
import org.stride.core.shared.golden.goldenDiff
import org.stride.core.shared.golden.readGoldenText

/** Replays contracts/science-golden/metric-trends.json (written by `pnpm science:golden` from packages/core). */
class MetricTrendsGoldenTest {
    private val json = Json { explicitNulls = false }

    @Test
    fun everyCaseMatchesTheTypeScript() {
        val cases = json.parseToJsonElement(readGoldenText("metric-trends.json")).jsonObject.getValue("cases").jsonArray.map {
            it.jsonObject
        }
        assertEquals(setOf("metricTrend", "weeklyLoadSplit"), cases.map { it.getValue("fn").jsonPrimitive.content }.toSet())
        val failures = cases.flatMap { c ->
            val diff = goldenDiff(
                c.getValue("output"),
                replay(c.getValue("fn").jsonPrimitive.content, c.getValue("input").jsonObject),
                tolerance = TS_TOLERANCE
            )
            diff.map { "${c.getValue("name").jsonPrimitive.content}: $it" }
        }
        assertTrue(failures.isEmpty(), failures.joinToString("\n"))
    }

    private fun replay(fn: String, input: JsonObject): JsonElement = when (fn) {
        "metricTrend" -> {
            val points = input.getValue("series").jsonArray.map { p ->
                MetricSeriesPoint(
                    p.jsonObject.getValue("date").jsonPrimitive.content,
                    p.jsonObject["value"]?.jsonPrimitive?.content?.toDoubleOrNull()
                )
            }
            json.encodeToJsonElement(ListSerializer(MetricSeriesPoint.serializer()), metricTrend(points))
        }

        "weeklyLoadSplit" -> {
            val rows = json.decodeFromJsonElement(ListSerializer(SportLoad.serializer()), input.getValue("rows"))
            val split = weeklyLoadSplit(
                splitLoads(rows),
                input.getValue("asOf").jsonPrimitive.content,
                input.getValue("weeks").jsonPrimitive.int
            )
            json.encodeToJsonElement(ListSerializer(WeekLoadSplit.serializer()), split)
        }

        else -> error("no Kotlin handler for $fn")
    }
}
