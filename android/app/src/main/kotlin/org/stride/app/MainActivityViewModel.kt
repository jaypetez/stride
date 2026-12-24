package org.stride.app

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import org.stride.core.data.demo.DemoController
import org.stride.core.data.healthconnect.HealthConnectController
import org.stride.core.data.strava.StravaController
import org.stride.core.datastore.UserPreferences
import org.stride.core.datastore.UserSettings

/** Settings the shell needs before it can draw anything: [Loading] until DataStore's first value. */
sealed interface MainUiState {
    data object Loading : MainUiState

    data class Ready(val settings: UserSettings) : MainUiState
}

@HiltViewModel
class MainActivityViewModel @Inject constructor(
    prefs: UserPreferences,
    private val demo: DemoController,
    private val healthConnect: HealthConnectController,
    private val strava: StravaController
) : ViewModel() {
    val uiState: StateFlow<MainUiState> = prefs.settings
        .map<UserSettings, MainUiState> { MainUiState.Ready(it) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), MainUiState.Loading)

    /** The system splash screen stays up while this is true (AUD-037). */
    val keepSplashOnScreen: Boolean get() = uiState.value == MainUiState.Loading

    private val messageChannel = Channel<Int>(Channel.CONFLATED)

    /** One-off messages (string resources) for the shell to show, such as a failed exit from demo mode. */
    val messages: Flow<Int> = messageChannel.receiveAsFlow()

    private var exiting = false

    /** The app came on screen: read what is new in Health Connect, while it may (INTEG-015), and from Strava (INTEG-016). */
    fun onOpened() {
        viewModelScope.launch { healthConnect.onAppOpened() }
        viewModelScope.launch { strava.onAppOpened() }
    }

    /** Strava's consent page redirected back to the app (INTEG-016): finish connecting. */
    fun stravaRedirect(url: String) {
        viewModelScope.launch { strava.completeConnect(url) }
    }

    /**
     * Leaves demo mode from the banner. A failure (the wipe or the DataStore write threw) must not
     * crash the app: demo mode stays on, the banner stays visible, and the user is told to retry.
     */
    fun exitDemo() {
        if (exiting) return
        exiting = true
        viewModelScope.launch {
            try {
                demo.exit()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                messageChannel.send(R.string.demo_exit_failed)
            } finally {
                exiting = false
            }
        }
    }

    private companion object {
        const val STOP_TIMEOUT_MS = 5_000L
    }
}
