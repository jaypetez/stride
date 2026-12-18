package org.stride.feature.fitness

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import org.stride.core.data.insights.FitnessInsights
import org.stride.core.data.insights.POLARIZED_EASY_TARGET_PCT
import org.stride.core.data.insights.WeeklyZones
import org.stride.core.designsystem.chart.AxisLabel
import org.stride.core.designsystem.chart.LineChart
import org.stride.core.designsystem.chart.LineSeries
import org.stride.core.designsystem.chart.StackedBar
import org.stride.core.designsystem.chart.StackedBarChart
import org.stride.core.designsystem.chart.ThresholdLine
import org.stride.core.designsystem.component.StrideCard
import org.stride.core.designsystem.theme.StrideTheme
import org.stride.core.model.DailyLoadPoint
import org.stride.core.science.model.HrZone
import org.stride.core.science.model.PaceZone
import org.stride.core.ui.Format
import org.stride.core.ui.LocalUnitSystem

/** Fitness, fatigue and form over [window] (MVP-016): the form, fitness and fatigue pages reuse it under their chart. */
@Composable
internal fun PmcCard(window: List<DailyLoadPoint>, rampRatePerWeek: Double?, modifier: Modifier = Modifier) {
    val colors = StrideTheme.colors
    val latest = window.lastOrNull()
    StrideCard(
        modifier = modifier,
        title = stringResource(R.string.fitness_pmc_title),
        subtitle = rampRatePerWeek?.let { stringResource(R.string.fitness_pmc_ramp, Format.signed(it, 1)) }
    ) {
        LineChart(
            series = listOf(
                LineSeries(
                    stringResource(R.string.fitness_ctl),
                    window.map {
                        it.ctl
                    },
                    colors.fitness,
                    latest?.let { Format.number(it.ctl, 0) }
                ),
                LineSeries(
                    stringResource(R.string.fitness_atl),
                    window.map {
                        it.atl
                    },
                    colors.fatigue,
                    latest?.let { Format.number(it.atl, 0) }
                ),
                LineSeries(stringResource(R.string.fitness_tsb), window.map { it.tsb }, colors.form, latest?.let { Format.signed(it.tsb) })
            ),
            contentDescription = latest?.let {
                pluralStringResource(
                    R.plurals.fitness_pmc_description,
                    window.size,
                    window.size,
                    Format.number(it.ctl, 0),
                    Format.number(it.atl, 0),
                    Format.signed(it.tsb)
                )
            } ?: stringResource(R.string.fitness_pmc_no_data),
            xLabels = dateLabels(window.map { it.date }),
            zeroLine = true
        )
        Text(
            text = stringResource(R.string.fitness_pmc_explanation),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

/** The weekly easy/moderate/hard split (MVP-016), under the intensity page's chart. */
@Composable
internal fun ZonesCard(weeks: List<WeeklyZones>, modifier: Modifier = Modifier) {
    val colors = StrideTheme.colors
    val latest = weeks.last().distribution
    StrideCard(
        modifier = modifier,
        title = stringResource(R.string.fitness_intensity_title),
        subtitle = stringResource(
            R.string.fitness_intensity_subtitle,
            Format.number(latest.easyPct, 0),
            Format.number(POLARIZED_EASY_TARGET_PCT, 0)
        )
    ) {
        StackedBarChart(
            bars = weeks.map { w ->
                StackedBar(shortDate(w.weekStart), listOf(w.distribution.easyPct, w.distribution.moderatePct, w.distribution.hardPct))
            },
            segmentColors = listOf(colors.zone2, colors.zone3, colors.zone5),
            segmentNames = listOf(
                stringResource(R.string.fitness_easy),
                stringResource(R.string.fitness_moderate),
                stringResource(R.string.fitness_hard)
            ),
            contentDescription = pluralStringResource(
                R.plurals.fitness_intensity_description,
                weeks.size,
                weeks.size,
                Format.number(latest.easyPct, 0),
                Format.number(latest.moderatePct, 0),
                Format.number(latest.hardPct, 0)
            ),
            maxValue = 100.0,
            target = ThresholdLine(POLARIZED_EASY_TARGET_PCT, colors.positive, "80/20"),
            labelEvery = if (weeks.size > 6) 2 else 1,
            yLabel = { "${it.toInt()}%" }
        )
    }
}

/** Zone tables: HR zones under the intensity page, pace zones under the training-paces page. */
@Composable
internal fun ZoneTablesCard(insights: FitnessInsights, modifier: Modifier = Modifier, showHr: Boolean = true, showPace: Boolean = true) {
    val hr = showHr && insights.hrZones.isNotEmpty()
    val pace = showPace && insights.paceZones.isNotEmpty()
    if (!hr && !pace) return
    val units = LocalUnitSystem.current
    val zoneColors = StrideTheme.colors.zones
    StrideCard(modifier = modifier, title = stringResource(R.string.fitness_zones_title)) {
        if (hr) {
            Text(text = stringResource(R.string.fitness_zones_hr), style = MaterialTheme.typography.titleSmall)
            insights.hrZones.forEach { z: HrZone ->
                val range = stringResource(R.string.fitness_range_between, Format.number(z.minBpm, 0), Format.number(z.maxBpm, 0))
                ZoneRow(stringResource(R.string.fitness_zone_short, z.zone), z.name, range, zoneColors[(z.zone - 1).coerceIn(0, 4)])
            }
        }
        if (pace) {
            Text(text = stringResource(R.string.fitness_zones_pace, Format.paceUnit(units)), style = MaterialTheme.typography.titleSmall)
            insights.paceZones.forEach { z: PaceZone ->
                val slow = Format.pace(z.minSpeedMps, units)
                val fast = Format.pace(z.maxSpeedMps, units)
                val range = if (z.minSpeedMps <= MIN_SPEED) {
                    stringResource(R.string.fitness_slower_than, fast)
                } else {
                    stringResource(R.string.fitness_range_between, slow, fast)
                }
                ZoneRow(z.label.name, z.name, range, zoneColors[(z.zone - 1).coerceIn(0, 4)])
            }
        }
    }
}

@Composable
private fun ZoneRow(tag: String, name: String, range: String, color: androidx.compose.ui.graphics.Color, modifier: Modifier = Modifier) {
    Row(modifier = modifier.fillMaxWidth()) {
        Text(text = tag, style = MaterialTheme.typography.labelLarge, color = color, modifier = Modifier.weight(0.5f))
        Text(text = name, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1.2f))
        Text(text = range, style = MaterialTheme.typography.bodyMedium)
    }
}

private const val MIN_SPEED = 0.05

internal fun shortDate(iso: String): String = Format.shortDate(iso)

/** Four evenly spaced date labels. */
internal fun dateLabels(dates: List<String>): List<AxisLabel> {
    if (dates.isEmpty()) return emptyList()
    val last = dates.lastIndex
    return listOf(0, last / 3, 2 * last / 3, last).distinct().map { AxisLabel(it, shortDate(dates[it])) }
}
