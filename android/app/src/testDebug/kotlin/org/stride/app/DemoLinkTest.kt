package org.stride.app

import android.content.Intent
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.core.net.toUri
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import dagger.hilt.android.testing.HiltTestApplication
import javax.inject.Inject
import kotlin.test.assertFailsWith
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.stride.core.datastore.DemoLockedException
import org.stride.core.datastore.SecretStore
import org.stride.core.testing.ScreenshotDefaults

/** Debug builds: the scenario link on a fresh install, then the You tab's switch, on the real app graph. */
@HiltAndroidTest
@RunWith(AndroidJUnit4::class)
@Config(sdk = [ScreenshotDefaults.SDK], qualifiers = ScreenshotDefaults.PHONE, application = HiltTestApplication::class)
class DemoLinkTest {
    private val hilt = HiltAndroidRule(this)
    private val compose = createEmptyComposeRule()

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(hilt).around(compose)

    private fun waitFor(text: String) =
        compose.waitUntil(60_000) { compose.onAllNodes(hasText(text)).fetchSemanticsNodes().isNotEmpty() }

    @Inject
    lateinit var secrets: SecretStore

    /** The real graph binds the lock, and the shell shows its message. */
    @Test
    fun deletingInADemoOnlyOffersToExitIt() {
        hilt.inject()
        ActivityScenario.launch<MainActivity>(link()).use {
            waitFor("Exit demo")
            compose.onNodeWithContentDescription("You tab").performClick()
            waitFor("Delete all data")
            compose.onNodeWithText("Delete all data").performScrollTo().performClick()
            waitFor("You are in demo mode")
            compose.onNodeWithText("Delete all data?").assertDoesNotExist()
            assertFailsWith<DemoLockedException> { runBlocking { secrets.clearGarminKey() } }
            compose.onNodeWithText("Exit the demo").performClick()
            waitFor("Welcome to Stride")
        }
    }

    private fun link() = Intent(Intent.ACTION_VIEW, "stride://debug/demo/new-user".toUri())
        .setClass(ApplicationProvider.getApplicationContext(), MainActivity::class.java)

    @Test
    fun theLinkOpensAScenarioAndTheYouTabLeavesIt() {
        hilt.inject()
        ActivityScenario.launch<MainActivity>(link()).use {
            waitFor("Exit demo")
            compose.onNodeWithContentDescription("You tab").performClick()
            waitFor("Demo and debug")
            compose.onNodeWithTag("you.demo-and-debug").performClick()
            waitFor("Exit to my own data")
            compose.onNodeWithTag("debug.demo.exit").performClick()
            // The app was never set up, so leaving the demo shows the welcome screen again.
            waitFor("Welcome to Stride")
        }
    }
}
