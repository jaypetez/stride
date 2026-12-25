package org.stride.app

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.navigation3.runtime.NavKey
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlin.test.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.stride.app.navigation.DeepLink
import org.stride.app.navigation.NavigationTarget
import org.stride.app.navigation.StrideNavigationState
import org.stride.app.navigation.TopLevelDestination
import org.stride.app.navigation.rememberStrideNavigationState
import org.stride.app.navigation.restoreTab
import org.stride.app.ui.StrideApp
import org.stride.core.designsystem.theme.StrideTheme
import org.stride.core.navigation.ActivitiesRoute
import org.stride.core.navigation.ActivityDetailRoute
import org.stride.core.navigation.ActivityRouteMapRoute
import org.stride.core.navigation.CoachRoute
import org.stride.core.navigation.ConnectGarminRoute
import org.stride.core.navigation.EntryProviderInstaller
import org.stride.core.navigation.FitnessRoute
import org.stride.core.navigation.LicencesRoute
import org.stride.core.navigation.LocalNavigator
import org.stride.core.navigation.MethodsRoute
import org.stride.core.navigation.MetricDetailRoute
import org.stride.core.navigation.PlanRoute
import org.stride.core.navigation.ProfileEditRoute
import org.stride.core.navigation.ProgressView
import org.stride.core.navigation.RacesRoute
import org.stride.core.navigation.SettingsRoute
import org.stride.core.navigation.TodayRoute
import org.stride.core.testing.ScreenshotDefaults

/**
 * The shell (ANDF-009, NAV-021): four tabs, Today, Plan, Progress and You; each keeps its stack and state and restores
 * after recreation; every former screen is reachable per the tab map; old links and an old saved tab land on the new
 * location.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [ScreenshotDefaults.SDK], qualifiers = ScreenshotDefaults.PHONE)
class StrideAppNavigationTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private lateinit var nav: StrideNavigationState

    /** The link the test hands the shell, as MainActivity does; the shell clears it once opened. */
    private var link by mutableStateOf<NavigationTarget?>(null)

    private val installers: Set<EntryProviderInstaller> = setOf(
        {
            entry<TodayRoute> {
                var taps by rememberSaveable { mutableIntStateOf(0) }
                Column {
                    Text("Today screen")
                    Button(onClick = { taps++ }) { Text("Tapped $taps") }
                }
            }
        },
        {
            entry<ActivitiesRoute> {
                val navigator = LocalNavigator.current
                Column {
                    Text("Runs screen")
                    Button(onClick = { navigator.navigate(ActivityDetailRoute(42)) }) { Text("Open run") }
                    Button(onClick = { navigator.navigate(RacesRoute) }) { Text("Show records") }
                }
            }
            entry<ActivityDetailRoute> { key -> Text("Run ${key.activityId}") }
            entry<ActivityRouteMapRoute> { key -> Text("Route map ${key.activityId}") }
            entry<RacesRoute> { Text("Records screen") }
        },
        {
            entry<FitnessRoute> { Text("Overview screen") }
            entry<MetricDetailRoute> { key -> Text("Metric ${key.metricId}") }
        },
        {
            entry<PlanRoute> { Text("Plan screen") }
            entry<MethodsRoute> { key -> Text("Methods ${key.anchor ?: "top"}") }
        },
        {
            entry<SettingsRoute> { Text("You screen") }
            entry<ProfileEditRoute> { Text("Profile screen") }
            entry<LicencesRoute> { Text("Licences screen") }
            entry<ConnectGarminRoute> { Text("Garmin screen") }
        },
        { entry<CoachRoute> { key -> Text("Coach ${key.activityId ?: "chat"}") } }
    )

    private fun show(initial: NavigationTarget? = null) {
        compose.setContent {
            nav = if (initial == null) rememberStrideNavigationState() else rememberStrideNavigationState(initial)
            StrideTheme { StrideApp(installers = installers, navigationState = nav) }
        }
    }

    private fun onUi(block: () -> Unit) {
        compose.runOnUiThread(block)
        compose.waitForIdle()
    }

    private fun assertShows(tab: TopLevelDestination, text: String) {
        compose.onNodeWithText(text).assertIsDisplayed()
        assertEquals(tab, nav.selected, text)
    }

    @Test
    fun theBarHasFourTabs() {
        show()
        for (tab in listOf("Today", "Plan", "Progress", "You")) compose.onNodeWithContentDescription("$tab tab").assertIsDisplayed()
        compose.onAllNodesWithContentDescription("Runs tab").assertCountEquals(0)
        compose.onAllNodesWithContentDescription("Fitness tab").assertCountEquals(0)
    }

    @Test
    fun startsOnTodayAndSwitchesTabs() {
        show()
        assertShows(TopLevelDestination.Today, "Today screen")
        compose.onNodeWithContentDescription("Progress tab").performClick()
        assertShows(TopLevelDestination.Progress, "Overview screen")
        compose.onNodeWithContentDescription("Plan tab").performClick()
        assertShows(TopLevelDestination.Plan, "Plan screen")
        compose.onNodeWithContentDescription("You tab").performClick()
        assertShows(TopLevelDestination.You, "You screen")
    }

    @Test
    fun everyFormerScreenIsReachablePerTheTabMap() {
        show()
        // Each former screen, opened the way the app opens it, lands on the tab docs/design/progress.md §5 names.
        val map: List<Triple<NavKey?, NavKey, Pair<TopLevelDestination, String>>> = listOf(
            Triple(null, TodayRoute, TopLevelDestination.Today to "Today screen"),
            Triple(TodayRoute, CoachRoute(), TopLevelDestination.Today to "Coach chat"),
            Triple(TodayRoute, ActivityDetailRoute(5), TopLevelDestination.Today to "Run 5"),
            Triple(null, PlanRoute, TopLevelDestination.Plan to "Plan screen"),
            Triple(PlanRoute, MethodsRoute("paces"), TopLevelDestination.Plan to "Methods paces"),
            Triple(null, FitnessRoute, TopLevelDestination.Progress to "Overview screen"),
            Triple(FitnessRoute, MetricDetailRoute("form"), TopLevelDestination.Progress to "Metric form"),
            Triple(null, ActivitiesRoute, TopLevelDestination.Progress to "Runs screen"),
            Triple(ActivitiesRoute, ActivityDetailRoute(42), TopLevelDestination.Progress to "Run 42"),
            Triple(ActivitiesRoute, ActivityRouteMapRoute(42), TopLevelDestination.Progress to "Route map 42"),
            Triple(null, RacesRoute, TopLevelDestination.Progress to "Records screen"),
            Triple(null, SettingsRoute, TopLevelDestination.You to "You screen"),
            Triple(SettingsRoute, ProfileEditRoute, TopLevelDestination.You to "Profile screen"),
            Triple(SettingsRoute, LicencesRoute, TopLevelDestination.You to "Licences screen"),
            Triple(SettingsRoute, ConnectGarminRoute, TopLevelDestination.You to "Garmin screen"),
            Triple(SettingsRoute, MethodsRoute(), TopLevelDestination.You to "Methods top"),
            Triple(SettingsRoute, CoachRoute(), TopLevelDestination.You to "Coach chat")
        )
        for ((from, key, expected) in map) {
            onUi {
                from?.let(nav::navigate)
                nav.navigate(key)
            }
            assertShows(expected.first, expected.second)
            onUi { nav.reselect(nav.selected) }
        }
    }

    @Test
    fun progressViewsSwitchAtTheRootAndRetappingPopsToTheView() {
        show()
        compose.onNodeWithContentDescription("Progress tab").performClick()
        onUi { nav.navigate(ActivitiesRoute) }
        assertShows(TopLevelDestination.Progress, "Runs screen")
        assertEquals(ProgressView.Runs, nav.progressView)
        compose.onNodeWithText("Open run").performClick()
        compose.onNodeWithText("Run 42").assertIsDisplayed()
        // Re-tapping Progress pops back to the current view's root, not to Overview.
        compose.onNodeWithContentDescription("Progress tab").performClick()
        assertShows(TopLevelDestination.Progress, "Runs screen")
        compose.onNodeWithText("Show records").performClick()
        assertShows(TopLevelDestination.Progress, "Records screen")
        assertEquals(listOf<NavKey>(RacesRoute), nav.stacks.getValue(TopLevelDestination.Progress).toList())
        // The chosen view survives switching tabs.
        compose.onNodeWithContentDescription("Today tab").performClick()
        compose.onNodeWithContentDescription("Progress tab").performClick()
        assertShows(TopLevelDestination.Progress, "Records screen")
    }

    @Test
    fun tabsKeepTheirOwnBackStackAndState() {
        show()
        compose.onNodeWithText("Tapped 0").performClick()
        compose.onNodeWithText("Tapped 1").assertIsDisplayed()

        onUi { nav.navigate(ActivitiesRoute) }
        compose.onNodeWithText("Open run").performClick()
        compose.onNodeWithText("Run 42").assertIsDisplayed()

        compose.onNodeWithContentDescription("Today tab").performClick()
        compose.onNodeWithText("Tapped 1").assertIsDisplayed()

        compose.onNodeWithContentDescription("Progress tab").performClick()
        compose.onNodeWithText("Run 42").assertIsDisplayed()
    }

    /** A page with something to lose (a strength session) is asked first; without its guard the tab closes it as before. */
    @Test
    fun aGuardedPageStaysOpenWhenItsTabIsTappedAgain() {
        show()
        var asked = 0
        onUi { nav.navigate(CoachRoute()) }
        val release = nav.guardReselect { asked++ }
        compose.onNodeWithContentDescription("Today tab").performClick()
        assertShows(TopLevelDestination.Today, "Coach chat")
        assertEquals(1, asked)

        val next = nav.guardReselect { asked++ }
        release()
        compose.onNodeWithContentDescription("Today tab").performClick()
        assertShows(TopLevelDestination.Today, "Coach chat")
        assertEquals(2, asked, "the page before does not take away the next one's")

        next()
        compose.onNodeWithContentDescription("Today tab").performClick()
        assertShows(TopLevelDestination.Today, "Today screen")
    }

    /** "Open Today" on a page of the Today tab, "Make a plan" on one of the Plan tab: the page closes. */
    @Test
    fun aTabsOwnKeyClosesThePagesAboveItsRoot() {
        show()
        onUi { nav.navigate(CoachRoute()) }
        assertShows(TopLevelDestination.Today, "Coach chat")
        onUi { nav.navigate(TodayRoute) }
        assertShows(TopLevelDestination.Today, "Today screen")

        onUi {
            nav.navigate(PlanRoute)
            nav.navigate(MethodsRoute("paces"))
            nav.navigate(TodayRoute)
            nav.navigate(PlanRoute)
        }
        assertShows(TopLevelDestination.Plan, "Methods paces")
        onUi { nav.navigate(PlanRoute) }
        assertShows(TopLevelDestination.Plan, "Plan screen")
    }

    @Test
    fun backStackAndProgressViewSurviveRecreation() {
        val restoration = StateRestorationTester(compose)
        restoration.setContent {
            nav = rememberStrideNavigationState()
            StrideTheme { StrideApp(installers = installers, navigationState = nav) }
        }
        onUi { nav.navigate(ActivitiesRoute) }
        compose.onNodeWithText("Open run").performClick()
        restoration.emulateSavedInstanceStateRestore()
        assertShows(TopLevelDestination.Progress, "Run 42")
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        assertShows(TopLevelDestination.Progress, "Runs screen")
    }

    @Test
    fun backPopsDetailThenReturnsToToday() {
        show()
        onUi { nav.navigate(ActivitiesRoute) }
        compose.onNodeWithText("Open run").performClick()
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.onNodeWithText("Runs screen").assertIsDisplayed()
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        assertShows(TopLevelDestination.Today, "Today screen")
    }

    @Test
    fun oldDeepLinksLandOnTheNewLocation() {
        compose.setContent {
            nav = rememberStrideNavigationState()
            StrideTheme { StrideApp(installers = installers, navigationState = nav, deepLink = link, onDeepLinkHandled = { link = null }) }
        }
        open("stride://runs/42")
        assertShows(TopLevelDestination.Progress, "Run 42")
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        assertShows(TopLevelDestination.Progress, "Runs screen")

        open("stride://runs/races")
        assertShows(TopLevelDestination.Progress, "Records screen")
        open("stride://fitness")
        assertShows(TopLevelDestination.Progress, "Overview screen")
        open("stride://runs")
        assertShows(TopLevelDestination.Progress, "Runs screen")
        open("stride://settings")
        assertShows(TopLevelDestination.You, "You screen")
        open("stride://progress/metric/hrv")
        assertShows(TopLevelDestination.Progress, "Metric hrv")
        open("stride://you/methods/caps")
        assertShows(TopLevelDestination.You, "Methods caps")
        open("stride://nowhere")
        assertShows(TopLevelDestination.Today, "Today screen")
    }

    /** A scenario link replaces the data, so no tab keeps a page of the data before it. */
    @Test
    fun aFreshStartClosesThePagesOfEveryTab() {
        compose.setContent {
            nav = rememberStrideNavigationState()
            StrideTheme { StrideApp(installers = installers, navigationState = nav, deepLink = link, onDeepLinkHandled = { link = null }) }
        }
        open("stride://progress/metric/hrv")
        onUi {
            nav.navigate(PlanRoute)
            nav.navigate(MethodsRoute("paces"))
        }
        assertShows(TopLevelDestination.Plan, "Methods paces")
        onUi { link = NavigationTarget.FreshStart }
        compose.waitUntil(5_000) { link == null }
        compose.waitForIdle()
        assertShows(TopLevelDestination.Today, "Today screen")
        compose.onNodeWithContentDescription("Plan tab").performClick()
        assertShows(TopLevelDestination.Plan, "Plan screen")
        compose.onNodeWithContentDescription("Progress tab").performClick()
        assertShows(TopLevelDestination.Progress, "Overview screen")
    }

    @Test
    fun anOldSavedRunsTabRestoresToProgressRuns() {
        // Index 1 was the Runs tab before NAV-021.
        show(initial = restoreTab(1))
        assertShows(TopLevelDestination.Progress, "Runs screen")
        assertEquals(ProgressView.Runs, nav.progressView)
    }

    @Test
    fun anOldSavedFitnessTabRestoresToProgressOverview() {
        // Index 2 was the Fitness tab, 3 Plan and 4 You.
        show(initial = restoreTab(2))
        assertShows(TopLevelDestination.Progress, "Overview screen")
    }

    @Test
    fun anOldSavedPlanTabStaysOnPlan() {
        show(initial = restoreTab(3))
        assertShows(TopLevelDestination.Plan, "Plan screen")
    }

    private fun open(uri: String) {
        onUi { link = DeepLink.target(uri) }
        compose.waitUntil(5_000) { link == null }
        compose.waitForIdle()
    }
}
