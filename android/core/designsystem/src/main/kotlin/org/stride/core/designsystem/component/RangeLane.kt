package org.stride.core.designsystem.component

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import org.stride.core.designsystem.theme.StrideTheme
import org.stride.core.designsystem.theme.StrideTone
import org.stride.core.designsystem.theme.markColor
import org.stride.core.designsystem.theme.textColor

/**
 * Where a value sits against its normal band ([low] to [high], from the engine). [value] null means no reading today:
 * the lane shows only the band. All three share a unit, and [high] must not be below [low].
 */
@Immutable
data class RangeLaneScale(val value: Double?, val low: Double, val high: Double) {
    init {
        require(high >= low) { "high must not be below low" }
    }

    private val pad = ((high - low) * 0.75).takeIf { it > 0 } ?: 1.0

    /** [v]'s place on the lane, 0 to 1. The band takes the middle 40%; a value far outside stops at the end. */
    internal fun position(v: Double): Float = ((v - (low - pad)) / (high - low + 2 * pad)).toFloat().coerceIn(0f, 1f)
}

/**
 * A body signal against its normal range: label, the lane with its band and a dot, and the value. [status] is the word
 * ("Normal", "Higher than usual"), always shown and coloured by [tone]. [scale] null (no baseline yet) hides the lane.
 * One TalkBack stop, read as label, status, value; it stacks at large font sizes.
 */
@Composable
fun RangeLane(
    label: String,
    valueText: String,
    status: String,
    scale: RangeLaneScale?,
    modifier: Modifier = Modifier,
    tone: StrideTone = StrideTone.Neutral
) {
    val stacked = LocalDensity.current.fontScale >= LARGE_FONT_SCALE
    val merged = modifier.fillMaxWidth().semantics(mergeDescendants = true) {}.padding(vertical = 6.dp)
    if (stacked) {
        Column(modifier = merged, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            LaneLabel(label, status, tone)
            LaneValue(valueText)
            if (scale != null) Lane(scale, tone, Modifier.fillMaxWidth())
        }
    } else {
        Row(
            modifier = merged,
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            LaneLabel(label, status, tone, Modifier.weight(0.42f))
            if (scale != null) Lane(scale, tone, Modifier.weight(0.58f))
            LaneValue(valueText, Modifier.widthIn(min = 56.dp))
        }
    }
}

@Composable
private fun LaneLabel(label: String, status: String, tone: StrideTone, modifier: Modifier = Modifier) {
    Column(modifier = modifier) {
        Text(text = isolated(label), style = MaterialTheme.typography.bodyMedium)
        Text(text = isolated(status), style = MaterialTheme.typography.labelMedium, color = tone.textColor())
    }
}

@Composable
private fun LaneValue(text: String, modifier: Modifier = Modifier) {
    Text(text = isolated(text), modifier = modifier, style = StrideTheme.numerals.row, textAlign = TextAlign.End)
}

@Composable
private fun Lane(scale: RangeLaneScale, tone: StrideTone, modifier: Modifier = Modifier) {
    val track = MaterialTheme.colorScheme.surfaceContainerHighest
    val ring = MaterialTheme.colorScheme.surfaceContainerLow
    val band = StrideTheme.colors.normalBand
    val dot = tone.markColor()
    Canvas(modifier = modifier.height(20.dp)) {
        alongText {
            val laneHeight = 8.dp.toPx()
            val top = (size.height - laneHeight) / 2
            val radius = CornerRadius(laneHeight / 2)
            drawRoundRect(track, Offset(0f, top), Size(size.width, laneHeight), radius)
            val from = scale.position(scale.low) * size.width
            val to = scale.position(scale.high) * size.width
            drawRoundRect(band, Offset(from, top), Size(to - from, laneHeight), radius)
            scale.value?.let { v ->
                val r = 7.dp.toPx()
                val outer = r + 2.dp.toPx()
                val x = (scale.position(v) * size.width).coerceIn(outer, maxOf(outer, size.width - outer))
                drawCircle(ring, outer, Offset(x, size.height / 2))
                drawCircle(dot, r, Offset(x, size.height / 2))
            }
        }
    }
}
