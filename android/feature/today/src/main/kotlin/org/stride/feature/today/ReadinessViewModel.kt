package org.stride.feature.today

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import org.stride.core.common.Retryable
import org.stride.core.common.StrideLog
import org.stride.core.data.readiness.ReadinessRepository
import org.stride.core.shared.readiness.ReadinessScreenModel

@Immutable
data class ReadinessUiState(
    val isLoading: Boolean = true,
    val model: ReadinessScreenModel? = null,
    val loadFailed: Boolean = false,
    /** The self-report could not be saved. */
    val selfReportFailed: Boolean = false
)

/** The readiness page (RVP-050): the model is the engine's; this only saves the self-report. */
@HiltViewModel
class ReadinessViewModel @Inject constructor(private val readiness: ReadinessRepository) : ViewModel() {
    private val retryable = Retryable()
    private val failed = MutableStateFlow(false)

    val uiState: StateFlow<ReadinessUiState> =
        retryable.flow(onError = { ReadinessUiState(isLoading = false, loadFailed = true) }) {
            combine(readiness.observe(), failed) { model, f -> ReadinessUiState(isLoading = false, model = model, selfReportFailed = f) }
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), ReadinessUiState())

    fun retry() = retryable.retry()

    @Suppress("TooGenericExceptionCaught") // the card says it failed; cancellation is rethrown
    fun saveSelfReport(energy: Int, soreness: Int, stress: Int) {
        viewModelScope.launch {
            failed.value = try {
                readiness.saveSelfReport(energy, soreness, stress)
                false
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                StrideLog.w("Readiness", "the self-report was not saved", e)
                true
            }
        }
    }

    private companion object {
        const val STOP_TIMEOUT_MS = 5_000L
    }
}
