package org.stride.core.designsystem.chart

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlin.math.max
import org.stride.core.designsystem.theme.StrideTheme

/*
 * The VDOT progression chart (PLAN-065), "lanes and splits": solid horizontal lanes at each value tick, short split
 * marks on the date axis, a step line that moves only on evidence, one mark per evidence point, the forward estimate
 * band to race day and a dashed goal line. Drawn on a Canvas; the right axis only
 * relabels the left one. Like every chart here it draws only what it is given (core:science computes the values) and exposes one
 * TalkBack node built by [ChartSummary].
 */

/** One step: the value from [day] (epoch day) until the next step. */
@Immutable
data class ProgressionStep(val day: Long, val value: Double)

/** How an evidence point is drawn. Shape, not colour, carries the meaning. */
enum class EvidenceMark {
    /** It set (or adjusted) the value: a filled dot. */
    Used,

    /** It did not change the value: a hollow dot. */
    Unused,

    /** A training break: a hollow square. */
    Break
}

/** One evidence point at [day] (epoch day) and [value]. */
@Immutable
data class ProgressionMark(val day: Long, val value: Double, val mark: EvidenceMark)

/** One point of the forward estimate band. */
@Immutable
data class ProgressionBandPoint(val day: Long, val low: Double, val median: Double, val high: Double)

/** A value tick: a lane at [value], labelled [label] on the start side and [endLabel] (if any) on the end side. */
@Immutable
data class ProgressionTick(val value: Double, val label: String, val endLabel: String? = null)

/** A date split mark at [day] (epoch day). */
@Immutable
data class ProgressionDateTick(val day: Long, val label: String)

/** The chart's data, every number precomputed (PLAN-065). */
@Immutable
data class ProgressionChartData(
    val steps: List<ProgressionStep>,
    val marks: List<ProgressionMark>,
    val band: List<ProgressionBandPoint>,
    /** Dashed goal line value; null for none. */
    val goal: Double?,
    val yMin: Double,
    val yMax: Double,
    val yTicks: List<ProgressionTick>,
    val xTicks: List<ProgressionDateTick>,
    /** First day of the window. */
    val fromDay: Long,
    /** Today: the last step is held to here; a solid rule marks it. */
    val todayDay: Long,
    /** Last day drawn (race day with a band, else today). */
    val endDay: Long
)

/** The names under the chart: the step line, the band and the goal line. */
@Immutable
data class ProgressionLegend(val series: String, val band: String? = null, val goal: String? = null, val today: String = "")

private val PlotHeight = 180.dp
private val AxisGap = 6.dp
private val SplitMark = 5.dp
private val MarkRadius = 5.dp

/**
 * The VDOT progression chart: a step line (cyan) held to today, filled / hollow / square [EvidenceMark]s, the estimate
 * band (shaded, with its median) to race day, a dashed lime goal line, lanes at every value tick with goal-time labels
 * on the end side, and split marks with dates underneath. Mirrored in RTL; the line draws in from the start on entry
 * unless motion is reduced. [contentDescription] plus [entries] (label to value text) form the one TalkBack node.
 */
@Composable
fun ProgressionChart(
    data: ProgressionChartData,
    legend: ProgressionLegend,
    contentDescription: String,
    modifier: Modifier = Modifier,
    entries: List<Pair<String, String>> = emptyList(),
    height: Dp = PlotHeight
) {
    val phrases = rememberChartSummaryPhrases()
    val description = remember(contentDescription, entries, phrases) { ChartSummary.progression(contentDescription, entries, phrases) }
    // Only TalkBack steps through the entries; nothing is drawn for it.
    var at by remember(entries) { mutableStateOf<Int?>(null) }
    val progress by rememberEntryProgressState(data)
    val measurer = rememberTextMeasurer()
    val colors = StrideTheme.colors
    val scheme = MaterialTheme.colorScheme
    val style = ProgressionStyle(
        line = colors.fitness,
        goal = colors.form,
        breakMark = colors.fatigue,
        lane = colors.grid,
        axis = colors.axis,
        today = scheme.onSurface,
        surface = scheme.surfaceContainerLow,
        label = MaterialTheme.typography.labelSmall.copy(color = colors.axis)
    )
    val legendItems = buildList {
        add(LegendItem(legend.series, colors.fitness))
        legend.band?.let { if (data.band.isNotEmpty()) add(LegendItem(it, colors.fitness, kind = LegendKind.Band)) }
        legend.goal?.let { if (data.goal != null) add(LegendItem(it, colors.form, kind = LegendKind.Line)) }
    }
    Column(
        modifier = modifier.fillMaxWidth().clearAndSetSemantics {
            this.contentDescription = description
            chartValues(entries.size, at, { at = it }) { entries[it].let { (label, value) -> phrases.row.format(label, value) } }
        },
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Canvas(modifier = Modifier.fillMaxWidth().height(height)) {
            drawProgression(data, style, measurer, legend.today, progress)
        }
        ChartLegend(items = legendItems)
    }
}

private class ProgressionStyle(
    val line: Color,
    val goal: Color,
    val breakMark: Color,
    val lane: Color,
    val axis: Color,
    val today: Color,
    val surface: Color,
    val label: TextStyle
)

/** Plot geometry: value and day to pixels, mirrored in RTL. */
private class Plot(val left: Float, val right: Float, val top: Float, val bottom: Float, val data: ProgressionChartData, val rtl: Boolean) {
    private val span = max(1L, data.endDay - data.fromDay).toFloat()
    private val ySpan = (data.yMax - data.yMin).takeIf { it > 0 } ?: 1.0

    fun x(day: Long): Float {
        val f = ((day - data.fromDay) / span).coerceIn(0f, 1f)
        return if (rtl) right - f * (right - left) else left + f * (right - left)
    }

    fun y(value: Double): Float = bottom - (((value - data.yMin) / ySpan).toFloat().coerceIn(0f, 1f)) * (bottom - top)
}

@Suppress("LongMethod") // one linear drawing pass: lanes, axes, band, goal, steps, marks, today
private fun DrawScope.drawProgression(
    data: ProgressionChartData,
    s: ProgressionStyle,
    measurer: TextMeasurer,
    todayLabel: String,
    progress: Float
) {
    val rtl = layoutDirection == LayoutDirection.Rtl
    val gap = AxisGap.toPx()
    val startLabels = data.yTicks.map { measurer.measure(it.label, s.label) }
    val endLabels = data.yTicks.map { t -> t.endLabel?.let { measurer.measure(it, s.label) } }
    val startWidth = (startLabels.maxOfOrNull { it.size.width } ?: 0) + gap
    val endMax = endLabels.maxOfOrNull { it?.size?.width ?: 0 } ?: 0
    val endWidth = if (endMax > 0) endMax + gap else 0f
    val lineHeight = startLabels.firstOrNull()?.size?.height?.toFloat() ?: measurer.measure("0", s.label).size.height.toFloat()
    val top = lineHeight
    val bottom = size.height - lineHeight - SplitMark.toPx() - gap
    val left = if (rtl) endWidth else startWidth
    val right = size.width - if (rtl) startWidth else endWidth
    if (right <= left || bottom <= top) return
    val p = Plot(left, right, top, bottom, data, rtl)

    drawLanes(data.yTicks, startLabels, endLabels, p, s)
    drawDateAxis(data.xTicks, p, s, measurer)

    clipRect(
        left = if (rtl) right - (right - left) * progress else left,
        right = if (rtl) right else left + (right - left) * progress
    ) {
        drawBand(data.band, p, s)
        data.goal?.let { g ->
            val y = p.y(g)
            drawLine(
                s.goal,
                Offset(left, y),
                Offset(right, y),
                strokeWidth = 2.dp.toPx(),
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 4.dp.toPx()))
            )
        }
        drawSteps(data, p, s)
        data.marks.forEach { drawMark(it, p, s) }
    }
    // Today: a solid rule, labelled at the top.
    val tx = p.x(data.todayDay)
    drawLine(s.today, Offset(tx, top), Offset(tx, bottom), strokeWidth = 1.5.dp.toPx())
    if (todayLabel.isNotEmpty()) {
        val text = measurer.measure(todayLabel, s.label.copy(color = s.today))
        val lx = (tx - text.size.width / 2f).coerceIn(0f, max(0f, size.width - text.size.width))
        drawText(text, topLeft = Offset(lx, 0f))
    }
}

/** Lanes: one solid hairline per tick, labelled on both sides (VDOT on the start side, goal time on the end side). */
private fun DrawScope.drawLanes(
    ticks: List<ProgressionTick>,
    startLabels: List<TextLayoutResult>,
    endLabels: List<TextLayoutResult?>,
    p: Plot,
    s: ProgressionStyle
) {
    val gap = AxisGap.toPx()
    ticks.forEachIndexed { i, t ->
        val y = p.y(t.value)
        drawLine(s.lane, Offset(p.left, y), Offset(p.right, y), strokeWidth = 1.dp.toPx())
        val start = startLabels[i]
        val startX = if (p.rtl) p.right + gap else p.left - gap - start.size.width
        drawText(start, topLeft = Offset(startX, y - start.size.height / 2f))
        endLabels[i]?.let { end ->
            val endX = if (p.rtl) p.left - gap - end.size.width else p.right + gap
            drawText(end, topLeft = Offset(endX, y - end.size.height / 2f))
        }
    }
}

/** The date axis: a base line with split marks and labels that do not overlap. */
private fun DrawScope.drawDateAxis(ticks: List<ProgressionDateTick>, p: Plot, s: ProgressionStyle, measurer: TextMeasurer) {
    val gap = AxisGap.toPx()
    val mark = SplitMark.toPx()
    drawLine(s.axis, Offset(p.left, p.bottom), Offset(p.right, p.bottom), strokeWidth = 1.dp.toPx())
    var lastEdge = Float.NEGATIVE_INFINITY
    val ordered = if (p.rtl) ticks.sortedByDescending { it.day } else ticks.sortedBy { it.day }
    ordered.forEach { t ->
        val x = p.x(t.day)
        drawLine(s.axis, Offset(x, p.bottom), Offset(x, p.bottom + mark), strokeWidth = 1.dp.toPx())
        val text = measurer.measure(t.label, s.label)
        val lx = (x - text.size.width / 2f).coerceIn(0f, max(0f, size.width - text.size.width))
        if (lx > lastEdge) {
            drawText(text, topLeft = Offset(lx, p.bottom + mark + gap / 2))
            lastEdge = lx + text.size.width + gap
        }
    }
}

private fun DrawScope.drawBand(band: List<ProgressionBandPoint>, p: Plot, s: ProgressionStyle) {
    if (band.size < 2) return
    val area = Path().apply {
        moveTo(p.x(band.first().day), p.y(band.first().high))
        band.drop(1).forEach { lineTo(p.x(it.day), p.y(it.high)) }
        band.asReversed().forEach { lineTo(p.x(it.day), p.y(it.low)) }
        close()
    }
    drawPath(area, s.line.copy(alpha = 0.18f))
    val median = Path().apply {
        moveTo(p.x(band.first().day), p.y(band.first().median))
        band.drop(1).forEach { lineTo(p.x(it.day), p.y(it.median)) }
    }
    drawPath(median, s.line, style = Stroke(1.5.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(2.dp.toPx(), 3.dp.toPx()))))
}

private fun DrawScope.drawSteps(data: ProgressionChartData, p: Plot, s: ProgressionStyle) {
    val steps = data.steps
    if (steps.isEmpty()) return
    val path = Path().apply {
        moveTo(p.x(steps.first().day), p.y(steps.first().value))
        steps.zipWithNext { a, b ->
            lineTo(p.x(b.day), p.y(a.value))
            lineTo(p.x(b.day), p.y(b.value))
        }
        lineTo(p.x(max(data.todayDay, steps.last().day)), p.y(steps.last().value))
    }
    drawPath(path, s.line, style = Stroke(2.5.dp.toPx()))
}

private fun DrawScope.drawMark(m: ProgressionMark, p: Plot, s: ProgressionStyle) {
    val c = Offset(p.x(m.day), p.y(m.value))
    val r = MarkRadius.toPx()
    val stroke = 2.dp.toPx()
    when (m.mark) {
        EvidenceMark.Used -> {
            drawCircle(s.surface, r + stroke / 2, c)
            drawCircle(s.line, r - stroke / 2, c)
        }

        EvidenceMark.Unused -> {
            drawCircle(s.surface, r, c)
            drawCircle(s.line, r - stroke / 2, c, style = Stroke(stroke))
        }

        EvidenceMark.Break -> {
            val side = 2 * r - stroke
            drawRect(s.surface, Offset(c.x - r, c.y - r), Size(2 * r, 2 * r))
            drawRect(s.breakMark, Offset(c.x - side / 2, c.y - side / 2), Size(side, side), style = Stroke(stroke))
        }
    }
}
