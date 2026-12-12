package org.stride.core.shared.fitness

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.roundToLong
import org.stride.core.science.util.jsNumberString

/**
 * The number formatting Android's `core:ui` `Format` does for the Fitness screen, in common Kotlin so iOS shows the
 * same text (IOS-044, ADR 0012: Swift never formats a training number). Display only: no training maths.
 */
object FitnessFormat {
    private const val METRES_PER_MILE = 1609.344
    private const val METRES_PER_KM = 1000.0
    private const val STANDING_MPS = 0.05
    private const val SECONDS_PER_MINUTE = 60

    /**
     * `"%.{decimals}f".format(Locale.ROOT, value)`: Java rounds the double's shortest decimal digits half up (so
     * 2.675 prints 2.68, as on Android), which this repeats on core:science's shortest digits ([jsNumberString]),
     * computed in common code so Kotlin/Native prints what the JVM prints.
     */
    fun number(value: Double, decimals: Int = 1): String {
        require(decimals in 0..MAX_DECIMALS) { "decimals must be in 0..$MAX_DECIMALS" }
        if (value.isNaN()) return "NaN"
        if (value.isInfinite()) return if (value > 0) "Infinity" else "-Infinity"
        val rounded = roundHalfUp(decimalDigits(abs(value)), decimals)
        return if (value < 0 || (value == 0.0 && 1.0 / value < 0)) "-$rounded" else rounded
    }

    /** Signed with an explicit "+" and a true minus "−"; zero (as printed) has no sign. Android `Format.signed`. */
    fun signed(value: Double, decimals: Int = 0): String {
        val s = number(abs(value), decimals)
        val nonZero = s.trim('0', '.').isNotEmpty()
        return when {
            value > 0 && nonZero -> "+$s"
            value < 0 && nonZero -> "−$s"
            else -> s
        }
    }

    /** "/km" or "/mi". */
    fun paceUnit(imperial: Boolean): String = if (imperial) "/mi" else "/km"

    /** Speed (m/s) as pace "5:19" per km or mile; "–" when not moving. Android `Format.pace`. */
    fun pace(speedMps: Double?, imperial: Boolean): String {
        if (speedMps == null || speedMps.isNaN() || speedMps <= STANDING_MPS) return "–"
        val metres = if (imperial) METRES_PER_MILE else METRES_PER_KM
        val secs = (metres / speedMps).roundToLong()
        return "${secs / SECONDS_PER_MINUTE}:${(secs % SECONDS_PER_MINUTE).toString().padStart(2, '0')}"
    }

    /**
     * Up to [count] + 1 evenly spaced "nice" axis values (steps of 1, 2, 2.5 or 5 times a power of ten) covering
     * [min]..[max], each with its label at the step's decimals. Chart axes on iOS show exactly these.
     */
    fun ticks(min: Double, max: Double, count: Int = DEFAULT_TICKS): List<AxisTick> {
        if (!min.isFinite() || !max.isFinite()) return emptyList()
        // A flat series still gets a readable axis: whole numbers around it.
        val flat = max == min
        val lo = if (flat) floor(min) - FLAT_PAD else minOf(min, max)
        val hi = if (flat) ceil(max) + FLAT_PAD else maxOf(min, max)
        val step = niceStep((hi - lo) / count.coerceAtLeast(1))
        val decimals = stepDecimals(step)
        val first = floor(lo / step + EPSILON)
        val last = ceil(hi / step - EPSILON)
        return (first.toLong()..last.toLong()).map { i ->
            val v = i * step
            val clean = if (abs(v) < step * EPSILON) 0.0 else v
            AxisTick(clean, number(clean, decimals))
        }
    }

    private fun niceStep(raw: Double): Double {
        val magnitude = 10.0.pow(floor(log10(raw)))
        val fraction = raw / magnitude
        val nice = NICE_STEPS.firstOrNull { fraction <= it + EPSILON } ?: NICE_STEPS.last()
        return nice * magnitude
    }

    private fun stepDecimals(step: Double): Int {
        var d = 0
        while (d < MAX_DECIMALS && abs(step * 10.0.pow(d) - (step * 10.0.pow(d)).roundToLong()) > EPSILON) d++
        return d
    }

    /** The plain decimal digits of a non-negative finite [v] from its shortest representation. */
    private fun decimalDigits(v: Double): String {
        val s = jsNumberString(v)
        val e = s.indexOfFirst { it == 'E' || it == 'e' }
        if (e < 0) return s
        val mantissa = s.substring(0, e)
        val exp = s.substring(e + 1).toInt()
        val dot = mantissa.indexOf('.')
        val intPart = if (dot < 0) mantissa else mantissa.substring(0, dot)
        val frac = if (dot < 0) "" else mantissa.substring(dot + 1)
        val digits = (intPart + frac).trimEnd('0').ifEmpty { "0" }
        val point = intPart.length + exp
        return when {
            point <= 0 -> "0." + "0".repeat(-point) + digits
            point >= digits.length -> digits + "0".repeat(point - digits.length)
            else -> digits.substring(0, point) + "." + digits.substring(point)
        }
    }

    /** [plain] ("123.4567") rounded half up to [decimals], padded with zeros. */
    private fun roundHalfUp(plain: String, decimals: Int): String {
        val dot = plain.indexOf('.')
        val intPart = if (dot < 0) plain else plain.substring(0, dot)
        val frac = (if (dot < 0) "" else plain.substring(dot + 1)).padEnd(decimals + 1, '0')
        val kept = (intPart + frac.substring(0, decimals)).toCharArray()
        if (frac[decimals] >= '5') {
            var i = kept.size - 1
            while (i >= 0) {
                if (kept[i] == '9') {
                    kept[i] = '0'
                    i--
                } else {
                    kept[i] = kept[i] + 1
                    break
                }
            }
            if (i < 0) return format(("1" + kept.concatToString()), intPart.length + 1, decimals)
        }
        return format(kept.concatToString(), intPart.length, decimals)
    }

    private fun format(digits: String, intLength: Int, decimals: Int): String {
        val whole = digits.substring(0, intLength).trimStart('0').ifEmpty { "0" }
        return if (decimals == 0) whole else "$whole.${digits.substring(intLength)}"
    }

    private const val MAX_DECIMALS = 6
    private const val DEFAULT_TICKS = 4
    private const val EPSILON = 1e-9
    private const val FLAT_PAD = 2.0
    private val NICE_STEPS = listOf(1.0, 2.0, 2.5, 5.0, 10.0)
}

/** One axis value and its label. */
@kotlinx.serialization.Serializable
data class AxisTick(val value: Double, val label: String)
