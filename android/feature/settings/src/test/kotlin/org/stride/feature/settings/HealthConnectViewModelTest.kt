package org.stride.feature.settings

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
import org.stride.core.data.healthconnect.HealthConnectAccess
import org.stride.core.data.healthconnect.HealthConnectAvailability
import org.stride.core.data.healthconnect.HealthConnectController
import org.stride.core.data.healthconnect.HealthConnectFailure
import org.stride.core.data.healthconnect.HealthConnectPermission
import org.stride.core.data.testing.InMemoryDataStore
import org.stride.core.datastore.UserPreferences
import org.stride.core.testing.FakeStrideClock
import org.stride.core.testing.MainDispatcherRule

/** You → Health Connect (INTEG-015): permissions, on and off, and what the card says. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class HealthConnectViewModelTest {
    @get:Rule
    val main = MainDispatcherRule()

    private val prefs = UserPreferences(InMemoryDataStore())
    private val controller = object : HealthConnectController {
        var access = HealthConnectAccess(HealthConnectAvailability.AVAILABLE, HealthConnectPermission.entries.toSet())
        var turnedOn = 0

        override suspend fun access() = access

        override suspend fun turnOn() {
            turnedOn++
            prefs.setHealthConnectEnabled(true)
        }

        override suspend fun turnOff() = prefs.setHealthConnectEnabled(false)

        override suspend fun onAppOpened() = Unit
    }

    private fun vm() = HealthConnectViewModel(prefs, controller, FakeStrideClock())

    private fun grant(vararg permissions: HealthConnectPermission) {
        controller.access = controller.access.copy(granted = permissions.toSet())
    }

    @Test
    fun theSwitchWaitsForHealthConnectAndIsOff() = runTest {
        val vm = vm()
        assertFalse(vm.uiState.value.canToggle)
        vm.refresh()
        assertTrue(vm.uiState.value.canToggle)
        assertFalse(vm.uiState.value.enabled)
        assertEquals(0, controller.turnedOn, "nothing is read before the user asks")
    }

    @Test
    fun refusingEverythingKeepsItOffAndSaysSo() = runTest {
        val vm = vm()
        vm.refresh()
        vm.permissionsAnswered()
        assertFalse(vm.uiState.value.enabled)
        assertEquals(R.string.health_connect_nothing_allowed, vm.uiState.value.noticeRes)
        // Heart rate without runs is nothing to read either.
        grant(HealthConnectPermission.HEART_RATE)
        vm.permissionsAnswered()
        assertEquals(0, controller.turnedOn)
    }

    @Test
    fun aRefusedPartIsNamedAndTheRestIsOn() = runTest {
        val vm = vm()
        vm.refresh()
        grant(HealthConnectPermission.RUNS, HealthConnectPermission.DISTANCE, HealthConnectPermission.RESTING_HR)
        vm.permissionsAnswered()
        val state = vm.uiState.value
        assertTrue(state.enabled)
        assertNull(state.noticeRes)
        assertEquals(
            listOf(
                HealthConnectPermission.HEART_RATE,
                HealthConnectPermission.SPEED,
                HealthConnectPermission.HRV,
                HealthConnectPermission.SLEEP
            ),
            state.notAllowed
        )
    }

    @Test
    fun aPermissionGivenInHealthConnectIsReadOnReturn() = runTest {
        grant(HealthConnectPermission.RUNS)
        val vm = vm()
        vm.refresh()
        vm.permissionsAnswered()
        vm.refresh()
        assertEquals(1, controller.turnedOn, "nothing changed")
        grant(HealthConnectPermission.RUNS, HealthConnectPermission.SLEEP)
        vm.refresh()
        assertEquals(2, controller.turnedOn)
    }

    @Test
    fun turningItOffSaysTheDataStays() = runTest {
        grant(HealthConnectPermission.RUNS)
        val vm = vm()
        vm.permissionsAnswered()
        vm.turnOff()
        assertFalse(vm.uiState.value.enabled)
        assertEquals(R.string.health_connect_turned_off, vm.uiState.value.noticeRes)
    }

    @Test
    fun itCanBeTurnedOffButNotOnWithoutHealthConnect() = runTest {
        controller.access = HealthConnectAccess(HealthConnectAvailability.UPDATE_REQUIRED)
        val vm = vm()
        vm.refresh()
        assertFalse(vm.uiState.value.canToggle)
        prefs.setHealthConnectEnabled(true)
        prefs.setHealthConnectFailure(HealthConnectFailure.UPDATE_REQUIRED.name)
        assertTrue(vm.uiState.value.canToggle)
        assertEquals(HealthConnectFailure.UPDATE_REQUIRED, vm.uiState.value.failure)
        prefs.setDemoMode(true)
        assertFalse(vm.uiState.value.canToggle, "never in demo mode")
    }
}
