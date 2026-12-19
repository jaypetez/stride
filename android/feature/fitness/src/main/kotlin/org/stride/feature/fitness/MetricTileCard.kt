package org.stride.feature.fitness

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import org.stride.core.designsystem.chart.Sparkline
import org.stride.core.designsystem.theme.StatValueTextStyle
import org.stride.core.designsystem.theme.StrideTheme
import org.stride.core.model.UnitSystem
import org.stride.core.shared.metrics.MetricTile
import org.stride.core.shared.metrics.MetricTone

/** Container widths where the tile grid gains a column (docs/design/progress.md, Columns). */
private val MEDIUM_WIDTH = 600.dp
private val EXPANDED_WIDTH = 840.dp

/** At this font scale and above the grid drops to one column. */
private const val ONE_COLUMN_FONT_SCALE = 1.5f

/** Columns for a container [width]: 2 below 600 dp, 3 up to 839, 4 from 840; 1 at large font scales. */
internal fun tileColumns(width: Dp, fontScale: Float): Int = when {
    fontScale >= ONE_COLUMN_FONT_SCALE -> 1
    width < MEDIUM_WIDTH -> 2
    width < EXPANDED_WIDTH -> 3
    else -> 4
}

/** Test tag (and Maestro id) of a metric's tile. */
internal fun tileTag(tile: MetricTile): String = "progress.tile.${tile.id.wire}"

/** The engine's tone as a Night track text colour (status word) and line colour (sparkline). */
@Composable
internal fun toneColors(tone: MetricTone): Pair<Color, Color> {
    val colors = StrideTheme.colors
    val scheme = MaterialTheme.colorScheme
    return when (tone) {
        MetricTone.NEUTRAL -> scheme.onSurface to scheme.onSurfaceVariant
        MetricTone.ACCENT -> colors.accentText to colors.accentText
        MetricTone.ACCENT2 -> colors.positive to colors.positive
        MetricTone.WARN -> colors.warning to colors.warning
        MetricTone.DANGER -> colors.dangerText to colors.dangerText
    }
}

/**
 * Tiles in rows of [tileColumns] for the grid's own width; tiles in a row stretch to the tallest. Not lazy: the hub
 * has 13 tiles, and every one stays in the semantics tree for TalkBack and tests.
 */
@Composable
internal fun MetricTileGrid(
    tiles: List<MetricTile>,
    units: UnitSystem,
    predictionDistanceM: Double?,
    onOpen: (MetricTile) -> Unit,
    modifier: Modifier = Modifier
) {
    val fontScale = LocalDensity.current.fontScale
    BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
        val columns = tileColumns(maxWidth, fontScale)
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            tiles.chunked(columns).forEach { row ->
                Row(modifier = Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    row.forEach { tile ->
                        MetricTileCard(
                            tile = tile,
                            units = units,
                            predictionDistanceM = predictionDistanceM,
                            onClick = { onOpen(tile) },
                            modifier = Modifier.weight(1f).fillMaxHeight()
                        )
                    }
                    repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
}

/**
 * One Progress tile (docs/design/progress.md §1): name and ›, the value with its unit, the status word in its tone,
 * the change in words and the sparkline, or the engine's empty reason in their place. One control with one spoken
 * label (name, value, status, change); nothing inside it is focusable on its own.
 */
@Composable
internal fun MetricTileCard(
    tile: MetricTile,
    units: UnitSystem,
    predictionDistanceM: Double?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val text = metricTileText(tile, units, predictionDistanceM)
    val label = text.spoken(stringResource(R.string.metric_tile_no_data))
    val opens = stringResource(R.string.metric_opens_details)
    val tag = tileTag(tile)
    val (statusColor, lineColor) = toneColors(tile.tone)
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Card(
        onClick = onClick,
        modifier = modifier.clearAndSetSemantics {
            contentDescription = label
            role = Role.Button
            testTag = tag
            onClick(label = opens) {
                onClick()
                true
            }
        },
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = text.name,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = muted,
                    modifier = Modifier.weight(1f)
                )
                Text(text = CHEVRON, style = MaterialTheme.typography.labelLarge, color = muted)
            }
            val empty = text.empty
            if (empty != null) {
                Spacer(Modifier.height(4.dp))
                Text(text = empty, style = MaterialTheme.typography.bodyMedium, color = muted)
                return@Column
            }
            Spacer(Modifier.height(4.dp))
            text.value?.let { v ->
                Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = v.text,
                        style = StatValueTextStyle,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    v.unit?.let {
                        Text(
                            text = it,
                            style = MaterialTheme.typography.bodyMedium,
                            color = muted,
                            modifier = Modifier.padding(bottom = 5.dp)
                        )
                    }
                }
            }
            text.status?.let {
                Text(text = it, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, color = statusColor)
            }
            text.change?.let { Text(text = it.first, style = MaterialTheme.typography.bodySmall, color = muted) }
            if (tile.sparkline.any { it.value != null }) {
                Spacer(Modifier.height(8.dp))
                Sparkline(values = sparklineValues(tile), color = lineColor, contentDescription = "")
            }
        }
    }
}

/** The engine's sparkline points; a day without data is a gap. */
internal fun sparklineValues(tile: MetricTile): List<Double> = tile.sparkline.map { it.value ?: Double.NaN }

/** Shows the tile opens something; decorative (the tile's label says it). */
private const val CHEVRON = "›"
