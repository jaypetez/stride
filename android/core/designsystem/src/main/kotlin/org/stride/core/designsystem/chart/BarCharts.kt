package org.stride.core.designsystem.chart

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.patrykandpatrick.vico.compose.cartesian.CartesianChartHost
import com.patrykandpatrick.vico.compose.cartesian.axis.HorizontalAxis
import com.patrykandpatrick.vico.compose.cartesian.axis.VerticalAxis
import com.patrykandpatrick.vico.compose.cartesian.data.CartesianChartModel
import com.patrykandpatrick.vico.compose.cartesian.data.CartesianLayerRangeProvider
import com.patrykandpatrick.vico.compose.cartesian.data.CartesianValueFormatter
import com.patrykandpatrick.vico.compose.cartesian.data.ColumnCartesianLayerModel
import com.patrykandpatrick.vico.compose.cartesian.layer.ColumnCartesianLayer
import com.patrykandpatrick.vico.compose.cartesian.layer.rememberColumnCartesianLayer
import com.patrykandpatrick.vico.compose.cartesian.rememberCartesianChart
import com.patrykandpatrick.vico.compose.cartesian.rememberVicoScrollState
import com.patrykandpatrick.vico.compose.common.Fill
import com.patrykandpatrick.vico.compose.common.component.LineComponent

/**
 * Stacked vertical bars (bottom segment first, Vico), e.g. weekly easy / moderate /
 * hard time. [maxValue] fixes the y range (100 for percentages); [target] draws
 * a dashed reference line such as the 80 % easy target, labelled in the key under
 * the chart. Touching a bar shows its segment values.
 */
@Composable
fun StackedBarChart(
    bars: List<StackedBar>,
    segmentColors: List<Color>,
    segmentNames: List<String>,
    contentDescription: String,
    modifier: Modifier = Modifier,
    maxValue: Double? = null,
    target: ThresholdLine? = null,
    labelEvery: Int = 1,
    height: Dp = 180.dp,
    yLabel: (Double) -> String = ChartMath::defaultLabel
) {
    val phrases = rememberChartSummaryPhrases()
    val description = remember(contentDescription, bars, segmentNames, target, phrases, yLabel) {
        ChartSummary.bars(contentDescription, bars, segmentNames, phrases, yLabel, target)
    }
    val legend = segmentNames.mapIndexed { i, name -> LegendItem(name, segmentColors[i % segmentColors.size]) } +
        listOfNotNull(target?.label?.let { LegendItem(it, target.color, yLabel(target.value), LegendKind.Line) })
    Column(
        modifier = modifier.fillMaxWidth().clearAndSetSemantics { this.contentDescription = description },
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        if (bars.isEmpty() || bars.all { it.values.isEmpty() }) {
            Box(modifier = Modifier.fillMaxWidth().height(height))
        } else {
            VicoBars(bars, segmentColors, segmentNames, maxValue, target, labelEvery, yLabel, Modifier.fillMaxWidth().height(height))
        }
        ChartLegend(items = legend)
    }
}

@Composable
private fun VicoBars(
    bars: List<StackedBar>,
    segmentColors: List<Color>,
    segmentNames: List<String>,
    maxValue: Double?,
    target: ThresholdLine?,
    labelEvery: Int,
    yLabel: (Double) -> String,
    modifier: Modifier = Modifier
) {
    val currentYLabel by rememberUpdatedState(yLabel)
    val display: (Double) -> String = remember { { v -> currentYLabel(v) } }
    val style = rememberChartStyle()
    val scale = remember(bars, maxValue) {
        if (maxValue != null) {
            AxisScale(0.0, maxValue, ChartMath.scale(listOf(0.0, maxValue)).ticks.filter { it <= maxValue })
        } else {
            ChartMath.scale(listOf(0.0, bars.maxOfOrNull { b -> b.values.sum() } ?: 1.0))
        }
    }
    val step = scale.ticks.zipWithNext { a, b -> b - a }.firstOrNull() ?: scale.span
    val segmentCount = bars.maxOf { it.values.size }
    val columns = remember(segmentColors, segmentCount) {
        (0 until segmentCount).map { s -> LineComponent(Fill(segmentColors[s % segmentColors.size]), thickness = 18.dp) }
    }
    val layer = rememberColumnCartesianLayer(
        columnProvider = remember(columns) { ColumnCartesianLayer.ColumnProvider.series(columns) },
        columnCollectionSpacing = 11.dp,
        mergeMode = { ColumnCartesianLayer.MergeMode.Stacked },
        rangeProvider = remember(scale) { CartesianLayerRangeProvider.fixed(minY = scale.min, maxY = scale.max) }
    )
    val decorations = remember(target) {
        listOfNotNull(
            target?.let { ReferenceLineDecoration(it.value, dashedLine(it.color, 2.dp)) }
        )
    }
    val names: (Int) -> String? = remember(segmentNames) { { i -> segmentNames.getOrNull(i) } }
    val marker = rememberValueMarker(display, names)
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
        bottomAxis = HorizontalAxis.rememberBottom(
            line = style.axisLine,
            label = style.label,
            valueFormatter = remember(bars) { CartesianValueFormatter { _, x, _ -> bars.getOrNull(x.toInt())?.label ?: "" } },
            tick = null,
            guideline = null,
            // Aligned placement also widens the spacing on its own when labels grow (large fonts).
            itemPlacer = remember(labelEvery) { HorizontalAxis.ItemPlacer.aligned(spacing = { labelEvery.coerceAtLeast(1) }) }
        ),
        marker = marker,
        decorations = decorations,
        getXStep = { 1.0 }
    )
    val progress = rememberEntryProgress(bars)
    val model = remember(bars, progress, segmentCount) {
        // Entry animation: bars grow from the baseline.
        CartesianChartModel(
            ColumnCartesianLayerModel.build {
                for (s in 0 until segmentCount) {
                    series(x = bars.indices.toList(), y = bars.map { (it.values.getOrNull(s) ?: 0.0).coerceAtLeast(0.0) * progress })
                }
            }
        )
    }
    CartesianChartHost(chart = chart, model = model, modifier = modifier, scrollState = rememberVicoScrollState(scrollEnabled = false))
}

/**
 * Horizontal bars, one per zone (label · bar · value), e.g. time in HR zones. Kept as a
 * Compose layout rather than Vico (Vico 3 has no horizontal bar layer and each row needs
 * its own value text), but styled to match: a gradient fill on a grid-coloured track,
 * growing in on entry unless motion is reduced. [valueWidth] and [valueMaxLines] size the value column (wider and
 * two lines for caps rows).
 */
@Composable
fun ZoneBars(
    rows: List<ZoneBarRow>,
    contentDescription: String,
    modifier: Modifier = Modifier,
    valueWidth: Dp = 72.dp,
    valueMaxLines: Int = 1
) {
    val phrases = rememberChartSummaryPhrases()
    val description = remember(contentDescription, rows, phrases) { ChartSummary.zones(contentDescription, rows, phrases) }
    val progress = rememberEntryProgress(rows)
    val markerColor = MaterialTheme.colorScheme.onSurface
    Column(
        modifier = modifier.fillMaxWidth().clearAndSetSemantics { this.contentDescription = description },
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        rows.forEach { row ->
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = row.label,
                    style = MaterialTheme.typography.labelMedium,
                    modifier = Modifier.widthIn(min = 40.dp),
                    maxLines = 1
                )
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(14.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .background(MaterialTheme.colorScheme.surfaceContainerHighest)
                ) {
                    val fraction = row.fraction.coerceIn(0f, 1f) * progress
                    if (fraction > 0f) {
                        Box(
                            modifier = Modifier
                                .fillMaxHeight()
                                .fillMaxWidth(fraction)
                                .clip(RoundedCornerShape(4.dp))
                                .background(Brush.horizontalGradient(listOf(row.color.copy(alpha = 0.7f), row.color)))
                        )
                    }
                    row.capFraction?.let { cap -> CapMarker(cap.coerceIn(0f, 1f), markerColor) }
                }
                Text(
                    text = row.valueText,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.width(valueWidth),
                    maxLines = valueMaxLines
                )
            }
        }
    }
}

/** A 2 dp tick across the track at [fraction] of its width (mirrored in RTL), marking a cap (PLAN-050). */
@Composable
private fun CapMarker(fraction: Float, color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier.fillMaxWidth().height(14.dp)) {
        val stroke = 2.dp.toPx()
        val raw = (size.width * fraction).coerceIn(stroke / 2, size.width - stroke / 2)
        val x = if (layoutDirection == LayoutDirection.Rtl) size.width - raw else raw
        drawLine(color, Offset(x, 0f), Offset(x, size.height), strokeWidth = stroke)
    }
}

/**
 * Swatches with names (and optional current values) under a chart: a dot per series,
 * a shaded square for a band and a dashed stroke for a reference line.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ChartLegend(items: List<LegendItem>, modifier: Modifier = Modifier) {
    FlowRow(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        items.forEach { item ->
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                LegendSwatch(item)
                Text(
                    text = if (item.value != null) "${item.name} ${item.value}" else item.name,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }
        }
    }
}

@Composable
private fun LegendSwatch(item: LegendItem, modifier: Modifier = Modifier) {
    when (item.kind) {
        LegendKind.Series -> Box(modifier = modifier.size(10.dp).clip(CircleShape).background(item.color))

        LegendKind.Band -> Box(modifier = modifier.size(12.dp).clip(RoundedCornerShape(2.dp)).background(item.color.copy(alpha = 0.35f)))

        LegendKind.Line -> Canvas(modifier = modifier.width(16.dp).height(10.dp)) {
            drawLine(
                item.color,
                Offset(0f, size.height / 2),
                Offset(size.width, size.height / 2),
                strokeWidth = 2.dp.toPx(),
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 3.dp.toPx()))
            )
        }
    }
}
