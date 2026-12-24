package org.stride.feature.session

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.assisted.Assisted
import dagger.assisted.AssistedFactory
import dagger.assisted.AssistedInject
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import org.stride.core.common.Retryable
import org.stride.core.common.StrideLog
import org.stride.core.data.plan.MarkResult
import org.stride.core.data.plan.PlanProgressRepository
import org.stride.core.data.today.TodayRepository
import org.stride.core.model.UnitSystem
import org.stride.core.science.model.PlanProgressAction
import org.stride.core.shared.session.SessionScreenState
import org.stride.core.shared.session.SessionScreens

@Immutable
data class SessionUiState(
    /** Null while loading. */
    val screen: SessionScreenState? = null,
    val units: UnitSystem = UnitSystem.METRIC,
    val loadFailed: Boolean = false
)

/** What a tap on Done, Skip or Clear led to, for the snackbar. */
enum class SessionEffect { DONE, SKIPPED, CLEARED, FAILED }

/** One session (RVP-022). It reads Today's own answer, so the two never disagree about today. */
@HiltViewModel(assistedFactory = SessionViewModel.Factory::class)
class SessionViewModel @AssistedInject constructor(
    @Assisted private val date: String,
    @Assisted private val index: Int,
    today: TodayRepository,
    private val progress: PlanProgressRepository
) : ViewModel() {
    private val retryable = Retryable()
    private val effectChannel = Channel<SessionEffect>(Channel.BUFFERED)
    val effects: Flow<SessionEffect> = effectChannel.receiveAsFlow()

    val uiState: StateFlow<SessionUiState> = retryable.flow(onError = { SessionUiState(loadFailed = true) }) {
        today.observe().map { now ->
            SessionUiState(
                screen = SessionScreens.build(date, index, now.data.today, now.answer, now.plan, now.progress, now.imperial),
                units = now.settings.unitSystem
            )
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), SessionUiState())

    fun retry() = retryable.retry()

    /** Marks the session [key] done or skipped, or clears its mark. */
    @Suppress("TooGenericExceptionCaught") // the snackbar says it failed; cancellation is rethrown
    fun mark(key: String, action: PlanProgressAction) {
        viewModelScope.launch {
            val marked = try {
                progress.mark(key, action) is MarkResult.Marked
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                StrideLog.w("Session", "the mark was not saved", e)
                false
            }
            effectChannel.send(
                when {
                    !marked -> SessionEffect.FAILED
                    action == PlanProgressAction.DONE -> SessionEffect.DONE
                    action == PlanProgressAction.SKIPPED -> SessionEffect.SKIPPED
                    else -> SessionEffect.CLEARED
                }
            )
        }
    }

    @AssistedFactory
    interface Factory {
        fun create(date: String, index: Int): SessionViewModel
    }

    private companion object {
        const val STOP_TIMEOUT_MS = 5_000L
    }
}
