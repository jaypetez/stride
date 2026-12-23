package org.stride.app

import app.cash.turbine.test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import org.stride.core.data.demo.DemoController
import org.stride.core.data.testing.FakeStravaController
import org.stride.core.data.testing.InMemoryDataStore
import org.stride.core.datastore.UserPreferences
import org.stride.core.testing.MainDispatcherRule

/** The shell's gate state and the demo banner's exit action (AUD-038). */
class MainActivityViewModelTest {
    @get:Rule
    val main = MainDispatcherRule()

    private class FakeDemo(var failure: Throwable? = null) : DemoController {
        var exits = 0

        override suspend fun enter() = Unit

        override suspend fun exit() {
            exits++
            failure?.let { throw it }
        }
    }

    @Test
    fun loadingUntilDataStoreEmitsThenReadyWithEveryChange() = runTest {
        val store = InMemoryDataStore(startReady = false)
        val prefs = UserPreferences(store)
        val vm = MainActivityViewModel(prefs, FakeDemo(), FakeHealthConnect(), FakeStravaController())
        vm.uiState.test {
            assertEquals(MainUiState.Loading, awaitItem())
            store.ready.complete(Unit)
            val ready = assertIs<MainUiState.Ready>(awaitItem())
            assertEquals(false, ready.settings.onboardingComplete)

            prefs.setDemoMode(true)
            assertTrue(assertIs<MainUiState.Ready>(awaitItem()).settings.demoMode)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun staysLoadingWithoutSubscribers() = runTest {
        val vm = MainActivityViewModel(UserPreferences(InMemoryDataStore()), FakeDemo(), FakeHealthConnect(), FakeStravaController())
        assertEquals(MainUiState.Loading, vm.uiState.value, "WhileSubscribed: nothing is read until the UI collects")
    }

    @Test
    fun exitDemoDelegatesToTheController() = runTest {
        val demo = FakeDemo()
        val vm = MainActivityViewModel(UserPreferences(InMemoryDataStore()), demo, FakeHealthConnect(), FakeStravaController())
        vm.exitDemo()
        assertEquals(1, demo.exits)
    }

    @Test
    fun exitDemoFailureDoesNotCrashAndAsksTheUserToRetry() = runTest {
        val demo = FakeDemo(failure = IllegalStateException("wipe failed"))
        val prefs = UserPreferences(InMemoryDataStore())
        prefs.setDemoMode(true)
        val vm = MainActivityViewModel(prefs, demo, FakeHealthConnect(), FakeStravaController())
        vm.messages.test {
            vm.exitDemo()
            assertEquals(R.string.demo_exit_failed, awaitItem())
            expectNoEvents()
        }
        assertEquals(1, demo.exits)
        assertTrue(prefs.current().demoMode, "demo mode stays on, so the banner is still there to retry")

        // The failure released the guard: a retry reaches the controller again and can succeed.
        demo.failure = null
        vm.exitDemo()
        assertEquals(2, demo.exits)
    }

    /** INTEG-015: every time the app comes on screen, Health Connect may be read. */
    @Test
    fun openingTheAppReadsHealthConnect() = runTest {
        val health = FakeHealthConnect()
        val vm = MainActivityViewModel(UserPreferences(InMemoryDataStore()), FakeDemo(), health, FakeStravaController())
        vm.onOpened()
        vm.onOpened()
        assertEquals(2, health.opened)
    }

    /** INTEG-016: opening the app syncs Strava, and its OAuth redirect is handed to the Strava controller. */
    @Test
    fun openingTheAppSyncsStravaAndTheRedirectFinishesConnecting() = runTest {
        val strava = FakeStravaController()
        val vm = MainActivityViewModel(UserPreferences(InMemoryDataStore()), FakeDemo(), FakeHealthConnect(), strava)
        vm.onOpened()
        vm.stravaRedirect("stride://localhost/strava?state=s&code=c&scope=activity:read_all")
        assertEquals(1, strava.opened)
        assertEquals(listOf("stride://localhost/strava?state=s&code=c&scope=activity:read_all"), strava.redirects)
    }

    @Test
    fun exitDemoSuccessSendsNoMessage() = runTest {
        val vm = MainActivityViewModel(UserPreferences(InMemoryDataStore()), FakeDemo(), FakeHealthConnect(), FakeStravaController())
        vm.messages.test {
            vm.exitDemo()
            expectNoEvents()
        }
    }
}
