package org.stride.core.garmin.fit

import com.garmin.fit.Decode
import com.garmin.fit.File as FitFile
import com.garmin.fit.FileIdMesg
import com.garmin.fit.Intensity
import com.garmin.fit.Manufacturer
import com.garmin.fit.MesgBroadcaster
import com.garmin.fit.Sport
import com.garmin.fit.WktStepDuration
import com.garmin.fit.WktStepTarget
import com.garmin.fit.WorkoutMesg
import com.garmin.fit.WorkoutStepMesg
import java.io.ByteArrayInputStream
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.fail
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Test
import org.stride.core.science.model.WorkoutSuggestion
import org.stride.core.shared.plan.FitWorkout

/**
 * PLAN-069: the FIT Java SDK (`com.garmin:fit`, the same SDK a Garmin tool uses) is the oracle for core:shared's
 * [FitWorkout]: every file the phone hands a watch passes the SDK's integrity check (header and file CRC) and decodes to
 * the session's workout, step for step.
 */
class FitWorkoutDecodeTest {
    private val json = Json { ignoreUnknownKeys = true }

    private fun goldenSessions(): List<Pair<String, WorkoutSuggestion>> {
        val fitGolden = File(System.getProperty("stride.fitGoldenDir") ?: fail("stride.fitGoldenDir system property is not set"))
        val file = File(fitGolden.parentFile, "science-golden/fit-workout.json")
        val cases = Json.parseToJsonElement(file.readText()).jsonObject.getValue("cases").jsonArray
        return cases.filter { it.jsonObject["output"] !is JsonNull }.map { case ->
            val o = case.jsonObject
            o.getValue("name").jsonPrimitive.content to
                json.decodeFromJsonElement(WorkoutSuggestion.serializer(), o.getValue("input").jsonObject.getValue("session"))
        }
    }

    private class Decoded(val fileId: List<FileIdMesg>, val workout: List<WorkoutMesg>, val steps: List<WorkoutStepMesg>)

    private fun decode(bytes: ByteArray): Decoded {
        assertTrue(Decode().isFileFit(ByteArrayInputStream(bytes)))
        assertTrue(Decode().checkFileIntegrity(ByteArrayInputStream(bytes)), "header and file CRC")
        val fileId = mutableListOf<FileIdMesg>()
        val workout = mutableListOf<WorkoutMesg>()
        val steps = mutableListOf<WorkoutStepMesg>()
        val decode = Decode()
        val broadcaster = MesgBroadcaster(decode)
        broadcaster.addListener { m: FileIdMesg -> fileId += m }
        broadcaster.addListener { m: WorkoutMesg -> workout += m }
        broadcaster.addListener { m: WorkoutStepMesg -> steps += m }
        decode.read(ByteArrayInputStream(bytes), broadcaster, broadcaster)
        return Decoded(fileId, workout, steps)
    }

    @Test
    fun theSdkDecodesEveryWorkoutFile() {
        val sessions = goldenSessions()
        assertTrue(sessions.size >= 5)
        for ((name, session) in sessions) {
            val messages = FitWorkout.messages(session) ?: fail("$name: no workout")
            val decoded = decode(FitWorkout.encode(messages))

            val fileId = decoded.fileId.single()
            assertEquals(FitFile.WORKOUT, fileId.type, name)
            assertEquals(Manufacturer.DEVELOPMENT, fileId.manufacturer, name)
            assertEquals(messages.timeCreated, fileId.timeCreated.timestamp, name)

            val workout = decoded.workout.single()
            assertEquals(Sport.RUNNING, workout.sport, name)
            assertEquals(messages.name, workout.wktName, name)
            assertEquals(messages.steps.size, workout.numValidSteps, name)

            assertEquals(messages.steps.size, decoded.steps.size, name)
            messages.steps.zip(decoded.steps).forEach { (expected, step) ->
                assertEquals(expected.messageIndex, step.messageIndex, name)
                assertEquals(expected.durationType.sdk(), step.durationType, name)
                assertEquals(expected.durationValue, step.durationValue, name)
                assertEquals(expected.targetType.sdk(), step.targetType, name)
                assertEquals(expected.targetValue, step.targetValue, name)
                assertEquals(expected.customTargetSpeedLow, step.customTargetValueLow, name)
                assertEquals(expected.customTargetSpeedHigh, step.customTargetValueHigh, name)
                assertEquals(expected.intensity?.sdk(), step.intensity, name)
            }
        }
    }

    private fun FitWorkout.Duration.sdk(): WktStepDuration = when (this) {
        FitWorkout.Duration.TIME -> WktStepDuration.TIME
        FitWorkout.Duration.DISTANCE -> WktStepDuration.DISTANCE
        FitWorkout.Duration.OPEN -> WktStepDuration.OPEN
        FitWorkout.Duration.REPEAT_UNTIL_STEPS_CMPLT -> WktStepDuration.REPEAT_UNTIL_STEPS_CMPLT
    }

    private fun FitWorkout.Target.sdk(): WktStepTarget = when (this) {
        FitWorkout.Target.SPEED -> WktStepTarget.SPEED
        FitWorkout.Target.OPEN -> WktStepTarget.OPEN
    }

    private fun FitWorkout.Intensity.sdk(): Intensity = when (this) {
        FitWorkout.Intensity.ACTIVE -> Intensity.ACTIVE
        FitWorkout.Intensity.REST -> Intensity.REST
        FitWorkout.Intensity.WARMUP -> Intensity.WARMUP
        FitWorkout.Intensity.COOLDOWN -> Intensity.COOLDOWN
        FitWorkout.Intensity.RECOVERY -> Intensity.RECOVERY
    }
}
