package org.stride.core.designsystem.chart

import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.drawText
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import org.stride.core.designsystem.theme.rememberStrideHaptics

/** Space around a plot, in pixels: [start] holds the value labels, [end] the names written beside the lines. */
internal data class PlotInsets(val start: Float, val end: Float, val top: Float, val bottom: Float)

/** Plot geometry shared by drawing and touch: sample index and value to pixels and back, mirrored in RTL. */
internal class PlotArea(width: Float, height: Float, insets: PlotInsets, private val rtl: Boolean) {
    val left = if (rtl) insets.end else insets.start
    val right = max(left + 1f, width - if (rtl) insets.start else insets.end)
    val top = insets.top
    val bottom = max(top + 1f, height - insets.bottom)
    val plotWidth get() = right - left

    /** [fraction] of the way along the plot, the way the text runs. */
    fun along(fraction: Float): Float = if (rtl) right - fraction * plotWidth else left + fraction * plotWidth

    fun fractionAt(x: Float): Float = ((if (rtl) right - x else x - left) / plotWidth).coerceIn(0f, 1f)

    /** The x of sample [index] when [count] samples run from edge to edge. */
    fun pointX(index: Int, count: Int): Float = along(if (count <= 1) 0.5f else index / (count - 1f))

    fun pointAt(x: Float, count: Int): Int = if (count <= 1) 0 else (fractionAt(x) * (count - 1)).roundToInt()

    /** The centre of slot [index] of [count] equal slots (bars). */
    fun slotX(index: Int, count: Int): Float = along((index + 0.5f) / count)

    fun slotAt(x: Float, count: Int): Int = (fractionAt(x) * count).toInt().coerceIn(0, max(0, count - 1))

    fun y(value: Double, scale: AxisScale, invert: Boolean = false): Float {
        val f = scale.fraction(value).coerceIn(0f, 1f)
        return if (invert) top + f * (bottom - top) else bottom - f * (bottom - top)
    }
}

/** At most this many haptic ticks across a chart, so a long series does not buzz on every sample. */
private const val MAX_TICKS = 40

/**
 * Press or drag sideways to pick a sample; tapping the picked one again lets it go. Vertical drags still scroll the
 * page. [indexAt] maps a touch x and the chart's width to a sample.
 */
@Composable
internal fun Modifier.scrub(count: Int, selected: Int?, onSelect: (Int?) -> Unit, indexAt: (Float, Float) -> Int): Modifier {
    val haptics = rememberStrideHaptics()
    val current by rememberUpdatedState(selected)
    val select by rememberUpdatedState(onSelect)
    val locate by rememberUpdatedState(indexAt)
    if (count == 0) return this
    return this
        .pointerInput(count) {
            detectTapGestures { at ->
                val index = locate(at.x, size.width.toFloat())
                haptics.tick()
                select(if (index == current) null else index)
            }
        }
        .pointerInput(count) {
            val tickEvery = max(1, count / MAX_TICKS)
            var lastTick = Int.MIN_VALUE / 2
            // Several moves can arrive before the owner's new selection is composed, so remember what was sent.
            var sent: Int? = null
            val moveTo = { x: Float ->
                val index = locate(x, size.width.toFloat())
                if (index != sent) {
                    sent = index
                    if (abs(index - lastTick) >= tickEvery) {
                        haptics.tick()
                        lastTick = index
                    }
                    select(index)
                }
            }
            detectHorizontalDragGestures(
                onDragStart = {
                    sent = current
                    moveTo(it.x)
                }
            ) { change, _ ->
                change.consume()
                moveTo(change.position.x)
            }
        }
}

/** Curves that pass through every sample and never overshoot one (monotone cubic, Fritsch-Carlson). Shape only, no smoothing. */
internal object MonotoneCurve {
    fun tangents(xs: FloatArray, ys: FloatArray): FloatArray {
        val n = xs.size
        if (n < 2) return FloatArray(n)
        val slopes = FloatArray(n - 1) { i -> (ys[i + 1] - ys[i]) / (xs[i + 1] - xs[i]) }
        return FloatArray(n) { i ->
            when {
                i == 0 -> slopes[0]

                i == n - 1 -> slopes[n - 2]

                slopes[i - 1] * slopes[i] <= 0f -> 0f

                else -> {
                    // Weighted harmonic mean: keeps the curve monotone between samples.
                    val before = xs[i] - xs[i - 1]
                    val after = xs[i + 1] - xs[i]
                    val w1 = 2 * after + before
                    val w2 = after + 2 * before
                    (w1 + w2) / (w1 / slopes[i - 1] + w2 / slopes[i])
                }
            }
        }
    }

    fun path(xs: FloatArray, ys: FloatArray): Path = Path().apply {
        if (xs.isEmpty()) return@apply
        val m = tangents(xs, ys)
        moveTo(xs[0], ys[0])
        for (i in 0 until xs.size - 1) {
            val third = (xs[i + 1] - xs[i]) / 3
            cubicTo(xs[i] + third, ys[i] + m[i] * third, xs[i + 1] - third, ys[i + 1] - m[i + 1] * third, xs[i + 1], ys[i + 1])
        }
    }
}

/** Moves label centres apart so none overlap, keeping their order, inside [top]..[bottom]. Returns them in input order. */
internal fun spreadLabels(centres: List<Float>, gap: Float, top: Float, bottom: Float): List<Float> {
    val order = centres.indices.sortedBy { centres[it] }
    val out = FloatArray(centres.size)
    var floor = top + gap / 2
    order.forEach { i ->
        out[i] = max(centres[i], floor)
        floor = out[i] + gap
    }
    var ceiling = bottom - gap / 2
    order.asReversed().forEach { i ->
        out[i] = min(out[i], ceiling)
        ceiling = out[i] - gap
    }
    return out.toList()
}

/** Value labels and their hairlines; the zero line, when asked for, is brighter. */
internal fun DrawScope.drawValueLanes(area: PlotArea, scale: AxisScale, labels: List<TextLayoutResult>, line: LaneStyle, invert: Boolean) {
    val gap = 8.dp.toPx()
    scale.ticks.forEachIndexed { i, tick ->
        val y = area.y(tick, scale, invert)
        drawLine(line.lane, Offset(area.left, y), Offset(area.right, y), strokeWidth = 1.dp.toPx())
        labels.getOrNull(i)?.let { text ->
            val x = if (line.rtl) area.right + gap else area.left - gap - text.size.width
            drawText(text, topLeft = Offset(x, y - text.size.height / 2f))
        }
    }
}

internal class LaneStyle(val lane: Color, val rtl: Boolean)

/** Labels under the plot, centred on their x, kept inside the chart and dropped where they would touch. */
internal fun DrawScope.drawAxisLabels(labels: List<Pair<Float, TextLayoutResult>>, top: Float) {
    var edge = Float.NEGATIVE_INFINITY
    labels.sortedBy { it.first }.forEach { (x, text) ->
        val left = (x - text.size.width / 2f).coerceIn(0f, max(0f, size.width - text.size.width))
        if (left > edge) {
            drawText(text, topLeft = Offset(left, top))
            edge = left + text.size.width + 6.dp.toPx()
        }
    }
}

internal fun DrawScope.dashed(on: Float = 5f, off: Float = 4f): PathEffect =
    PathEffect.dashPathEffect(floatArrayOf(on.dp.toPx(), off.dp.toPx()))

/** The value bubble of a picked sample, centred on [x] at the top of the chart and kept inside it. */
internal fun DrawScope.drawBubble(text: TextLayoutResult, x: Float, fill: Color) {
    val padX = 10.dp.toPx()
    val padY = 6.dp.toPx()
    val box = Size(text.size.width + 2 * padX, text.size.height + 2 * padY)
    val left = (x - box.width / 2).coerceIn(0f, max(0f, size.width - box.width))
    drawRoundRect(fill, Offset(left, 0f), box, CornerRadius(10.dp.toPx()))
    drawText(text, topLeft = Offset(left + padX, padY))
}
