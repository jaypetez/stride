package org.stride.app

import app.cash.turbine.test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import org.stride.core.data.demo.DemoController
import org.stride.core.data.testing.InMemoryDataStore
import org.stride.core.data.testing.flakyPreferences
import org.stride.core.datastore.UserPreferences
import org.stride.core.model.AthleteProfile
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
        val vm = MainActivityViewModel(prefs, FakeDemo(), FakeHealthConnect())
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
    fun aFailedReadAsksToTryAgainAndAGoodOneOpensTheApp() = runTest {
        val real = InMemoryDataStore()
        UserPreferences(real).completeOnboarding(AthleteProfile(name = "Sam"), parqFlagged = false)
        val (prefs, store) = flakyPreferences(real, failures = 2)
        val vm = MainActivityViewModel(prefs, FakeDemo(), FakeHealthConnect())
        vm.uiState.test {
            assertEquals(MainUiState.Unreadable(again = false), awaitItem(), "never onboarding, which the defaults would open")
            assertFalse(vm.keepSplashOnScreen)

            vm.retrySettings()
            assertEquals(MainUiState.Unreadable(again = true), awaitItem())

            vm.retrySettings()
            val ready = assertIs<MainUiState.Ready>(awaitItem())
            assertTrue(ready.settings.onboardingComplete)
            assertEquals("Sam", ready.settings.profile.name)
            assertEquals(0, store.writes, "nothing was written meanwhile")
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun aReadThatKeepsFailingNeverCrashesOrWrites() = runTest {
        val (prefs, store) = flakyPreferences(InMemoryDataStore(), failures = Int.MAX_VALUE)
        val vm = MainActivityViewModel(prefs, FakeDemo(), FakeHealthConnect())
        vm.uiState.test {
            repeat(5) { vm.retrySettings() }
            assertEquals(MainUiState.Unreadable(again = true), expectMostRecentItem())
            cancelAndIgnoreRemainingEvents()
        }
        assertEquals(0, store.writes)
    }

    @Test
    fun staysLoadingWithoutSubscribers() = runTest {
        val vm = MainActivityViewModel(UserPreferences(InMemoryDataStore()), FakeDemo(), FakeHealthConnect())
        assertEquals(MainUiState.Loading, vm.uiState.value, "WhileSubscribed: nothing is read until the UI collects")
    }

    @Test
    fun exitDemoDelegatesToTheController() = runTest {
        val demo = FakeDemo()
        val vm = MainActivityViewModel(UserPreferences(InMemoryDataStore()), demo, FakeHealthConnect())
        vm.exitDemo()
        assertEquals(1, demo.exits)
    }

    @Test
    fun exitDemoFailureDoesNotCrashAndAsksTheUserToRetry() = runTest {
        val demo = FakeDemo(failure = IllegalStateException("wipe failed"))
        val prefs = UserPreferences(InMemoryDataStore())
        prefs.setDemoMode(true)
        val vm = MainActivityViewModel(prefs, demo, FakeHealthConnect())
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
        val vm = MainActivityViewModel(UserPreferences(InMemoryDataStore()), FakeDemo(), health)
        vm.onOpened()
        vm.onOpened()
        assertEquals(2, health.opened)
    }

    @Test
    fun exitDemoSuccessSendsNoMessage() = runTest {
        val vm = MainActivityViewModel(UserPreferences(InMemoryDataStore()), FakeDemo(), FakeHealthConnect())
        vm.messages.test {
            vm.exitDemo()
            expectNoEvents()
        }
    }
}
