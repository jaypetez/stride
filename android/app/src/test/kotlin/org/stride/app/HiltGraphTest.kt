package org.stride.app

import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import dagger.hilt.android.testing.HiltTestApplication
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.stride.core.testing.ScreenshotDefaults

/** Proves the Hilt graph builds and MainActivity receives the feature entries (ANDF-006). */
@HiltAndroidTest
@RunWith(AndroidJUnit4::class)
@Config(sdk = [ScreenshotDefaults.SDK], application = HiltTestApplication::class)
class HiltGraphTest {
    private val hilt = HiltAndroidRule(this)

    /**
     * Runs the app's composition on the test's own clock. On the phone's dispatcher, which lives as long as the JVM, a
     * message a test before this one left behind can stop every composition, and the splash screen then never ends.
     */
    private val compose = createEmptyComposeRule()

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(hilt).around(compose)

    @Test
    fun mainActivityIsInjectedWithEntryProviders() {
        hilt.inject()
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { assertTrue(it.entryProviderInstallers.isNotEmpty()) }
        }
    }
}
