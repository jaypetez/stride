package org.stride.feature.fitness

import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.stride.core.data.insights.RunningLoadInsights
import org.stride.core.designsystem.chart.StackedBar
import org.stride.core.designsystem.chart.StackedBarChart
import org.stride.core.designsystem.component.EmptyState
import org.stride.core.designsystem.component.SkeletonScreen
import org.stride.core.designsystem.component.StrideCard
import org.stride.core.designsystem.component.StrideTopAppBar
import org.stride.core.designsystem.theme.StrideTheme
import org.stride.core.navigation.CoachRoute
import org.stride.core.navigation.LocalNavigator
import org.stride.core.navigation.MethodsRoute
import org.stride.core.navigation.MetricDetailRoute
import org.stride.core.science.plan.RUN_SPIKE_EVIDENCE
import org.stride.core.science.pmc.LoadOverview
import org.stride.core.science.pmc.RUNNING_LOAD_TEXT
import org.stride.core.science.pmc.TOTAL_LOAD_TEXT
import org.stride.core.shared.metrics.METRIC_EMPTY_TEXT
import org.stride.core.shared.metrics.MetricEmptyReason
import org.stride.core.shared.metrics.MetricId
import org.stride.core.shared.metrics.MetricRange
import org.stride.core.shared.metrics.WeekLoadSplit
import org.stride.core.ui.Format

/** The Methods page's section on the two load series. */
private const val LOAD_SERIES_ANCHOR = "load-series"

internal const val RUNNING_LOAD_TAG = "metric.${MetricDetailRoute.RUNNING_LOAD}"

@Composable
internal fun RunningLoadFlow(modifier: Modifier = Modifier, viewModel: RunningLoadViewModel = hiltViewModel()) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val navigator = LocalNavigator.current
    RunningLoadScreen(
        state = state,
        onBack = { navigator.goBack() },
        onSelectRange = viewModel::selectRange,
        onOpenMethods = { navigator.navigate(MethodsRoute(it)) },
        // The coach's facts about load are those of the load ratio.
        onAskCoach = { navigator.navigate(CoachRoute(metricId = MetricId.LOAD_RATIO.wire)) },
        onRetry = viewModel::retry,
        modifier = modifier
    )
}

/** Running load beside total load: this week in words, the weeks as bars, how running compares with usual, and any jump. */
@Composable
fun RunningLoadScreen(
    state: RunningLoadUiState,
    onBack: () -> Unit,
    onSelectRange: (MetricRange) -> Unit,
    onOpenMethods: (String) -> Unit,
    onAskCoach: () -> Unit,
    modifier: Modifier = Modifier,
    onRetry: () -> Unit = {},
    initialPick: Int? = null
) {
    Scaffold(
        modifier = modifier.testTag(RUNNING_LOAD_TAG),
        topBar = { StrideTopAppBar(title = stringResource(R.string.page_running_load), onBack = onBack) }
    ) { padding ->
        val load = state.load
        val overview = load?.overview
        when {
            state.loadFailed -> PageError(onRetry, Modifier.padding(padding))

            state.isLoading || load == null -> SkeletonScreen(Modifier.padding(padding))

            overview == null -> EmptyState(
                title = stringResource(R.string.running_load_empty),
                message = METRIC_EMPTY_TEXT.getValue(MetricEmptyReason.NO_ACTIVITIES),
                modifier = Modifier.padding(padding)
            )

            else -> PageColumn(Modifier.padding(padding)) {
                var picked by remember(load.weeks) { mutableStateOf(initialPick) }
                RunningHeadline(overview, picked?.let(load.weeks::getOrNull))
                RangeSwitch(MetricDetailRoute.RUNNING_LOAD, state.range, onSelectRange)
                WeekBars(load.weeks, picked) { picked = it }
                SectionTitle(stringResource(R.string.metric_section_means))
                Text(text = overview.sentence, style = MaterialTheme.typography.bodyLarge)
                RatioText(overview)
                SpikeCard(load)
                MethodSection("$TOTAL_LOAD_TEXT $RUNNING_LOAD_TEXT", LOAD_SERIES_ANCHOR, onOpenMethods)
                Text(text = stringResource(R.string.running_load_not_converted), style = MaterialTheme.typography.bodyLarge)
                AskCoachButton(onAskCoach)
            }
        }
    }
}

@Composable
private fun RunningHeadline(overview: LoadOverview, week: WeekLoadSplit?) {
    val (word, tone) = ratioStatus(overview.runningRatio?.flag)
    val now = Format.number(overview.running7, 0)
    val ofTotal = stringResource(R.string.running_load_of_total, Format.number(overview.total7, 0))
    val spoken = listOfNotNull(stringResource(R.string.page_running_load), now, word, ofTotal).joinToString(", ")
    if (week == null) {
        PageHeadline(now, null, word, toneColors(tone).first, ofTotal, spoken)
    } else {
        PageHeadline(
            value = Format.number(week.running, 0),
            unit = null,
            status = stringResource(R.string.date_range, shortDate(week.from), shortDate(week.to)),
            statusColor = MaterialTheme.colorScheme.onSurface,
            detail = stringResource(R.string.running_load_of_total_week, Format.number(week.total, 0)),
            spoken = spoken
        )
    }
}

@Composable
private fun WeekBars(weeks: List<WeekLoadSplit>, picked: Int?, onPick: (Int?) -> Unit) {
    if (weeks.isEmpty()) return
    val colors = StrideTheme.colors
    StackedBarChart(
        bars = weeks.map { StackedBar(shortDate(it.to), listOf(it.running, it.other)) },
        segmentColors = listOf(colors.fitness, colors.neutral),
        segmentNames = listOf(stringResource(R.string.running_load_running), stringResource(R.string.running_load_other)),
        contentDescription = pluralStringResource(R.plurals.running_load_chart, weeks.size, weeks.size),
        labelEvery = labelEvery(weeks.size),
        height = CHART_HEIGHT,
        selectedIndex = picked,
        onSelectedIndexChange = onPick,
        showBubble = false,
        yLabel = { Format.number(it, 0) }
    )
}

/** This week's running against the usual, when the engine has enough weeks to say. */
@Composable
private fun RatioText(overview: LoadOverview) {
    val ratio = overview.runningRatio
    val value = ratio?.acwr
    val word = ratioStatus(ratio?.flag).first
    val text = if (value == null || word == null) {
        stringResource(R.string.running_load_no_ratio)
    } else {
        stringResource(R.string.running_load_ratio, Format.number(value, 2), word.lowercase())
    }
    Text(text = text, style = MaterialTheme.typography.bodyLarge)
}

/** The longest-run check of the last week: what jumped, or that nothing did, and what the evidence is worth. */
@Composable
private fun SpikeCard(load: RunningLoadInsights) {
    StrideCard(title = stringResource(R.string.running_load_spike_title)) {
        val spike = load.spike
        Text(
            text = spike?.word ?: stringResource(R.string.running_load_no_spike),
            style = MaterialTheme.typography.titleSmall,
            color = if (spike != null) StrideTheme.colors.warning else MaterialTheme.colorScheme.onSurface
        )
        Text(
            text = spike?.sentence ?: stringResource(R.string.running_load_no_spike_means),
            style = MaterialTheme.typography.bodyMedium
        )
        Text(
            text = RUN_SPIKE_EVIDENCE,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}
