package org.stride.core.shared.runs

import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.stride.core.model.RunFeel
import org.stride.core.model.UnitSystem
import org.stride.core.science.plan.StepStatus
import org.stride.core.science.run.DurabilityReason
import org.stride.core.shared.golden.checkKotlinGolden
import org.stride.core.shared.metrics.SyncRecomputeGolden
import org.stride.core.shared.race.RaceConditions
import org.stride.core.shared.review.ReviewSamples

/** Writes and checks `run-detail-screen.json`: the run page's model for the demo season and one faster session. */
class RunDetailGoldenTest {
    private val json = Json {
        explicitNulls = false
        encodeDefaults = true
    }

    private val feel = RunFeel(1, effort = 7, note = "Heavy legs", updatedAt = "2026-11-10T08:00:00Z")

    @Test
    fun runDetailScreenGolden() {
        val faster = ReviewSamples.fasterSessionRows().copy(feel = feel)
        val cases = listOf(
            Triple("a faster session run step by step, with how it felt", faster, UnitSystem.METRIC),
            Triple("the same session in miles", faster, UnitSystem.IMPERIAL),
            Triple("a demo run matched to the plan", ReviewSamples.runRows(ReviewSamples.matchedIds.first()), UnitSystem.METRIC),
            Triple("the longest demo run", ReviewSamples.runRows(ReviewSamples.longestId), UnitSystem.METRIC),
            Triple(
                "a run with totals only, outside the plan",
                ReviewSamples.runRows(ReviewSamples.longestId).copy(streams = null, laps = emptyList(), plan = null, progress = null),
                UnitSystem.METRIC
            )
        )
        checkKotlinGolden(
            "run-detail-screen.json",
            buildJsonObject {
                put(
                    "meta",
                    ReviewSamples.meta(
                        "RunDetailGoldenTest",
                        "The run page's model as text (RVP): headline, planned session, step results, split bars, fade and feel."
                    )
                )
                put(
                    "cases",
                    JsonArray(
                        cases.map { (name, rows, units) ->
                            buildJsonObject {
                                put("name", name)
                                put("fn", "runDetailModel")
                                put(
                                    "input",
                                    buildJsonObject {
                                        put("activityId", rows.activity.id)
                                        put("zone", SyncRecomputeGolden.ZONE)
                                        put("units", units.name.lowercase())
                                    }
                                )
                                put("output", json.encodeToJsonElement(RunDetailModel.serializer(), RunDetails.build(rows, units)))
                            }
                        }
                    )
                )
            }
        )
    }

    @Test
    fun aSessionRunToTheLetterIsOnTarget() {
        val rows = ReviewSamples.fasterSessionRows()
        val model = RunDetails.build(rows, UnitSystem.METRIC)
        val execution = assertNotNull(model.execution)
        assertEquals(StepStatus.ON_TARGET, execution.status, execution.summary)
        val key = execution.steps.filter { it.key }
        assertTrue(key.isNotEmpty() && key.all { it.status == StepStatus.ON_TARGET && it.targetPaceText != null })
        assertTrue(model.splits.all { it.fraction in 0.0..1.0 })
        assertNull(model.feel)
    }

    @Test
    fun theFadeSaysWhenHeatIsNotKnown() {
        val rows = ReviewSamples.runRows(ReviewSamples.longestId)
        fun fade(conditions: RaceConditions?) =
            assertNotNull(RunDetails.build(rows.copy(conditions = conditions?.weather()), UnitSystem.METRIC).fade)

        assertContains(fade(null).text, RunDetails.HEAT_UNKNOWN)
        assertContains(fade(RaceConditions(altitudeM = 200.0)).text, RunDetails.HEAT_UNKNOWN)
        assertContains(fade(RaceConditions(tempC = 12.0)).text, RunDetails.HEAT_UNKNOWN, message = "heat needs the dew point too")

        val cool = fade(RaceConditions(tempC = 10.0, dewPointC = 4.0))
        assertTrue(cool.comparable)
        assertFalse("weather" in cool.text)
        val hot = fade(RaceConditions(tempC = 30.0, dewPointC = 22.0))
        assertFalse(hot.comparable)
        assertEquals(DurabilityReason.HOT.text, hot.text)
    }

    @Test
    fun runsAndSessionsLinkBothWays() {
        val rows = ReviewSamples.fasterSessionRows()
        val link = assertNotNull(RunPlanLinks.sessionOf(1, rows.plan, rows.progress))
        assertEquals(1L, RunPlanLinks.runOf(link.key, rows.progress))
        assertEquals("Done", link.statusText)
        assertNull(RunPlanLinks.sessionOf(2, rows.plan, rows.progress))
        assertNull(RunPlanLinks.sessionOf(1, rows.plan, rows.progress?.copy(planId = "another")), "progress of another plan")
        assertNull(RunPlanLinks.runOf("2030-01-01.0", rows.progress))
    }
}
