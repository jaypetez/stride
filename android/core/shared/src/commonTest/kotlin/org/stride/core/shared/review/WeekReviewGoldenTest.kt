package org.stride.core.shared.review

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.stride.core.model.UnitSystem
import org.stride.core.shared.golden.TS_TOLERANCE
import org.stride.core.shared.golden.checkKotlinGolden
import org.stride.core.shared.golden.goldenDiff
import org.stride.core.shared.golden.readGoldenText
import org.stride.core.shared.metrics.SyncRecomputeGolden

/** The Kotlin week review against `week-review.json` (TypeScript), and its model written to `week-review-screen.json`. */
class WeekReviewGoldenTest {
    /** Strict on inputs (an unknown key fails); omits nulls on output. */
    private val json = Json {
        explicitNulls = false
        encodeDefaults = true
    }

    @Test
    fun everyCaseMatchesTheTypeScript() {
        val cases = json.parseToJsonElement(readGoldenText("week-review.json")).jsonObject.getValue("cases").jsonArray
        assertTrue(cases.size >= 8)
        val failures = cases.map { it.jsonObject }.mapNotNull { c ->
            assertEquals("weekReview", c.getValue("fn").jsonPrimitive.content)
            val input = json.decodeFromJsonElement(WeekReviewInput.serializer(), c.getValue("input").jsonObject.getValue("input"))
            val actual = json.encodeToJsonElement(WeekReview.serializer(), weekReview(input))
            goldenDiff(c.getValue("output"), actual, tolerance = TS_TOLERANCE).takeIf { it.isNotEmpty() }
                ?.let { "${c.getValue("name")}\n  " + it.take(10).joinToString("\n  ") }
        }
        assertTrue(failures.isEmpty(), failures.joinToString("\n"))
    }

    @Test
    fun weekReviewScreenGolden() {
        val finished = ReviewSamples.weekRows("2026-11-30")
        val current = ReviewSamples.weekRows("2026-12-07")
        val metric = WeekReviews.build(finished, UnitSystem.METRIC)
        assertFalse(metric.inProgress)
        assertTrue(metric.hasPlan)
        assertNotNull(metric.keptText)
        assertTrue(metric.keySessions.any { it.resultText != null }, "a matched key session says how it went")
        assertEquals(3, metric.nextSessions.size)
        assertEquals(listOf("Sleep", "Resting heart rate"), metric.vitals.map { it.label })
        assertTrue(WeekReviews.build(current, UnitSystem.METRIC).inProgress)

        fun case(name: String, weekStart: String, rows: WeekReviewRows, units: UnitSystem) = buildJsonObject {
            put("name", name)
            put("fn", "weekReviewModel")
            put(
                "input",
                buildJsonObject {
                    put("rows", "sync-recompute.json (activities, loads, plan progress and plan) with the demo wellness")
                    put("weekStart", weekStart)
                    put("today", SyncRecomputeGolden.TODAY)
                    put("zone", SyncRecomputeGolden.ZONE)
                    put("units", units.name.lowercase())
                }
            )
            put("output", json.encodeToJsonElement(WeekReviewModel.serializer(), WeekReviews.build(rows, units)))
        }
        checkKotlinGolden(
            "week-review-screen.json",
            buildJsonObject {
                put(
                    "meta",
                    ReviewSamples.meta("WeekReviewGoldenTest", "The week review as text (RVP) for the demo season with a saved plan.")
                )
                put(
                    "cases",
                    JsonArray(
                        listOf(
                            case("a finished week", "2026-11-30", finished, UnitSystem.METRIC),
                            case("a finished week in miles", "2026-11-30", finished, UnitSystem.IMPERIAL),
                            case("the week in progress", "2026-12-07", current, UnitSystem.METRIC)
                        )
                    )
                )
            }
        )
    }
}
