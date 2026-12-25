package org.stride.app

import android.content.Intent
import androidx.compose.ui.test.hasTestTag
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
import androidx.test.platform.app.InstrumentationRegistry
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
            waitFor("Data and privacy")
            compose.onNodeWithTag("you.data").performScrollTo().performClick()
            waitFor("Delete all data")
            compose.onNodeWithTag("you.delete").performScrollTo().performClick()
            waitFor("You are in demo mode")
            compose.onNodeWithText("Delete all data?").assertDoesNotExist()
            assertFailsWith<DemoLockedException> { runBlocking { secrets.clearGarminKey() } }
            compose.onNodeWithText("Exit the demo").performClick()
            compose.waitUntil(60_000) { compose.onAllNodes(hasTestTag("onboarding.step.welcome")).fetchSemanticsNodes().isNotEmpty() }
        }
    }

    /** The next scenario starts on Today, and the page left open on another tab is gone. */
    @Test
    fun anotherScenarioClosesTheOpenPages() {
        hilt.inject()
        ActivityScenario.launch<MainActivity>(link()).use { scenario ->
            waitFor("Exit demo")
            scenario.open("stride://plan/week")
            compose.waitUntil(60_000) { compose.onAllNodes(hasTestTag("week.screen")).fetchSemanticsNodes().isNotEmpty() }
            scenario.open("stride://debug/demo/just-ran")
            compose.waitUntil(60_000) { compose.onAllNodes(hasTestTag("week.screen")).fetchSemanticsNodes().isEmpty() }
            compose.onNodeWithTag("nav.plan").performClick()
            compose.waitForIdle()
            compose.onNodeWithTag("week.screen").assertDoesNotExist()
        }
    }

    /** What Android does with a link while the app is open: the activity is `singleTop`. */
    private fun ActivityScenario<MainActivity>.open(uri: String) =
        onActivity { InstrumentationRegistry.getInstrumentation().callActivityOnNewIntent(it, link(uri)) }

    private fun link(uri: String = "stride://debug/demo/new-user") = Intent(Intent.ACTION_VIEW, uri.toUri())
        .setClass(ApplicationProvider.getApplicationContext(), MainActivity::class.java)

    @Test
    fun theLinkOpensAScenarioAndTheYouTabLeavesIt() {
        hilt.inject()
        ActivityScenario.launch<MainActivity>(link()).use {
            waitFor("Exit demo")
            compose.onNodeWithContentDescription("You tab").performClick()
            waitFor("Demo and debug")
            compose.onNodeWithTag("you.demo-and-debug").performScrollTo().performClick()
            waitFor("Exit to my own data")
            compose.onNodeWithTag("debug.demo.exit").performClick()
            // The app was never set up, so leaving the demo shows the welcome screen again.
            waitFor("Get started")
        }
    }
}
