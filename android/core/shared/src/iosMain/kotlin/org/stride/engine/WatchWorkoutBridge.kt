package org.stride.engine

import kotlinx.serialization.json.Json
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.model.WorkoutSuggestion
import org.stride.core.shared.plan.WatchWorkouts

/**
 * Apple Watch workouts for the iOS app (IOS-091), next to [EngineBridge] and under the same rules: it only forwards to
 * core:shared's [WatchWorkouts], and the results cross as JSON in `contracts/science-golden/watch-workouts.json`'s
 * shape, which the facade decodes into Codable Swift values.
 */
object WatchWorkoutBridge {
    private val sessions = Json { ignoreUnknownKeys = true }

    /** [sessionJson] (a WorkoutSuggestion) as a watch workout, or `null` for a rest or cross-training day. */
    @Throws(Throwable::class)
    fun workoutJson(sessionJson: String): String =
        WatchWorkouts.workoutJson(sessions.decodeFromString(WorkoutSuggestion.serializer(), sessionJson))

    /** The sessions of the seven days from [today] (YYYY-MM-DD) with a watch workout, as a JSON array. */
    @Throws(Throwable::class)
    fun weekJson(plan: TrainingPlan, today: String): String = WatchWorkouts.weekJson(plan, today)
}
