package org.stride.feature.settings

import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.Instant
import java.time.ZoneId
import javax.inject.Inject
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.stride.core.common.StrideClock
import org.stride.core.data.strava.StravaConnectResult
import org.stride.core.data.strava.StravaController
import org.stride.core.data.strava.StravaFailure
import org.stride.core.datastore.SecretStore
import org.stride.core.datastore.StravaConnection
import org.stride.core.datastore.UserPreferences

data class StravaUiState(
    val loaded: Boolean = false,
    val demoMode: Boolean = false,
    val connection: StravaConnection = StravaConnection(),
    val athleteName: String? = null,
    val lastSync: Instant? = null,
    val zone: ZoneId = ZoneId.systemDefault(),
    val failure: StravaFailure? = null,
    val clientIdInput: String = "",
    val secretInput: String = "",
    val secretVisible: Boolean = false,
    /** The pasted id or secret is not one Strava issues. */
    val appInvalid: Boolean = false,
    val confirmDisconnect: Boolean = false,
    val busy: Boolean = false,
    /** What the last connect or tap did, when the card alone does not say it. */
    @StringRes val noticeRes: Int? = null
)

sealed interface StravaEvent {
    data class ClientIdChanged(val text: String) : StravaEvent

    data class SecretChanged(val text: String) : StravaEvent

    data object ToggleSecretVisible : StravaEvent

    data object SaveApp : StravaEvent

    data object ForgetApp : StravaEvent

    data object Connect : StravaEvent

    data object SyncNow : StravaEvent

    data object DisconnectClicked : StravaEvent

    data object DisconnectDismissed : StravaEvent

    data object DisconnectConfirmed : StravaEvent
}

/** You → Strava (INTEG-016): the runner's own API app, connect, sync and disconnect. */
@HiltViewModel
class StravaViewModel @Inject constructor(
    prefs: UserPreferences,
    secrets: SecretStore,
    private val controller: StravaController,
    private val clock: StrideClock
) : ViewModel() {
    private val state = MutableStateFlow(StravaUiState())
    val uiState: StateFlow<StravaUiState> = state.asStateFlow()

    private val openChannel = Channel<String>(Channel.CONFLATED)

    /** Consent pages to open in the browser. */
    val openUrl: Flow<String> = openChannel.receiveAsFlow()

    init {
        viewModelScope.launch {
            // The settings screen itself shows unreadable preferences, with "Try again".
            combine(prefs.settings, secrets.stravaConnection, controller.lastResult, ::Triple).catch {
            }.collect { (settings, connection, result) ->
                state.update {
                    it.copy(
                        loaded = true,
                        demoMode = settings.demoMode,
                        connection = connection,
                        athleteName = settings.stravaAthleteName,
                        lastSync = settings.stravaLastSyncEpochSec?.let(Instant::ofEpochSecond),
                        zone = clock.zone(),
                        failure = StravaFailure.fromName(settings.stravaFailure),
                        noticeRes = result?.noticeRes() ?: it.noticeRes
                    )
                }
            }
        }
    }

    fun onEvent(event: StravaEvent) {
        when (event) {
            is StravaEvent.ClientIdChanged -> state.update { it.copy(clientIdInput = event.text, appInvalid = false) }

            is StravaEvent.SecretChanged -> state.update { it.copy(secretInput = event.text, appInvalid = false) }

            StravaEvent.ToggleSecretVisible -> state.update { it.copy(secretVisible = !it.secretVisible) }

            StravaEvent.SaveApp -> saveApp()

            StravaEvent.ForgetApp -> launchBusy { controller.forgetApp() }

            StravaEvent.Connect -> launchBusy {
                controller.resultShown()
                state.update { it.copy(noticeRes = null) }
                controller.beginConnect()?.let { openChannel.send(it) }
            }

            StravaEvent.SyncNow -> controller.syncNow()

            StravaEvent.DisconnectClicked -> state.update { it.copy(confirmDisconnect = true) }

            StravaEvent.DisconnectDismissed -> state.update { it.copy(confirmDisconnect = false) }

            StravaEvent.DisconnectConfirmed -> {
                state.update { it.copy(confirmDisconnect = false) }
                launchBusy {
                    controller.disconnect()
                    state.update { it.copy(noticeRes = R.string.strava_disconnected) }
                }
            }
        }
    }

    private fun saveApp() {
        val current = state.value
        launchBusy {
            if (controller.saveApp(current.clientIdInput, current.secretInput)) {
                state.update { it.copy(clientIdInput = "", secretInput = "", secretVisible = false, appInvalid = false) }
            } else {
                state.update { it.copy(appInvalid = true) }
            }
        }
    }

    private fun launchBusy(block: suspend () -> Unit) {
        if (state.value.busy) return
        state.update { it.copy(busy = true) }
        viewModelScope.launch {
            try {
                block()
            } finally {
                state.update { it.copy(busy = false) }
            }
        }
    }

    @StringRes
    private fun StravaConnectResult.noticeRes(): Int = when (this) {
        StravaConnectResult.CONNECTED -> R.string.strava_connected_notice
        StravaConnectResult.DENIED -> R.string.strava_denied
        StravaConnectResult.MISSING_SCOPE -> R.string.strava_missing_scope
        StravaConnectResult.REJECTED -> R.string.strava_rejected
        StravaConnectResult.FAILED -> R.string.strava_connect_failed
    }
}
