package org.stride.feature.settings

import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.Instant
import java.time.ZoneId
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.stride.core.common.StrideClock
import org.stride.core.data.healthconnect.HealthConnectAccess
import org.stride.core.data.healthconnect.HealthConnectAvailability
import org.stride.core.data.healthconnect.HealthConnectController
import org.stride.core.data.healthconnect.HealthConnectFailure
import org.stride.core.data.healthconnect.HealthConnectPermission
import org.stride.core.datastore.UserPreferences

data class HealthConnectUiState(
    /** False until Health Connect has answered; the switch waits for it. */
    val loaded: Boolean = false,
    val enabled: Boolean = false,
    val demoMode: Boolean = false,
    val access: HealthConnectAccess = HealthConnectAccess(),
    val lastRead: Instant? = null,
    val zone: ZoneId = ZoneId.systemDefault(),
    val failure: HealthConnectFailure? = null,
    /** What the last tap did, when the switch alone does not say it. */
    @StringRes val noticeRes: Int? = null
) {
    val available: Boolean get() = access.availability == HealthConnectAvailability.AVAILABLE

    /** It can always be turned off; turning it on needs Health Connect. */
    val canToggle: Boolean get() = loaded && !demoMode && (enabled || available)

    /** The data types that are not allowed, in reading order. */
    val notAllowed: List<HealthConnectPermission>
        get() = access.missing.filter { it != HealthConnectPermission.HISTORY && it != HealthConnectPermission.BACKGROUND }.sorted()
}

/** You → Health Connect (INTEG-015): the switch, what is allowed, and the last read. */
@HiltViewModel
class HealthConnectViewModel @Inject constructor(
    prefs: UserPreferences,
    private val controller: HealthConnectController,
    private val clock: StrideClock
) : ViewModel() {
    private val state = MutableStateFlow(HealthConnectUiState())
    val uiState: StateFlow<HealthConnectUiState> = state.asStateFlow()

    init {
        viewModelScope.launch {
            // The settings screen itself shows unreadable preferences, with "Try again".
            prefs.settings.catch { }.collect { settings ->
                state.update {
                    it.copy(
                        enabled = settings.healthConnectEnabled,
                        demoMode = settings.demoMode,
                        lastRead = settings.healthConnectLastSyncEpochSec?.let(Instant::ofEpochSecond),
                        zone = clock.zone(),
                        failure = HealthConnectFailure.fromName(settings.healthConnectFailure)
                    )
                }
            }
        }
    }

    /** The screen is shown again, maybe after a visit to Health Connect: what is allowed may have changed. */
    fun refresh() {
        viewModelScope.launch {
            val before = state.value
            val access = load()
            // Read with the new permissions at once.
            val changed = before.loaded && access.granted != before.access.granted
            if (changed && access.canRead && before.enabled) controller.turnOn()
        }
    }

    /** The permission sheet closed: turn on if something may be read, else say why it stays off. */
    fun permissionsAnswered() {
        viewModelScope.launch {
            if (load().canRead) {
                controller.turnOn()
                state.update { it.copy(noticeRes = null) }
            } else {
                state.update { it.copy(noticeRes = R.string.health_connect_nothing_allowed) }
            }
        }
    }

    fun turnOff() {
        viewModelScope.launch {
            controller.turnOff()
            state.update { it.copy(noticeRes = R.string.health_connect_turned_off) }
        }
    }

    private suspend fun load(): HealthConnectAccess {
        val access = controller.access()
        state.update { it.copy(loaded = true, access = access) }
        return access
    }
}
