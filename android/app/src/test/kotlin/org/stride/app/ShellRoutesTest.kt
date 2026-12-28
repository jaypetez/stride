package org.stride.app

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.stride.app.navigation.DeepLink
import org.stride.app.navigation.NavigationTarget
import org.stride.app.navigation.StrideNavigationState
import org.stride.app.navigation.TopLevelDestination
import org.stride.app.navigation.rememberStrideNavigationState
import org.stride.app.ui.StrideApp
import org.stride.core.designsystem.theme.LocalSharedTransitionScope
import org.stride.core.designsystem.theme.LocalStrideAnimatedScope
import org.stride.core.designsystem.theme.StrideMotion
import org.stride.core.designsystem.theme.StrideTheme
import org.stride.core.navigation.EntryProviderInstaller
import org.stride.core.navigation.FitnessRoute
import org.stride.core.navigation.LocalOpenCheckIn
import org.stride.core.navigation.PlanRoute
import org.stride.core.navigation.ReadinessRoute
import org.stride.core.navigation.SessionRoute
import org.stride.core.navigation.SettingsRoute
import org.stride.core.navigation.TodayRoute
import org.stride.core.testing.ScreenshotDefaults
import org.stride.core.ui.ScrollToTopOnReselect
import org.stride.core.ui.TestTags

/** The revamp's shell: page links, the check-in link, scroll to top and the shared-element scopes. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [ScreenshotDefaults.SDK], qualifiers = ScreenshotDefaults.PHONE)
class ShellRoutesTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private lateinit var nav: StrideNavigationState
    private var link by mutableStateOf<NavigationTarget?>(null)
    private var checkIns = 0
    private var sharedScopes = false

    private val tabs: EntryProviderInstaller = {
        entry<TodayRoute> { LongList() }
        entry<PlanRoute> {
            sharedScopes = LocalSharedTransitionScope.current != null && LocalStrideAnimatedScope.current != null
            Text("Plan screen")
        }
        entry<FitnessRoute> { Text("Overview screen") }
        entry<SettingsRoute> { Text("You screen") }
    }

    @Composable
    private fun LongList() {
        val state = rememberLazyListState()
        ScrollToTopOnReselect(state)
        LazyColumn(state = state, modifier = Modifier.testTag("list")) {
            items(100) { Column(Modifier.height(64.dp)) { Text("Row $it") } }
        }
    }

    private fun show(vararg more: EntryProviderInstaller) = compose.setContent {
        nav = rememberStrideNavigationState()
        StrideTheme(reduceMotion = false) {
            StrideApp(
                installers = setOf(tabs, *more),
                navigationState = nav,
                deepLink = link,
                onDeepLinkHandled = { link = null },
                onCheckIn = { checkIns++ }
            )
        }
    }

    private fun open(url: String) {
        compose.runOnUiThread { link = DeepLink.target(url) }
        compose.waitForIdle()
    }

    /** #1313: the button on a run's page. */
    @Test
    fun anyPageCanOpenTheCheckInOverToday() {
        show({ entry<SessionRoute> { Button(onClick = LocalOpenCheckIn.current) { Text("Open the check-in") } } })
        open("stride://plan/day/2026-10-28")
        compose.onNodeWithText("Open the check-in").performClick()
        compose.waitForIdle()
        assertEquals(1, checkIns)
        assertEquals(TopLevelDestination.Today, nav.selected)
    }

    @Test
    fun aPageLinkOpensItsScreenOnItsTab() {
        show({ entry<SessionRoute> { key -> Text("Session on ${key.date}") } })
        open("stride://plan/day/2026-12-17")
        compose.onNodeWithText("Session on 2026-12-17").assertIsDisplayed()
        assertEquals(TopLevelDestination.Plan, nav.selected)
    }

    @Test
    fun theCheckInLinkOpensItOnceOverToday() {
        show()
        open("stride://plan")
        assertEquals(0, checkIns)
        open("stride://today/checkin")
        assertEquals(1, checkIns)
        assertEquals(TopLevelDestination.Today, nav.selected)
    }

    @Test
    fun aSecondTapOnTheShownTabScrollsToTheTop() {
        show()
        compose.onNodeWithTag("list").performScrollToIndex(80)
        compose.onNodeWithText("Row 80").assertIsDisplayed()
        compose.onNodeWithTag(TestTags.NAV_TODAY).performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Row 0").assertIsDisplayed()
    }

    @Test
    fun aTapBackFromAPageKeepsTheScrollPosition() {
        show({ entry<ReadinessRoute> { Text("Readiness screen") } })
        compose.onNodeWithTag("list").performScrollToIndex(80)
        compose.runOnUiThread { nav.navigate(ReadinessRoute) }
        compose.waitForIdle()
        compose.onNodeWithText("Readiness screen").assertIsDisplayed()
        compose.onNodeWithTag(TestTags.NAV_TODAY).performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Row 80").assertIsDisplayed()
    }

    /** Lets [millis] pass frame by frame: a new screen is composed between frames, not on the test's clock. */
    private fun advanceFrames(millis: Int) = repeat(millis / FRAME_MILLIS) {
        compose.mainClock.advanceTimeByFrame()
        compose.waitForIdle()
    }

    /** Back while the page is still coming in: the list under it is where it was left, during the way back and after it. */
    @Test
    fun goingBackDuringATransitionKeepsTheScrollPosition() {
        show({ entry<ReadinessRoute> { Text("Readiness screen") } })
        compose.onNodeWithTag("list").performScrollToIndex(80)
        compose.waitForIdle()
        compose.mainClock.autoAdvance = false
        compose.runOnUiThread { nav.navigate(ReadinessRoute) }
        advanceFrames(StrideMotion.STANDARD_MILLIS / 2)
        // Both screens are there, so the transition is still running.
        compose.onNodeWithText("Readiness screen").assertExists()
        compose.onNodeWithTag("list").assertExists()
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        advanceFrames(StrideMotion.QUICK_MILLIS / 2)
        compose.onNodeWithText("Row 80").assertExists()
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        compose.onNodeWithText("Row 80").assertIsDisplayed()
        compose.onNodeWithText("Readiness screen").assertDoesNotExist()
        assertEquals(1, nav.currentStack.size)
    }

    @Test
    fun screensGetTheSharedElementScopes() {
        show()
        open("stride://plan")
        assertNotNull(nav)
        assertEquals(true, sharedScopes)
    }

    private companion object {
        const val FRAME_MILLIS = 16
    }
}
