package org.stride.core.shared.metrics

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.nullable
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.double
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.stride.core.model.UnitSystem
import org.stride.core.shared.golden.TS_TOLERANCE
import org.stride.core.shared.golden.goldenDiff
import org.stride.core.shared.golden.readGoldenText

/**
 * Replays contracts/science-golden/metric-tiles.json (NAV-001, written by `pnpm science:golden` from packages/core) on
 * the JVM and the iOS simulator: every case's recorded [MetricInput] through the Kotlin [metricTiles] and
 * [metricDetail], and the catalogue, status words, tones, templates and constants against [METRIC_CATALOGUE] and
 * friends. Numbers compare within 1e-6 relative, as core:science's parity tests do.
 */
class MetricTilesGoldenTest {
    @Test
    fun everyCaseMatchesTheTypeScript() {
        val cases = MetricTilesGolden.tsCases()
        assertEquals(setOf("METRIC_CATALOGUE", "metricTiles", "metricDetail", "metricExplanation"), cases.map { it.fn }.toSet())
        val failures = cases.mapNotNull { c ->
            val actual = MetricTilesGolden.run(c)
            goldenDiff(c.output, actual, tolerance = TS_TOLERANCE)
                .takeIf { it.isNotEmpty() }
                ?.let { "${c.fn} / ${c.name}\n  " + it.take(10).joinToString("\n  ") }
        }
        assertTrue(failures.isEmpty(), "${failures.size}/${cases.size} metric-tiles.json cases failed:\n" + failures.joinToString("\n"))
    }

    /** RVP-043: the volume tile over runs alone, as the week review and the plan count them. */
    @Test
    fun theVolumeOfRunsAloneMatchesTheTypeScript() {
        val cases = MetricTilesGolden.tsCases("metric-volume-runs.json")
        assertTrue(cases.isNotEmpty())
        for (c in cases) assertEquals(emptyList(), goldenDiff(c.output, MetricTilesGolden.run(c), tolerance = TS_TOLERANCE), c.name)
    }

    @Test
    fun theTemplatesRenderAsTheTypeScriptPrintsNumbers() {
        val text = renderMetricText(
            METRIC_EXPLANATIONS.getValue("form.optimal"),
            mapOf("tsb" to -5.7, "ctl" to 48.0, "atl" to 53.75)
        )
        assertTrue(text.startsWith("Form is -5.7: fatigue 53.75 is above fitness 48."), text)
        assertEquals("{x} stays", renderMetricText("{x} stays", emptyMap()))
    }

    @Test
    fun everyStatusKeyHasAWordAToneAndAnExplanation() {
        for (def in METRIC_CATALOGUE) {
            for (key in def.statusKeys) {
                val k = "${def.id.wire}.$key"
                assertTrue(k in METRIC_STATUS_WORDS && k in METRIC_STATUS_TONES && k in METRIC_EXPLANATIONS, k)
            }
        }
        assertEquals(MetricId.entries, METRIC_CATALOGUE.map { it.id })
    }

    @Test
    fun everyMetricHasAMethodTemplateAndAnAnchor() {
        for (def in METRIC_CATALOGUE) {
            val text = renderMetricText(METRIC_METHODS.getValue(def.id), METRIC_METHOD_VALUES.getValue(def.id))
            assertTrue(!Regex("""\{\w+\}""").containsMatchIn(text), "${def.id}: $text")
            assertTrue(def.methodsAnchor != null, "${def.id} has a Methods anchor")
        }
        assertEquals(
            "Your nightly sleep: its 7-day mean against the 7 hours adults need.",
            metricMethod(metricDetail(MetricId.SLEEP, MetricRange.FOUR_WEEKS, MetricInput(), "2026-07-09"))
        )
    }
}

/** One `{ name, fn, input, output }` case. */
data class MetricGoldenCase(val name: String, val fn: String, val input: JsonObject, val output: JsonElement)

/** Reads metric-tiles.json and runs its cases through the Kotlin port. */
object MetricTilesGolden {
    const val FILE = "metric-tiles.json"

    /** Strict on inputs (an unknown key fails, so [MetricInput] must be complete); omits nulls on output. */
    private val json = Json {
        ignoreUnknownKeys = false
        explicitNulls = false
        encodeDefaults = true
    }

    fun tsCases(file: String = FILE): List<MetricGoldenCase> {
        val root = json.parseToJsonElement(readGoldenText(file)).jsonObject
        return root.getValue("cases").jsonArray.map {
            val c = it.jsonObject
            MetricGoldenCase(
                c.getValue("name").jsonPrimitive.content,
                c.getValue("fn").jsonPrimitive.content,
                c.getValue("input").jsonObject,
                c.getValue("output")
            )
        }
    }

    fun run(c: MetricGoldenCase): JsonElement {
        if (c.fn == "METRIC_CATALOGUE") return catalogue()
        if (c.fn == "metricExplanation") return explanations(c.input)
        val input = json.decodeFromJsonElement(MetricInput.serializer(), c.input.getValue("input"))
        val asOf = c.input.getValue("asOf").jsonPrimitive.content
        return when (c.fn) {
            "metricTiles" -> json.encodeToJsonElement(MetricTiles.serializer(), metricTiles(input, asOf))

            "metricDetail" -> {
                val ids = json.decodeFromJsonElement(ListSerializer(MetricId.serializer()), c.input.getValue("ids"))
                val ranges = c.input["ranges"]?.let { json.decodeFromJsonElement(ListSerializer(MetricRange.serializer()), it) }
                    ?: listOf(json.decodeFromJsonElement(MetricRange.serializer(), c.input.getValue("range")))
                val details = ids.flatMap { id -> ranges.map { range -> metricDetail(id, range, input, asOf) } }
                json.encodeToJsonElement(ListSerializer(MetricDetail.serializer()), details)
            }

            else -> error("no Kotlin handler for ${c.fn}")
        }
    }

    private fun explanations(input: JsonObject): JsonArray {
        val units = if (input.getValue("units").jsonPrimitive.content == "imperial") UnitSystem.IMPERIAL else UnitSystem.METRIC
        return JsonArray(
            input.getValue("details").jsonArray.map { d ->
                val values = d.jsonObject.getValue("values").jsonObject.mapValues { it.value.jsonPrimitive.double }
                val text = metricExplanation(d.jsonObject["key"]?.jsonPrimitive?.contentOrNull, values, units)
                json.encodeToJsonElement(String.serializer().nullable, text)
            }
        )
    }

    private fun strings(values: List<String>) = JsonArray(values.map { json.encodeToJsonElement(String.serializer(), it) })

    /** The catalogue case's output: the same object the TS generator writes. */
    fun catalogue(): JsonObject = buildJsonObject {
        put("groups", strings(MetricGroup.entries.map { it.wire }))
        put("ids", strings(MetricId.entries.map { it.wire }))
        put("ranges", strings(MetricRange.entries.map { it.wire }))
        put("rangeDays", buildJsonObject { MetricRange.entries.forEach { r -> r.days?.let { put(r.wire, it) } } })
        put("emptyReasons", strings(MetricEmptyReason.entries.map { it.wire }))
        put("catalogue", json.encodeToJsonElement(ListSerializer(MetricDefinition.serializer()), METRIC_CATALOGUE))
        put("statusWords", buildJsonObject { METRIC_STATUS_WORDS.forEach { (k, v) -> put(k, v) } })
        put("tones", strings(MetricTone.entries.map { it.wire }))
        put("statusTones", buildJsonObject { METRIC_STATUS_TONES.forEach { (k, v) -> put(k, v.wire) } })
        put("emptyText", buildJsonObject { METRIC_EMPTY_TEXT.forEach { (k, v) -> put(k.wire, v) } })
        put("explanations", buildJsonObject { METRIC_EXPLANATIONS.forEach { (k, v) -> put(k, v) } })
        put("methods", buildJsonObject { METRIC_METHODS.forEach { (k, v) -> put(k.wire, v) } })
        put(
            "methodValues",
            buildJsonObject {
                METRIC_METHOD_VALUES.forEach { (k, values) -> put(k.wire, buildJsonObject { values.forEach { (n, v) -> put(n, v) } }) }
            }
        )
        put(
            "constants",
            buildJsonObject {
                put("METRIC_CHANGE_SHORT_DAYS", METRIC_CHANGE_SHORT_DAYS)
                put("METRIC_CHANGE_LONG_DAYS", METRIC_CHANGE_LONG_DAYS)
                put("METRIC_SPARKLINE_DAILY_POINTS", METRIC_SPARKLINE_DAILY_POINTS)
                put("METRIC_SPARKLINE_WEEKLY_POINTS", METRIC_SPARKLINE_WEEKLY_POINTS)
                put("METRIC_WEEK_DAYS", METRIC_WEEK_DAYS)
                put("FITNESS_STEADY_PER_WEEK", FITNESS_STEADY_PER_WEEK)
                put("FITNESS_RAMP_WEEKS", FITNESS_RAMP_WEEKS)
                put("HRV_NORMAL_BAND_SD", HRV_NORMAL_BAND_SD)
                put("HRV_SD_FLOOR_MS", HRV_SD_FLOOR_MS)
                put("SLEEP_TARGET_HOURS", SLEEP_TARGET_HOURS)
                put("METRIC_DEFAULT_PREDICTION_M", METRIC_DEFAULT_PREDICTION_M)
            }
        )
    }
}
