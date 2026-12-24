package org.stride.feature.settings

import app.cash.turbine.test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.stride.core.data.strava.StravaConnectResult
import org.stride.core.data.strava.StravaFailure
import org.stride.core.data.testing.FakeStravaController
import org.stride.core.data.testing.InMemoryDataStore
import org.stride.core.data.testing.InMemoryPreferences
import org.stride.core.datastore.SecretCipher
import org.stride.core.datastore.SecretStore
import org.stride.core.datastore.StravaApp
import org.stride.core.datastore.UserPreferences
import org.stride.core.shared.strava.StravaTokens
import org.stride.core.testing.FakeStrideClock
import org.stride.core.testing.MainDispatcherRule

/** You → Strava (INTEG-016): saving the runner's app, connecting, the redirect's result and disconnecting. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class StravaViewModelTest {
    @get:Rule
    val main = MainDispatcherRule()

    private object Cipher : SecretCipher {
        override fun encrypt(plaintext: String, associatedData: String) = plaintext.reversed()

        override fun decrypt(ciphertext: String, associatedData: String) = ciphertext.reversed()
    }

    private val prefs = UserPreferences(InMemoryDataStore())
    private val secrets = SecretStore(InMemoryPreferences(), Cipher)
    private val controller = FakeStravaController()

    private fun vm() = StravaViewModel(prefs, secrets, controller, FakeStrideClock())

    @Test
    fun aBadAppIsRefusedAndAGoodOneClearsTheForm() = runTest {
        val vm = vm()
        controller.appValid = false
        vm.onEvent(StravaEvent.ClientIdChanged("abc"))
        vm.onEvent(StravaEvent.SecretChanged("secret"))
        vm.onEvent(StravaEvent.SaveApp)
        assertTrue(vm.uiState.value.appInvalid)
        assertTrue(controller.savedApps.isEmpty())

        controller.appValid = true
        vm.onEvent(StravaEvent.ClientIdChanged("123"))
        vm.onEvent(StravaEvent.SaveApp)
        assertFalse(vm.uiState.value.appInvalid)
        assertEquals(listOf("123" to "secret"), controller.savedApps)
        assertEquals("", vm.uiState.value.secretInput, "the secret leaves the screen once saved")
    }

    @Test
    fun connectOpensTheConsentPageAndTheResultIsShown() = runTest {
        val vm = vm()
        vm.openUrl.test {
            vm.onEvent(StravaEvent.Connect)
            assertEquals(controller.consentUrl, awaitItem())
        }
        controller.result.value = StravaConnectResult.MISSING_SCOPE
        assertEquals(R.string.strava_missing_scope, vm.uiState.value.noticeRes)
        vm.onEvent(StravaEvent.Connect)
        assertNull(controller.result.value, "a new connect clears the last result")
    }

    @Test
    fun theCardFollowsTheStoredConnectionAndDisconnectAsksFirst() = runTest {
        val vm = vm()
        assertFalse(vm.uiState.value.connection.hasApp)
        secrets.saveStravaApp(StravaApp("123", "fakefakefakefakefakefakefakefakefakefake"))
        secrets.saveStravaTokens(StravaTokens("a", "r", 4_000_000_000L))
        prefs.setStravaAthleteName("Ana")
        prefs.setStravaFailure(StravaFailure.RATE_LIMITED.name)
        val state = vm.uiState.value
        assertTrue(state.connection.connected)
        assertEquals("Ana", state.athleteName)
        assertEquals(StravaFailure.RATE_LIMITED, state.failure)

        vm.onEvent(StravaEvent.DisconnectClicked)
        assertTrue(vm.uiState.value.confirmDisconnect)
        assertEquals(0, controller.disconnected)
        vm.onEvent(StravaEvent.DisconnectConfirmed)
        assertEquals(1, controller.disconnected)
        assertEquals(R.string.strava_disconnected, vm.uiState.value.noticeRes)

        vm.onEvent(StravaEvent.SyncNow)
        assertEquals(1, controller.syncs)
    }
}
