package org.stride.feature.race

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.dp
import org.stride.core.designsystem.theme.StrideTheme
import org.stride.core.science.pacing.ElevationPoint
import org.stride.core.shared.race.RaceDaySplit
import org.stride.core.ui.Format
import org.stride.core.ui.LocalUnitSystem

/** Seconds per metre of each split, for the height of the pace line only; the words come from the engine. */
internal fun paceHeights(splits: List<RaceDaySplit>): List<Float> {
    var from = 0.0
    val slowness = splits.map { split ->
        val metres = (split.endM - from).coerceAtLeast(1.0)
        from = split.endM
        split.timeSec / metres
    }
    val fast = slowness.minOrNull() ?: return emptyList()
    val slow = slowness.max()
    // Faster is higher. A flat plan runs through the middle.
    return slowness.map { if (slow - fast < FLAT) MIDDLE else ((slow - it) / (slow - fast)).toFloat() }
}

private const val FLAT = 1e-4
private const val MIDDLE = 0.5f

/** The course as a filled hill profile in the lower part, with the planned pace per split as a stepped line above it. */
@Composable
internal fun CourseChart(course: List<ElevationPoint>, splits: List<RaceDaySplit>, modifier: Modifier = Modifier) {
    val units = LocalUnitSystem.current
    val low = course.minOf { it.elevationM }
    val high = course.maxOf { it.elevationM }
    val heights = paceHeights(splits)
    val fastest = heights.indices.maxByOrNull { heights[it] }?.let { splits[it].paceText }
    val slowest = heights.indices.minByOrNull { heights[it] }?.let { splits[it].paceText }
    val hills = stringResource(R.string.pacing_chart_hills, Format.elevation(low, units), Format.elevation(high, units))
    val paces = if (fastest != null && slowest != null) stringResource(R.string.pacing_chart_pace, slowest, fastest) else null
    val spoken = listOfNotNull(hills, paces).joinToString(". ")
    val ground = MaterialTheme.colorScheme.surfaceContainerHighest
    val ridge = StrideTheme.colors.axis
    val line = StrideTheme.colors.form
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Canvas(modifier = Modifier.fillMaxWidth().height(168.dp).clearAndSetSemantics { contentDescription = spoken }) {
            alongText {
                val start = course.first().distanceM
                val length = (course.last().distanceM - start).coerceAtLeast(1.0)
                // A nearly flat course must not look like a mountain: the scale spans at least this much.
                val span = maxOf(high - low, MIN_SPAN_M)
                val hillTop = size.height * HILL_FROM
                fun x(m: Double) = ((m - start) / length).toFloat() * size.width
                fun y(e: Double) = size.height * HILL_FOOT - ((e - low) / span).toFloat() * (size.height * HILL_FOOT - hillTop)
                val top = Path().apply {
                    moveTo(0f, y(course.first().elevationM))
                    course.drop(1).forEach { lineTo(x(it.distanceM), y(it.elevationM)) }
                }
                val fill = Path().apply {
                    addPath(top)
                    lineTo(size.width, size.height)
                    lineTo(0f, size.height)
                    close()
                }
                drawPath(fill, ground)
                drawPath(top, ridge, style = Stroke(2.dp.toPx(), join = StrokeJoin.Round))
                if (heights.isNotEmpty()) {
                    val total = splits.last().endM
                    val band = size.height * PACE_TO
                    val inset = 3.dp.toPx()
                    fun py(h: Float) = inset + (1 - h) * (band - 2 * inset)
                    val steps = Path()
                    var from = 0f
                    splits.forEachIndexed { i, split ->
                        val to = (split.endM / total).toFloat() * size.width
                        if (i == 0) steps.moveTo(from, py(heights[i])) else steps.lineTo(from, py(heights[i]))
                        steps.lineTo(to, py(heights[i]))
                        from = to
                    }
                    drawPath(steps, line, style = Stroke(3.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
                    drawLine(ground, Offset(0f, band), Offset(size.width, band), 1.dp.toPx())
                }
            }
        }
        if (paces != null) Legend(line, paces)
        Legend(ridge, hills)
    }
}

private const val MIN_SPAN_M = 40.0
private const val HILL_FROM = 0.5f
private const val HILL_FOOT = 0.94f
private const val PACE_TO = 0.42f

@Composable
private fun Legend(color: Color, text: String) {
    Row(
        modifier = Modifier.clearAndSetSemantics { },
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Canvas(modifier = Modifier.size(width = 16.dp, height = 4.dp)) { drawRect(color) }
        Text(text = text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
