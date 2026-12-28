package org.stride.feature.fitness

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
import androidx.compose.runtime.Immutable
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
import org.stride.core.designsystem.chart.HorizontalBand
import org.stride.core.designsystem.chart.Sparkline
import org.stride.core.designsystem.component.HeroNumber
import org.stride.core.designsystem.component.HeroNumberSize
import org.stride.core.designsystem.theme.StrideTheme
import org.stride.core.model.UnitSystem
import org.stride.core.shared.metrics.MetricId
import org.stride.core.shared.metrics.MetricSpark
import org.stride.core.shared.metrics.MetricTile
import org.stride.core.shared.metrics.MetricTone
import org.stride.core.shared.metrics.MetricUnit

/** Container widths where the tile grid gains a column (docs/design/progress.md, Columns). */
private val MEDIUM_WIDTH = 600.dp
private val EXPANDED_WIDTH = 840.dp

/** At this font scale and above the grid drops to one column. */
internal const val ONE_COLUMN_FONT_SCALE = 1.5f

/** Columns for a container [width]: 2 below 600 dp, 3 up to 839, 4 from 840; 1 at large font scales. */
internal fun tileColumns(width: Dp, fontScale: Float): Int = when {
    fontScale >= ONE_COLUMN_FONT_SCALE -> 1
    width < MEDIUM_WIDTH -> 2
    width < EXPANDED_WIDTH -> 3
    else -> 4
}

/** [tileColumns] for a group of [count] tiles, so no row is left with a hole: a short group takes fewer, wider tiles. */
internal fun groupColumns(count: Int, available: Int): Int = when {
    count <= available -> count.coerceAtLeast(1)
    available > 2 && count % available == 1 -> available - 1
    else -> available
}

/** Test tag (and Maestro id) of a metric's tile. */
internal fun tileTag(tile: MetricTile): String = pageTileTag(tile.id.wire)

/** Test tag of the tile that opens the page [pageId]. */
internal fun pageTileTag(pageId: String): String = "progress.tile.$pageId"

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

/** What one tile shows; [spoken] is its whole TalkBack label and [pageId] the page it opens. */
@Immutable
internal data class ProgressTile(
    val pageId: String,
    val name: String,
    val spoken: String,
    val value: String? = null,
    val unit: String? = null,
    val status: String? = null,
    val tone: MetricTone = MetricTone.NEUTRAL,
    /** The change, or what the value is out of. */
    val detail: String? = null,
    /** Said instead of the values when there is nothing to show yet. */
    val empty: String? = null,
    val spark: MetricSpark? = null
)

/** The engine's tile as a [ProgressTile], with [spark] in place of its raw points when given. */
@Composable
internal fun progressTile(tile: MetricTile, units: UnitSystem, predictionDistanceM: Double?, spark: MetricSpark? = null): ProgressTile {
    val text = metricTileText(tile, units, predictionDistanceM)
    val line = spark ?: MetricSpark(tile.sparkline.map { it.value })
    // For a pace or a race time less is better, so the line is flipped: up is faster.
    val shown = if (tile.unit == MetricUnit.SECONDS || tile.unit == MetricUnit.SEC_PER_KM) {
        MetricSpark(line.values.map { v -> v?.let { -it } })
    } else {
        line
    }
    return ProgressTile(
        pageId = tile.id.wire,
        name = text.name,
        spoken = text.spoken(stringResource(R.string.metric_tile_no_data)),
        value = text.value?.text,
        unit = text.value?.unit,
        status = text.status,
        tone = tile.tone,
        detail = text.change?.first,
        empty = text.empty,
        spark = shown.takeIf { text.empty == null }
    )
}

/**
 * Tiles in rows of [groupColumns] for the grid's own width; the last one takes what its row has left, and tiles in a row
 * stretch to the tallest. Not lazy: every tile stays in the semantics tree for TalkBack and tests.
 */
@Composable
internal fun ProgressTileGrid(tiles: List<ProgressTile>, onOpen: (String) -> Unit, modifier: Modifier = Modifier) {
    val fontScale = LocalDensity.current.fontScale
    BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
        val columns = groupColumns(tiles.size, tileColumns(maxWidth, fontScale))
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            tiles.chunked(columns).forEach { row ->
                Row(modifier = Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    row.forEachIndexed { i, tile ->
                        val span = if (i == row.lastIndex) columns - row.size + 1 else 1
                        ProgressTileCard(
                            tile = tile,
                            onClick = { onOpen(tile.pageId) },
                            wide = span > 1,
                            modifier = Modifier.weight(span.toFloat()).fillMaxHeight()
                        )
                    }
                }
            }
        }
    }
}

/** The engine's tiles in a grid, as the metric pages show their related ones. */
@Composable
internal fun MetricTileGrid(
    tiles: List<MetricTile>,
    units: UnitSystem,
    predictionDistanceM: Double?,
    onOpen: (MetricTile) -> Unit,
    modifier: Modifier = Modifier,
    sparks: Map<MetricId, MetricSpark> = emptyMap()
) = ProgressTileGrid(
    tiles = tiles.map { progressTile(it, units, predictionDistanceM, sparks[it.id]) },
    onOpen = { id -> tiles.firstOrNull { it.id.wire == id }?.let(onOpen) },
    modifier = modifier
)

/**
 * One Progress tile (docs/design/progress.md §1): the name, the value with its unit, the status word in its tone, one
 * line of detail and the trend over the normal range, or why there is nothing yet. One control with one spoken label;
 * nothing inside it is focusable on its own. A [wide] tile puts the trend beside the words.
 */
@Composable
internal fun ProgressTileCard(tile: ProgressTile, onClick: () -> Unit, modifier: Modifier = Modifier, wide: Boolean = false) {
    val opens = stringResource(R.string.metric_opens_details)
    Card(
        onClick = onClick,
        modifier = modifier.clearAndSetSemantics {
            contentDescription = tile.spoken
            role = Role.Button
            testTag = pageTileTag(tile.pageId)
            onClick(label = opens) {
                onClick()
                true
            }
        },
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
    ) {
        if (wide) {
            Row(
                modifier = Modifier.padding(16.dp),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) { TileWords(tile) }
                if (tile.hasLine) TileLine(tile, Modifier.weight(1f), height = 56.dp)
            }
        } else {
            Column(modifier = Modifier.padding(16.dp).fillMaxHeight()) {
                TileWords(tile)
                if (tile.hasLine) {
                    // Lines of a row sit on one level, however many lines of words are above them.
                    Spacer(Modifier.weight(1f).height(12.dp))
                    TileLine(tile, height = 36.dp)
                }
            }
        }
    }
}

private val ProgressTile.hasLine: Boolean get() = empty == null && spark?.values.orEmpty().any { it != null }

@Composable
private fun TileWords(tile: ProgressTile) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Text(text = tile.name, style = MaterialTheme.typography.labelLarge, color = muted)
    Spacer(Modifier.height(4.dp))
    if (tile.empty != null) {
        Text(text = tile.empty, style = MaterialTheme.typography.bodyMedium, color = muted)
        return
    }
    tile.value?.let {
        HeroNumber(
            value = it,
            unit = tile.unit,
            size = HeroNumberSize.Metric,
            color = MaterialTheme.colorScheme.onSurface,
            animateChanges = false,
            modifier = Modifier.fullIntrinsicHeight()
        )
    }
    tile.status?.let {
        Text(
            text = it,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.SemiBold,
            color = toneColors(tile.tone).first
        )
    }
    tile.detail?.let { Text(text = it, style = MaterialTheme.typography.bodySmall, color = muted) }
}

@Composable
private fun TileLine(tile: ProgressTile, modifier: Modifier = Modifier, height: Dp) {
    val spark = tile.spark ?: return
    Sparkline(
        values = spark.values.map { it ?: Double.NaN },
        color = toneColors(tile.tone).second,
        contentDescription = "",
        modifier = modifier,
        band = spark.normal?.let { HorizontalBand(it.start, it.endInclusive, StrideTheme.colors.normalBand) },
        height = height
    )
}
