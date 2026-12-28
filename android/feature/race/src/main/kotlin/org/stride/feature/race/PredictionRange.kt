package org.stride.feature.race

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt
import org.stride.core.designsystem.component.shrinkToFit
import org.stride.core.designsystem.theme.StrideTheme
import org.stride.core.shared.race.CockpitGoal
import org.stride.core.shared.race.CockpitPrediction
import org.stride.core.shared.race.RaceRange

/**
 * The predicted finish as a range on the race hero, never one time: the band is where 8 races in 10 should land, and the
 * flag is the goal. TalkBack reads it as a sentence. Without a prediction it says so in words.
 */
@Composable
internal fun PredictionRange(goal: CockpitGoal, prediction: CockpitPrediction?, modifier: Modifier = Modifier) {
    val muted = StrideTheme.colors.onHeroMuted
    val goalText = goal.timeText?.let { stringResource(R.string.race_goal_title, it) }
    if (prediction == null) {
        Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            if (goalText != null) Text(text = goalText, style = MaterialTheme.typography.titleMedium)
            Text(text = stringResource(R.string.race_prediction_none), style = MaterialTheme.typography.bodyMedium, color = muted)
        }
        return
    }
    val spoken = listOfNotNull(
        stringResource(R.string.race_prediction_spoken, prediction.rangeText),
        goalText,
        goal.ratingText.takeIf { goal.rating != null },
        prediction.evidenceText
    ).joinToString(". ")
    val scale = RaceRange.of(prediction, goal.timeSec)
    Column(
        modifier = modifier.fillMaxWidth().clearAndSetSemantics { contentDescription = spoken },
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Text(text = stringResource(R.string.race_prediction_label), style = MaterialTheme.typography.labelMedium, color = muted)
        Text(
            text = prediction.rangeText,
            style = StrideTheme.numerals.stat,
            modifier = Modifier.shrinkToFit(),
            maxLines = 1,
            softWrap = false
        )
        val large = stacks()
        val goalAt = scale.goal
        if (goalAt != null && !large) {
            LaneLabels(
                listOf(LaneText(goalAt.toFloat(), goalText.orEmpty(), StrideTheme.colors.achievement, MaterialTheme.typography.labelLarge))
            )
        }
        RangeCanvas(scale)
        if (large) {
            if (goalText != null) Text(text = goalText, style = MaterialTheme.typography.labelLarge, color = StrideTheme.colors.achievement)
        } else {
            LaneLabels(
                listOf(
                    LaneText(
                        scale.low.toFloat(),
                        stringResource(R.string.race_range_fast),
                        muted,
                        MaterialTheme.typography.labelMedium
                    ),
                    LaneText(
                        scale.high.toFloat(),
                        stringResource(R.string.race_range_slow),
                        muted,
                        MaterialTheme.typography.labelMedium
                    )
                )
            )
        }
        prediction.evidenceText?.let { Text(text = it, style = MaterialTheme.typography.bodyMedium) }
    }
}

@Composable
private fun RangeCanvas(scale: RaceRange, modifier: Modifier = Modifier) {
    val flag = StrideTheme.colors.achievement
    val white = StrideTheme.colors.onHero
    Canvas(modifier = modifier.fillMaxWidth().height(36.dp)) {
        alongText {
            val lane = 14.dp.toPx()
            val bottom = size.height
            val top = bottom - lane
            val radius = CornerRadius(lane / 2)
            drawRoundRect(Color.Black.copy(alpha = 0.24f), Offset(0f, top), Size(size.width, lane), radius)
            val low = scale.low.toFloat() * size.width
            val high = scale.high.toFloat() * size.width
            drawRoundRect(white.copy(alpha = 0.55f), Offset(low, top), Size(high - low, lane), radius)
            val likely = scale.median.toFloat() * size.width
            drawCircle(white, lane / 2, Offset(likely, top + lane / 2))
            scale.goal?.let { goal ->
                val x = goal.toFloat() * size.width
                val pole = 3.dp.toPx()
                drawRoundRect(flag, Offset(x - pole / 2, 0f), Size(pole, bottom), CornerRadius(pole / 2))
                val wide = 14.dp.toPx()
                val tall = 11.dp.toPx()
                val pennant = Path().apply {
                    moveTo(x, 0f)
                    lineTo(x + wide, tall / 2)
                    lineTo(x, tall)
                    close()
                }
                drawPath(pennant, flag)
            }
        }
    }
}

internal class LaneText(val at: Float, val text: String, val color: Color, val style: TextStyle)

/** Labels centred on their place along a lane, kept inside its ends. */
@Composable
internal fun LaneLabels(labels: List<LaneText>, modifier: Modifier = Modifier) {
    Layout(
        content = { labels.forEach { Text(text = it.text, color = it.color, style = it.style, maxLines = 1, softWrap = false) } },
        modifier = modifier.fillMaxWidth()
    ) { measurables, constraints ->
        val placeables = measurables.map { it.measure(Constraints(maxWidth = constraints.maxWidth)) }
        val height = placeables.maxOfOrNull { it.height } ?: 0
        layout(constraints.maxWidth, height) {
            placeables.forEachIndexed { i, p ->
                val x = (labels[i].at * constraints.maxWidth - p.width / 2f).roundToInt()
                p.placeRelative(x.coerceIn(0, maxOf(0, constraints.maxWidth - p.width)), 0)
            }
        }
    }
}
