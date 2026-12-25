package org.stride.core.designsystem.chart

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.min
import kotlin.math.pow

/*
 * The chart toolkit (MVP-014..016, RACE-005), drawn on a Canvas. Charts only draw
 * what they are given: every number comes from core:science / core:data, the
 * toolkit maps values to pixels and formats axis labels.
 */

/**
 * One line. [values] are evenly spaced on the x axis; NaN is a gap (the line is
 * split there, so no segment is drawn across missing samples). [faint] draws it thin, without a dot or a bubble value:
 * the raw samples behind an engine-made trend.
 */
@Immutable
data class LineSeries(
    val name: String,
    val values: List<Double>,
    val color: Color,
    val legendValue: String? = null,
    val faint: Boolean = false
)

/** A shaded horizontal band, e.g. the ACWR 0.8–1.3 sweet spot. */
@Immutable
data class HorizontalBand(val from: Double, val to: Double, val color: Color, val label: String? = null)

/** A dashed horizontal reference line, e.g. ACWR 1.5 or the 80 % easy target. */
@Immutable
data class ThresholdLine(val value: Double, val color: Color, val label: String? = null)

/** An x-axis label at a data index. */
@Immutable
data class AxisLabel(val index: Int, val text: String)

/** A highlighted point on the first series (e.g. an ACWR spike above 1.5). */
@Immutable
data class ChartMarker(val index: Int, val color: Color)

/** One bar split into stacked segments (bottom first). */
@Immutable
data class StackedBar(val label: String, val values: List<Double>)

/**
 * One row of a horizontal zone-bar chart. [fraction] is 0..1 of the widest bar. [capFraction] draws a cap marker at
 * that position on the track (PLAN-050 caps bars) and [capText] names it for TalkBack, e.g. "cap 5 km, near cap".
 */
@Immutable
data class ZoneBarRow(
    val label: String,
    val fraction: Float,
    val valueText: String,
    val color: Color,
    val capFraction: Float? = null,
    val capText: String? = null
)

/**
 * One week of the season strip (PLAN-050): [planned] is drawn hollow, [done] solid on top, both on the strip's shared
 * scale; [letters] (quality letters) are printed under the week [label].
 */
@Immutable
data class StripColumn(val label: String, val planned: Double, val done: Double, val letters: List<String> = emptyList())

/** A shaded run of strip columns [from]..[to] (indices, inclusive), e.g. a Daniels phase. */
@Immutable
data class StripBand(val label: String, val from: Int, val to: Int)

/** One lane of the pace ladder: a bar from [from] to [to] (0..1 on the shared axis), with its letter and value text. */
@Immutable
data class LadderLane(val label: String, val from: Float, val to: Float, val color: Color, val valueText: String)

/** A pace-axis tick at [pos] (0..1). */
@Immutable
data class LadderTick(val pos: Float, val label: String)

/** How a legend swatch is drawn: a series dot, a shaded band or a dashed reference line. */
enum class LegendKind { Series, Band, Line }

/** A legend entry. */
@Immutable
data class LegendItem(val name: String, val color: Color, val value: String? = null, val kind: LegendKind = LegendKind.Series)

/** Y-axis range plus "nice" tick values. */
data class AxisScale(val min: Double, val max: Double, val ticks: List<Double>) {
    val span: Double get() = (max - min).takeIf { it > 0 } ?: 1.0

    /** 0 at [min], 1 at [max]. */
    fun fraction(value: Double): Float = ((value - min) / span).toFloat()
}

object ChartMath {
    /**
     * A tidy y scale covering every finite value plus [include] (band edges,
     * thresholds, zero), rounded out to "nice" ticks (1, 2, 2.5, 5 × 10ⁿ).
     */
    fun scale(values: Iterable<Double>, include: Iterable<Double> = emptyList(), targetTicks: Int = 4): AxisScale {
        val finite = (values + include).filter { it.isFinite() }
        if (finite.isEmpty()) return AxisScale(0.0, 1.0, listOf(0.0, 1.0))
        var lo = finite.min()
        var hi = finite.max()
        if (lo == hi) {
            val pad = if (lo == 0.0) 1.0 else abs(lo) * 0.1
            lo -= pad
            hi += pad
        }
        val step = niceStep((hi - lo) / targetTicks.coerceAtLeast(1))
        val min = floor(lo / step) * step
        val max = ceil(hi / step) * step
        val count = ((max - min) / step).toInt()
        val ticks = (0..count).map { min + it * step }
        return AxisScale(min, max, ticks)
    }

    internal fun niceStep(raw: Double): Double {
        if (raw <= 0 || !raw.isFinite()) return 1.0
        val exp = floor(log10(raw))
        val base = 10.0.pow(exp)
        val f = raw / base
        val nice = when {
            f <= 1.0 -> 1.0
            f <= 2.0 -> 2.0
            f <= 2.5 -> 2.5
            f <= 5.0 -> 5.0
            else -> 10.0
        }
        return nice * base
    }

    /** Number of source points per drawn point so at most [maxPoints] are drawn. */
    fun downsampleStride(size: Int, maxPoints: Int): Int = if (size <= maxPoints ||
        maxPoints <= 0
    ) {
        1
    } else {
        ceil(size.toDouble() / maxPoints).toInt()
    }

    /**
     * Bucket-averages [values] down to at most [maxPoints] points for drawing,
     * ignoring NaN samples; an all-NaN bucket stays NaN (a gap). Bucket `j`
     * starts at source index `j * downsampleStride(size, maxPoints)`.
     */
    fun downsample(values: DoubleArray, maxPoints: Int): List<Double> {
        val stride = downsampleStride(values.size, maxPoints)
        if (stride == 1) return values.toList()
        return (values.indices step stride).map { start ->
            var sum = 0.0
            var n = 0
            for (i in start until minOf(start + stride, values.size)) {
                val v = values[i]
                if (!v.isNaN()) {
                    sum += v
                    n++
                }
            }
            if (n == 0) Double.NaN else sum / n
        }
    }

    /**
     * The indices of at most [maxPoints] of [values] (all finite) that keep the line's shape for drawing: the first, the
     * last, and from every bucket between them the sample furthest off the line between its neighbours (largest
     * triangle). Every kept point is a real sample, so peaks survive and nothing is averaged.
     */
    fun thin(values: List<Double>, maxPoints: Int): IntArray {
        val n = values.size
        val keep = maxPoints.coerceAtLeast(3)
        if (n <= keep) return IntArray(n) { it }
        val out = IntArray(keep)
        out[keep - 1] = n - 1
        val bucket = (n - 2).toDouble() / (keep - 2)
        var previous = 0
        for (b in 0 until keep - 2) {
            val from = (b * bucket).toInt() + 1
            val until = ((b + 1) * bucket).toInt() + 1
            val nextUntil = min(n, ((b + 2) * bucket).toInt() + 1).coerceAtLeast(until + 1)
            val nextX = (until + nextUntil - 1) / 2.0
            val nextY = (until until nextUntil).sumOf { values[it] } / (nextUntil - until)
            var best = from
            var bestArea = -1.0
            for (i in from until until) {
                val area = abs((previous - nextX) * (values[i] - values[previous]) - (previous - i) * (nextY - values[previous]))
                if (area > bestArea) {
                    bestArea = area
                    best = i
                }
            }
            out[b + 1] = best
            previous = best
        }
        return out
    }

    /** Default tick label: integers without decimals, otherwise one or two decimals. */
    fun defaultLabel(value: Double): String = when {
        abs(value - Math.round(value)) < 1e-9 -> Math.round(value).toString()
        abs(value * 10 - Math.round(value * 10)) < 1e-9 -> "%.1f".format(Locale.ROOT, value)
        else -> "%.2f".format(Locale.ROOT, value)
    }
}
