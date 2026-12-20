package org.stride.feature.fitness

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.assisted.Assisted
import dagger.assisted.AssistedFactory
import dagger.assisted.AssistedInject
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import org.stride.core.common.Retryable
import org.stride.core.data.insights.FitnessInsights
import org.stride.core.data.insights.InsightsRepository
import org.stride.core.datastore.UserPreferences
import org.stride.core.model.UnitSystem
import org.stride.core.shared.metrics.MetricDetail
import org.stride.core.shared.metrics.MetricId
import org.stride.core.shared.metrics.MetricRange
import org.stride.core.shared.metrics.MetricTile
import org.stride.core.shared.metrics.metricExplanation

/** The range a metric page opens on (docs/design/progress.md §3). */
val DEFAULT_METRIC_RANGE = MetricRange.THREE_MONTHS

/** Each metric page's chosen range, kept for the app session (not stored), so reopening a page keeps it. */
@Singleton
class MetricRangeStore @Inject constructor() {
    private val ranges = MutableStateFlow<Map<MetricId, MetricRange>>(emptyMap())

    fun range(id: MetricId): Flow<MetricRange> = ranges.map { it[id] ?: DEFAULT_METRIC_RANGE }.distinctUntilChanged()

    fun select(id: MetricId, range: MetricRange) = ranges.update { it + (id to range) }
}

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
    /** The Fitness screen's cards the page reuses under its chart (PMC, VDOT, calendar, zones); null when unused. */
    val fitness: FitnessInsights? = null
)

/** One metric's page (NAV-020): `metricDetail` for the chosen range, recomputed when the stored rows change. */
@HiltViewModel(assistedFactory = MetricDetailViewModel.Factory::class)
class MetricDetailViewModel @AssistedInject constructor(
    @Assisted metricId: String,
    private val insights: InsightsRepository,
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
        combine(insights.observeMetrics(), ranges.range(id), prefs.settings, fitness) { metrics, range, settings, cards ->
            val detail = insights.metricDetail(metrics, id, range)
            MetricDetailUiState(
                isLoading = false,
                metric = id,
                range = range,
                detail = detail,
                explanation = metricExplanation(detail),
                related = detail.related.map(metrics::tile),
                predictionDistanceM = metrics.predictionDistanceM,
                units = settings.unitSystem,
                fitness = cards
            )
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
    MetricId.LOAD_RATIO, MetricId.RESTING_HR, MetricId.HRV, MetricId.SLEEP -> false
    else -> true
}
