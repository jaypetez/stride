package org.stride.feature.fitness

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.stride.core.data.insights.ACWR_SPIKE
import org.stride.core.data.insights.ACWR_SWEET_SPOT_MAX
import org.stride.core.data.insights.ACWR_SWEET_SPOT_MIN
import org.stride.core.data.insights.FitnessInsights
import org.stride.core.designsystem.chart.HorizontalBand
import org.stride.core.designsystem.chart.LineChart
import org.stride.core.designsystem.chart.LineSeries
import org.stride.core.designsystem.chart.ThresholdLine
import org.stride.core.designsystem.component.ErrorState
import org.stride.core.designsystem.component.LoadingState
import org.stride.core.designsystem.component.StrideTextButton
import org.stride.core.designsystem.component.StrideTopAppBar
import org.stride.core.designsystem.theme.StatValueTextStyle
import org.stride.core.designsystem.theme.StrideTheme
import org.stride.core.model.UnitSystem
import org.stride.core.navigation.CoachRoute
import org.stride.core.navigation.LocalNavigator
import org.stride.core.navigation.MethodsRoute
import org.stride.core.navigation.MetricDetailRoute
import org.stride.core.shared.fitness.pmcWindow
import org.stride.core.shared.metrics.METRIC_EMPTY_TEXT
import org.stride.core.shared.metrics.MetricDetail
import org.stride.core.shared.metrics.MetricId
import org.stride.core.shared.metrics.MetricRange
import org.stride.core.shared.metrics.MetricTile
import org.stride.core.shared.metrics.MetricUnit
import org.stride.core.shared.metrics.metricDefinition
import org.stride.core.shared.metrics.metricMethod
import org.stride.core.ui.Format
import org.stride.core.ui.LocalUnitSystem
import org.stride.core.ui.R as CoreUiR

/** Chart width-to-height: 2:1 on phones, 3:1 from 600 dp up (docs/design/progress.md §3). */
private const val PHONE_CHART_RATIO = 2
private const val WIDE_CHART_RATIO = 3
private val WIDE_WIDTH = 600.dp

@Composable
fun MetricDetailFlow(metricId: String, modifier: Modifier = Modifier) {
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
        // The coach reads its own engine facts (training load, wellness, VDOT); opening it about one metric is NAV-021's.
        onAskCoach = { navigator.navigate(CoachRoute()) },
        onRetry = viewModel::retry,
        modifier = modifier
    )
}

/**
 * One metric's page (NAV-020, docs/design/progress.md §3): the headline as on the tile, the range switch and the
 * engine's series for that range, "What it means" from the engine's template, how Stride works it out with a link to
 * the Methods page (hidden without an anchor), the Fitness cards that belong to the metric, related tiles and "Ask the
 * coach about this".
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
    onRetry: () -> Unit = {}
) {
    val metric = state.metric
    val title = metric?.let { metricName(it, state.predictionDistanceM) } ?: stringResource(R.string.fitness_title)
    CompositionLocalProvider(LocalUnitSystem provides state.units) {
        Scaffold(modifier = modifier, topBar = { StrideTopAppBar(title = title, onBack = onBack) }) { padding ->
            val detail = state.detail
            when {
                metric == null -> ErrorState(
                    message = stringResource(R.string.metric_not_found),
                    retryLabel = null,
                    modifier = Modifier.padding(padding)
                )

                state.loadFailed -> ErrorState(
                    title = stringResource(CoreUiR.string.load_error_title),
                    message = stringResource(CoreUiR.string.load_error_message),
                    onRetry = onRetry,
                    modifier = Modifier.padding(padding)
                )

                state.isLoading || detail == null -> LoadingState(modifier = Modifier.padding(padding))

                else -> BoxWithConstraints(modifier = Modifier.fillMaxSize().padding(padding)) {
                    val wide = maxWidth >= WIDE_WIDTH
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState())
                            .padding(horizontal = if (wide) WIDE_PADDING else PHONE_PADDING, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Headline(detail, state)
                        RangeSwitch(metric, state.range, onSelectRange)
                        MetricChart(detail, title, state.range, state.units, wide)
                        state.fitness?.let { FitnessCardsFor(metric, state.range, it) }
                        SectionTitle(stringResource(R.string.metric_section_means))
                        state.explanation?.let { Text(text = it, style = MaterialTheme.typography.bodyLarge) }
                            ?: detail.headline.emptyReason?.let { EmptyReason(it.let { r -> METRIC_EMPTY_TEXT[r] }.orEmpty()) }
                        SectionTitle(stringResource(R.string.metric_section_method))
                        Text(text = metricMethod(detail), style = MaterialTheme.typography.bodyLarge)
                        detail.methodsAnchor?.let { anchor ->
                            StrideTextButton(text = stringResource(R.string.metric_read_method), onClick = { onOpenMethods(anchor) })
                        }
                        if (state.related.isNotEmpty()) {
                            SectionTitle(stringResource(R.string.metric_section_related))
                            MetricTileGrid(
                                tiles = state.related,
                                units = state.units,
                                predictionDistanceM = state.predictionDistanceM,
                                onOpen = onOpenMetric
                            )
                        }
                        AskCoachButton(onAskCoach, Modifier.padding(top = 12.dp, bottom = 16.dp))
                    }
                }
            }
        }
    }
}

/** The headline: the tile's parts at the larger sizes, one spoken label; the empty reason when the metric has none. */
@Composable
private fun Headline(detail: MetricDetail, state: MetricDetailUiState) {
    val text = metricTileText(detail.headline, state.units, state.predictionDistanceM)
    val spoken = text.spoken(stringResource(R.string.metric_tile_no_data))
    val (statusColor, _) = toneColors(detail.headline.tone)
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Column(modifier = Modifier.fillMaxWidth().clearAndSetSemantics { contentDescription = spoken }) {
        val empty = text.empty
        if (empty != null) {
            EmptyReason(empty)
            return@Column
        }
        text.value?.let { v ->
            Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(text = v.text, style = HeadlineValueStyle, color = MaterialTheme.colorScheme.onSurface)
                v.unit?.let {
                    Text(text = it, style = MaterialTheme.typography.titleMedium, color = muted, modifier = Modifier.padding(bottom = 8.dp))
                }
            }
        }
        text.status?.let {
            Text(text = it, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, color = statusColor)
        }
        text.change?.let { Text(text = it.first, style = MaterialTheme.typography.bodyMedium, color = muted) }
    }
}

private val HeadlineValueStyle = StatValueTextStyle.copy(fontWeight = FontWeight.Bold, fontSize = 48.sp, lineHeight = 52.sp)

@Composable
private fun EmptyReason(text: String) {
    Text(text = text, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

/** A section heading (type.xl semibold), a heading for assistive tech. */
@Composable
private fun SectionTitle(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleLarge,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 12.dp)
            .semantics { heading() }
    )
}

/** Test tag (and Maestro id) of a range segment. */
internal fun rangeTag(metric: MetricId, range: MetricRange): String = "metric.${metric.wire}.range.${range.wire}"

/**
 * The range switch (docs/design/progress.md §4): four equal segments, the selected one filled and bold and announced
 * as selected; radio buttons, as it filters the page rather than changing it.
 */
@Composable
private fun RangeSwitch(metric: MetricId, selected: MetricRange, onSelect: (MetricRange) -> Unit) {
    val shape = MaterialTheme.shapes.medium
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .border(BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant), shape)
            .background(MaterialTheme.colorScheme.surfaceContainerLow, shape)
            .padding(2.dp)
            .selectableGroup()
    ) {
        MetricRange.entries.forEach { range ->
            val isSelected = range == selected
            val (labelRes, spokenRes) = rangeLabelRes(range)
            val spoken = stringResource(spokenRes)
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 48.dp)
                    .background(
                        if (isSelected) MaterialTheme.colorScheme.surfaceContainerHigh else Color.Transparent,
                        MaterialTheme.shapes.small
                    )
                    .selectable(selected = isSelected, role = Role.RadioButton, onClick = { onSelect(range) })
                    .semantics { contentDescription = spoken }
                    .testTag(rangeTag(metric, range))
            ) {
                Text(
                    text = stringResource(labelRes),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                    color = if (isSelected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

/**
 * The engine's series for the range in the design system's line chart, with the marks the old Fitness cards drew
 * (form's zero line, the load ratio's sweet spot and spike line, the resting-HR and HRV normal range from the engine's
 * explanation values, the sleep and easy-share targets). Nothing to draw: the engine's empty reason instead.
 */
@Composable
private fun MetricChart(detail: MetricDetail, name: String, range: MetricRange, units: UnitSystem, wide: Boolean) {
    val values = detail.series.map { it.value ?: Double.NaN }
    if (values.none { it.isFinite() }) {
        detail.headline.emptyReason?.let { EmptyReason(METRIC_EMPTY_TEXT[it].orEmpty()) }
        return
    }
    val id = detail.id
    val def = metricDefinition(id)
    val colors = StrideTheme.colors
    val ev = detail.explanationValues
    val bandLow = ev["bandLow"]
    val bandHigh = ev["bandHigh"]
    val normalBand = if (bandLow != null && bandHigh != null) {
        HorizontalBand(bandLow, bandHigh, colors.fresh, stringResource(R.string.fitness_rhr_band))
    } else {
        null
    }
    val band = when (id) {
        MetricId.LOAD_RATIO -> HorizontalBand(
            ACWR_SWEET_SPOT_MIN,
            ACWR_SWEET_SPOT_MAX,
            colors.fresh,
            stringResource(R.string.fitness_acwr_sweet_spot)
        )

        MetricId.RESTING_HR, MetricId.HRV -> normalBand

        else -> null
    }
    val thresholds = when (id) {
        MetricId.LOAD_RATIO -> listOf(ThresholdLine(ACWR_SPIKE, colors.overreaching, stringResource(R.string.fitness_acwr_spike)))

        MetricId.RESTING_HR -> listOfNotNull(
            ev["baseline"]?.let {
                ThresholdLine(it, colors.neutral, stringResource(R.string.fitness_rhr_baseline))
            }
        )

        MetricId.SLEEP -> listOfNotNull(ev["target"]?.let { ThresholdLine(it, colors.positive) })

        MetricId.INTENSITY -> listOfNotNull(ev["targetPct"]?.let { ThresholdLine(it, colors.positive, "80/20") })

        else -> emptyList()
    }
    val color = when (id) {
        MetricId.FORM, MetricId.STREAK -> colors.form
        MetricId.FATIGUE, MetricId.RESTING_HR -> colors.fatigue
        MetricId.SLEEP -> colors.neutral
        MetricId.INTENSITY -> colors.zone2
        else -> colors.fitness
    }
    val rangeSpoken = stringResource(rangeLabelRes(range).second)
    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
        LineChart(
            series = listOf(LineSeries(name, values, color)),
            contentDescription = pluralStringResource(R.plurals.metric_chart_description, values.size, name, rangeSpoken, values.size),
            xLabels = dateLabels(detail.series.map { it.date }),
            band = band,
            thresholds = thresholds,
            zeroLine = id == MetricId.FORM,
            invertY = def.unit == MetricUnit.SECONDS || def.unit == MetricUnit.SEC_PER_KM,
            showLegend = false,
            height = maxWidth / if (wide) WIDE_CHART_RATIO else PHONE_CHART_RATIO,
            yLabel = { axisLabel(def.unit, it, units) }
        )
    }
}

/** A y-axis tick in the metric's unit. */
private fun axisLabel(unit: MetricUnit, v: Double, units: UnitSystem): String = when (unit) {
    MetricUnit.SECONDS -> Format.duration(v)
    MetricUnit.SEC_PER_KM -> Format.paceFromSecPerKm(v, units)
    MetricUnit.KM -> Format.distance(v * METRES_PER_KM, units, 0)
    MetricUnit.RATIO -> Format.number(v, 1)
    else -> Format.number(v, 0)
}

private const val METRES_PER_KM = 1000.0

/**
 * The Fitness cards that belong to a metric (docs/design/progress.md, Android tab map): the PMC under form, fitness
 * and fatigue (over the page's range), the VDOT history and race estimates under VDOT and the race estimate, the
 * training calendar under weekly volume and streak, the intensity split and HR zones under intensity, the pace zones
 * under training paces.
 */
@Composable
private fun FitnessCardsFor(metric: MetricId, range: MetricRange, fitness: FitnessInsights) {
    when (metric) {
        MetricId.FORM, MetricId.FITNESS, MetricId.FATIGUE -> if (fitness.pmc.isNotEmpty()) {
            PmcCard(pmcWindow(fitness.pmc, range.days ?: fitness.pmc.size), fitness.rampRatePerWeek)
        }

        MetricId.VDOT, MetricId.RACE_PREDICTION ->
            if (fitness.vdotHistory?.steps?.isNotEmpty() == true || fitness.predictions.isNotEmpty()) {
                VdotCard(fitness.vdotHistory, fitness.currentVdot, fitness.predictions)
            }

        MetricId.WEEKLY_VOLUME, MetricId.STREAK -> {
            val calendar = fitness.calendar
            val streaks = fitness.streaks
            if (calendar != null && streaks != null && calendar.weeks.isNotEmpty()) CalendarCard(calendar, streaks)
        }

        MetricId.INTENSITY -> {
            if (fitness.weeklyZones.isNotEmpty()) ZonesCard(fitness.weeklyZones)
            ZoneTablesCard(fitness, showPace = false)
        }

        MetricId.TRAINING_PACES -> ZoneTablesCard(fitness, showHr = false)

        MetricId.LOAD_RATIO, MetricId.RESTING_HR, MetricId.HRV, MetricId.SLEEP -> Unit
    }
}

/** "Ask the coach about this": a secondary button, full width on phones. */
@Composable
private fun AskCoachButton(onClick: () -> Unit, modifier: Modifier = Modifier) {
    OutlinedButton(
        onClick = onClick,
        modifier = modifier.fillMaxWidth().heightIn(min = 48.dp),
        shape = MaterialTheme.shapes.medium,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Text(text = stringResource(R.string.metric_ask_coach), color = StrideTheme.colors.accentText)
    }
}
