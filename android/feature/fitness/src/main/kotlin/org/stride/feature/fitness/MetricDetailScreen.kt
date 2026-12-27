package org.stride.feature.fitness

import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.stride.core.data.insights.ACWR_SPIKE
import org.stride.core.data.insights.FRESH_MIN_TSB
import org.stride.core.data.insights.FitnessInsights
import org.stride.core.data.insights.NEUTRAL_MIN_TSB
import org.stride.core.data.insights.PRODUCTIVE_MIN_TSB
import org.stride.core.designsystem.chart.ChartMath
import org.stride.core.designsystem.chart.HorizontalBand
import org.stride.core.designsystem.chart.LineChart
import org.stride.core.designsystem.chart.LineSeries
import org.stride.core.designsystem.chart.StackedBar
import org.stride.core.designsystem.chart.StackedBarChart
import org.stride.core.designsystem.chart.ThresholdLine
import org.stride.core.designsystem.component.ErrorState
import org.stride.core.designsystem.component.SkeletonScreen
import org.stride.core.designsystem.component.StrideTopAppBar
import org.stride.core.designsystem.theme.StrideTheme
import org.stride.core.model.UnitSystem
import org.stride.core.navigation.CoachRoute
import org.stride.core.navigation.LocalNavigator
import org.stride.core.navigation.MethodsRoute
import org.stride.core.navigation.MetricDetailRoute
import org.stride.core.navigation.WeekRoute
import org.stride.core.science.plan.WeeksOnPlan
import org.stride.core.shared.metrics.METRIC_EMPTY_TEXT
import org.stride.core.shared.metrics.MetricDetail
import org.stride.core.shared.metrics.MetricId
import org.stride.core.shared.metrics.MetricRange
import org.stride.core.shared.metrics.MetricSeriesPoint
import org.stride.core.shared.metrics.MetricTile
import org.stride.core.shared.metrics.MetricUnit
import org.stride.core.shared.metrics.metricDefinition
import org.stride.core.shared.metrics.metricMethod
import org.stride.core.shared.metrics.metricStatusWord
import org.stride.core.shared.metrics.stopped
import org.stride.core.ui.Format
import org.stride.core.ui.LocalUnitSystem

/** The page of a `MetricDetailRoute`: one of the engine's metrics, or one of the two extra pages. */
@Composable
fun MetricDetailFlow(metricId: String, modifier: Modifier = Modifier) = when (metricId) {
    MetricDetailRoute.RUNNING_LOAD -> RunningLoadFlow(modifier)
    MetricDetailRoute.DURABILITY -> DurabilityFlow(modifier)
    else -> MetricFlow(metricId, modifier)
}

@Composable
private fun MetricFlow(metricId: String, modifier: Modifier = Modifier) {
    val viewModel = hiltViewModel<MetricDetailViewModel, MetricDetailViewModel.Factory>(
        key = "metric-$metricId",
        creationCallback = { it.create(metricId) }
    )
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val navigator = LocalNavigator.current
    MetricDetailScreen(
        state = state,
        onBack = { navigator.goBack() },
        onSelectRange = viewModel::selectRange,
        onOpenMetric = { navigator.navigate(MetricDetailRoute(it.id.wire)) },
        onOpenMethods = { navigator.navigate(MethodsRoute(it)) },
        // The coach gets this metric's engine facts (NAV-022).
        onAskCoach = { navigator.navigate(CoachRoute(metricId = metricId)) },
        onOpenWeek = { navigator.navigate(WeekRoute(it)) },
        onOpenRunningLoad = { navigator.navigate(MetricDetailRoute(MetricDetailRoute.RUNNING_LOAD)) },
        onRetry = viewModel::retry,
        modifier = modifier
    )
}

/**
 * One metric's page (NAV-020, docs/design/progress.md §3): the headline as on the tile, one chart for the chosen range
 * that moves the headline while a day is picked, "What it means" from the engine's template, how Stride works it out
 * with a link to the Methods page (hidden without an anchor), the cards that belong to the metric, related tiles and
 * "Ask the coach about this". With a plan the streak's page is about the weeks on plan (#1114).
 */
@Composable
fun MetricDetailScreen(
    state: MetricDetailUiState,
    onBack: () -> Unit,
    onSelectRange: (MetricRange) -> Unit,
    onOpenMetric: (MetricTile) -> Unit,
    onOpenMethods: (String) -> Unit,
    onAskCoach: () -> Unit,
    modifier: Modifier = Modifier,
    onRetry: () -> Unit = {},
    onOpenWeek: (String) -> Unit = {},
    onOpenRunningLoad: () -> Unit = {},
    initialPick: Int? = null
) {
    val metric = state.metric
    val weeks = weeksOnPlanText(state.weeksOnPlan).takeIf { metric == MetricId.STREAK }
    val title = when {
        metric == null -> stringResource(R.string.fitness_title)
        weeks != null -> stringResource(R.string.weeks_on_plan)
        else -> metricName(metric, state.predictionDistanceM)
    }
    CompositionLocalProvider(LocalUnitSystem provides state.units) {
        Scaffold(modifier = modifier, topBar = { StrideTopAppBar(title = title, onBack = onBack) }) { padding ->
            val detail = state.detail
            when {
                metric == null -> ErrorState(
                    message = stringResource(R.string.metric_not_found),
                    retryLabel = null,
                    modifier = Modifier.padding(padding)
                )

                state.loadFailed -> PageError(onRetry, Modifier.padding(padding))

                state.isLoading || detail == null -> SkeletonScreen(modifier = Modifier.padding(padding))

                weeks != null -> PageColumn(Modifier.padding(padding).testTag("metric.${metric.wire}")) {
                    PageHeadline(weeks.value, weeks.unit, weeks.caption, MaterialTheme.colorScheme.onSurface, weeks.total, weeks.spoken)
                    MethodSection(stringResource(R.string.weeks_on_plan_method), WEEKS_ON_PLAN_ANCHOR, onOpenMethods)
                    // The headline is the streak: the calendar does not say it again.
                    state.fitness?.let { FitnessCardsFor(metric, it, null, onOpenWeek) }
                    RelatedMetrics(state, onOpenMetric)
                }

                else -> PageColumn(Modifier.padding(padding).testTag("metric.${metric.wire}")) {
                    var picked by remember(detail) { mutableStateOf(initialPick) }
                    Headline(detail, state, picked?.let(detail.series::getOrNull))
                    // Nothing to look back over while the headline says that training is stopped.
                    if (!detail.headline.stopped) RangeSwitch(metric.wire, state.range, onSelectRange)
                    MetricChart(state, detail, title, picked) { picked = it }
                    // Without readings the headline has already said why.
                    state.explanation?.takeIf { it != METRIC_EMPTY_TEXT[detail.headline.emptyReason] }?.let {
                        SectionTitle(stringResource(R.string.metric_section_means))
                        Text(text = it, style = MaterialTheme.typography.bodyLarge)
                    }
                    if (metric == MetricId.LOAD_RATIO || metric == MetricId.FATIGUE) {
                        InlineLink(stringResource(R.string.metric_see_running_load), onOpenRunningLoad)
                    }
                    state.fitness?.let { FitnessCardsFor(metric, it, state.weeksOnPlan, onOpenWeek) }
                    MethodSection(metricMethod(detail), detail.methodsAnchor, onOpenMethods)
                    RelatedMetrics(state, onOpenMetric)
                    AskCoachButton(onAskCoach)
                }
            }
        }
    }
}

@Composable
private fun RelatedMetrics(state: MetricDetailUiState, onOpen: (MetricTile) -> Unit) {
    if (state.related.isEmpty()) return
    SectionTitle(stringResource(R.string.metric_section_related))
    MetricTileGrid(
        tiles = state.related,
        units = state.units,
        predictionDistanceM = state.predictionDistanceM,
        onOpen = onOpen,
        sparks = state.sparks
    )
}

/** The headline: the tile's parts at the larger size, or the [day] picked on the chart with its date. */
@Composable
private fun Headline(detail: MetricDetail, state: MetricDetailUiState, day: MetricSeriesPoint?) {
    val text = metricTileText(detail.headline, state.units, state.predictionDistanceM)
    if (text.empty != null) {
        EmptyReason(text.empty)
        return
    }
    val spoken = text.spoken(stringResource(R.string.metric_tile_no_data))
    val shown = if (day == null) text.value else day.value?.let { metricValueText(detail.id, it, state.units) }
    PageHeadline(
        value = shown?.text ?: NO_VALUE,
        unit = shown?.unit,
        status = if (day == null) text.status else shortDate(day.date),
        statusColor = if (day == null) toneColors(detail.headline.tone).first else MaterialTheme.colorScheme.onSurface,
        detail = if (day == null) text.change?.first else stringResource(R.string.metric_picked_day),
        spoken = spoken
    )
}

/** The metric's chart: weekly distance as bars, everything else as a line over what is normal or aimed for. */
@Composable
private fun MetricChart(state: MetricDetailUiState, detail: MetricDetail, name: String, picked: Int?, onPick: (Int?) -> Unit) {
    val values = detail.series.map { it.value ?: Double.NaN }
    // The headline already says why there is nothing to draw.
    if (values.none { it.isFinite() }) return
    val unit = metricDefinition(detail.id).unit
    val yLabel = { v: Double -> axisLabel(unit, v, state.units) }
    val resources = LocalResources.current
    // Stepping reads the headline's words, not the axis's rounded ones.
    val stepValue = { v: Double -> resources.metricValueText(detail.id, v, state.units).spoken }
    val rangeSpoken = stringResource(rangeLabelRes(state.range).second)
    val description = pluralStringResource(R.plurals.metric_chart_description, values.size, name, rangeSpoken, values.size)
    if (detail.id == MetricId.WEEKLY_VOLUME) {
        StackedBarChart(
            bars = detail.series.map { StackedBar(shortDate(it.date), listOf(it.value ?: 0.0)) },
            segmentColors = listOf(StrideTheme.colors.fitness),
            segmentNames = listOf(name),
            contentDescription = description,
            labelEvery = labelEvery(values.size),
            height = CHART_HEIGHT,
            selectedIndex = picked,
            onSelectedIndexChange = onPick,
            showBubble = false,
            yLabel = yLabel,
            stepValue = stepValue
        )
        return
    }
    val color = seriesColor(detail.id)
    val trend = state.trend
    LineChart(
        series = if (trend == null) {
            listOf(LineSeries(name, values, color))
        } else {
            listOf(
                LineSeries(stringResource(R.string.metric_trend), trend.map { it.value ?: Double.NaN }, color),
                LineSeries(stringResource(R.string.metric_each_day), values, StrideTheme.colors.neutral, faint = true),
                // The headline's number, which the average is not.
                LineSeries(stringResource(R.string.metric_latest_day), latestOnly(values), MaterialTheme.colorScheme.onSurface)
            )
        },
        contentDescription = description,
        xLabels = dateLabels(detail.series.map { it.date }),
        bands = if (detail.id == MetricId.FORM) formBands(values) else normalBand(state, detail.id),
        thresholds = targets(detail),
        zeroLine = detail.id == MetricId.FORM,
        invertY = unit == MetricUnit.SECONDS || unit == MetricUnit.SEC_PER_KM,
        showLegend = trend != null,
        directLabels = false,
        height = CHART_HEIGHT,
        selectedIndex = picked,
        onSelectedIndexChange = onPick,
        selectionLabel = { shortDate(detail.series[it].date) },
        showBubble = false,
        yLabel = yLabel,
        stepValue = stepValue
    )
}

@Composable
private fun seriesColor(id: MetricId): Color = with(StrideTheme.colors) {
    when (id) {
        MetricId.FORM, MetricId.STREAK -> form
        MetricId.FATIGUE, MetricId.RESTING_HR -> fatigue
        MetricId.INTENSITY -> zone2
        else -> fitness
    }
}

/** [values] with only the last reading left: a dot of its own on the chart. */
internal fun latestOnly(values: List<Double>): List<Double> {
    val last = values.indexOfLast { it.isFinite() }
    return values.mapIndexed { i, v -> if (i == last) v else Double.NaN }
}

/** The normal range, named as the runner knows it. */
@Composable
private fun normalBand(state: MetricDetailUiState, id: MetricId): List<HorizontalBand> {
    val name = stringResource(if (id == MetricId.LOAD_RATIO) R.string.fitness_acwr_sweet_spot else R.string.fitness_rhr_band)
    return listOfNotNull(state.normal?.let { HorizontalBand(it.start, it.endInclusive, StrideTheme.colors.normalBand, name) })
}

/** Form's zones, each cut to the chart's axis, with the engine's status words. */
@Composable
private fun formBands(values: List<Double>): List<HorizontalBand> {
    val colors = StrideTheme.colors
    val shown = values.filter { it.isFinite() }
    // To the edges of the plot, so no zone stops half way.
    val axis = ChartMath.scale(shown, listOf(0.0), targetTicks = 3)
    val low = axis.min
    val high = axis.max
    return listOf(
        HorizontalBand(FRESH_MIN_TSB, high, colors.fresh, metricStatusWord(MetricId.FORM, "fresh")),
        HorizontalBand(NEUTRAL_MIN_TSB, FRESH_MIN_TSB, colors.neutral, metricStatusWord(MetricId.FORM, "neutral")),
        HorizontalBand(PRODUCTIVE_MIN_TSB, NEUTRAL_MIN_TSB, colors.productive, metricStatusWord(MetricId.FORM, "optimal")),
        HorizontalBand(low, PRODUCTIVE_MIN_TSB, colors.overreaching, metricStatusWord(MetricId.FORM, "overreaching"))
    ).map { it.copy(from = it.from.coerceAtLeast(low), to = it.to.coerceAtMost(high)) }.filter { it.from < it.to }
}

/** The lines the metric aims at or stays under. */
@Composable
private fun targets(detail: MetricDetail): List<ThresholdLine> {
    val colors = StrideTheme.colors
    val ev = detail.explanationValues
    return when (detail.id) {
        MetricId.LOAD_RATIO -> listOf(ThresholdLine(ACWR_SPIKE, colors.overreaching, stringResource(R.string.fitness_acwr_spike)))

        MetricId.RESTING_HR -> listOfNotNull(
            ev["baseline"]?.let { ThresholdLine(it, colors.neutral, stringResource(R.string.fitness_rhr_baseline)) }
        )

        MetricId.SLEEP -> listOfNotNull(ev["target"]?.let { ThresholdLine(it, colors.positive, stringResource(R.string.metric_target)) })

        MetricId.INTENSITY -> listOfNotNull(
            ev["targetPct"]?.let { ThresholdLine(it, colors.positive, stringResource(R.string.metric_target)) }
        )

        else -> emptyList()
    }
}

/** A y-axis tick in the metric's unit. */
private fun axisLabel(unit: MetricUnit, v: Double, units: UnitSystem): String = when (unit) {
    MetricUnit.SECONDS -> Format.duration(v)
    MetricUnit.SEC_PER_KM -> Format.paceFromSecPerKm(v, units)
    MetricUnit.KM -> Format.distance(v * METRES_PER_KM, units, 0)
    MetricUnit.RATIO, MetricUnit.HOURS -> Format.number(v, 1)
    else -> Format.number(v, 0)
}

private const val METRES_PER_KM = 1000.0

/**
 * The cards that belong to a metric (docs/design/progress.md, Android tab map): the VDOT history and race estimates
 * under VDOT and the race estimate, the training calendar under weekly volume and streak, the intensity split and HR
 * zones under intensity, the pace zones under training paces.
 */
@Composable
private fun FitnessCardsFor(metric: MetricId, fitness: FitnessInsights, weeksOnPlan: WeeksOnPlan?, onOpenWeek: (String) -> Unit) {
    when (metric) {
        MetricId.VDOT, MetricId.RACE_PREDICTION -> {
            // The race page has nothing but the stop then; the steps stay on the VDOT page.
            val hidden = fitness.stopped && metric == MetricId.RACE_PREDICTION
            if (!hidden && (fitness.vdotHistory?.steps?.isNotEmpty() == true || fitness.predictions.isNotEmpty())) {
                VdotCard(fitness.vdotHistory, fitness.currentVdot, fitness.predictions, stopped = fitness.stopped)
            }
        }

        MetricId.WEEKLY_VOLUME, MetricId.STREAK -> {
            val calendar = fitness.calendar
            if (calendar != null && calendar.activeDays > 0) {
                CalendarCard(calendar, weeksOnPlan, onOpenWeek = onOpenWeek)
            }
        }

        MetricId.INTENSITY -> {
            if (fitness.weeklyZones.isNotEmpty()) ZonesCard(fitness.weeklyZones)
            ZoneTablesCard(fitness, showPace = false)
        }

        MetricId.TRAINING_PACES -> ZoneTablesCard(fitness, showHr = false)

        else -> Unit
    }
}
