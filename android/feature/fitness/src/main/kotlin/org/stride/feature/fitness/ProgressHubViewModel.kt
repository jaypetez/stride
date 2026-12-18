package org.stride.feature.fitness

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import org.stride.core.common.Retryable
import org.stride.core.data.insights.InsightsRepository
import org.stride.core.datastore.UserPreferences
import org.stride.core.model.UnitSystem
import org.stride.core.shared.metrics.MetricGroup
import org.stride.core.shared.metrics.MetricTile

/** One hub group: its tiles in catalogue order. */
@Immutable
data class MetricGroupTiles(val group: MetricGroup, val tiles: List<MetricTile>)

@Immutable
data class ProgressHubUiState(
    val isLoading: Boolean = true,
    /** The tiles could not be computed; the screen shows an error with "Try again" (AUD-032). */
    val loadFailed: Boolean = false,
    /** Every group in hub order with its tiles (none hidden: a metric without data shows its empty tile). */
    val groups: List<MetricGroupTiles> = emptyList(),
    /** The race-estimate tile's distance, for its name. */
    val predictionDistanceM: Double? = null,
    val units: UnitSystem = UnitSystem.METRIC,
    /** Runs are stored but their daily loads are not computed yet (a sync in flight, MVP-024). */
    val isCalculating: Boolean = false,
    /** The Garmin history backfill is still running; older runs are yet to arrive (MVP-024). */
    val importingHistory: Boolean = false
) {
    /** Show the "still importing your history" banner above the groups. */
    val showImportingNote: Boolean get() = importingHistory && !isCalculating && !isLoading && !loadFailed
}

/** The Fitness tab's Progress hub (NAV-020): the engine's metric tiles over the stored rows, grouped. */
@HiltViewModel
class ProgressHubViewModel @Inject constructor(insights: InsightsRepository, prefs: UserPreferences) : ViewModel() {
    private val retryable = Retryable()

    val uiState: StateFlow<ProgressHubUiState> = retryable.flow(onError = { ProgressHubUiState(isLoading = false, loadFailed = true) }) {
        combine(insights.observeMetrics(), insights.observeImportProgress(), prefs.settings) { metrics, import, settings ->
            ProgressHubUiState(
                isLoading = false,
                groups = groupTiles(metrics.tiles.tiles),
                predictionDistanceM = metrics.predictionDistanceM,
                units = settings.unitSystem,
                isCalculating = import.hasActivities && !metrics.hasDailyLoads,
                importingHistory = import.backfillInProgress
            )
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ProgressHubUiState())

    fun retry() = retryable.retry()
}

/** The engine's tiles by group, groups in hub order (MetricGroup's), tiles in the engine's order. */
internal fun groupTiles(tiles: List<MetricTile>): List<MetricGroupTiles> =
    MetricGroup.entries.map { g -> MetricGroupTiles(g, tiles.filter { it.group == g }) }.filter { it.tiles.isNotEmpty() }
