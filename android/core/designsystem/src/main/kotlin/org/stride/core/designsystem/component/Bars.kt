package org.stride.core.designsystem.component

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.max
import kotlin.math.min
import org.stride.core.designsystem.chart.rememberEntryProgressState
import org.stride.core.designsystem.theme.StrideTheme

/**
 * One step of a session. [durationSec] sets the bar's width and [intensity] (0 easy to 1 hardest) its height.
 * Leave [color] out for a quiet step; give the steps that matter a pace-band colour
 * (`StrideTheme.colors.routeBand("T")`), or `StrideTheme.colors.achievement` on a hero.
 */
@Immutable
data class StepBar(val durationSec: Double, val intensity: Float, val color: Color = Color.Unspecified)

/**
 * The shape of a workout: one leaning bar per step, in order. The bars carry no text, so [contentDescription] must say
 * the session in words ("Warm-up 15 minutes, 3 times 8 minutes at threshold…").
 */
@Composable
fun StepBars(steps: List<StepBar>, contentDescription: String, modifier: Modifier = Modifier, height: Dp = 48.dp) {
    val quiet = LocalContentColor.current.copy(alpha = 0.45f)
    val progress by rememberEntryProgressState(steps)
    Canvas(modifier = modifier.fillMaxWidth().height(height).clearAndSetSemantics { this.contentDescription = contentDescription }) {
        val total = steps.sumOf { max(0.0, it.durationSec) }
        if (total <= 0.0) return@Canvas
        val gap = if (steps.size > MANY_STEPS) 1.dp.toPx() else 3.dp.toPx()
        // Short recoveries keep a visible sliver; the rest of the width is shared by duration.
        val sliver = min(3.dp.toPx(), size.width / (steps.size * 4))
        val room = max(0f, size.width - size.height * LEAN - gap * (steps.size - 1) - sliver * steps.size)
        alongText {
            var x = 0f
            steps.forEach { step ->
                val width = sliver + (max(0.0, step.durationSec) / total).toFloat() * room
                val barHeight = size.height * step.intensity.coerceIn(MIN_STEP_HEIGHT, 1f) * progress
                leanBar(if (step.color == Color.Unspecified) quiet else step.color, x, width, size.height - barHeight, size.height)
                x += width + gap
            }
        }
    }
}

private const val MANY_STEPS = 20
private const val MIN_STEP_HEIGHT = 0.2f

/** One week of a [SeasonBars]: [planned] and [done] volume in the same unit. */
@Immutable
data class SeasonBar(val planned: Double, val done: Double = 0.0, val kind: SeasonBarKind = SeasonBarKind.Normal)

/** The current week gets a pointer under it and the race week a dot over it, so both read without colour. */
enum class SeasonBarKind { Normal, Current, Race }

/**
 * The season at a glance: a filled, leaning bar per week, the done part rising inside the planned one. [startLabel] and
 * [endLabel] sit under the ends. For phases, letters and checkpoints use `SeasonStripChart`. [contentDescription] must
 * say it in words ("Week 9 of 17, 31 of 46 km done").
 */
@Composable
fun SeasonBars(
    weeks: List<SeasonBar>,
    contentDescription: String,
    modifier: Modifier = Modifier,
    height: Dp = 88.dp,
    startLabel: String? = null,
    endLabel: String? = null
) {
    val content = LocalContentColor.current
    val plannedColor = content.copy(alpha = 0.24f)
    val currentColor = content.copy(alpha = 0.45f)
    // Lime as a fill only; in light it is the darker chart lime unless the bars sit on a hero.
    val onHero = content == StrideTheme.colors.onHero
    val doneColor = if (onHero) StrideTheme.colors.achievement else StrideTheme.colors.form
    val progress by rememberEntryProgressState(weeks)
    Column(
        modifier = modifier.fillMaxWidth().clearAndSetSemantics { this.contentDescription = contentDescription },
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Canvas(modifier = Modifier.fillMaxWidth().height(height)) {
            val most = weeks.maxOfOrNull { max(it.planned, it.done) } ?: 0.0
            if (most <= 0.0) return@Canvas
            val mark = 8.dp.toPx()
            val base = size.height - mark - 4.dp.toPx()
            val top = mark + 4.dp.toPx()
            val room = base - top
            val slot = (size.width - room * LEAN) / weeks.size
            val width = min(slot * 0.72f, 28.dp.toPx())
            alongText {
                weeks.forEachIndexed { i, week ->
                    val x = i * slot + (slot - width) / 2
                    val plannedTop = base - (week.planned / most).toFloat() * room * progress
                    val isCurrent = week.kind == SeasonBarKind.Current
                    leanBar(if (isCurrent) currentColor else plannedColor, x, width, plannedTop, base)
                    leanBar(doneColor, x, width, base - (week.done / most).toFloat() * room * progress, base)
                    val centre = x + width / 2
                    if (isCurrent) {
                        val pointer = Path().apply {
                            moveTo(centre, base + 4.dp.toPx())
                            lineTo(centre + mark / 2, size.height)
                            lineTo(centre - mark / 2, size.height)
                            close()
                        }
                        drawPath(pointer, content)
                    }
                    if (week.kind == SeasonBarKind.Race) {
                        val lean = (base - plannedTop) * LEAN
                        drawCircle(content, mark / 2, center.copy(x = centre + lean, y = plannedTop - mark / 2 - 2.dp.toPx()))
                    }
                }
            }
        }
        if (startLabel != null || endLabel != null) {
            Row {
                Text(text = isolated(startLabel.orEmpty()), style = MaterialTheme.typography.labelMedium, modifier = Modifier.weight(1f))
                Text(text = isolated(endLabel.orEmpty()), style = MaterialTheme.typography.labelMedium, textAlign = TextAlign.End)
            }
        }
    }
}

/**
 * One split. [value] only sets the bar's length (seconds per km: longer is slower); [valueText] is what is read.
 * [band] is the pace-band letter, so the [color] is never the only cue.
 */
@Immutable
data class SplitBar(val label: String, val value: Double, val valueText: String, val color: Color, val band: String? = null)

/**
 * Splits as horizontal bars with the number at the end. The bars run from 35% to full width between the fastest and the
 * slowest split, so small differences show. Each row is one TalkBack stop. Offer the table as the alternative.
 */
@Composable
fun SplitBars(splits: List<SplitBar>, modifier: Modifier = Modifier) {
    val fastest = splits.minOfOrNull { it.value } ?: return
    val span = (splits.maxOf { it.value } - fastest).takeIf { it > 0 }
    val progress by rememberEntryProgressState(splits)
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        splits.forEach { split ->
            val spoken = listOfNotNull(split.label, split.valueText, split.band).joinToString(", ")
            Row(
                modifier = Modifier.clearAndSetSemantics { contentDescription = spoken },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = isolated(split.label),
                    style = MaterialTheme.typography.labelMedium,
                    color = muted,
                    textAlign = TextAlign.End,
                    modifier = Modifier.widthIn(min = 24.dp)
                )
                val share = if (span == null) 1f else SHORTEST + (1 - SHORTEST) * ((split.value - fastest) / span).toFloat()
                Canvas(modifier = Modifier.weight(1f).height(16.dp)) {
                    alongText { leanBar(split.color, 0f, (size.width - size.height * LEAN) * share * progress, 0f, size.height) }
                }
                if (split.band != null) {
                    Text(text = isolated(split.band), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                }
                TabularNumber(split.valueText, StrideTheme.numerals.row, Modifier.widthIn(min = 48.dp).wrapContentWidth(Alignment.End))
            }
        }
    }
}

private const val SHORTEST = 0.35f
