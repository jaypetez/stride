package org.stride.core.shared.runs

import kotlin.math.roundToInt
import kotlin.math.roundToLong
import org.stride.core.model.UnitSystem
import org.stride.core.science.util.formatFixed

/**
 * The numbers of the Runs screens as display text (IOS-042): the multiplatform twin of the number half of
 * Android's `core:ui` `Format`, so the iOS app prints every distance, time and pace exactly as the Android app
 * does. Display formatting only: never arithmetic that produces a training number. All inputs are SI.
 *
 * Android's `FormatParityTest` (feature:activities) holds the two to the same text.
 */
object RunsFormat {
    private const val METRES_PER_MILE = 1609.344
    private const val METRES_PER_KM = 1000.0
    private const val FEET_PER_METRE = 3.28084
    private const val SECONDS_PER_HOUR = 3600
    private const val SECONDS_PER_MINUTE = 60
    private const val MINUTES_PER_HOUR = 60
    private const val PERCENT = 100

    /** Below this a speed counts as standing still and has no pace. */
    private const val MIN_PACE_SPEED_MPS = 0.05

    /** "–": a value that is not there (no pace when standing still, a lap without heart rate). */
    const val MISSING = "–"

    fun distanceUnit(units: UnitSystem): String = if (units == UnitSystem.IMPERIAL) "mi" else "km"

    /** 10234 m -> "10.23" (km) or "6.36" (mi). */
    fun distance(metres: Double, units: UnitSystem, decimals: Int = 2): String =
        formatFixed(if (units == UnitSystem.IMPERIAL) metres / METRES_PER_MILE else metres / METRES_PER_KM, decimals)

    fun distanceWithUnit(metres: Double, units: UnitSystem, decimals: Int = 2): String =
        "${distance(metres, units, decimals)} ${distanceUnit(units)}"

    /** "123 m" or "404 ft". */
    fun elevation(metres: Double, units: UnitSystem): String =
        if (units == UnitSystem.IMPERIAL) "${(metres * FEET_PER_METRE).roundToInt()} ft" else "${metres.roundToInt()} m"

    /** Seconds -> "1:02:03" or "54:12". */
    fun duration(seconds: Double): String {
        val total = seconds.roundToLong().coerceAtLeast(0)
        val h = total / SECONDS_PER_HOUR
        val m = (total % SECONDS_PER_HOUR) / SECONDS_PER_MINUTE
        val s = total % SECONDS_PER_MINUTE
        return if (h > 0) "$h:${twoDigits(m)}:${twoDigits(s)}" else "$m:${twoDigits(s)}"
    }

    /** Seconds -> "5h 20m" / "42m". */
    fun durationShort(seconds: Double): String {
        val totalMin = (seconds / SECONDS_PER_MINUTE).roundToInt()
        return if (totalMin >= MINUTES_PER_HOUR) "${totalMin / MINUTES_PER_HOUR}h ${totalMin % MINUTES_PER_HOUR}m" else "${totalMin}m"
    }

    fun paceUnit(units: UnitSystem): String = if (units == UnitSystem.IMPERIAL) "/mi" else "/km"

    /** Speed (m/s) -> pace "5:19" per km or mile; [MISSING] when not moving. */
    fun pace(speedMps: Double?, units: UnitSystem): String {
        if (speedMps == null || speedMps <= MIN_PACE_SPEED_MPS || speedMps.isNaN()) return MISSING
        val metres = if (units == UnitSystem.IMPERIAL) METRES_PER_MILE else METRES_PER_KM
        val secs = (metres / speedMps).roundToLong()
        return "${secs / SECONDS_PER_MINUTE}:${twoDigits(secs % SECONDS_PER_MINUTE)}"
    }

    fun paceWithUnit(speedMps: Double?, units: UnitSystem): String = "${pace(speedMps, units)} ${paceUnit(units)}"

    /** Pace given as seconds per km (as core:science reports it). */
    fun paceFromSecPerKm(secPerKm: Double?, units: UnitSystem): String =
        pace(secPerKm?.takeIf { it > 0 }?.let { METRES_PER_KM / it }, units)

    /** [value] with [decimals] digits after the point. */
    fun number(value: Double, decimals: Int = 1): String = formatFixed(value, decimals)

    /** A 0..1 share as "42%". */
    fun percent(fraction: Double, decimals: Int = 0): String = "${formatFixed(fraction * PERCENT, decimals)}%"

    private fun twoDigits(n: Long): String = n.toString().padStart(2, '0')
}
