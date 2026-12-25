package org.stride.core.science.plan

import kotlin.math.abs
import org.stride.core.science.model.IntensityLabel
import org.stride.core.science.model.WorkoutSuggestion
import org.stride.core.science.model.WorkoutType
import org.stride.core.science.util.DateKeys
import org.stride.core.science.util.toFixedString

/*
 * Plain words for dates and distances in plan messages (no ISO dates, no jargon). Mirrors
 * packages/core/src/coach/plan-words.ts.
 */

private val WEEKDAYS = listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun")
private val MONTHS = listOf("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec")

/** A Monday. */
private const val A_MONDAY = "2024-01-01"
private const val MARATHON_M = 42_195.0
private const val HALF_M = 21_097.5
private const val NAMED_DISTANCE_TOLERANCE_M = 100.0

/** The weekday of [date], 1 (Monday) - 7 (Sunday). */
fun weekdayOf(date: String): Int = DateKeys.daysBetween(A_MONDAY, DateKeys.toDateKey(date)).mod(7) + 1

/** "Tue 3 Mar" for a date key. Mirrors plan-words.ts#plainDate. */
fun plainDate(date: String): String {
    val (_, month, day) = DateKeys.toDateKey(date).split("-").map { it.toInt() }
    return "${WEEKDAYS[weekdayOf(date) - 1]} $day ${MONTHS[month - 1]}"
}

/** "marathon", "half marathon", or km with at most one decimal. Mirrors plan-words.ts#formatDistanceWords. */
fun formatDistanceWords(distanceM: Double): String = when {
    abs(distanceM - MARATHON_M) <= NAMED_DISTANCE_TOLERANCE_M -> "marathon"
    abs(distanceM - HALF_M) <= NAMED_DISTANCE_TOLERANCE_M -> "half marathon"
    else -> "${toFixedString(distanceM / 1000, 1).removeSuffix(".0")} km"
}

/**
 * A session in plain words, lower case ("threshold run"): the title of a session is its workout notation.
 * Mirrors plan-words.ts#sessionWords.
 */
fun sessionWords(s: WorkoutSuggestion): String = when (s.type) {
    WorkoutType.EASY -> "easy run"
    WorkoutType.LONG -> "long run"
    WorkoutType.RECOVERY -> "recovery run"
    WorkoutType.TEMPO -> if (s.label == IntensityLabel.M) "marathon-pace run" else "tempo run"
    WorkoutType.THRESHOLD -> "threshold run"
    WorkoutType.INTERVAL -> "interval run"
    WorkoutType.REPETITION -> "fast repeats"
    WorkoutType.RACE -> "race"
    WorkoutType.REST -> "rest day"
    WorkoutType.CROSS_TRAINING -> "cross-training"
}
