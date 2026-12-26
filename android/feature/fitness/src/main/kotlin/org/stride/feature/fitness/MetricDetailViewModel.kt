package org.stride.feature.fitness

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.assisted.Assisted
import dagger.assisted.AssistedFactory
import dagger.assisted.AssistedInject
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import org.stride.core.common.Retryable
import org.stride.core.data.insights.DEFAULT_METRIC_RANGE
import org.stride.core.data.insights.FitnessInsights
import org.stride.core.data.insights.InsightsRepository
import org.stride.core.data.insights.MetricRangeStore
import org.stride.core.data.insights.MetricSpark
import org.stride.core.data.insights.ProgressMetrics
import org.stride.core.data.insights.ProgressRepository
import org.stride.core.data.insights.normalRange
import org.stride.core.data.insights.trend
import org.stride.core.datastore.UserPreferences
import org.stride.core.model.UnitSystem
import org.stride.core.science.plan.WeeksOnPlan
import org.stride.core.shared.metrics.MetricDetail
import org.stride.core.shared.metrics.MetricId
import org.stride.core.shared.metrics.MetricRange
import org.stride.core.shared.metrics.MetricSeriesPoint
import org.stride.core.shared.metrics.MetricTile
import org.stride.core.shared.metrics.metricExplanation

@Immutable
data class MetricDetailUiState(
    val isLoading: Boolean = true,
    val loadFailed: Boolean = false,
    /** The page's metric; null for an id the engine does not know. */
    val metric: MetricId? = null,
    val range: MetricRange = DEFAULT_METRIC_RANGE,
    /** The engine's page: headline, the range's series, explanation values, Methods anchor, related ids. */
    val detail: MetricDetail? = null,
    /** "What it means": the engine's template filled with its numbers; null when the metric has none (empty). */
    val explanation: String? = null,
    /** The related metrics' hub tiles. */
    val related: List<MetricTile> = emptyList(),
    val predictionDistanceM: Double? = null,
    val units: UnitSystem = UnitSystem.METRIC,
    /** The cards the page shows under its chart (VDOT, calendar, zones); null when unused. */
    val fitness: FitnessInsights? = null,
    /** The 7-day trend of the series, for a metric that jumps from day to day; null for the others. */
    val trend: List<MetricSeriesPoint>? = null,
    /** The runner's normal range, to shade behind the series. */
    val normal: ClosedFloatingPointRange<Double>? = null,
    /** The related tiles' lines. */
    val sparks: Map<MetricId, MetricSpark> = emptyMap(),
    /** The weeks in a row on plan, on the pages with the calendar; null when there is nothing to say. */
    val weeksOnPlan: WeeksOnPlan? = null
)

/** The page of [detail], computed from [metrics]. */
internal fun metricPageState(
    detail: MetricDetail,
    metrics: ProgressMetrics,
    sparks: Map<MetricId, MetricSpark> = emptyMap(),
    units: UnitSystem = UnitSystem.METRIC,
    fitness: FitnessInsights? = null,
    weeksOnPlan: WeeksOnPlan? = null
) = MetricDetailUiState(
    isLoading = false,
    metric = detail.id,
    range = detail.range,
    detail = detail,
    // The shared words for the weeks with a run ask for a run "to keep it going"; Stride never does (#1114).
    explanation = if (detail.id == MetricId.STREAK) null else metricExplanation(detail),
    // With a plan the streak's page is about the plan, and the calendar card already says it.
    related = detail.related.filterNot { it == MetricId.STREAK && weeksOnPlan != null }.map(metrics::tile),
    predictionDistanceM = metrics.predictionDistanceM,
    units = units,
    fitness = fitness,
    trend = detail.trend(),
    normal = detail.normalRange(),
    sparks = sparks,
    weeksOnPlan = weeksOnPlan
)

/** One metric's page (NAV-020): `metricDetail` for the chosen range, recomputed when the stored rows change. */
@HiltViewModel(assistedFactory = MetricDetailViewModel.Factory::class)
class MetricDetailViewModel @AssistedInject constructor(
    @Assisted metricId: String,
    private val insights: InsightsRepository,
    private val progress: ProgressRepository,
    prefs: UserPreferences,
    private val ranges: MetricRangeStore
) : ViewModel() {
    private val metric: MetricId? = MetricId.of(metricId)

    private val retryable = Retryable()

    val uiState: StateFlow<MetricDetailUiState> = retryable.flow(onError = {
        MetricDetailUiState(isLoading = false, loadFailed = true, metric = metric)
    }) {
        val id = metric ?: return@flow flowOf(MetricDetailUiState(isLoading = false))
        val fitness: Flow<FitnessInsights?> = if (usesFitnessCards(id)) insights.observeFitness() else flowOf(null)
        val weeks = if (id == MetricId.STREAK || id == MetricId.WEEKLY_VOLUME) progress.observeWeeksOnPlan() else flowOf(null)
        combine(insights.observeMetrics(), ranges.range(id), prefs.settings, fitness, weeks) { metrics, range, settings, cards, onPlan ->
            val detail = insights.metricDetail(metrics, id, range)
            metricPageState(detail, metrics, progress.sparks(metrics, detail.related), settings.unitSystem, cards, onPlan)
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), MetricDetailUiState(metric = metric))

    fun selectRange(range: MetricRange) {
        metric?.let { ranges.select(it, range) }
    }

    fun retry() = retryable.retry()

    @AssistedFactory
    interface Factory {
        fun create(metricId: String): MetricDetailViewModel
    }
}

/** Metrics whose page reuses a Fitness card under the chart (docs/design/progress.md, Chart per metric). */
internal fun usesFitnessCards(id: MetricId): Boolean = when (id) {
    MetricId.VDOT, MetricId.RACE_PREDICTION, MetricId.WEEKLY_VOLUME, MetricId.STREAK, MetricId.INTENSITY, MetricId.TRAINING_PACES -> true
    else -> false
}
