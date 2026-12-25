package org.stride.core.data.healthconnect

import androidx.health.connect.client.records.ExerciseSessionRecord
import org.stride.core.model.SportType

/**
 * The workouts besides runs that Stride reads and stores as activities. They count towards total training load, never
 * running load. What Stride reads is promised to the runner: name every one in `health_rationale_runs`
 * (`HealthRationaleTest` checks it).
 */
enum class HealthConnectSport(internal val exerciseType: Int, val sport: SportType) {
    WALKING(ExerciseSessionRecord.EXERCISE_TYPE_WALKING, SportType.WALK),
    HIKING(ExerciseSessionRecord.EXERCISE_TYPE_HIKING, SportType.HIKE),
    BIKING(ExerciseSessionRecord.EXERCISE_TYPE_BIKING, SportType.CYCLE),
    BIKING_STATIONARY(ExerciseSessionRecord.EXERCISE_TYPE_BIKING_STATIONARY, SportType.CYCLE),
    SWIMMING_POOL(ExerciseSessionRecord.EXERCISE_TYPE_SWIMMING_POOL, SportType.SWIM),
    SWIMMING_OPEN_WATER(ExerciseSessionRecord.EXERCISE_TYPE_SWIMMING_OPEN_WATER, SportType.SWIM),
    STRENGTH_TRAINING(ExerciseSessionRecord.EXERCISE_TYPE_STRENGTH_TRAINING, SportType.STRENGTH),
    WEIGHTLIFTING(ExerciseSessionRecord.EXERCISE_TYPE_WEIGHTLIFTING, SportType.STRENGTH),
    YOGA(ExerciseSessionRecord.EXERCISE_TYPE_YOGA, SportType.OTHER)
}
