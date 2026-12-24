package org.stride.feature.fitness

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import org.stride.core.common.Retryable
import org.stride.core.data.insights.DEFAULT_METRIC_RANGE
import org.stride.core.data.insights.ProgressRepository
import org.stride.core.data.insights.RunningLoadInsights
import org.stride.core.science.run.DurabilityTrend
import org.stride.core.shared.metrics.MetricRange

@Immutable
data class RunningLoadUiState(
    val isLoading: Boolean = true,
    val loadFailed: Boolean = false,
    val range: MetricRange = DEFAULT_METRIC_RANGE,
    val load: RunningLoadInsights? = null
)

/** Progress → running load beside total load. */
@HiltViewModel
class RunningLoadViewModel @Inject constructor(progress: ProgressRepository) : ViewModel() {
    private val range = MutableStateFlow(DEFAULT_METRIC_RANGE)
    private val retryable = Retryable()

    val uiState: StateFlow<RunningLoadUiState> = retryable.flow(onError = { RunningLoadUiState(isLoading = false, loadFailed = true) }) {
        // The switch moves at once; the weeks follow.
        combine(progress.observeRunningLoad(range), range) { load, shown ->
            RunningLoadUiState(isLoading = false, range = shown, load = load)
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), RunningLoadUiState())

    fun selectRange(next: MetricRange) {
        range.value = next
    }

    fun retry() = retryable.retry()
}

@Immutable
data class DurabilityUiState(val isLoading: Boolean = true, val loadFailed: Boolean = false, val trend: DurabilityTrend? = null)

/** Progress → how long runs hold up. */
@HiltViewModel
class DurabilityViewModel @Inject constructor(progress: ProgressRepository) : ViewModel() {
    private val retryable = Retryable()

    val uiState: StateFlow<DurabilityUiState> = retryable.flow(onError = { DurabilityUiState(isLoading = false, loadFailed = true) }) {
        progress.observeDurability().map { DurabilityUiState(isLoading = false, trend = it) }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), DurabilityUiState())

    fun retry() = retryable.retry()
}
