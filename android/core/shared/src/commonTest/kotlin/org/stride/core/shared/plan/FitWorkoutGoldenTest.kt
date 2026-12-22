package org.stride.core.shared.plan

import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.longOrNull
import org.stride.core.science.model.WorkoutSuggestion
import org.stride.core.shared.golden.readGoldenText

/**
 * PLAN-069: [FitWorkout] replays `fit-workout.json`, the TypeScript encoder's golden (PLAN-068): the same messages and
 * the same bytes for every case, so a watch gets the same file from the phone, the CLI and the API.
 */
@OptIn(ExperimentalEncodingApi::class)
class FitWorkoutGoldenTest {
    private val json = Json { ignoreUnknownKeys = true }
    private val cases = Json.parseToJsonElement(readGoldenText("fit-workout.json")).jsonObject.getValue("cases").jsonArray

    private fun JsonElement.session() = json.decodeFromJsonElement(WorkoutSuggestion.serializer(), jsonObject.getValue("session"))

    @Test
    fun everyCaseHasTheSameBytesAndMessages() {
        assertTrue(cases.size >= 7)
        for (case in cases) {
            val name = case.jsonObject.getValue("name").jsonPrimitive.content
            val session = case.jsonObject.getValue("input").session()
            val output = case.jsonObject.getValue("output")
            if (output is JsonNull) {
                assertFalse(FitWorkout.hasWorkout(session), name)
                assertNull(FitWorkout.encode(session), name)
                continue
            }
            val expected = output.jsonObject
            val bytes = FitWorkout.encode(session) ?: error("$name: no file")
            assertContentEquals(Base64.decode(expected.getValue("base64").jsonPrimitive.content), bytes, name)
            assertEquals(expected.getValue("size").jsonPrimitive.int, bytes.size, name)
            assertMessages(name, expected.getValue("messages").jsonObject, FitWorkout.messages(session) ?: error(name))
        }
    }

    private fun assertMessages(name: String, expected: JsonObject, actual: FitWorkout.Messages) {
        val fileId = expected.getValue("fileId").jsonObject
        assertEquals(fileId.getValue("timeCreated").jsonPrimitive.long, actual.timeCreated, name)
        assertEquals(fileId.getValue("manufacturer").jsonPrimitive.int, actual.manufacturer, name)
        val workout = expected.getValue("workout").jsonObject
        assertEquals(workout.getValue("name").jsonPrimitive.content, actual.name, name)
        assertEquals(workout.getValue("numValidSteps").jsonPrimitive.int, actual.steps.size, name)
        val steps = expected.getValue("steps").jsonArray
        assertEquals(steps.size, actual.steps.size, name)
        steps.zip(actual.steps).forEach { (e, a) ->
            val s = e.jsonObject
            fun long(key: String) = s.getValue(key).jsonPrimitive.longOrNull
            assertEquals(long("messageIndex")?.toInt(), a.messageIndex, name)
            assertEquals(s.getValue("durationType").jsonPrimitive.content, a.durationType.wire, name)
            assertEquals(long("durationValue"), a.durationValue, name)
            assertEquals(s.getValue("targetType").jsonPrimitive.content, a.targetType.name.lowercase(), name)
            assertEquals(long("targetValue"), a.targetValue, name)
            assertEquals(long("customTargetSpeedLow"), a.customTargetSpeedLow, name)
            assertEquals(long("customTargetSpeedHigh"), a.customTargetSpeedHigh, name)
            assertEquals(s.getValue("intensity").jsonPrimitive.contentOrNull, a.intensity?.name?.lowercase(), name)
        }
    }

    private val FitWorkout.Duration.wire: String
        get() = when (this) {
            FitWorkout.Duration.TIME -> "time"
            FitWorkout.Duration.DISTANCE -> "distance"
            FitWorkout.Duration.OPEN -> "open"
            FitWorkout.Duration.REPEAT_UNTIL_STEPS_CMPLT -> "repeatUntilStepsCmplt"
        }
}
