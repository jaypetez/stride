package org.stride.core.shared.fitness

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.roundToLong
import org.stride.core.science.util.formatFixed

/**
 * The number formatting Android's `core:ui` `Format` does for the Fitness screen, in common Kotlin so iOS shows the
 * same text (IOS-044, ADR 0012: Swift never formats a training number). Display only: no training maths.
 */
object FitnessFormat {
    private const val METRES_PER_MILE = 1609.344
    private const val METRES_PER_KM = 1000.0
    private const val STANDING_MPS = 0.05
    private const val SECONDS_PER_MINUTE = 60

    /** `"%.{decimals}f".format(Locale.ROOT, value)`, as Android prints it (core:science `formatFixed`). */
    fun number(value: Double, decimals: Int = 1): String = formatFixed(value, decimals)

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

    private const val MAX_DECIMALS = 6
    private const val DEFAULT_TICKS = 4
    private const val EPSILON = 1e-9
    private const val FLAT_PAD = 2.0
    private val NICE_STEPS = listOf(1.0, 2.0, 2.5, 5.0, 10.0)
}

/** One axis value and its label. */
@kotlinx.serialization.Serializable
data class AxisTick(val value: Double, val label: String)
