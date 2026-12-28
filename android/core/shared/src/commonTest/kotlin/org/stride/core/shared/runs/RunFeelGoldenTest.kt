package org.stride.core.shared.runs

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.stride.core.model.RunFeel
import org.stride.core.shared.golden.checkKotlinGolden

/** Writes and checks `run-feel.json` (IOS-123): how a run felt, as it is cleaned to be stored and as every screen words it. */
class RunFeelGoldenTest {
    private val json = Json {
        explicitNulls = false
        encodeDefaults = true
    }

    private fun case(name: String, effort: Int?, note: String?): JsonObject = buildJsonObject {
        val entry = runCatching { RunFeel.of(ACTIVITY, effort, note, AT) }
        val kept = entry.getOrNull()
        put("name", name)
        put("fn", "runFeel")
        put(
            "input",
            buildJsonObject {
                put("activityId", ACTIVITY)
                effort?.let { put("effort", it) }
                note?.let { put("note", it) }
                put("updatedAt", AT)
            }
        )
        put(
            "output",
            buildJsonObject {
                put("refused", entry.isFailure)
                put("entry", kept?.let { json.encodeToJsonElement(RunFeel.serializer(), it) } ?: JsonNull)
                put("view", kept?.let { json.encodeToJsonElement(RunFeelView.serializer(), RunFeelView.of(it)) } ?: JsonNull)
            }
        )
    }

    @Test
    fun runFeelGolden() {
        val efforts = (RunFeel.MIN_EFFORT..RunFeel.MAX_EFFORT).map { case("effort $it", it, null) }
        val notes = listOf(
            case("an effort and a note", 7, "Heavy legs"),
            case("a note alone, with room around it", null, "  Windy on the way back.\n"),
            case("a note that is too long", 4, "a".repeat(RunFeel.MAX_NOTE_LENGTH) + "b"),
            case("a blank note", 3, "   "),
            case("nothing at all", null, " "),
            case("an effort below the scale", RunFeel.MIN_EFFORT - 1, "Easy"),
            case("an effort above the scale", RunFeel.MAX_EFFORT + 1, null)
        )
        checkKotlinGolden(
            "run-feel.json",
            buildJsonObject {
                put(
                    "meta",
                    buildJsonObject {
                        put("generator", "android/core/shared RunFeelGoldenTest")
                        put(
                            "note",
                            "How a run felt (IOS-123): what is stored of an answer, null to remove it, and how every screen words it."
                        )
                        put("minEffort", RunFeel.MIN_EFFORT)
                        put("maxEffort", RunFeel.MAX_EFFORT)
                        put("maxNoteLength", RunFeel.MAX_NOTE_LENGTH)
                    }
                )
                put("cases", JsonArray(efforts + notes))
            }
        )
    }

    @Test
    fun nothingIsKeptOfNothing() {
        assertNull(RunFeel.of(ACTIVITY, null, "  ", AT))
        assertEquals("7 of 10, hard", RunFeelView.of(RunFeel(ACTIVITY, 7, null, AT)).effortText)
    }

    private companion object {
        const val ACTIVITY = 100L
        const val AT = "2026-12-10T08:00:00Z"
    }
}
