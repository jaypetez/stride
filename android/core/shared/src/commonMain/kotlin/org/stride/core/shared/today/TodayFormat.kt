package org.stride.core.shared.today

import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import org.stride.core.science.util.formatFixed

/**
 * The number formatting Android's `core:ui` `Format` does for the Today screen, in common Kotlin so the iOS app prints
 * every value exactly as Android does (IOS-041, ADR 0012: Swift never formats a training number). Display only: no
 * training maths. All inputs are SI. `TodayFormatJavaParityTest` (jvmTest) holds it to Java's `String.format`.
 */
object TodayFormat {
    private const val METRES_PER_MILE = 1609.344
    private const val METRES_PER_KM = 1000.0
    private const val SECONDS_PER_HOUR = 3600
    private const val SECONDS_PER_MINUTE = 60
    private const val MINUTES_PER_HOUR = 60

    /** Below this a speed counts as standing still and has no pace. */
    private const val MIN_PACE_SPEED_MPS = 0.05

    /** "–": a value that is not there (no pace when standing still, no Body Battery high). */
    const val MISSING = "–"

    fun distanceUnit(imperial: Boolean): String = if (imperial) "mi" else "km"

    /** 10234 m -> "10.23" (km) or "6.36" (mi). */
    fun distance(metres: Double, imperial: Boolean, decimals: Int = 2): String =
        formatFixed(if (imperial) metres / METRES_PER_MILE else metres / METRES_PER_KM, decimals)

    fun distanceWithUnit(metres: Double, imperial: Boolean, decimals: Int = 2): String =
        "${distance(metres, imperial, decimals)} ${distanceUnit(imperial)}"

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

    fun paceUnit(imperial: Boolean): String = if (imperial) "/mi" else "/km"

    /** Speed (m/s) -> pace "5:19" per km or mile; [MISSING] when not moving. */
    fun pace(speedMps: Double?, imperial: Boolean): String {
        if (speedMps == null || speedMps <= MIN_PACE_SPEED_MPS || speedMps.isNaN()) return MISSING
        val metres = if (imperial) METRES_PER_MILE else METRES_PER_KM
        val secs = (metres / speedMps).roundToLong()
        return "${secs / SECONDS_PER_MINUTE}:${twoDigits(secs % SECONDS_PER_MINUTE)}"
    }

    fun paceWithUnit(speedMps: Double?, imperial: Boolean): String = "${pace(speedMps, imperial)} ${paceUnit(imperial)}"

    /** Pace given as seconds per km (as core:science reports it). */
    fun paceFromSecPerKm(secPerKm: Double?, imperial: Boolean): String =
        pace(secPerKm?.takeIf { it > 0 }?.let { METRES_PER_KM / it }, imperial)

    /** [value] with [decimals] digits after the point. */
    fun number(value: Double, decimals: Int = 1): String = formatFixed(value, decimals)

    /** Signed with an explicit "+" and a true minus "−" (TSB); zero, as printed, has no sign. */
    fun signed(value: Double, decimals: Int = 0): String {
        val s = formatFixed(abs(value), decimals)
        val nonZero = s.trim('0', '.').isNotEmpty()
        return when {
            value > 0 && nonZero -> "+$s"
            value < 0 && nonZero -> "−$s"
            else -> s
        }
    }

    /** Signed distance change, e.g. "+3.5" / "−1.2" (km or mi). */
    fun signedDistance(metres: Double, imperial: Boolean, decimals: Int = 1): String =
        signed(if (imperial) metres / METRES_PER_MILE else metres / METRES_PER_KM, decimals)

    /** Signed duration change, e.g. "+42m" / "−1h 5m" / "0m". */
    fun signedDurationShort(seconds: Double): String {
        val body = durationShort(abs(seconds))
        return when {
            body == "0m" -> body
            seconds > 0 -> "+$body"
            else -> "−$body"
        }
    }

    private fun twoDigits(n: Long): String = n.toString().padStart(2, '0')
}
