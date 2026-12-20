package org.stride.app

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlin.test.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.stride.app.navigation.NavigationTarget
import org.stride.app.navigation.PROGRESS_DETAIL_PANE_TAG
import org.stride.app.navigation.PROGRESS_LIST_PANE_TAG
import org.stride.app.navigation.StrideNavigationState
import org.stride.app.navigation.TopLevelDestination
import org.stride.app.navigation.rememberStrideNavigationState
import org.stride.app.ui.StrideApp
import org.stride.core.designsystem.theme.StrideTheme
import org.stride.core.navigation.ActivitiesRoute
import org.stride.core.navigation.EntryProviderInstaller
import org.stride.core.navigation.FitnessRoute
import org.stride.core.navigation.LocalNavigator
import org.stride.core.navigation.MetricDetailRoute
import org.stride.core.navigation.PlanRoute
import org.stride.core.navigation.ProgressPane
import org.stride.core.navigation.ProgressView
import org.stride.core.navigation.SettingsRoute
import org.stride.core.navigation.TodayRoute
import org.stride.core.testing.ScreenshotDefaults

/**
 * NAV-023: on an expanded window the Progress hub and the selected metric show together; compact and medium keep one
 * screen at a time. Back and rotation (saved state) keep the selection.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [ScreenshotDefaults.SDK], qualifiers = ScreenshotDefaults.EXPANDED)
class ProgressListDetailTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private lateinit var nav: StrideNavigationState

    private val installers: Set<EntryProviderInstaller> = setOf({
        entry<TodayRoute> { Text("Today screen") }
        entry<PlanRoute> { Text("Plan screen") }
        entry<SettingsRoute> { Text("You screen") }
        entry<ActivitiesRoute> { Text("Runs screen") }
        entry<FitnessRoute>(metadata = ProgressPane.list()) {
            val navigator = LocalNavigator.current
            Column {
                Text("Overview screen")
                Button(onClick = { navigator.navigate(MetricDetailRoute("form")) }) { Text("Open form") }
                Button(onClick = { navigator.navigate(MetricDetailRoute("vdot")) }) { Text("Open vdot") }
            }
        }
        entry<MetricDetailRoute>(metadata = ProgressPane.detail()) { key -> Text("Metric ${key.metricId}") }
    })

    private val progress = NavigationTarget(TopLevelDestination.Progress, progressView = ProgressView.Overview)

    private fun show() {
        compose.setContent {
            nav = rememberStrideNavigationState(progress)
            StrideTheme { StrideApp(installers = installers, navigationState = nav) }
        }
    }

    private fun back() {
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
    }

    @Test
    fun expandedShowsTheHubAndTheSelectedMetricTogether() {
        show()
        compose.onNodeWithText("Overview screen").assertIsDisplayed()
        compose.onAllNodesWithTag(PROGRESS_DETAIL_PANE_TAG).assertCountEquals(0)

        compose.onNodeWithText("Open form").performClick()
        compose.onNodeWithTag(PROGRESS_LIST_PANE_TAG).assertIsDisplayed()
        compose.onNodeWithTag(PROGRESS_DETAIL_PANE_TAG).assertIsDisplayed()
        compose.onNodeWithText("Overview screen").assertIsDisplayed()
        compose.onNodeWithText("Metric form").assertIsDisplayed()

        // Another tile replaces the page beside the hub; back returns to the one before, then to the hub alone.
        compose.onNodeWithText("Open vdot").performClick()
        compose.onNodeWithText("Metric vdot").assertIsDisplayed()
        compose.onAllNodesWithText("Metric form").assertCountEquals(0)
        back()
        compose.onNodeWithText("Metric form").assertIsDisplayed()
        compose.onNodeWithText("Overview screen").assertIsDisplayed()
        back()
        compose.onNodeWithText("Overview screen").assertIsDisplayed()
        compose.onAllNodesWithTag(PROGRESS_DETAIL_PANE_TAG).assertCountEquals(0)
        assertEquals(listOf(FitnessRoute), nav.currentStack.toList())
    }

    @Test
    fun theSelectionSurvivesRecreation() {
        val restoration = StateRestorationTester(compose)
        restoration.setContent {
            nav = rememberStrideNavigationState(progress)
            StrideTheme { StrideApp(installers = installers, navigationState = nav) }
        }
        compose.onNodeWithText("Open form").performClick()
        restoration.emulateSavedInstanceStateRestore()
        compose.onNodeWithText("Overview screen").assertIsDisplayed()
        compose.onNodeWithText("Metric form").assertIsDisplayed()
        compose.onNodeWithTag(PROGRESS_DETAIL_PANE_TAG).assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = ScreenshotDefaults.MEDIUM)
    fun mediumOpensTheMetricFullScreen() = assertOnePane()

    @Test
    @Config(qualifiers = ScreenshotDefaults.PHONE)
    fun compactOpensTheMetricFullScreen() = assertOnePane()

    private fun assertOnePane() {
        show()
        compose.onNodeWithText("Open form").performClick()
        compose.onNodeWithText("Metric form").assertIsDisplayed()
        compose.onAllNodesWithText("Overview screen").assertCountEquals(0)
        compose.onAllNodesWithTag(PROGRESS_LIST_PANE_TAG).assertCountEquals(0)
        back()
        compose.onNodeWithText("Overview screen").assertIsDisplayed()
    }
}
