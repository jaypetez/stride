package org.stride.feature.fitness

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt
import org.stride.core.designsystem.chart.chartValues
import org.stride.core.designsystem.theme.StrideTheme
import org.stride.core.designsystem.theme.rememberStrideHaptics
import org.stride.core.shared.metrics.SeasonPoint

/** Maps days and values to pixels; day 0 is on the right in right-to-left layouts. */
private class SeasonScale(
    points: List<SeasonPoint>,
    private val width: Float,
    private val top: Float,
    private val bottom: Float,
    val rtl: Boolean
) {
    private val last = (points.size - 1).coerceAtLeast(1)
    private val low = points.minOf { minOf(it.fitnessTrend, it.fatigueTrend) }
    private val span = (points.maxOf { maxOf(it.fitnessTrend, it.fatigueTrend) } - low).coerceAtLeast(1.0)

    fun x(index: Int): Float = (width * index / last).let { if (rtl) width - it else it }

    fun y(value: Double): Float = bottom - ((value - low) / span).toFloat() * (bottom - top)
}

/** The day under a touch at [x] of a chart [width] wide. */
internal fun dayAt(x: Float, width: Float, count: Int, rtl: Boolean): Int {
    if (count <= 1 || width <= 0f) return 0
    val along = ((if (rtl) width - x else x) / width).coerceIn(0f, 1f)
    return (along * (count - 1)).roundToInt()
}

/** What is written under the chart: the first day, what the lines are and the last day, or only the [picked] day. */
internal data class SeasonLabels(
    val start: String,
    val lines: String,
    val end: String,
    val picked: String? = null,
    /** What TalkBack reads for a day as it steps through them. */
    val spokenDay: (Int) -> String = { "" }
)

/**
 * The hero's chart on the brand gradient, as 7-day averages: fitness as a solid line, fatigue as a dashed one, and the space between them
 * (your form) shaded lighter while fitness leads and darker while fatigue does. Pressing or dragging sideways picks a
 * day with a haptic tick; pressing the picked day lets it go. The values are written in the hero, not here.
 */
@Composable
internal fun SeasonChart(
    points: List<SeasonPoint>,
    picked: Int?,
    onPick: (Int?) -> Unit,
    labels: SeasonLabels,
    description: String,
    modifier: Modifier = Modifier,
    height: Dp = 148.dp
) {
    if (points.size < 2) return
    val colors = StrideTheme.colors
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val haptics = rememberStrideHaptics()
    val current by rememberUpdatedState(picked)
    val pick by rememberUpdatedState(onPick)
    val measurer = rememberTextMeasurer()
    val labelStyle = MaterialTheme.typography.labelSmall.copy(color = colors.onHeroMuted)
    val count = points.size
    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(height)
            .clearAndSetSemantics {
                contentDescription = description
                chartValues(count, picked, onPick, labels.spokenDay)
            }
            .pointerInput(count, rtl) {
                detectTapGestures { at ->
                    val day = dayAt(at.x, size.width.toFloat(), count, rtl)
                    haptics.tick()
                    pick(if (day == current) null else day)
                }
            }
            .pointerInput(count, rtl) {
                fun moveTo(x: Float) {
                    val day = dayAt(x, size.width.toFloat(), count, rtl)
                    if (day != current) {
                        haptics.tick()
                        pick(day)
                    }
                }
                detectHorizontalDragGestures(onDragStart = { moveTo(it.x) }) { change, _ ->
                    change.consume()
                    moveTo(change.position.x)
                }
            }
    ) {
        val start = measurer.measure(labels.start, labelStyle)
        val end = measurer.measure(labels.end, labelStyle)
        val middle = measurer.measure(labels.lines, labelStyle)
        val bottom = size.height - start.size.height - 10.dp.toPx()
        val scale = SeasonScale(points, size.width, 8.dp.toPx(), bottom, rtl)
        drawForm(points, scale)
        drawLines(points, scale, solid = colors.onHero, quiet = colors.onHeroMuted)
        val marked = picked?.takeIf { it in points.indices } ?: points.lastIndex
        if (picked != null) {
            drawLine(colors.onHero.copy(alpha = 0.7f), Offset(scale.x(marked), 0f), Offset(scale.x(marked), bottom), 1.5.dp.toPx())
        }
        val inset = 5.dp.toPx()
        val dotX = scale.x(marked).coerceIn(inset, size.width - inset)
        drawCircle(colors.onHeroMuted, 3.5.dp.toPx(), Offset(dotX, scale.y(points[marked].fatigueTrend)))
        drawCircle(colors.onHero, 5.dp.toPx(), Offset(dotX, scale.y(points[marked].fitnessTrend)))
        val labelTop = size.height - start.size.height
        if (labels.picked != null) {
            val date = measurer.measure(labels.picked, labelStyle.copy(color = colors.onHero))
            val left = (scale.x(marked) - date.size.width / 2f).coerceIn(0f, size.width - date.size.width)
            drawText(date, topLeft = Offset(left, labelTop))
            return@Canvas
        }
        val far = size.width - (if (rtl) start else end).size.width
        drawText(start, topLeft = Offset(if (rtl) far else 0f, labelTop))
        drawText(end, topLeft = Offset(if (rtl) 0f else far, labelTop))
        // At large fonts the dates need the whole line; the key still tells the lines apart.
        val sides = maxOf(start.size.width, end.size.width)
        val centred = (size.width - middle.size.width) / 2
        if (centred > sides + 8.dp.toPx()) drawText(middle, topLeft = Offset(centred, labelTop))
    }
}

/** The space between the lines, split where they cross so each part has its own shade. */
private fun DrawScope.drawForm(points: List<SeasonPoint>, scale: SeasonScale) {
    points.zipWithNext().forEachIndexed { i, (a, b) ->
        val fitnessLeads = a.fitnessTrend + b.fitnessTrend >= a.fatigueTrend + b.fatigueTrend
        val shade = Path().apply {
            moveTo(scale.x(i), scale.y(a.fitnessTrend))
            lineTo(scale.x(i + 1), scale.y(b.fitnessTrend))
            lineTo(scale.x(i + 1), scale.y(b.fatigueTrend))
            lineTo(scale.x(i), scale.y(a.fatigueTrend))
            close()
        }
        drawPath(shade, if (fitnessLeads) Color.White.copy(alpha = 0.22f) else Color.Black.copy(alpha = 0.22f))
    }
}

private fun DrawScope.drawLines(points: List<SeasonPoint>, scale: SeasonScale, solid: Color, quiet: Color) {
    fun line(value: (SeasonPoint) -> Double) = Path().apply {
        points.forEachIndexed { i, p -> if (i == 0) moveTo(scale.x(i), scale.y(value(p))) else lineTo(scale.x(i), scale.y(value(p))) }
    }
    val dash = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 4.dp.toPx()))
    drawPath(line { it.fatigueTrend }, quiet, style = Stroke(1.5.dp.toPx(), join = StrokeJoin.Round, pathEffect = dash))
    drawPath(line { it.fitnessTrend }, solid, style = Stroke(3.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
}
