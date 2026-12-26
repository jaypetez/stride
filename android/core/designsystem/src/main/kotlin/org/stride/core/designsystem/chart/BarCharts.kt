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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import org.stride.core.designsystem.theme.StrideTheme

/**
 * Stacked columns (first segment at the bottom) with a dashed [target] line and a key. [labelEvery] thins the labels
 * under the bars; ones that would touch are dropped too. Pressing or dragging sideways picks a bar, with a haptic tick:
 * the others dim and a bubble ([showBubble]) lists its values. Own the selection with [selectedIndex] and
 * [onSelectedIndexChange] (a bar index, or null); without the callback the chart keeps its own.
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
    selectedIndex: Int? = null,
    onSelectedIndexChange: ((Int?) -> Unit)? = null,
    showBubble: Boolean = true,
    yLabel: (Double) -> String = ChartMath::defaultLabel,
    /** What TalkBack reads for each value it steps to: exact and with its unit, where the axis is rounded. */
    stepValue: (Double) -> String = yLabel
) {
    val phrases = rememberChartSummaryPhrases()
    val description = remember(contentDescription, bars, segmentNames, target, phrases, yLabel) {
        ChartSummary.bars(contentDescription, bars, segmentNames, phrases, yLabel, target)
    }
    val legend = segmentNames.mapIndexed { i, name -> LegendItem(name, segmentColors[i % segmentColors.size]) } +
        listOfNotNull(target?.label?.let { LegendItem(it, target.color, yLabel(target.value), LegendKind.Line) })
    val scale = remember(bars, maxValue, target) {
        if (maxValue != null) {
            AxisScale(0.0, maxValue, ChartMath.scale(listOf(0.0, maxValue)).ticks.filter { it <= maxValue })
        } else {
            ChartMath.scale(listOf(0.0, bars.maxOfOrNull { b -> b.values.sum() } ?: 1.0), listOfNotNull(target?.value))
        }
    }
    var own by remember { mutableStateOf(selectedIndex) }
    val picked = (if (onSelectedIndexChange != null) selectedIndex else own)?.takeIf { it in bars.indices }
    val pick: (Int?) -> Unit = { if (onSelectedIndexChange != null) onSelectedIndexChange(it) else own = it }
    val colors = StrideTheme.colors
    val scheme = MaterialTheme.colorScheme
    val measurer = rememberTextMeasurer(cacheSize = 32)
    val labelStyle = MaterialTheme.typography.labelSmall.copy(color = colors.axis, textDirection = TextDirection.ContentOrLtr)
    val bubbleStyle = MaterialTheme.typography.labelMedium.copy(color = scheme.onSurface)
    val ticks = scale.ticks.map { measurer.measure(yLabel(it), labelStyle) }
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val insets = with(LocalDensity.current) {
        val line = (ticks.firstOrNull()?.size?.height ?: 0).toFloat()
        PlotInsets(start = (ticks.maxOfOrNull { it.size.width } ?: 0) + 8.dp.toPx(), end = 0f, top = line / 2, bottom = line + 6.dp.toPx())
    }
    val progress = rememberEntryProgressState(bars)
    Column(
        modifier = modifier.fillMaxWidth().clearAndSetSemantics {
            this.contentDescription = description
            chartValues(bars.size, picked, pick) { ChartSummary.bar(bars[it], segmentNames, phrases, stepValue) }
        },
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(height)
                .scrub(bars.size, picked, pick) { x, width -> PlotArea(width, 1f, insets, rtl).slotAt(x, bars.size) }
        ) {
            if (bars.isEmpty()) return@Canvas
            val area = PlotArea(size.width, size.height, insets, rtl)
            drawValueLanes(area, scale, ticks, LaneStyle(colors.grid, rtl), invert = false)
            val width = min(area.plotWidth / bars.size * 0.64f, BarMaxWidth.toPx())
            bars.forEachIndexed { i, bar ->
                val left = area.slotX(i, bars.size) - width / 2
                val dim = if (picked == null || picked == i) 1f else DIMMED
                drawStack(bar, segmentColors, scale, area, StackSlot(left, width, dim, progress.value))
            }
            val named = bars.indices.filter { it % labelEvery.coerceAtLeast(1) == 0 }
            val labels = named.map { area.slotX(it, bars.size) to measurer.measure(bars[it].label, labelStyle) }
            drawAxisLabels(labels, area.bottom + 6.dp.toPx())
            target?.let {
                val y = area.y(it.value, scale)
                // A thin edge in the surface colour keeps the line readable where it crosses a bar of its own hue.
                drawLine(scheme.surfaceContainerLow, Offset(area.left, y), Offset(area.right, y), 4.dp.toPx())
                drawLine(it.color, Offset(area.left, y), Offset(area.right, y), 2.dp.toPx(), pathEffect = dashed())
            }
            if (picked != null && showBubble) {
                val bar = bars[picked]
                val lines = listOf(bar.label) + bar.values.mapIndexed { s, v -> "${segmentNames.getOrElse(s) { "" }} ${yLabel(v)}".trim() }
                val text = measurer.measure(lines.joinToString("\n"), bubbleStyle)
                drawBubble(text, area.slotX(picked, bars.size), scheme.surfaceContainerHighest)
            }
        }
        ChartLegend(items = legend)
    }
}

private val BarMaxWidth = 32.dp
private const val DIMMED = 0.4f

private class StackSlot(val left: Float, val width: Float, val alpha: Float, val progress: Float)

/** One column, bottom up, with a hairline of space between segments and a rounded top. */
private fun DrawScope.drawStack(bar: StackedBar, colors: List<Color>, scale: AxisScale, area: PlotArea, slot: StackSlot) {
    val total = bar.values.sumOf { max(0.0, it) }
    if (total <= 0.0) return
    val gap = 1.5.dp.toPx()
    val radius = CornerRadius(min(4.dp.toPx(), slot.width / 2))
    val top = area.y(total * slot.progress, scale)
    val clip = Path().apply {
        addRoundRect(
            RoundRect(slot.left, top, slot.left + slot.width, area.bottom, topLeftCornerRadius = radius, topRightCornerRadius = radius)
        )
    }
    clipPath(clip) {
        var sum = 0.0
        bar.values.forEachIndexed { s, raw ->
            val value = max(0.0, raw)
            if (value > 0) {
                val low = area.y(sum * slot.progress, scale)
                sum += value
                val high = area.y(sum * slot.progress, scale)
                val inset = if (sum < total) min(gap, (low - high) / 2) else 0f
                drawRect(colors[s % colors.size], Offset(slot.left, high + inset), Size(slot.width, low - high - inset), alpha = slot.alpha)
            }
        }
    }
}

/**
 * Horizontal bars, one per zone (label · bar · value), e.g. time in HR zones: a solid fill on a quiet track,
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
    val progress by rememberEntryProgressState(rows)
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
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.surfaceContainerHighest)
                ) {
                    val fraction = row.fraction.coerceIn(0f, 1f)
                    if (fraction > 0f) {
                        Box(
                            modifier = Modifier
                                .fillMaxHeight()
                                .fillWidth { fraction * progress }
                                .clip(CircleShape)
                                .background(row.color)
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

/** `fillMaxWidth` for a share that is animated: read while laying out, so a frame does not recompose. */
private fun Modifier.fillWidth(share: () -> Float): Modifier = layout { measurable, constraints ->
    val width = (constraints.maxWidth * share()).roundToInt()
    val placeable = measurable.measure(constraints.copy(minWidth = width, maxWidth = width))
    layout(placeable.width, placeable.height) { placeable.place(0, 0) }
}
