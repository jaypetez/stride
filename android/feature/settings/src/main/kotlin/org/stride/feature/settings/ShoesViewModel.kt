package org.stride.feature.settings

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.stride.core.common.Retryable
import org.stride.core.data.repository.OwnedShoe
import org.stride.core.data.repository.ShoeEntry
import org.stride.core.data.repository.ShoeRepository
import org.stride.core.data.repository.ShoeUndo
import org.stride.core.datastore.UserPreferences
import org.stride.core.model.UnitSystem

@Immutable
data class ShoesUiState(
    val isLoading: Boolean = true,
    val loadFailed: Boolean = false,
    val shoes: List<OwnedShoe> = emptyList(),
    val units: UnitSystem = UnitSystem.METRIC,
    /** What to tell the runner now, with its Undo; it stays until [ShoesViewModel.messageShown]. */
    val message: ShoesMessage? = null
) {
    val inUse: List<OwnedShoe> get() = shoes.filter { !it.mileage.retired }
    val retired: List<OwnedShoe> get() = shoes.filter { it.mileage.retired }
}

sealed interface ShoesMessage {
    data class Retired(val undo: ShoeUndo) : ShoesMessage

    data class Deleted(val undo: ShoeUndo) : ShoesMessage

    data object Failed : ShoesMessage
}

/** You → Shoes (RVP-082): the pairs, how far each has gone, and what the runner changes about them. */
@HiltViewModel
class ShoesViewModel @Inject constructor(private val repository: ShoeRepository, prefs: UserPreferences) : ViewModel() {
    private val retryable = Retryable()

    /** Oldest first. Kept here and not handed over once, so an Undo is still offered after the phone is turned. */
    private val messages = MutableStateFlow(emptyList<ShoesMessage>())

    val uiState: StateFlow<ShoesUiState> = retryable.flow(onError = { ShoesUiState(isLoading = false, loadFailed = true) }) {
        combine(repository.shoes, prefs.settings, messages) { shoes, settings, messages ->
            ShoesUiState(isLoading = false, shoes = shoes, units = settings.unitSystem, message = messages.firstOrNull())
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ShoesUiState())

    fun retry() = retryable.retry()

    fun save(entry: ShoeEntry) = change { if (repository.save(entry)) null else ShoesMessage.Failed }

    fun retire(id: String) = change { repository.retire(id)?.let(ShoesMessage::Retired) }

    fun useAgain(id: String) = change {
        repository.useAgain(id)
        null
    }

    fun delete(id: String) = change { repository.delete(id)?.let(ShoesMessage::Deleted) }

    fun undo(undo: ShoeUndo) = change {
        repository.undo(undo)
        null
    }

    fun messageShown(message: ShoesMessage) = messages.update { it - message }

    private fun change(block: suspend () -> ShoesMessage?) {
        viewModelScope.launch {
            runCatching { block() }.getOrElse { ShoesMessage.Failed }?.let { message ->
                messages.update { it - message + message }
            }
        }
    }
}
