package org.stride.app

import androidx.compose.material3.Text
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.stride.app.navigation.NavigationTarget
import org.stride.app.navigation.TopLevelDestination
import org.stride.app.navigation.rememberStrideNavigationState
import org.stride.app.ui.StrideApp
import org.stride.core.designsystem.theme.StrideTheme
import org.stride.core.navigation.ActivitiesRoute
import org.stride.core.navigation.EntryProviderInstaller
import org.stride.core.navigation.FitnessRoute
import org.stride.core.navigation.MetricDetailRoute
import org.stride.core.navigation.PlanRoute
import org.stride.core.navigation.ProgressPane
import org.stride.core.navigation.ProgressView
import org.stride.core.navigation.SettingsRoute
import org.stride.core.navigation.TodayRoute
import org.stride.core.testing.ScreenshotDefaults
import org.stride.core.testing.captureScreenshot

/** The shell at compact (bar), medium and expanded (rail) widths (ANDF-010) with its four tabs (NAV-021). */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [ScreenshotDefaults.SDK])
class ShellScreenshotTest {
    private val installers: Set<EntryProviderInstaller> = setOf({
        entry<TodayRoute> { Text("Today") }
        entry<FitnessRoute> { Text("Progress") }
        entry<PlanRoute> { Text("Plan") }
        entry<SettingsRoute> { Text("You") }
    })

    @Test
    @Config(qualifiers = ScreenshotDefaults.PHONE)
    fun compact() = snap("compact")

    @Test
    @Config(qualifiers = ScreenshotDefaults.MEDIUM)
    fun medium() = snap("medium")

    @Test
    @Config(qualifiers = ScreenshotDefaults.EXPANDED)
    fun expanded() = snap("expanded")

    /** NAV-023: Progress on an expanded window, the hub and the open metric side by side. */
    @Test
    @Config(qualifiers = ScreenshotDefaults.EXPANDED)
    fun progressListDetail() = captureScreenshot("src/test/screenshots/shell_progress_list_detail.png") {
        val panes: Set<EntryProviderInstaller> = setOf({
            entry<TodayRoute> { Text("Today") }
            entry<PlanRoute> { Text("Plan") }
            entry<SettingsRoute> { Text("You") }
            entry<ActivitiesRoute> { Text("Runs") }
            entry<FitnessRoute>(metadata = ProgressPane.list()) { Text("Progress hub") }
            entry<MetricDetailRoute>(metadata = ProgressPane.detail()) { key -> Text("Metric ${key.metricId}") }
        })
        val target = NavigationTarget(TopLevelDestination.Progress, path = listOf(MetricDetailRoute("form")), ProgressView.Overview)
        StrideTheme(darkTheme = false) {
            StrideApp(installers = panes, navigationState = rememberStrideNavigationState(target))
        }
    }

    private fun snap(name: String) = captureScreenshot("src/test/screenshots/shell_$name.png") {
        StrideTheme(darkTheme = false) { StrideApp(installers = installers, demoMode = name == "compact") }
    }
}
