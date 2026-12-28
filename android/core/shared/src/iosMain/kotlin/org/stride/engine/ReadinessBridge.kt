package org.stride.engine

import org.stride.core.science.coach.IllnessKind
import org.stride.core.science.model.WorkoutSuggestion
import org.stride.core.science.plan.easeWorkout
import org.stride.core.science.wellness.ReadinessV2
import org.stride.core.science.wellness.ReadinessV2Input
import org.stride.core.science.wellness.readinessV2
import org.stride.core.shared.readiness.ReadinessScreenModel

/**
 * Readiness v2 by itself for the iOS app (IOS-116), next to [EngineBridge] and under the same rules. The screens read it
 * through [DayBridge], which knows the check-ins. Its input can hold how the runner feels, so no error quotes it ([quietly]).
 */
object ReadinessBridge {
    private const val FAILED = "readiness could not be worked out"

    /** How readiness is worked out, in the words of the readiness page. */
    fun howItWorks(): String = ReadinessScreenModel.HOW_IT_WORKS

    /** What readiness is not. */
    fun disclaimer(): String = ReadinessScreenModel.DISCLAIMER

    /** The [ReadinessV2] of the [ReadinessV2Input] in [inputJson], as JSON. */
    @Throws(Throwable::class)
    fun readinessJson(inputJson: String): String = quietly(FAILED) {
        wireJson.encodeToString(ReadinessV2.serializer(), readinessV2(wireJson.decodeFromString(ReadinessV2Input.serializer(), inputJson)))
    }

    /** The workout in [workoutJson] as the [ReadinessV2] in [readinessJson] and [illness] (its wire name) leave it, as JSON. */
    @Throws(Throwable::class)
    fun easedWorkoutJson(workoutJson: String, readinessJson: String, illness: String): String = quietly(FAILED) {
        val eased = easeWorkout(
            wireJson.decodeFromString(WorkoutSuggestion.serializer(), workoutJson),
            wireJson.decodeFromString(ReadinessV2.serializer(), readinessJson),
            IllnessKind.valueOf(illness.uppercase())
        )
        wireJson.encodeToString(WorkoutSuggestion.serializer(), eased)
    }
}
