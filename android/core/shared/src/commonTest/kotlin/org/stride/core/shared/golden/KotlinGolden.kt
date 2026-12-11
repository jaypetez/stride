package org.stride.core.shared.golden

import kotlin.math.abs
import kotlin.math.max
import kotlin.test.assertTrue
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.double

/*
 * Kotlin-generated goldens (IOS-013, ADR 0012 §1): the demo season and the coach facts have no TypeScript twin, so
 * this module writes their contracts/science-golden files itself and every run (JVM and iOS simulator) compares
 * against them. `./android/gradlew -p android :core:shared:jvmTest -PupdateGoldens=true` rewrites them; the diff is
 * the review item. See contracts/science-golden/README.md.
 */

/** Reads [file] from contracts/science-golden (the same directory core:science's parity tests read). */
expect fun readGoldenText(file: String): String

/** On the JVM with `-PupdateGoldens=true`, writes [text] to [file] and returns true; otherwise returns false. */
expect fun writeGoldenText(file: String, text: String): Boolean

@OptIn(ExperimentalSerializationApi::class)
val kotlinGoldenJson = Json {
    explicitNulls = false
    encodeDefaults = true
    prettyPrint = true
    prettyPrintIndent = "  "
}

/**
 * Compares [generated] with the committed [file], or rewrites the file in update mode. Strings, booleans and the
 * shape must match exactly; numbers within 1e-9 relative, so the last-digit difference between the JVM's and
 * Kotlin/Native's double-to-text never fails the simulator run.
 */
fun checkKotlinGolden(file: String, generated: JsonElement) {
    val text = kotlinGoldenJson.encodeToString(JsonElement.serializer(), generated) + "\n"
    if (writeGoldenText(file, text)) return
    val committed = kotlinGoldenJson.parseToJsonElement(readGoldenText(file))
    val mismatches = goldenDiff(committed, generated)
    assertTrue(
        mismatches.isEmpty(),
        "$file is stale (run `./android/gradlew -p android :core:shared:jvmTest -PupdateGoldens=true` and review the diff):\n" +
            mismatches.take(20).joinToString("\n")
    )
}

private const val RELATIVE_TOLERANCE = 1e-9
private const val ABSOLUTE_TOLERANCE = 1e-12

/** Mismatches between two JSON trees (empty when equal); see [checkKotlinGolden] for the rules. */
fun goldenDiff(expected: JsonElement, actual: JsonElement, path: String = "$"): List<String> = when {
    expected is JsonObject && actual is JsonObject -> (expected.keys + actual.keys).sorted().flatMap { k ->
        goldenDiff(expected[k] ?: JsonNull, actual[k] ?: JsonNull, "$path.$k")
    }

    expected is JsonArray && actual is JsonArray ->
        if (expected.size != actual.size) {
            listOf("$path: expected ${expected.size} items, got ${actual.size}")
        } else {
            expected.indices.flatMap { goldenDiff(expected[it], actual[it], "$path[$it]") }
        }

    expected is JsonNull || actual is JsonNull ->
        if (expected is JsonNull && actual is JsonNull) emptyList() else listOf("$path: expected $expected, got $actual")

    expected is JsonPrimitive && actual is JsonPrimitive -> primitiveDiff(expected, actual, path)

    else -> listOf("$path: expected $expected, got $actual")
}

private fun primitiveDiff(e: JsonPrimitive, a: JsonPrimitive, path: String): List<String> {
    val same = when {
        e.isString || a.isString -> e.isString && a.isString && e.content == a.content

        e.booleanOrNull != null || a.booleanOrNull != null -> e.booleanOrNull == a.booleanOrNull

        else -> {
            val ev = e.double
            val av = a.double
            abs(ev - av) <= ABSOLUTE_TOLERANCE || abs(ev - av) <= RELATIVE_TOLERANCE * max(abs(ev), abs(av))
        }
    }
    return if (same) emptyList() else listOf("$path: expected $e, got $a")
}
