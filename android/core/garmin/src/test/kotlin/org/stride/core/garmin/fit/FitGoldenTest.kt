package org.stride.core.garmin.fit

import java.io.File
import kotlin.test.assertEquals
import kotlin.test.fail
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Test
import org.stride.core.common.StrideResult
import org.stride.core.shared.fit.FitActivity

/**
 * The FIT parity contract (IOS-031): this parser's output for every committed FIT fixture, written to
 * the JSON files in `contracts/fit-golden`. The iOS parser (Garmin's FIT Swift SDK + the same shared mapper,
 * `ios/Stride/Garmin/Fit`) must reproduce each `output` (or `error`) from the same file within float tolerance:
 * `FitParserTests` in the `iOS` workflow. Runs in `pnpm check:android` and fails when a golden is stale;
 * `./android/gradlew -p android :core:garmin:test -PupdateGoldens=true` rewrites them.
 */
class FitGoldenTest {
    /** One parse: a fixture under src/test/resources/fit (optionally cut to [prefixBytes]), or [text]'s bytes. */
    private class Case(
        val name: String,
        val fixture: String? = null,
        val text: String? = null,
        val prefixBytes: Int? = null,
        val activityId: Long = 1,
        val fallbackIsRun: Boolean = false
    ) {
        fun bytes(): ByteArray {
            val all = fixture?.let { File(FIXTURES, it).readBytes() } ?: (text ?: "").toByteArray()
            return prefixBytes?.let { all.copyOf(it) } ?: all
        }
    }

    private val goldens: Map<String, List<Case>> = mapOf(
        "easy-run-30min.json" to listOf(Case("treadmill run, laps, no GPS", "easy-run-30min.fit", activityId = 7)),
        "gps-run-10min.json" to listOf(Case("outdoor run on the GPS loop", "gps-run-10min.fit", activityId = 9)),
        "gps-dropouts-2min.json" to listOf(Case("GPS dropouts are NaN gaps, no heart rate", "gps-dropouts-2min.fit")),
        "unordered-records.json" to listOf(Case("timestampless records dropped, the rest sorted", "unordered-records.fit")),
        "no-session.json" to listOf(
            Case("no session: the summary says run", "no-session.fit", fallbackIsRun = true),
            Case("no session: the summary says not a run", "no-session.fit", fallbackIsRun = false)
        ),
        "errors.json" to listOf(
            Case("empty", text = ""),
            Case("not a FIT file", text = "not a fit file at all"),
            Case("truncated", fixture = "easy-run-30min.fit", prefixBytes = TRUNCATED_BYTES),
            Case("no timestamped records", fixture = "no-timestamps.fit")
        )
    )

    @Test
    fun goldensMatchTheParser() {
        val dir = File(System.getProperty("stride.fitGoldenDir") ?: fail("stride.fitGoldenDir system property is not set"))
        val update = System.getProperty("stride.updateGoldens") == "true"
        if (update) dir.mkdirs()
        for ((file, cases) in goldens) {
            val text = render(document(file, cases)) + "\n"
            val target = File(dir, file)
            if (update) {
                target.writeText(text)
            } else {
                if (!target.exists()) fail("$file does not exist: run `$UPDATE`")
                assertEquals(text, target.readText().replace("\r\n", "\n"), "$file is stale: run `$UPDATE`")
            }
        }
        val extra = dir.listFiles { f -> f.name.endsWith(".json") }.orEmpty().map { it.name }.filter { it !in goldens }
        assertEquals(emptyList(), extra, "goldens no test writes: delete them")
    }

    private fun document(file: String, cases: List<Case>): JsonObject = buildJsonObject {
        put(
            "meta",
            buildJsonObject {
                put("generator", "android/core/garmin FitGoldenTest (FIT Java SDK + core:shared FitActivityMapper)")
                put("update", UPDATE)
                put("fixtures", "android/core/garmin/src/test/resources/fit")
                put("file", file)
            }
        )
        put(
            "cases",
            JsonArray(
                cases.map { c ->
                    buildJsonObject {
                        put("name", c.name)
                        put(
                            "input",
                            buildJsonObject {
                                c.fixture?.let { put("fixture", it) }
                                c.text?.let { put("text", it) }
                                c.prefixBytes?.let { put("prefixBytes", it) }
                                put("activityId", c.activityId)
                                put("fallbackIsRun", c.fallbackIsRun)
                            }
                        )
                        when (val result = FitParser.parse(c.bytes(), c.activityId, c.fallbackIsRun)) {
                            is StrideResult.Ok -> put("output", output(result.value))
                            is StrideResult.Err -> put("error", errorName(result.error))
                        }
                    }
                }
            )
        )
    }

    private fun errorName(error: FitError): String = when (error) {
        FitError.Empty -> "empty"
        FitError.NotFit -> "notFit"
        is FitError.Corrupt -> "corrupt"
        FitError.NoRecords -> "noRecords"
    }

    private fun output(a: FitActivity): JsonObject = buildJsonObject {
        put("startEpochSec", a.startEpochSec)
        put("sport", a.sport)
        put(
            "laps",
            JsonArray(
                a.laps.map { lap ->
                    buildJsonObject {
                        put("activityId", lap.activityId)
                        put("index", lap.index)
                        put("startOffsetSec", lap.startOffsetSec)
                        put("durationSec", lap.durationSec)
                        put("distanceM", lap.distanceM)
                        put("avgHr", lap.avgHr)
                        put("maxHr", lap.maxHr)
                        put("avgSpeedMps", lap.avgSpeedMps)
                        put("elevationGainM", lap.elevationGainM)
                        put("avgCadenceSpm", lap.avgCadenceSpm)
                    }
                }
            )
        )
        val s = a.streams
        put(
            "streams",
            buildJsonObject {
                put("activityId", s.activityId)
                put("timeSec", samples(s.timeSec))
                put("heartRate", samples(s.heartRate))
                put("speedMps", samples(s.speedMps))
                put("distanceM", samples(s.distanceM))
                put("altitudeM", samples(s.altitudeM))
                put("cadenceSpm", samples(s.cadenceSpm))
            }
        )
        put(
            "positions",
            a.positions?.let { p ->
                buildJsonObject {
                    put("latDeg", samples(p.latDeg))
                    put("lngDeg", samples(p.lngDeg))
                }
            } ?: JsonNull
        )
    }

    /** A channel as a JSON array, a missing sample (NaN) as null; a missing channel is null. */
    private fun samples(values: DoubleArray?): JsonElement =
        values?.let { v -> JsonArray(v.map { if (it.isNaN()) JsonNull else JsonPrimitive(it) }) } ?: JsonNull

    /** Objects one key per line; arrays of numbers on one line, so a 1,800-sample stream is one diffable line. */
    private fun render(e: JsonElement, indent: String = ""): String {
        val inner = "$indent  "
        return when (e) {
            is JsonObject -> if (e.isEmpty()) {
                "{}"
            } else {
                e.entries.joinToString(",\n", "{\n", "\n$indent}") { (k, v) -> "$inner${JsonPrimitive(k)}: ${render(v, inner)}" }
            }

            is JsonArray -> if (e.none { it is JsonObject || it is JsonArray }) {
                e.joinToString(", ", "[", "]")
            } else {
                e.joinToString(",\n", "[\n", "\n$indent]") { "$inner${render(it, inner)}" }
            }

            else -> e.toString()
        }
    }

    private companion object {
        val FIXTURES = File("src/test/resources/fit")
        const val UPDATE = "./android/gradlew -p android :core:garmin:test -PupdateGoldens=true"

        /** The first 4 KiB of easy-run-30min.fit: the integrity check fails. */
        const val TRUNCATED_BYTES = 4096
    }
}
