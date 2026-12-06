package org.stride.core.designsystem.chart

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.patrykandpatrick.vico.compose.cartesian.CartesianDrawingContext
import com.patrykandpatrick.vico.compose.cartesian.CartesianMeasuringContext
import com.patrykandpatrick.vico.compose.cartesian.axis.HorizontalAxis
import com.patrykandpatrick.vico.compose.cartesian.decoration.Decoration
import com.patrykandpatrick.vico.compose.cartesian.layer.CartesianLayerDimensions
import com.patrykandpatrick.vico.compose.cartesian.marker.CartesianMarker
import com.patrykandpatrick.vico.compose.cartesian.marker.ColumnCartesianLayerMarkerTarget
import com.patrykandpatrick.vico.compose.cartesian.marker.DefaultCartesianMarker
import com.patrykandpatrick.vico.compose.cartesian.marker.LineCartesianLayerMarkerTarget
import com.patrykandpatrick.vico.compose.cartesian.marker.rememberDefaultCartesianMarker
import com.patrykandpatrick.vico.compose.common.DashedShape
import com.patrykandpatrick.vico.compose.common.Fill
import com.patrykandpatrick.vico.compose.common.Insets
import com.patrykandpatrick.vico.compose.common.component.LineComponent
import com.patrykandpatrick.vico.compose.common.component.ShapeComponent
import com.patrykandpatrick.vico.compose.common.component.TextComponent
import com.patrykandpatrick.vico.compose.common.component.rememberShapeComponent
import com.patrykandpatrick.vico.compose.common.component.rememberTextComponent
import org.stride.core.designsystem.theme.LocalReduceMotion
import org.stride.core.designsystem.theme.StrideTheme

/** Length of the chart entry animation (lines rise, bars grow). */
internal const val ChartEntryMillis = 600

/**
 * 0 → 1 entry progress for a chart showing [key]. Restarts when [key] changes; jumps
 * straight to 1 when [LocalReduceMotion] is on (system "Remove animations").
 */
@Composable
internal fun rememberEntryProgress(key: Any?): Float {
    val reduceMotion = LocalReduceMotion.current
    val progress = remember(key) { Animatable(if (reduceMotion) 1f else 0f) }
    LaunchedEffect(key, reduceMotion) {
        if (reduceMotion) {
            progress.snapTo(1f)
        } else {
            progress.animateTo(1f, tween(ChartEntryMillis, easing = FastOutSlowInEasing))
        }
    }
    return progress.value
}

/** Night track chart chrome: tick labels, gridlines and the touch marker, from [StrideTheme.colors]. */
internal class ChartStyle(val label: TextComponent, val guideline: LineComponent, val axisLine: LineComponent, val axisColor: Color)

@Composable
internal fun rememberChartStyle(): ChartStyle {
    val colors = StrideTheme.colors
    val textStyle = MaterialTheme.typography.labelSmall.copy(color = colors.axis)
    val label = rememberTextComponent(style = textStyle, margins = Insets(4.dp, 2.dp), lineCount = 1)
    return remember(colors, label) {
        ChartStyle(
            label = label,
            guideline = LineComponent(Fill(colors.grid), thickness = 1.dp),
            axisLine = LineComponent(Fill(colors.axis), thickness = 1.dp),
            axisColor = colors.axis
        )
    }
}

/**
 * The touch / drag marker: a dashed guideline, a dot on each series and a label
 * with every value formatted by [format] (and the series [names] when there are several).
 */
@Composable
internal fun rememberValueMarker(format: (Double) -> String, names: (Int) -> String?): CartesianMarker {
    val colors = StrideTheme.colors
    val scheme = MaterialTheme.colorScheme
    val background = rememberShapeComponent(
        fill = Fill(scheme.surfaceContainerHighest),
        shape = RoundedCornerShape(6.dp),
        strokeFill = Fill(colors.axis),
        strokeThickness = 1.dp
    )
    val label = rememberTextComponent(
        style = MaterialTheme.typography.labelMedium.copy(color = scheme.onSurface),
        padding = Insets(8.dp, 4.dp),
        background = background,
        lineCount = 3
    )
    val guideline = remember(colors) {
        LineComponent(Fill(colors.axis), thickness = 1.dp, shape = DashedShape())
    }
    val formatter = remember(format, names) { ValueMarkerFormatter(format, names) }
    return rememberDefaultCartesianMarker(
        label = label,
        valueFormatter = formatter,
        labelPosition = DefaultCartesianMarker.LabelPosition.AroundPoint,
        indicator = { color -> ShapeComponent(Fill(color), CircleShape, strokeFill = Fill(scheme.surface), strokeThickness = 2.dp) },
        indicatorSize = 10.dp,
        guideline = guideline
    )
}

private class ValueMarkerFormatter(private val format: (Double) -> String, private val names: (Int) -> String?) :
    DefaultCartesianMarker.ValueFormatter {
    override fun format(context: CartesianDrawingContext, targets: List<CartesianMarker.Target>): CharSequence = buildAnnotatedString {
        val items = targets.flatMap { target ->
            when (target) {
                is LineCartesianLayerMarkerTarget -> target.points.map { Triple(it.entry.seriesIndex, it.entry.y, it.color) }
                is ColumnCartesianLayerMarkerTarget -> target.columns.map { Triple(it.entry.seriesIndex, it.entry.y, it.color) }
                else -> emptyList()
            }
        }
        items.forEachIndexed { i, (series, y, color) ->
            if (i > 0) append("  ")
            names(series)?.let { append("$it ") }
            withStyle(SpanStyle(color = color)) { append(format(y)) }
        }
    }

    override fun equals(other: Any?) = other is ValueMarkerFormatter && other.format == format && other.names == names

    override fun hashCode() = 31 * format.hashCode() + names.hashCode()
}

/** A dashed reference line, e.g. a threshold or the 80 % easy target. */
internal fun dashedLine(color: Color, thickness: Dp): LineComponent =
    LineComponent(Fill(color), thickness, DashedShape(dashLength = 5.dp, gapLength = 4.dp))

/** Maps a data y value to the layer's pixel y, using the chart's (fixed) y range. */
private fun CartesianDrawingContext.canvasY(y: Double): Float {
    val range = ranges.getYRange(null)
    return layerBounds.bottom - ((y - range.minY) / range.length).toFloat() * layerBounds.height
}

/** A shaded horizontal band drawn under the lines (labels live in the legend key, not the plot). */
internal data class BandDecoration(private val from: Double, private val to: Double, private val color: Color) : Decoration {
    private val box = ShapeComponent(Fill(color.copy(alpha = 0.14f)))

    override fun drawUnderLayers(context: CartesianDrawingContext) {
        with(context) {
            val a = canvasY(from).coerceIn(layerBounds.top, layerBounds.bottom)
            val b = canvasY(to).coerceIn(layerBounds.top, layerBounds.bottom)
            box.draw(this, layerBounds.left, minOf(a, b), layerBounds.right, maxOf(a, b))
        }
    }
}

/** A horizontal reference line (dashed threshold or solid zero line), drawn over the lines. */
internal data class ReferenceLineDecoration(private val y: Double, private val line: LineComponent) : Decoration {
    override fun drawOverLayers(context: CartesianDrawingContext) {
        with(context) {
            val cy = canvasY(y)
            if (cy < layerBounds.top || cy > layerBounds.bottom) return
            line.drawHorizontal(this, layerBounds.left, layerBounds.right, cy)
        }
    }
}

/**
 * Places x-axis labels exactly at the caller's [indices] (old Canvas behaviour). The first
 * and last labels hug the plot edges when they sit on the first / last sample.
 */
internal class IndexAxisItemPlacer(private val indices: List<Double>) : HorizontalAxis.ItemPlacer {
    override fun getShiftExtremeLabels(context: CartesianMeasuringContext): Boolean =
        indices.size >= 2 && indices.first() == context.ranges.minX && indices.last() == context.ranges.maxX

    override fun getLabelValues(
        context: CartesianDrawingContext,
        visibleXRange: ClosedFloatingPointRange<Double>,
        fullXRange: ClosedFloatingPointRange<Double>,
        maxLabelWidth: Float
    ): List<Double> = indices.filter { it in context.ranges.minX..context.ranges.maxX }

    override fun getLineValues(
        context: CartesianDrawingContext,
        visibleXRange: ClosedFloatingPointRange<Double>,
        fullXRange: ClosedFloatingPointRange<Double>,
        maxLabelWidth: Float
    ): List<Double> = emptyList()

    override fun getWidthMeasurementLabelValues(
        context: CartesianMeasuringContext,
        layerDimensions: CartesianLayerDimensions,
        fullXRange: ClosedFloatingPointRange<Double>
    ): List<Double> = emptyList()

    override fun getHeightMeasurementLabelValues(
        context: CartesianMeasuringContext,
        layerDimensions: CartesianLayerDimensions,
        fullXRange: ClosedFloatingPointRange<Double>,
        maxLabelWidth: Float
    ): List<Double> = indices

    override fun getStartLayerMargin(
        context: CartesianMeasuringContext,
        layerDimensions: CartesianLayerDimensions,
        tickThickness: Float,
        maxLabelWidth: Float
    ): Float = 0f

    override fun getEndLayerMargin(
        context: CartesianMeasuringContext,
        layerDimensions: CartesianLayerDimensions,
        tickThickness: Float,
        maxLabelWidth: Float
    ): Float = 0f
}
