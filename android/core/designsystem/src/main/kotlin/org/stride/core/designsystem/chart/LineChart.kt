package org.stride.core.designsystem.chart

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.CacheDrawScope
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import org.stride.core.designsystem.theme.StrideTheme

/** One drawable run of finite samples of a [LineSeries] (NaN splits a series into segments). */
internal data class LineSegment(val seriesIndex: Int, val start: Int, val values: List<Double>)

internal object LineSegments {
    /**
     * Splits every series at NaN / infinite samples: each run of finite samples is drawn on its own at its
     * original x positions, so the gap stays visible and nothing is interpolated across it.
     */
    fun split(series: List<LineSeries>): List<LineSegment> = series.flatMapIndexed { index, s ->
        val out = mutableListOf<LineSegment>()
        var start = -1
        s.values.forEachIndexed { i, v ->
            if (v.isFinite()) {
                if (start < 0) start = i
            } else if (start >= 0) {
                out += LineSegment(index, start, s.values.subList(start, i))
                start = -1
            }
        }
        if (start >= 0) out += LineSegment(index, start, s.values.subList(start, s.values.size))
        out
    }
}

/** From this font scale on, names go to the key under the chart instead of inside the plot. */
private const val KEY_FONT_SCALE = 1.3f

/** Series and named lanes are drawn with at most this many samples; the picked value and the summary use them all. */
internal const val DEFAULT_MAX_POINTS = 240

/**
 * The line chart ("lit lanes"). Lines run smoothly through every sample without overshooting, with a soft glow and a dot
 * at the latest value; NaN is a gap. [bands] (and the older single [band]) are shaded lanes with their name inside, and
 * [thresholds] dashed lines named in the key. With two or three series each line is named at its end ([directLabels]);
 * otherwise, and at large font sizes, names go to the key. [invertY] draws larger values lower (pace: faster is higher).
 *
 * Pressing or dragging sideways picks a sample, with a haptic tick, and shows a bubble ([showBubble]) with the values
 * under [selectionLabel] (the date, the distance). Pass [selectedIndex] with [onSelectedIndexChange] to own the
 * selection, e.g. to move a map marker or update a header; it is an index into the series' values, or null. Without the
 * callback the chart keeps its own. Long series are thinned to [maxPoints] real samples for drawing only.
 *
 * [contentDescription] is the TalkBack summary; the latest, low and high values, bands and thresholds are appended.
 * TalkBack also steps through the values one by one ([chartValues]), each read after its [selectionLabel].
 */
@Composable
fun LineChart(
    series: List<LineSeries>,
    contentDescription: String,
    modifier: Modifier = Modifier,
    xLabels: List<AxisLabel> = emptyList(),
    band: HorizontalBand? = null,
    thresholds: List<ThresholdLine> = emptyList(),
    markers: List<ChartMarker> = emptyList(),
    zeroLine: Boolean = false,
    invertY: Boolean = false,
    showLegend: Boolean = true,
    height: Dp = 200.dp,
    bands: List<HorizontalBand> = emptyList(),
    directLabels: Boolean = true,
    selectedIndex: Int? = null,
    onSelectedIndexChange: ((Int?) -> Unit)? = null,
    selectionLabel: ((Int) -> String)? = null,
    showBubble: Boolean = true,
    maxPoints: Int = DEFAULT_MAX_POINTS,
    yLabel: (Double) -> String = ChartMath::defaultLabel,
    /** What TalkBack reads for each value it steps to: exact and with its unit, where the axis is rounded. */
    stepValue: (Double) -> String = yLabel
) {
    val allBands = remember(band, bands) { listOfNotNull(band) + bands }
    val phrases = rememberChartSummaryPhrases()
    val description = remember(contentDescription, series, allBands, thresholds, phrases, yLabel) {
        ChartSummary.lines(contentDescription, series, phrases, yLabel, thresholds = thresholds, bands = allBands)
    }
    val scale = remember(series, allBands, thresholds, zeroLine) {
        val extra = allBands.flatMap { listOf(it.from, it.to) } + thresholds.map { it.value } + if (zeroLine) listOf(0.0) else emptyList()
        ChartMath.scale(series.flatMap { it.values }, extra, targetTicks = 3)
    }
    val roomy = LocalDensity.current.fontScale < KEY_FONT_SCALE
    val strong = series.filter { !it.faint }
    val named = directLabels && showLegend && roomy && strong.size in 2..3
    val legend = buildList {
        if (showLegend) {
            val inKey = if (named) series.filter { it.faint } else series
            if (series.size > 1 || series.any { it.legendValue != null }) {
                inKey.forEach { add(LegendItem(it.name, it.color, it.legendValue)) }
            }
        }
        if (!roomy) {
            allBands.forEach { b ->
                b.label?.let { add(LegendItem(phrases.band.format(it, yLabel(b.from), yLabel(b.to)), b.color, kind = LegendKind.Band)) }
            }
        }
        thresholds.forEach { t -> t.label?.let { add(LegendItem(it, t.color, yLabel(t.value), LegendKind.Line)) } }
    }
    val count = series.maxOfOrNull { it.values.size } ?: 0
    var own by remember { mutableStateOf(selectedIndex) }
    val picked = (if (onSelectedIndexChange != null) selectedIndex else own)?.takeIf { it in 0 until count }
    val pick: (Int?) -> Unit = { if (onSelectedIndexChange != null) onSelectedIndexChange(it) else own = it }
    Column(
        modifier = modifier.fillMaxWidth().clearAndSetSemantics {
            this.contentDescription = description
            chartValues(count, picked, pick) { ChartSummary.point(selectionLabel?.invoke(it), it, series, phrases, stepValue) }
        },
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Plot(
            data = PlotData(series, allBands, thresholds, markers, xLabels, scale, count, zeroLine, invertY, maxPoints),
            names = PlotNames(named, inBands = roomy, bubble = showBubble, selection = selectionLabel, value = yLabel),
            picked = picked,
            onPick = pick,
            modifier = Modifier.fillMaxWidth().height(height)
        )
        if (legend.isNotEmpty()) ChartLegend(items = legend)
    }
}

private data class PlotData(
    val series: List<LineSeries>,
    val bands: List<HorizontalBand>,
    val thresholds: List<ThresholdLine>,
    val markers: List<ChartMarker>,
    val xLabels: List<AxisLabel>,
    val scale: AxisScale,
    val count: Int,
    val zeroLine: Boolean,
    val invertY: Boolean,
    val maxPoints: Int
)

/** What is written inside the plot, and how. */
private class PlotNames(
    val lines: Boolean,
    val inBands: Boolean,
    val bubble: Boolean,
    val selection: ((Int) -> String)?,
    val value: (Double) -> String
)

private class PlotStyle(
    val label: TextStyle,
    val name: TextStyle,
    val lane: Color,
    val axis: Color,
    val bubble: Color,
    val ring: Color
)

@Composable
private fun Plot(data: PlotData, names: PlotNames, picked: Int?, onPick: (Int?) -> Unit, modifier: Modifier = Modifier) {
    val measurer = rememberTextMeasurer(cacheSize = 24)
    val colors = StrideTheme.colors
    val scheme = MaterialTheme.colorScheme
    val type = MaterialTheme.typography
    val style = PlotStyle(
        label = type.labelSmall.copy(color = colors.axis, textDirection = TextDirection.ContentOrLtr),
        name = type.labelMedium.copy(color = scheme.onSurface, textDirection = TextDirection.ContentOrLtr),
        lane = colors.grid,
        axis = colors.axis,
        bubble = scheme.surfaceContainerHighest,
        ring = scheme.surfaceContainerLow
    )
    val density = LocalDensity.current
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val ticks = data.scale.ticks.map { measurer.measure(names.value(it), style.label) }
    val ends = if (names.lines) endNames(data.series, measurer, style.name) else emptyList()
    val insets = with(density) {
        val half = (ticks.firstOrNull()?.size?.height ?: 0) / 2f
        PlotInsets(
            start = (ticks.maxOfOrNull { it.size.width } ?: 0) + 8.dp.toPx(),
            end = if (ends.isEmpty()) DotRadius.toPx() + 2.dp.toPx() else ends.maxOf { it.second.size.width } + 12.dp.toPx(),
            top = max(half, DotRadius.toPx() + 2.dp.toPx()),
            bottom = if (data.xLabels.isEmpty()) max(half, 6.dp.toPx()) else half * 2 + 6.dp.toPx()
        )
    }
    val progress = rememberEntryProgressState(data.series)
    Spacer(
        modifier = modifier
            .scrub(data.count, picked, onPick) { x, width -> PlotArea(width, 1f, insets, rtl).pointAt(x, data.count) }
            .drawWithCache {
                val area = PlotArea(size.width, size.height, insets, rtl)
                val curves = curves(data, area)
                val dates = data.xLabels.filter { it.index in 0 until data.count }
                    .map { area.pointX(it.index, data.count) to measurer.measure(it.text, style.label) }
                val bandStyle = style.label.copy(color = style.name.color)
                val bandNames = data.bands.map { b -> b.label?.takeIf { names.inBands }?.let { measurer.measure(it, bandStyle) } }
                val bubble = picked?.takeIf { names.bubble }?.let { measurer.measure(bubbleText(data, names, it), style.name) }
                onDrawBehind {
                    drawBands(data, area, bandNames, rtl)
                    drawValueLanes(area, data.scale, ticks, LaneStyle(style.lane, rtl), data.invertY)
                    drawAxisLabels(dates, area.bottom + 6.dp.toPx())
                    if (data.zeroLine && 0.0 in data.scale.min..data.scale.max) {
                        val y = area.y(0.0, data.scale, data.invertY)
                        drawLine(style.axis, Offset(area.left, y), Offset(area.right, y), strokeWidth = 1.5.dp.toPx())
                    }
                    data.thresholds.forEach { t ->
                        val y = area.y(t.value, data.scale, data.invertY)
                        drawLine(t.color, Offset(area.left, y), Offset(area.right, y), 1.5.dp.toPx(), pathEffect = dashed())
                    }
                    // Lines light up along the plot on entry; the overshoot keeps glow and dots whole at the ends.
                    val bleed = 12.dp.toPx()
                    val shown = (area.plotWidth + 2 * bleed) * progress.value
                    val from = if (rtl) area.right + bleed - shown else area.left - bleed
                    clipRect(left = from, top = -bleed, right = from + shown, bottom = size.height + bleed) {
                        curves.forEach { drawCurve(it, area, overBand = data.bands.isNotEmpty()) }
                        drawPoints(data, area, style)
                    }
                    if (ends.isNotEmpty()) drawEndNames(ends, data, area, rtl)
                    if (picked != null) drawPicked(data, area, picked, style)
                    if (picked != null && bubble != null) drawBubble(bubble, area.pointX(picked, data.count), style.bubble)
                }
            }
    )
}

private val DotRadius = 4.dp

private class Curve(val series: LineSeries, val line: Path, val fill: Path?, val lone: Offset?)

private fun CacheDrawScope.curves(data: PlotData, area: PlotArea): List<Curve> {
    val filled = data.series.count { !it.faint } == 1
    return LineSegments.split(data.series).map { segment ->
        val series = data.series[segment.seriesIndex]
        // Each run gets its share of the points, so gaps do not multiply them.
        val share = max(3, data.maxPoints * segment.values.size / max(1, data.count))
        val keep = ChartMath.thin(segment.values, share)
        val xs = FloatArray(keep.size) { area.pointX(segment.start + keep[it], data.count) }
        val ys = FloatArray(keep.size) { area.y(segment.values[keep[it]], data.scale, data.invertY) }
        val line = MonotoneCurve.path(xs, ys)
        val fill = if (filled && !series.faint && xs.size > 1) {
            Path().apply {
                addPath(line)
                lineTo(xs.last(), area.bottom)
                lineTo(xs.first(), area.bottom)
                close()
            }
        } else {
            null
        }
        Curve(series, line, fill, lone = if (xs.size == 1) Offset(xs[0], ys[0]) else null)
    }
}

private fun DrawScope.drawCurve(curve: Curve, area: PlotArea, overBand: Boolean) {
    val color = curve.series.color
    if (curve.series.faint) {
        drawPath(curve.line, color.copy(alpha = 0.4f), style = Stroke(1.dp.toPx(), join = StrokeJoin.Round))
        return
    }
    curve.lone?.let {
        drawCircle(color, 2.5.dp.toPx(), it)
        return
    }
    if (curve.fill != null) {
        val top = if (overBand) 0.10f else 0.22f
        drawPath(curve.fill, Brush.verticalGradient(listOf(color.copy(alpha = top), color.copy(alpha = 0f)), area.top, area.bottom))
    }
    // The glow: two wide, faint strokes. Cheap on every API level, and still.
    drawPath(curve.line, color.copy(alpha = 0.08f), style = Stroke(10.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
    drawPath(curve.line, color.copy(alpha = 0.14f), style = Stroke(6.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
    drawPath(curve.line, color, style = Stroke(2.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
}

/** The shaded lanes, each with its name at the start when it is tall enough to hold it. */
private fun DrawScope.drawBands(data: PlotData, area: PlotArea, names: List<TextLayoutResult?>, rtl: Boolean) {
    data.bands.forEachIndexed { i, band ->
        val a = area.y(band.from, data.scale, data.invertY)
        val b = area.y(band.to, data.scale, data.invertY)
        val top = min(a, b)
        val tall = abs(a - b)
        drawRoundRect(band.color.copy(alpha = 0.16f), Offset(area.left, top), Size(area.plotWidth, tall), CornerRadius(4.dp.toPx()))
        val name = names.getOrNull(i) ?: return@forEachIndexed
        if (tall >= name.size.height) {
            val inset = 6.dp.toPx()
            val gap = min(inset / 2, (tall - name.size.height) / 2)
            val lefts = listOf(area.left + inset, area.right - inset - name.size.width).let { if (rtl) it.reversed() else it }
            val spots = lefts.flatMap { x -> listOf(Offset(x, top + gap), Offset(x, top + tall - gap - name.size.height)) }
            // The start of the lane, unless a line runs through the name there and another corner is free.
            val size = Size(name.size.width.toFloat(), name.size.height.toFloat())
            drawText(name, topLeft = spots.firstOrNull { isClear(data, area, Rect(it, size).inflate(inset / 2)) } ?: spots.first())
        }
    }
}

/** Whether no line has a sample inside [box]. */
private fun isClear(data: PlotData, area: PlotArea, box: Rect): Boolean {
    val ends = listOf(area.pointAt(box.left, data.count), area.pointAt(box.right, data.count))
    return data.series.none { s ->
        (ends.min()..ends.max()).any { i ->
            val v = s.values.getOrNull(i)
            v != null && v.isFinite() && area.y(v, data.scale, data.invertY) in box.top..box.bottom
        }
    }
}

/** The latest value of each strong series, and the caller's highlighted samples on the first. */
private fun DrawScope.drawPoints(data: PlotData, area: PlotArea, style: PlotStyle) {
    data.series.filter { !it.faint }.forEach { s ->
        val last = s.values.indexOfLast { it.isFinite() }
        if (last >= 0) dot(area.at(data, last, s.values[last]), s.color, style.ring)
    }
    val first = data.series.firstOrNull() ?: return
    data.markers.forEach { m ->
        first.values.getOrNull(m.index)?.takeIf { it.isFinite() }?.let { dot(area.at(data, m.index, it), m.color, style.ring) }
    }
}

private fun DrawScope.drawPicked(data: PlotData, area: PlotArea, index: Int, style: PlotStyle) {
    val x = area.pointX(index, data.count)
    drawLine(style.axis, Offset(x, area.top), Offset(x, area.bottom), strokeWidth = 1.5.dp.toPx())
    data.series.filter { !it.faint }.forEach { s ->
        s.values.getOrNull(index)?.takeIf { it.isFinite() }?.let { dot(area.at(data, index, it), s.color, style.ring, DotRadius + 1.dp) }
    }
}

private fun PlotArea.at(data: PlotData, index: Int, value: Double) = Offset(pointX(index, data.count), y(value, data.scale, data.invertY))

private fun DrawScope.dot(at: Offset, color: Color, ring: Color, radius: Dp = DotRadius) {
    drawCircle(ring, radius.toPx() + 2.dp.toPx(), at)
    drawCircle(color, radius.toPx(), at)
}

/** Each strong series' name (and value) with its latest sample. */
private fun endNames(series: List<LineSeries>, measurer: TextMeasurer, style: TextStyle): List<Pair<LineSeries, TextLayoutResult>> =
    series.filter { s -> !s.faint && s.values.any { it.isFinite() } }
        .map { it to measurer.measure(listOfNotNull(it.name, it.legendValue).joinToString(" "), style, maxLines = 1) }

private fun DrawScope.drawEndNames(names: List<Pair<LineSeries, TextLayoutResult>>, data: PlotData, area: PlotArea, rtl: Boolean) {
    val at = names.map { (s, _) -> area.y(s.values.last { it.isFinite() }, data.scale, data.invertY) }
    val centres = spreadLabels(at, names.maxOf { it.second.size.height }.toFloat(), 0f, size.height)
    val gap = 12.dp.toPx()
    names.forEachIndexed { i, (_, text) ->
        val x = if (rtl) area.left - gap - text.size.width else area.right + gap
        drawText(text, topLeft = Offset(x, centres[i] - text.size.height / 2f))
    }
}

/** "1 Nov" on its own line, then one line per strong series with a value there. */
private fun bubbleText(data: PlotData, names: PlotNames, index: Int): String {
    val strong = data.series.filter { !it.faint }
    val values = strong.mapNotNull { s ->
        val v = s.values.getOrNull(index)?.takeIf { it.isFinite() } ?: return@mapNotNull null
        if (strong.size > 1) "${s.name} ${names.value(v)}" else names.value(v)
    }
    return (listOfNotNull(names.selection?.invoke(index)) + values.ifEmpty { listOf(NO_VALUE) }).joinToString("\n")
}

private const val NO_VALUE = "–"

/**
 * A tiny trend line without axes, with a dot on the latest value ([showEndDot]). [band] shades the usual range behind
 * it. With fewer than two samples it is a short dashed stub, never a flat line that looks like data: say "Not enough
 * data yet" beside it. A steady series runs through the middle.
 */
@Composable
fun Sparkline(
    values: List<Double>,
    color: Color,
    contentDescription: String,
    modifier: Modifier = Modifier,
    band: HorizontalBand? = null,
    showEndDot: Boolean = true,
    maxPoints: Int = SPARKLINE_POINTS,
    height: Dp = 32.dp
) {
    val phrases = rememberChartSummaryPhrases()
    val description = remember(contentDescription, values, phrases) {
        ChartSummary.lines(contentDescription, listOf(LineSeries("", values, color)), phrases, ChartMath::defaultLabel)
    }
    val stub = MaterialTheme.colorScheme.outline
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val progress = rememberEntryProgressState(values)
    Spacer(
        modifier = modifier
            .fillMaxWidth()
            .height(height)
            .clearAndSetSemantics { this.contentDescription = description }
            .drawWithCache {
                val edge = 4.dp.toPx()
                val area = PlotArea(size.width, size.height, PlotInsets(1.dp.toPx(), edge, edge, edge), rtl)
                val finite = values.filter { it.isFinite() }
                val known = finite + listOfNotNull(band?.from, band?.to)
                val lo = known.minOrNull() ?: 0.0
                val hi = known.maxOrNull() ?: 1.0
                val scale = if (hi > lo) AxisScale(lo, hi, emptyList()) else AxisScale(lo - 1, lo + 1, emptyList())
                val data = PlotData(
                    listOf(LineSeries("", values, color)), emptyList(), emptyList(), emptyList(), emptyList(),
                    scale, values.size, zeroLine = false, invertY = false, maxPoints = maxPoints
                )
                val curves = if (finite.size < 2) emptyList() else curves(data, area)
                onDrawBehind {
                    if (finite.size < 2) {
                        val y = size.height / 2
                        val ends = listOf(area.along(0f), area.along(STUB_SHARE))
                        drawLine(stub, Offset(ends[0], y), Offset(ends[1], y), 1.5.dp.toPx(), pathEffect = dashed(on = 3f, off = 3f))
                        return@onDrawBehind
                    }
                    if (band != null) {
                        val top = area.y(max(band.from, band.to), scale)
                        val tall = area.y(min(band.from, band.to), scale) - top
                        drawRoundRect(band.color.copy(alpha = 0.16f), Offset(0f, top), Size(size.width, tall), CornerRadius(4.dp.toPx()))
                    }
                    val shown = size.width * progress.value
                    val from = if (rtl) size.width - shown else 0f
                    clipRect(left = from, right = from + shown) {
                        curves.forEach { c ->
                            c.lone?.let { drawCircle(color, 1.5.dp.toPx(), it) }
                                ?: drawPath(c.line, color, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
                        }
                        val last = values.indexOfLast { it.isFinite() }
                        if (showEndDot) drawCircle(color, 3.5.dp.toPx(), area.at(data, last, values[last]))
                    }
                }
            }
    )
}

private const val SPARKLINE_POINTS = 60
private const val STUB_SHARE = 0.25f
