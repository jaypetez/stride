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
import org.stride.core.shared.race.CoursePicture

/** The course as a filled hill profile in the lower part, with the planned pace per split as a stepped line above it. */
@Composable
internal fun CourseChart(course: CoursePicture, modifier: Modifier = Modifier) {
    val hills = stringResource(R.string.pacing_chart_hills, course.lowText, course.highText)
    val slowest = course.slowestText
    val fastest = course.fastestText
    val paces = if (fastest != null && slowest != null) stringResource(R.string.pacing_chart_pace, slowest, fastest) else null
    val spoken = listOfNotNull(hills, paces).joinToString(". ")
    val ground = MaterialTheme.colorScheme.surfaceContainerHighest
    val ridge = StrideTheme.colors.axis
    val line = StrideTheme.colors.form
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Canvas(modifier = Modifier.fillMaxWidth().height(168.dp).clearAndSetSemantics { contentDescription = spoken }) {
            alongText {
                val hillTop = size.height * HILL_FROM
                fun x(along: Double) = along.toFloat() * size.width
                fun y(height: Double) = size.height * HILL_FOOT - height.toFloat() * (size.height * HILL_FOOT - hillTop)
                val top = Path().apply {
                    moveTo(0f, y(course.hills.first().height))
                    course.hills.drop(1).forEach { lineTo(x(it.x), y(it.height)) }
                }
                val fill = Path().apply {
                    addPath(top)
                    lineTo(size.width, size.height)
                    lineTo(0f, size.height)
                    close()
                }
                drawPath(fill, ground)
                drawPath(top, ridge, style = Stroke(2.dp.toPx(), join = StrokeJoin.Round))
                if (course.pace.isNotEmpty()) {
                    val band = size.height * PACE_TO
                    val inset = 3.dp.toPx()
                    fun py(h: Double) = inset + (1 - h.toFloat()) * (band - 2 * inset)
                    val steps = Path()
                    var from = 0f
                    course.pace.forEachIndexed { i, step ->
                        val to = x(step.end)
                        if (i == 0) steps.moveTo(from, py(step.height)) else steps.lineTo(from, py(step.height))
                        steps.lineTo(to, py(step.height))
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
