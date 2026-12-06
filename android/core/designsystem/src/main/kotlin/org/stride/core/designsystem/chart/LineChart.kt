package org.stride.core.designsystem.chart

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.patrykandpatrick.vico.compose.cartesian.CartesianChartHost
import com.patrykandpatrick.vico.compose.cartesian.axis.HorizontalAxis
import com.patrykandpatrick.vico.compose.cartesian.axis.VerticalAxis
import com.patrykandpatrick.vico.compose.cartesian.data.CartesianChartModel
import com.patrykandpatrick.vico.compose.cartesian.data.CartesianLayerRangeProvider
import com.patrykandpatrick.vico.compose.cartesian.data.CartesianValueFormatter
import com.patrykandpatrick.vico.compose.cartesian.data.LineCartesianLayerModel
import com.patrykandpatrick.vico.compose.cartesian.decoration.Decoration
import com.patrykandpatrick.vico.compose.cartesian.layer.LineCartesianLayer
import com.patrykandpatrick.vico.compose.cartesian.layer.rememberLineCartesianLayer
import com.patrykandpatrick.vico.compose.cartesian.rememberCartesianChart
import com.patrykandpatrick.vico.compose.cartesian.rememberVicoScrollState
import com.patrykandpatrick.vico.compose.common.Fill
import com.patrykandpatrick.vico.compose.common.component.LineComponent
import com.patrykandpatrick.vico.compose.common.component.ShapeComponent
import com.patrykandpatrick.vico.compose.common.data.ExtraStore

/** One drawable run of finite samples of a [LineSeries] (NaN splits a series into segments). */
internal data class LineSegment(val seriesIndex: Int, val start: Int, val values: List<Double>)

internal object LineSegments {
    /**
     * Splits every series at NaN / infinite samples. Vico cannot draw a gap inside one
     * series, so each run of finite samples becomes its own Vico series that keeps its
     * original x positions; the gap stays visible and nothing is interpolated across it.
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

/**
 * Multi-series line chart (Vico) with an optional shaded [band], dashed [thresholds],
 * a zero line, y-axis value labels, x-axis (date) labels, point [markers] and a
 * legend. Lines are smooth with a gradient area fill; touching or dragging shows a
 * marker with the values. Band and threshold labels are listed in a key under the
 * chart (never inside the plot, so they cannot collide at large font sizes).
 * [contentDescription] is the screen-reader summary; a data summary is appended.
 * [invertY] draws larger values lower (pace: faster is higher).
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
    yLabel: (Double) -> String = ChartMath::defaultLabel
) {
    val phrases = rememberChartSummaryPhrases()
    val description = remember(contentDescription, series, band, thresholds, phrases, yLabel) {
        ChartSummary.lines(contentDescription, series, phrases, yLabel, band, thresholds)
    }
    val scale = remember(series, band, thresholds, zeroLine) {
        val extra = buildList {
            band?.let {
                add(it.from)
                add(it.to)
            }
            thresholds.forEach { add(it.value) }
            if (zeroLine) add(0.0)
        }
        ChartMath.scale(series.flatMap { it.values }, extra)
    }
    val segments = remember(series) { LineSegments.split(series) }
    val legend = buildList {
        if (showLegend && (series.size > 1 || series.any { it.legendValue != null })) {
            series.forEach { add(LegendItem(it.name, it.color, it.legendValue)) }
        }
        band?.label?.let { add(LegendItem(it, band.color, "${yLabel(band.from)}–${yLabel(band.to)}", LegendKind.Band)) }
        thresholds.forEach { t -> t.label?.let { add(LegendItem(it, t.color, yLabel(t.value), LegendKind.Line)) } }
    }
    Column(
        modifier = modifier.fillMaxWidth().clearAndSetSemantics { this.contentDescription = description },
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        if (segments.isEmpty()) {
            Box(modifier = Modifier.fillMaxWidth().height(height))
        } else {
            VicoLines(
                series = series,
                segments = segments,
                scale = scale,
                xLabels = xLabels,
                band = band,
                thresholds = thresholds,
                markers = markers,
                zeroLine = zeroLine,
                invertY = invertY,
                yLabel = yLabel,
                modifier = Modifier.fillMaxWidth().height(height)
            )
        }
        if (legend.isNotEmpty()) ChartLegend(items = legend)
    }
}

@Composable
private fun VicoLines(
    series: List<LineSeries>,
    segments: List<LineSegment>,
    scale: AxisScale,
    xLabels: List<AxisLabel>,
    band: HorizontalBand?,
    thresholds: List<ThresholdLine>,
    markers: List<ChartMarker>,
    zeroLine: Boolean,
    invertY: Boolean,
    yLabel: (Double) -> String,
    modifier: Modifier = Modifier
) {
    // invertY: values are negated so larger (slower) values sit lower; labels undo the sign.
    val sign = if (invertY) -1.0 else 1.0
    val currentYLabel by rememberUpdatedState(yLabel)
    val display: (Double) -> String = remember(sign) { { v -> currentYLabel(sign * v) } }
    val style = rememberChartStyle()
    val count = series.maxOf { it.values.size }
    val minY = if (invertY) -scale.max else scale.min
    val maxY = if (invertY) -scale.min else scale.max
    val step = scale.ticks.zipWithNext { a, b -> b - a }.firstOrNull() ?: scale.span
    val markerIndices = remember(markers) { markers.associate { it.index.toDouble() to it.color } }
    val lines = remember(segments, series, minY) {
        segments.map { seg ->
            val color = series[seg.seriesIndex].color
            val fillAlpha = if (series.size > 1) 0.12f else 0.26f
            LineCartesianLayer.Line(
                fill = LineCartesianLayer.LineFill.single(Fill(color)),
                stroke = LineCartesianLayer.LineStroke.Continuous(thickness = 2.dp),
                areaFill = LineCartesianLayer.AreaFill.single(
                    Fill(Brush.verticalGradient(listOf(color.copy(alpha = fillAlpha), color.copy(alpha = 0f)))),
                    splitY = { minY }
                ),
                pointProvider = SegmentPointProvider(
                    lone = seg.values.size == 1,
                    color = color,
                    markers = if (seg.seriesIndex == 0) markerIndices else emptyMap()
                ),
                interpolator = LineCartesianLayer.Interpolator.cubic()
            )
        }
    }
    val layer = rememberLineCartesianLayer(
        lineProvider = remember(lines) { LineCartesianLayer.LineProvider.series(lines) },
        rangeProvider = remember(minY, maxY, count) {
            CartesianLayerRangeProvider.fixed(minX = 0.0, maxX = (count - 1).coerceAtLeast(1).toDouble(), minY = minY, maxY = maxY)
        }
    )
    val decorations = remember(band, thresholds, zeroLine, scale, sign, style) {
        buildList<Decoration> {
            band?.let { add(BandDecoration(sign * it.from, sign * it.to, it.color)) }
            if (zeroLine && scale.min < 0 && scale.max > 0) add(ReferenceLineDecoration(0.0, LineComponent(Fill(style.axisColor), 1.5.dp)))
            thresholds.forEach { t ->
                add(ReferenceLineDecoration(sign * t.value, dashedLine(t.color, 1.5.dp)))
            }
        }
    }
    val segmentNames: (Int) -> String? = remember(segments, series) {
        { i -> if (series.size > 1) segments.getOrNull(i)?.let { series[it.seriesIndex].name } else null }
    }
    val marker = rememberValueMarker(display, segmentNames)
    val labelsByIndex = remember(xLabels) { xLabels.associate { it.index.toDouble() to it.text } }
    val chart = rememberCartesianChart(
        layer,
        startAxis = VerticalAxis.rememberStart(
            line = null,
            label = style.label,
            valueFormatter = remember(display) { CartesianValueFormatter { _, v, _ -> display(v) } },
            tick = null,
            guideline = style.guideline,
            itemPlacer = remember(step) { VerticalAxis.ItemPlacer.step({ step }) }
        ),
        bottomAxis = if (xLabels.isEmpty()) {
            null
        } else {
            HorizontalAxis.rememberBottom(
                line = style.axisLine,
                label = style.label,
                valueFormatter = remember(labelsByIndex) { CartesianValueFormatter { _, x, _ -> labelsByIndex[x] ?: "" } },
                tick = null,
                guideline = null,
                itemPlacer = remember(labelsByIndex) { IndexAxisItemPlacer(labelsByIndex.keys.sorted()) }
            )
        },
        marker = marker,
        decorations = decorations,
        getXStep = { 1.0 }
    )
    val progress = rememberEntryProgress(series)
    val model = remember(segments, progress, sign, minY) {
        // Entry animation: every line rises from the bottom of the plot to its value.
        CartesianChartModel(
            LineCartesianLayerModel.build {
                segments.forEach { seg ->
                    series(
                        x = seg.values.indices.map { seg.start + it },
                        y = seg.values.map { v -> minY + (sign * v - minY) * progress }
                    )
                }
            }
        )
    }
    CartesianChartHost(
        chart = chart,
        model = model,
        modifier = modifier,
        scrollState = rememberVicoScrollState(scrollEnabled = false)
    )
}

/** Dots for a lone sample between gaps and for highlighted [markers] on the first series. */
private data class SegmentPointProvider(private val lone: Boolean, private val color: Color, private val markers: Map<Double, Color>) :
    LineCartesianLayer.PointProvider {
    private val lonePoint = LineCartesianLayer.Point(ShapeComponent(Fill(color), CircleShape), 5.dp)
    private val markerPoints = markers.mapValues { (_, c) -> LineCartesianLayer.Point(ShapeComponent(Fill(c), CircleShape), 8.dp) }

    override fun getPoint(entry: LineCartesianLayerModel.Entry, extraStore: ExtraStore): LineCartesianLayer.Point? =
        markerPoints[entry.x] ?: lonePoint.takeIf { lone }

    override fun getLargestPoint(extraStore: ExtraStore): LineCartesianLayer.Point? =
        markerPoints.values.firstOrNull() ?: lonePoint.takeIf { lone }
}

/** Tiny smooth trend line without axes, e.g. resting HR over the last weeks. */
@Composable
fun Sparkline(values: List<Double>, color: Color, contentDescription: String, modifier: Modifier = Modifier) {
    val phrases = rememberChartSummaryPhrases()
    val description = remember(contentDescription, values, phrases) {
        ChartSummary.lines(contentDescription, listOf(LineSeries("", values, color)), phrases, ChartMath::defaultLabel)
    }
    val segments = remember(values) { LineSegments.split(listOf(LineSeries("", values, color))) }
    Box(modifier = modifier.fillMaxWidth().height(32.dp).clearAndSetSemantics { this.contentDescription = description }) {
        if (segments.isNotEmpty()) SparklineChart(values, segments, color, Modifier.fillMaxWidth().height(32.dp))
    }
}

@Composable
private fun SparklineChart(values: List<Double>, segments: List<LineSegment>, color: Color, modifier: Modifier = Modifier) {
    val finite = remember(values) { values.filter { it.isFinite() } }
    val lo = finite.min()
    val hi = finite.max().let { if (it == lo) lo + 1.0 else it }
    val line = remember(color, lo) {
        LineCartesianLayer.Line(
            fill = LineCartesianLayer.LineFill.single(Fill(color)),
            stroke = LineCartesianLayer.LineStroke.Continuous(thickness = 2.dp),
            areaFill = LineCartesianLayer.AreaFill.single(
                Fill(Brush.verticalGradient(listOf(color.copy(alpha = 0.24f), color.copy(alpha = 0f)))),
                splitY = { lo }
            ),
            interpolator = LineCartesianLayer.Interpolator.cubic()
        )
    }
    val layer = rememberLineCartesianLayer(
        lineProvider = remember(line) { LineCartesianLayer.LineProvider.series(line) },
        rangeProvider = remember(lo, hi, values.size) {
            CartesianLayerRangeProvider.fixed(minX = 0.0, maxX = (values.size - 1).coerceAtLeast(1).toDouble(), minY = lo, maxY = hi)
        }
    )
    val chart = rememberCartesianChart(layer, getXStep = { 1.0 })
    val progress = rememberEntryProgress(values)
    val model = remember(segments, progress, lo) {
        CartesianChartModel(
            LineCartesianLayerModel.build {
                segments.forEach { seg ->
                    series(x = seg.values.indices.map { seg.start + it }, y = seg.values.map { lo + (it - lo) * progress })
                }
            }
        )
    }
    CartesianChartHost(chart = chart, model = model, modifier = modifier, scrollState = rememberVicoScrollState(scrollEnabled = false))
}
