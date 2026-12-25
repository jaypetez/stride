package org.stride.core.shared.race

import kotlin.math.abs
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import org.stride.core.science.pacing.ElevationPoint
import org.stride.core.science.pacing.PacingStrategy

/** How the race went, when the runner said so. */
@Serializable
enum class RaceOutcome(val wire: String) {
    @SerialName("finished")
    FINISHED("finished"),

    @SerialName("not_finished")
    NOT_FINISHED("not_finished"),

    @SerialName("not_started")
    NOT_STARTED("not_started")
}

/** Everything the runner enters about one race, stored and exported as it is. No number here comes from the engine. */
@Serializable
data class RacePlanInputs(
    /** YYYY-MM-DD. */
    val raceDate: String,
    /** The time to pace for, s; null for the goal time, else the prediction. */
    val targetSec: Double? = null,
    val negativeSplit: Boolean = false,
    /** Splits per mile (true) or km (false); null follows the app's units. */
    val mileSplits: Boolean? = null,
    /** The gun, HH:mm in the phone's zone. */
    val startTime: String? = null,
    val conditions: ExpectedConditions? = null,
    val courseName: String? = null,
    /** The course read from a GPX file, resampled to 100 m. */
    val course: List<ElevationPoint>? = null,
    /** The runner saved their splits. */
    val splitsReady: Boolean = false,
    /** When the runner crossed the start line (ISO), tapped on race day. */
    val startedAt: String? = null,
    val outcome: RaceOutcome? = null,
    /** The runner's answer to the recovery block; null when they have not said. */
    val recoveryWanted: Boolean? = null
) {
    val strategy: PacingStrategy get() = if (negativeSplit) PacingStrategy.NEGATIVE else PacingStrategy.EVEN
}

/** Checks that a course file belongs to the race. */
object RaceCourses {
    /** Engineering default: a GPS track of the right course is within this share of the race distance. */
    const val MAX_DISTANCE_ERROR = 0.1

    /** The course's own length, m. */
    fun lengthM(course: List<ElevationPoint>): Double =
        if (course.isEmpty()) 0.0 else course.last().distanceM - course.first().distanceM

    /** Why [course] cannot be this race's (shown as is), or null. Its length is otherwise stretched to the race distance. */
    fun problem(course: List<ElevationPoint>, raceDistanceM: Double, imperial: Boolean): String? {
        val length = lengthM(course)
        if (abs(length - raceDistanceM) <= raceDistanceM * MAX_DISTANCE_ERROR) return null
        return "This course is ${RaceText.distance(length, imperial)} long and your race is " +
            "${RaceText.distance(raceDistanceM, imperial)}. Pick the file for your race."
    }
}
