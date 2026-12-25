package org.stride.app

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.printToString
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import dagger.hilt.android.testing.HiltTestApplication
import javax.inject.Inject
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.stride.core.data.demo.DemoMode
import org.stride.core.datastore.UserPreferences
import org.stride.core.model.AthleteProfile
import org.stride.core.testing.ScreenshotDefaults
import org.stride.core.ui.TestTags

/**
 * The real app (Hilt graph, real feature screens, demo data through the real
 * pipeline): Today → Progress → Runs → activity detail (mirrors the Maestro flow).
 */
@HiltAndroidTest
@RunWith(AndroidJUnit4::class)
@Config(sdk = [ScreenshotDefaults.SDK], qualifiers = ScreenshotDefaults.PHONE, application = HiltTestApplication::class)
class DemoJourneyTest {
    private val hilt = HiltAndroidRule(this)
    private val compose = createEmptyComposeRule()

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(hilt).around(compose)

    @Inject lateinit var demoMode: DemoMode

    @Inject lateinit var prefs: UserPreferences

    @Test
    fun todayRunsDetailAndBack() {
        hilt.inject()
        runBlocking {
            prefs.completeOnboarding(AthleteProfile(name = "Journey", birthYear = 1990), parqFlagged = false)
            demoMode.enter()
        }
        ActivityScenario.launch(MainActivity::class.java).use {
            compose.waitUntil(20_000) { compose.onAllNodesWithTag(TestTags.TODAY_READY).fetchSemanticsNodes().isNotEmpty() }
            // Runs live under Progress since NAV-021.
            compose.onNodeWithTag(TestTags.NAV_PROGRESS).performClick()
            compose.onNodeWithTag("progress.segment.runs").performClick()
            compose.waitUntil(10_000) { compose.onAllNodesWithTag(TestTags.RUN_ROW).fetchSemanticsNodes().isNotEmpty() }
            compose.onAllNodesWithTag(TestTags.RUN_ROW).onFirst().performClick()
            try {
                compose.waitUntil(15_000) { compose.onAllNodesWithTag(TestTags.RUN_LOAD).fetchSemanticsNodes().isNotEmpty() }
            } catch (e: Throwable) {
                throw AssertionError("Activity detail did not render. Tree:\n" + compose.onRoot(useUnmergedTree = true).printToString(), e)
            }
            compose.onNodeWithTag(TestTags.RUN_SPLITS).performScrollTo().assertIsDisplayed()
        }
    }
}
