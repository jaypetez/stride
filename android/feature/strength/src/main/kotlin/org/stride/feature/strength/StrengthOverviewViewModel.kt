package org.stride.feature.strength

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import org.stride.core.common.Retryable
import org.stride.core.data.strength.StrengthFeel
import org.stride.core.data.strength.StrengthRepository
import org.stride.core.data.strength.StrengthState
import org.stride.core.science.strength.StrengthEquipment

@Immutable
data class StrengthOverviewUiState(
    val isLoading: Boolean = true,
    val loadFailed: Boolean = false,
    /** Null while loading or after a failure. */
    val strength: StrengthState? = null
)

/** This week's strength, the next session and the preferences, each change saved at once (RVP). */
@HiltViewModel
class StrengthOverviewViewModel @Inject constructor(private val repository: StrengthRepository) : ViewModel() {
    private val retryable = Retryable()

    val uiState: StateFlow<StrengthOverviewUiState> = retryable.flow(onError = {
        StrengthOverviewUiState(isLoading = false, loadFailed = true)
    }) {
        repository.observe().map { StrengthOverviewUiState(isLoading = false, strength = it) }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), StrengthOverviewUiState())

    fun turnOn() = setSessions(DEFAULT_SESSIONS)

    /** 0 turns strength off. */
    fun setSessions(perWeek: Int) = update { repository.updatePreferences { it.copy(sessionsPerWeek = perWeek) } }

    fun setEquipment(equipment: StrengthEquipment) = update { repository.updatePreferences { it.copy(equipment = equipment) } }

    fun setMinutes(minutes: Int) = update { repository.updatePreferences { it.copy(minutes = minutes) } }

    /** Whether strength may fall on [day], 1 = Monday to 7 = Sunday. */
    fun setDayAllowed(day: Int, allowed: Boolean) = update {
        repository.updatePreferences { it.copy(avoidDays = if (allowed) it.avoidDays - day else (it.avoidDays + day).distinct()) }
    }

    fun setFeel(logId: Long, feel: StrengthFeel) = update { repository.setFeel(logId, feel) }

    fun deleteLog(logId: Long) = update { repository.deleteLog(logId) }

    fun retry() = retryable.retry()

    private fun update(change: suspend () -> Unit) {
        viewModelScope.launch { change() }
    }

    private companion object {
        /** Two a week: what most running-economy trials used. */
        const val DEFAULT_SESSIONS = 2
    }
}
