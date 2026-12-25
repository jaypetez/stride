package org.stride.app

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import org.stride.core.data.demo.DemoController
import org.stride.core.datastore.UserPreferences
import org.stride.core.testing.MainDispatcherRule

/** AUD-037: the system splash stays up until the settings have loaded, and never past its limit. */
class SplashScreenTest {
    @get:Rule
    val main = MainDispatcherRule()

    /** Settings that load only when [release] completes, like a slow first DataStore read. */
    private class SlowStore(private val release: CompletableDeferred<Unit>) : DataStore<Preferences> {
        override val data: Flow<Preferences> = flow {
            release.await()
            emit(emptyPreferences())
        }

        override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences) = transform(emptyPreferences())
    }

    private object NoDemo : DemoController {
        override suspend fun enter() = Unit

        override suspend fun exit() = Unit
    }

    @Test
    fun splashStaysUntilSettingsLoad() = runTest(main.testDispatcher) {
        val release = CompletableDeferred<Unit>()
        val vm = MainActivityViewModel(UserPreferences(SlowStore(release)), NoDemo, FakeHealthConnect())
        val collector = backgroundScope.launch { vm.uiState.collect {} }
        runCurrent()
        assertTrue(vm.keepSplashOnScreen, "settings not loaded yet: keep the splash")

        release.complete(Unit)
        runCurrent()
        assertFalse(vm.keepSplashOnScreen, "settings loaded: dismiss the splash")
        collector.cancel()
    }

    @Test
    fun splashNeverOutlastsItsLimitWhenTheSettingsStall() = runTest(main.testDispatcher) {
        val vm = MainActivityViewModel(UserPreferences(SlowStore(CompletableDeferred())), NoDemo, FakeHealthConnect())
        backgroundScope.launch { vm.uiState.collect {} }
        runCurrent()
        var now = 10_000L
        val splash = SplashLimit(nowMs = { now }) { vm.keepSplashOnScreen }

        now += SPLASH_LIMIT_MS - 1
        assertTrue(splash.keepSplash(), "still within the limit")
        now += 1
        assertTrue(vm.keepSplashOnScreen, "the settings are still loading")
        assertFalse(splash.keepSplash(), "a stalled read must not hold the app on its logo")
    }

    @Test
    fun splashEndsAsSoonAsTheSettingsAreIn() {
        var loading = true
        val splash = SplashLimit(nowMs = { 0L }) { loading }
        assertTrue(splash.keepSplash())
        loading = false
        assertFalse(splash.keepSplash())
    }
}
