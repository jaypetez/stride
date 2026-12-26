package org.stride.app

import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.entryProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import dagger.hilt.android.testing.HiltTestApplication
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.stride.core.navigation.AboutRoute
import org.stride.core.navigation.ActivitiesRoute
import org.stride.core.navigation.ActivityDetailRoute
import org.stride.core.navigation.ActivityRouteMapRoute
import org.stride.core.navigation.AppearanceRoute
import org.stride.core.navigation.CoachRoute
import org.stride.core.navigation.ConnectGarminRoute
import org.stride.core.navigation.ConnectHealthRoute
import org.stride.core.navigation.ConnectionsRoute
import org.stride.core.navigation.DataPrivacyRoute
import org.stride.core.navigation.FitnessRoute
import org.stride.core.navigation.FuelRoute
import org.stride.core.navigation.GoalRoute
import org.stride.core.navigation.LicencesRoute
import org.stride.core.navigation.MethodsRoute
import org.stride.core.navigation.MetricDetailRoute
import org.stride.core.navigation.NotificationsRoute
import org.stride.core.navigation.OnboardingRoute
import org.stride.core.navigation.PlanEditRoute
import org.stride.core.navigation.PlanRoute
import org.stride.core.navigation.ProfileEditRoute
import org.stride.core.navigation.RaceDayRoute
import org.stride.core.navigation.RacePacingRoute
import org.stride.core.navigation.RaceRoute
import org.stride.core.navigation.RacesRoute
import org.stride.core.navigation.ReadinessRoute
import org.stride.core.navigation.SessionRoute
import org.stride.core.navigation.SettingsRoute
import org.stride.core.navigation.ShoesRoute
import org.stride.core.navigation.StrengthRoute
import org.stride.core.navigation.TodayRoute
import org.stride.core.navigation.WeekRoute
import org.stride.core.testing.ScreenshotDefaults

/** Opening a route no feature registered crashes the app, so each one must have its screen in some feature module. */
@HiltAndroidTest
@RunWith(AndroidJUnit4::class)
@Config(sdk = [ScreenshotDefaults.SDK], application = HiltTestApplication::class)
class EveryRouteHasAScreenTest {
    private val hilt = HiltAndroidRule(this)

    /**
     * Runs the app's composition on the test's own clock. On the phone's dispatcher, which lives as long as the JVM, a
     * message a test before this one left behind can stop every composition, and the splash screen then never ends.
     */
    private val compose = createEmptyComposeRule()

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(hilt).around(compose)

    private val routes: List<NavKey> = listOf(
        TodayRoute, ActivitiesRoute, FitnessRoute, PlanRoute, SettingsRoute, ActivityDetailRoute(1), ActivityRouteMapRoute(1),
        ConnectGarminRoute, OnboardingRoute, CoachRoute(), LicencesRoute, RacesRoute, MethodsRoute(), ProfileEditRoute, GoalRoute,
        AppearanceRoute, NotificationsRoute, ConnectionsRoute, ConnectHealthRoute, DataPrivacyRoute, AboutRoute,
        MetricDetailRoute("form"), SessionRoute("2026-12-17"), WeekRoute(), RaceRoute, RaceDayRoute, RacePacingRoute, PlanEditRoute,
        FuelRoute, StrengthRoute(), ReadinessRoute, ShoesRoute
    )

    @Test
    fun everyRouteHasAScreen() {
        hilt.inject()
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                val provider = entryProvider<NavKey> { activity.entryProviderInstallers.forEach { install -> install() } }
                // An unknown route throws here.
                routes.forEach { assertNotNull(provider(it), "$it") }
            }
        }
    }

    /** The list above is every route StrideRoutes.kt declares, so a new one cannot be forgotten. */
    @Test
    fun theListIsComplete() {
        val source = File("../core/navigation/src/main/kotlin/org/stride/core/navigation/StrideRoutes.kt").readText()
        val declared = Regex("""^data (?:object|class) (\w+Route)\b""", RegexOption.MULTILINE).findAll(source).map {
            it.groupValues[1]
        }.toSet()
        assertEquals(declared, routes.map { it::class.simpleName }.toSet())
    }
}
