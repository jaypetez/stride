package org.stride.feature.settings

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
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
    val units: UnitSystem = UnitSystem.METRIC
) {
    val inUse: List<OwnedShoe> get() = shoes.filter { !it.mileage.retired }
    val retired: List<OwnedShoe> get() = shoes.filter { it.mileage.retired }
}

sealed interface ShoesEffect {
    data class Retired(val undo: ShoeUndo) : ShoesEffect

    data class Deleted(val undo: ShoeUndo) : ShoesEffect

    data object Failed : ShoesEffect
}

/** You → Shoes (RVP-082): the pairs, how far each has gone, and what the runner changes about them. */
@HiltViewModel
class ShoesViewModel @Inject constructor(private val repository: ShoeRepository, prefs: UserPreferences) : ViewModel() {
    private val retryable = Retryable()

    private val effectChannel = Channel<ShoesEffect>(Channel.BUFFERED)
    val effects: Flow<ShoesEffect> = effectChannel.receiveAsFlow()

    val uiState: StateFlow<ShoesUiState> = retryable.flow(onError = { ShoesUiState(isLoading = false, loadFailed = true) }) {
        combine(repository.shoes, prefs.settings) { shoes, settings ->
            ShoesUiState(isLoading = false, shoes = shoes, units = settings.unitSystem)
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ShoesUiState())

    fun retry() = retryable.retry()

    fun save(entry: ShoeEntry) = change { if (repository.save(entry)) null else ShoesEffect.Failed }

    fun retire(id: String) = change { repository.retire(id)?.let(ShoesEffect::Retired) }

    fun useAgain(id: String) = change {
        repository.useAgain(id)
        null
    }

    fun delete(id: String) = change { repository.delete(id)?.let(ShoesEffect::Deleted) }

    fun undo(undo: ShoeUndo) = change {
        repository.undo(undo)
        null
    }

    private fun change(block: suspend () -> ShoesEffect?) {
        viewModelScope.launch {
            runCatching { block() }.getOrElse { ShoesEffect.Failed }?.let { effectChannel.send(it) }
        }
    }
}
