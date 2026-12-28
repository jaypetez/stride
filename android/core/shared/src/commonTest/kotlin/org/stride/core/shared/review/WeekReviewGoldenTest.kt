package org.stride.core.shared.review

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.stride.core.shared.golden.TS_TOLERANCE
import org.stride.core.shared.golden.goldenDiff
import org.stride.core.shared.golden.readGoldenText

/** The Kotlin week review against `week-review.json` (TypeScript). [ReviewPagesGoldenTest] writes its page. */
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
}
