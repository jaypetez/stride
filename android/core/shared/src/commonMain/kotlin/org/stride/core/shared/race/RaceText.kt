package org.stride.core.shared.race

import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.datetime.LocalDate
import org.stride.core.science.model.RaceDistance
import org.stride.core.science.model.RaceGoal
import org.stride.core.science.util.jsMathRound
import org.stride.core.shared.today.TodayFormat

/** The words and numbers the race screens share. Display only: every value comes from core:science. */
internal object RaceText {
    private const val DAYS_PER_WEEK = 7
    private const val METRES_PER_KM = 1000.0
    private const val PERCENT = 100.0
    private const val SECONDS_PER_MINUTE = 60.0
    private const val MINUTES_PER_HOUR = 60

    /** "30 km", "29.8 km", "18.6 mi": one decimal, dropped when it is zero. */
    fun distance(metres: Double, imperial: Boolean): String =
        "${TodayFormat.distance(metres, imperial, 1).removeSuffix(".0")} ${TodayFormat.distanceUnit(imperial)}"

    fun km(km: Double, imperial: Boolean): String = distance(km * METRES_PER_KM, imperial)

    fun time(seconds: Double): String = TodayFormat.duration(seconds)

    /** "0 min", "42 min", "3 h 10 min": beside distances, "42m" would read as metres. */
    fun shortDuration(seconds: Double): String = minutes((seconds / SECONDS_PER_MINUTE).roundToInt())

    fun minutes(total: Int): String = when {
        total < MINUTES_PER_HOUR -> "$total min"
        total % MINUTES_PER_HOUR == 0 -> "${total / MINUTES_PER_HOUR} h"
        else -> "${total / MINUTES_PER_HOUR} h ${total % MINUTES_PER_HOUR} min"
    }

    /** "4:59 /km". */
    fun pace(secPerKm: Double, imperial: Boolean): String =
        "${TodayFormat.paceFromSecPerKm(secPerKm, imperial)} ${TodayFormat.paceUnit(imperial)}"

    /** The average pace of [seconds] over [metres]. */
    fun averagePace(seconds: Double, metres: Double, imperial: Boolean): String = pace(seconds / (metres / METRES_PER_KM), imperial)

    /** A share as "42%". */
    fun share(x: Double): String = "${jsMathRound(x * PERCENT).toLong()}%"

    /** "3.5%" from a value already in percent. */
    fun percent(pct: Double): String = "${TodayFormat.number(pct, 1).removeSuffix(".0")}%"

    fun raceName(goal: RaceGoal, distanceM: Double, imperial: Boolean): String = when (goal.distance) {
        RaceDistance.FIVE_K -> "5K"
        RaceDistance.TEN_K -> "10K"
        RaceDistance.HALF -> "Half marathon"
        RaceDistance.MARATHON -> "Marathon"
        RaceDistance.CUSTOM -> "${distance(distanceM, imperial)} race"
    }

    /** "Sunday 30 May 2027". */
    fun date(key: String): String {
        val d = LocalDate.parse(key)
        return "${title(d.dayOfWeek.name)} ${shortDate(key)} ${d.year}"
    }

    /** "30 May". */
    fun shortDate(key: String): String {
        val d = LocalDate.parse(key)
        return "${d.day} ${title(d.month.name)}"
    }

    private fun title(name: String) = name.lowercase().replaceFirstChar { it.uppercase() }

    fun days(n: Int): String = if (n == 1) "1 day" else "$n days"

    fun countdown(days: Int): String = when {
        days == 0 -> "Race day"
        days < 2 * DAYS_PER_WEEK -> "${days(days)} to go"
        days % DAYS_PER_WEEK == 0 -> "${days / DAYS_PER_WEEK} weeks to go"
        else -> "${days / DAYS_PER_WEEK} weeks and ${days(days % DAYS_PER_WEEK)} to go"
    }

    fun runs(n: Int): String = if (n == 1) "1 run" else "$n runs"

    /** How far [seconds] is from another time: "2:10 faster than" (negative: slower), or "the same as". */
    fun gap(seconds: Double): String = when {
        abs(seconds) < 1 -> "the same as"
        seconds > 0 -> "${time(seconds)} faster than"
        else -> "${time(-seconds)} slower than"
    }
}
