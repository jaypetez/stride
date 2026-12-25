package org.stride.feature.fitness

import android.content.res.Resources
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlin.math.abs
import org.stride.core.data.insights.DURABILITY_BLOCK_WEEKS
import org.stride.core.designsystem.chart.ChartMath
import org.stride.core.designsystem.chart.HorizontalBand
import org.stride.core.designsystem.chart.LineChart
import org.stride.core.designsystem.chart.LineSeries
import org.stride.core.designsystem.component.EmptyState
import org.stride.core.designsystem.component.SkeletonScreen
import org.stride.core.designsystem.component.StrideCard
import org.stride.core.designsystem.component.StrideTopAppBar
import org.stride.core.designsystem.theme.StrideTheme
import org.stride.core.navigation.ActivityDetailRoute
import org.stride.core.navigation.CoachRoute
import org.stride.core.navigation.LocalNavigator
import org.stride.core.navigation.MetricDetailRoute
import org.stride.core.science.run.DURABILITY_FADED_PCT
import org.stride.core.science.run.DURABILITY_HELD_PCT
import org.stride.core.science.run.DurabilityDirection
import org.stride.core.science.run.DurabilityPoint
import org.stride.core.science.run.DurabilityTrend
import org.stride.core.shared.metrics.MetricTone
import org.stride.core.ui.Format

internal const val DURABILITY_TAG = "metric.${MetricDetailRoute.DURABILITY}"

/** Left-out runs listed on the page, newest first. */
private const val MAX_LEFT_OUT = 5

@Composable
internal fun DurabilityFlow(modifier: Modifier = Modifier, viewModel: DurabilityViewModel = hiltViewModel()) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val navigator = LocalNavigator.current
    DurabilityScreen(
        state = state,
        onBack = { navigator.goBack() },
        onOpenRun = { navigator.navigate(ActivityDetailRoute(it)) },
        onAskCoach = { navigator.navigate(CoachRoute()) },
        onRetry = viewModel::retry,
        modifier = modifier
    )
}

/**
 * Long-run durability: how much pace per heartbeat was lost late in each comparable long run, where that is heading, the
 * runs that were left out and why, and how far to trust it. Few comparable runs are shown as they are, without a trend.
 */
@Composable
fun DurabilityScreen(
    state: DurabilityUiState,
    onBack: () -> Unit,
    onOpenRun: (Long) -> Unit,
    onAskCoach: () -> Unit,
    modifier: Modifier = Modifier,
    onRetry: () -> Unit = {}
) {
    Scaffold(
        modifier = modifier.testTag(DURABILITY_TAG),
        topBar = { StrideTopAppBar(title = stringResource(R.string.page_durability), onBack = onBack) }
    ) { padding ->
        val trend = state.trend
        when {
            state.loadFailed -> PageError(onRetry, Modifier.padding(padding))

            state.isLoading || trend == null -> SkeletonScreen(Modifier.padding(padding))

            trend.points.isEmpty() && trend.leftOut.isEmpty() -> EmptyState(
                title = stringResource(R.string.durability_empty),
                message = trend.text,
                modifier = Modifier.padding(padding)
            )

            else -> PageColumn(Modifier.padding(padding)) {
                var picked by remember(trend) { mutableStateOf<Int?>(null) }
                if (trend.points.isNotEmpty()) {
                    val shown = picked?.let(trend.points::getOrNull) ?: trend.points.last()
                    DurabilityHeadline(trend, shown)
                    DurabilityChart(trend.points, picked) { picked = it }
                }
                SectionTitle(stringResource(R.string.metric_section_means))
                Text(text = trend.text, style = MaterialTheme.typography.bodyLarge)
                RunList(trend, onOpenRun)
                SectionTitle(stringResource(R.string.metric_section_method))
                Text(
                    text = stringResource(R.string.durability_method, DURABILITY_BLOCK_WEEKS),
                    style = MaterialTheme.typography.bodyLarge
                )
                Text(text = stringResource(R.string.durability_limits), style = MaterialTheme.typography.bodyLarge)
                Text(text = trend.caveat, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                AskCoachButton(onAskCoach)
            }
        }
    }
}

@Composable
private fun DurabilityHeadline(trend: DurabilityTrend, point: DurabilityPoint) {
    val value = Format.number(abs(point.lossPct), 1)
    val word = durabilityWord(trend.direction)
    val detail = stringResource(
        if (point.lossPct <
            0
        ) {
            R.string.durability_gained_on
        } else {
            R.string.durability_lost_on
        },
        shortDate(point.date)
    )
    val spoken = listOf(stringResource(R.string.metric_spoken_percent, value), detail, word).joinToString(", ")
    val tone = if (trend.direction == DurabilityDirection.IMPROVING) MetricTone.ACCENT2 else MetricTone.NEUTRAL
    PageHeadline(value, stringResource(R.string.metric_unit_percent), word, toneColors(tone).first, detail, spoken)
}

/** One point per comparable run in date order; lower on the chart is more lost, so up is better. */
@Composable
private fun DurabilityChart(points: List<DurabilityPoint>, picked: Int?, onPick: (Int?) -> Unit) {
    val colors = StrideTheme.colors
    val resources = LocalResources.current
    val name = stringResource(R.string.durability_series)
    val losses = points.map { it.lossPct }
    val axis = ChartMath.scale(losses, listOf(0.0, DURABILITY_FADED_PCT), targetTicks = 3)
    val best = axis.min
    val worst = axis.max
    val bands = listOf(
        HorizontalBand(best, DURABILITY_HELD_PCT, colors.positive, stringResource(R.string.durability_held)),
        HorizontalBand(DURABILITY_HELD_PCT, DURABILITY_FADED_PCT, colors.neutral, stringResource(R.string.durability_some_fade)),
        HorizontalBand(DURABILITY_FADED_PCT, worst, colors.warning, stringResource(R.string.durability_faded))
    ).filter { it.from < it.to }
    LineChart(
        series = listOf(LineSeries(name, losses, colors.fitness)),
        contentDescription = pluralStringResource(R.plurals.durability_chart, points.size, points.size),
        xLabels = dateLabels(points.map { it.date }),
        bands = bands,
        invertY = true,
        showLegend = false,
        height = CHART_HEIGHT,
        selectedIndex = picked,
        onSelectedIndexChange = onPick,
        selectionLabel = { shortDate(points[it].date) },
        showBubble = false,
        yLabel = { "${Format.number(it, 0)}%" },
        stepValue = { resources.lossText(it) }
    )
}

/** "4.0% lost late on", or gained when the last third was the better one. */
private fun Resources.lossText(lossPct: Double): String =
    getString(if (lossPct < 0) R.string.durability_gained else R.string.durability_lost, Format.number(abs(lossPct), 1))

/** Every run behind the page: the compared ones with their loss, then the left-out ones with the reason. */
@Composable
private fun RunList(trend: DurabilityTrend, onOpenRun: (Long) -> Unit) {
    if (trend.points.isNotEmpty()) {
        StrideCard(title = stringResource(R.string.durability_compared)) {
            val resources = LocalResources.current
            trend.points.asReversed().forEach { p ->
                RunRow(shortDate(p.date), resources.lossText(p.lossPct), p.activityId, onOpenRun)
            }
        }
    }
    if (trend.leftOut.isNotEmpty()) {
        StrideCard(
            title = stringResource(R.string.durability_left_out),
            subtitle = pluralStringResource(R.plurals.durability_left_out_count, trend.leftOut.size, trend.leftOut.size)
        ) {
            trend.leftOut.takeLast(MAX_LEFT_OUT).asReversed().forEach {
                RunRow(shortDate(it.date), it.reason.text, it.activityId, onOpenRun)
            }
        }
    }
}

@Composable
private fun RunRow(date: String, text: String, activityId: String, onOpenRun: (Long) -> Unit) {
    val id = activityId.toLongOrNull()
    val press = if (id == null) {
        Modifier
    } else {
        Modifier.clickable(onClickLabel = stringResource(R.string.open_run), role = Role.Button) { onOpenRun(id) }
    }
    Row(
        modifier = press.fillMaxWidth().heightIn(min = 48.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Column(modifier = Modifier.weight(1f).padding(vertical = 4.dp)) {
            Text(text = date, style = MaterialTheme.typography.titleSmall)
            Text(text = text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (id != null) {
            Icon(
                imageVector = Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary
            )
        }
    }
}
