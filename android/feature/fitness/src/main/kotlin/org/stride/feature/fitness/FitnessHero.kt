package org.stride.feature.fitness

import androidx.annotation.StringRes
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import org.stride.core.designsystem.component.HeroNumber
import org.stride.core.designsystem.component.HeroNumberSize
import org.stride.core.designsystem.component.StrideHero
import org.stride.core.designsystem.theme.HeroTone
import org.stride.core.designsystem.theme.StrideTheme
import org.stride.core.model.UnitSystem
import org.stride.core.shared.metrics.METRIC_EMPTY_TEXT
import org.stride.core.shared.metrics.MetricId
import org.stride.core.shared.metrics.MetricTile
import org.stride.core.shared.metrics.SeasonPoint
import org.stride.core.shared.metrics.metricStatusWord
import org.stride.core.ui.Format

/** The three numbers of the hero, in the order the sentence uses them. */
internal val HERO_METRICS = listOf(MetricId.FITNESS, MetricId.FATIGUE, MetricId.FORM)

/** A headline and one sentence; [resting] is the sentence without advice. */
private class FormMeaning(@StringRes val title: Int, @StringRes val means: Int, @StringRes val resting: Int)

/** What form's status means for the runner. */
private fun formMeaning(statusKey: String?): FormMeaning? = when (statusKey) {
    "fresh" -> FormMeaning(R.string.hero_form_fresh, R.string.hero_form_fresh_means, R.string.hero_form_fresh_resting)
    "neutral" -> FormMeaning(R.string.hero_form_neutral, R.string.hero_form_neutral_means, R.string.hero_form_neutral_resting)
    "optimal" -> FormMeaning(R.string.hero_form_building, R.string.hero_form_building_means, R.string.hero_form_building_resting)
    "overreaching" -> FormMeaning(R.string.hero_form_tired, R.string.hero_form_tired_means, R.string.hero_form_tired_resting)
    else -> null
}

/**
 * The hub's hero: what fitness, fatigue and form say today in one sentence, their last three months in one chart, and
 * the three numbers, each opening its page. Scrubbing the chart moves the numbers, not the sentence, to that day. While
 * a check-in rests today ([resting]) the sentence gives no advice.
 */
@Composable
internal fun FitnessHero(
    tiles: Map<MetricId, MetricTile>,
    season: List<SeasonPoint>,
    units: UnitSystem,
    onOpen: (MetricTile) -> Unit,
    modifier: Modifier = Modifier,
    initialPick: Int? = null,
    resting: Boolean = false
) {
    val form = tiles[MetricId.FORM] ?: return
    var picked by remember(season) { mutableStateOf(initialPick) }
    val day = picked?.let(season::getOrNull)
    val meaning = formMeaning(form.statusKey)
    val reason = form.emptyReason?.let { METRIC_EMPTY_TEXT[it] }
    StrideHero(
        modifier = modifier,
        tone = when {
            meaning == null -> HeroTone.Calm
            form.statusKey == "overreaching" -> HeroTone.Caution
            else -> HeroTone.Go
        },
        tag = if (meaning != null) stringResource(R.string.hero_today) else null,
        title = stringResource(meaning?.title ?: R.string.hero_empty),
        supporting = meaning?.let { stringResource(if (resting) it.resting else it.means) } ?: reason,
        visual = if (season.size < 2) {
            null
        } else {
            {
                val now = season.last()
                val dayText = stringResource(R.string.hero_chart_day)
                SeasonChart(
                    points = season,
                    picked = picked,
                    onPick = { picked = it },
                    labels = SeasonLabels(
                        start = shortDate(season.first().date),
                        lines = stringResource(R.string.metric_trend),
                        end = stringResource(R.string.hero_today),
                        picked = day?.let { shortDate(it.date) },
                        spokenDay = { i ->
                            season[i].let { dayText.format(shortDate(it.date), whole(it.fitness), whole(it.fatigue), whole(it.form)) }
                        }
                    ),
                    description = stringResource(
                        R.string.hero_chart_description,
                        shortDate(season.first().date),
                        shortDate(now.date),
                        whole(season.first().fitness),
                        whole(now.fitness),
                        whole(now.fatigue)
                    )
                )
            }
        }
    ) {
        HeroStats(tiles, day, units, onOpen)
    }
}

@Composable
private fun HeroStats(tiles: Map<MetricId, MetricTile>, day: SeasonPoint?, units: UnitSystem, onOpen: (MetricTile) -> Unit) {
    val stacked = LocalDensity.current.fontScale >= ONE_COLUMN_FONT_SCALE
    val shown = HERO_METRICS.mapNotNull(tiles::get)
    val onDay = { id: MetricId ->
        day?.let {
            when (id) {
                MetricId.FITNESS -> it.fitness
                MetricId.FATIGUE -> it.fatigue
                else -> it.form
            }
        }
    }
    if (stacked) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            shown.forEach { HeroStat(it, onDay(it.id), units, { onOpen(it) }, Modifier.fillMaxWidth()) }
        }
    } else {
        Row(modifier = Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            shown.forEach { HeroStat(it, onDay(it.id), units, { onOpen(it) }, Modifier.weight(1f).fillMaxHeight()) }
        }
    }
}

/** One number of the hero, pressable: its line key and name, the value (of [dayValue]'s day while scrubbing) and its word. */
@Composable
private fun HeroStat(tile: MetricTile, dayValue: Double?, units: UnitSystem, onOpen: () -> Unit, modifier: Modifier = Modifier) {
    val text = metricTileText(tile, units, null)
    val label = text.spoken(stringResource(R.string.metric_tile_no_data))
    val opens = stringResource(R.string.metric_opens_details)
    val tag = tileTag(tile)
    val value = (dayValue ?: tile.value)?.let { metricValueText(tile.id, it, units).text }
    val colors = StrideTheme.colors
    Surface(
        onClick = onOpen,
        modifier = modifier.clearAndSetSemantics {
            contentDescription = label
            role = Role.Button
            testTag = tag
            onClick(label = opens) {
                onOpen()
                true
            }
        },
        shape = MaterialTheme.shapes.medium,
        color = Color.Black.copy(alpha = 0.24f),
        contentColor = colors.onHero
    ) {
        Column(modifier = Modifier.heightIn(min = 48.dp).padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                LineKey(tile.id)
                Text(text = text.name, style = MaterialTheme.typography.labelMedium, color = colors.onHeroMuted)
            }
            HeroNumber(
                value = value ?: NO_VALUE,
                size = HeroNumberSize.Metric,
                animateChanges = false,
                modifier = Modifier.fullIntrinsicHeight()
            )
            // The word belongs to today, so it steps back while another day is picked.
            Text(
                text = metricStatusWord(tile.id, tile.statusKey).orEmpty(),
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = if (dayValue == null) colors.onHero else Color.Transparent
            )
        }
    }
}

/** How the chart draws this number: solid line, dashed line, or the shaded space between them. */
@Composable
private fun LineKey(id: MetricId) {
    val colors = StrideTheme.colors
    Canvas(Modifier.width(14.dp).height(10.dp)) {
        val y = size.height / 2
        when (id) {
            MetricId.FITNESS -> drawLine(colors.onHero, Offset(0f, y), Offset(size.width, y), 3.dp.toPx())

            MetricId.FATIGUE -> drawLine(
                colors.onHeroMuted,
                Offset(0f, y),
                Offset(size.width, y),
                2.dp.toPx(),
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 3.dp.toPx()))
            )

            else -> drawRect(colors.onHero.copy(alpha = 0.45f))
        }
    }
}

internal const val NO_VALUE = "–"

private fun whole(value: Double): String = Format.number(value, 0)
