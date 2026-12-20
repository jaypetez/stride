package org.stride.app.navigation

import androidx.navigation3.runtime.NavKey
import kotlin.test.assertEquals
import org.junit.Test
import org.stride.core.navigation.ActivityDetailRoute
import org.stride.core.navigation.CoachRoute
import org.stride.core.navigation.ConnectGarminRoute
import org.stride.core.navigation.LicencesRoute
import org.stride.core.navigation.MethodsRoute
import org.stride.core.navigation.MetricDetailRoute
import org.stride.core.navigation.ProfileEditRoute
import org.stride.core.navigation.ProgressView

/** NAV-021: the `stride://` links iOS opens, the old Runs and Fitness links on their new places, and Today for the rest. */
class DeepLinkTest {
    private val today = NavigationTarget(TopLevelDestination.Today)
    private val plan = NavigationTarget(TopLevelDestination.Plan)
    private val you = NavigationTarget(TopLevelDestination.You)

    private fun progress(view: ProgressView, vararg path: NavKey) =
        NavigationTarget(TopLevelDestination.Progress, path.toList(), view)

    private fun assertOpens(expected: NavigationTarget, link: String) = assertEquals(expected, DeepLink.target(link), link)

    @Test
    fun theNewPathsOpenTheirScreens() {
        assertOpens(today, "stride://today")
        assertOpens(today.copy(path = listOf(CoachRoute())), "stride://coach")
        assertOpens(today.copy(path = listOf(CoachRoute(42))), "stride://coach/42")
        assertOpens(today.copy(path = listOf(CoachRoute(metricId = "form"))), "stride://coach/metric/form")
        assertOpens(today.copy(path = listOf(CoachRoute(metricId = "loadRatio"))), "stride://coach/metric/loadRatio")
        assertOpens(plan, "stride://plan")
        assertOpens(plan, "stride://plan/day/2026-12-17")
        assertOpens(plan.copy(path = listOf(MethodsRoute())), "stride://plan/methods")
        assertOpens(plan.copy(path = listOf(MethodsRoute("paces"))), "stride://plan/methods/paces")
        assertOpens(progress(ProgressView.Overview), "stride://progress")
        assertOpens(progress(ProgressView.Overview), "stride://progress/overview")
        assertOpens(progress(ProgressView.Overview, MetricDetailRoute("loadRatio")), "stride://progress/metric/loadRatio")
        assertOpens(progress(ProgressView.Runs), "stride://progress/runs")
        assertOpens(progress(ProgressView.Runs, ActivityDetailRoute(42)), "stride://progress/runs/42")
        assertOpens(progress(ProgressView.Records), "stride://progress/records")
        assertOpens(you, "stride://you")
        assertOpens(you.copy(path = listOf(ProfileEditRoute)), "stride://you/profile")
        assertOpens(you.copy(path = listOf(LicencesRoute)), "stride://you/licences")
        assertOpens(you.copy(path = listOf(ConnectGarminRoute)), "stride://you/garmin")
        assertOpens(you.copy(path = listOf(MethodsRoute())), "stride://you/methods")
        assertOpens(you.copy(path = listOf(MethodsRoute("vdot"))), "stride://you/methods/vdot")
    }

    @Test
    fun oldLinksRedirectToTheNewPlaces() {
        assertOpens(progress(ProgressView.Runs), "stride://runs")
        assertOpens(progress(ProgressView.Runs, ActivityDetailRoute(7)), "stride://runs/7")
        assertOpens(progress(ProgressView.Records), "stride://runs/races")
        assertOpens(progress(ProgressView.Overview), "stride://fitness")
        assertOpens(you, "stride://settings")
        assertOpens(you.copy(path = listOf(ProfileEditRoute)), "stride://settings/profile")
        // Scheme and host are case-insensitive, as on iOS.
        assertOpens(progress(ProgressView.Runs), "STRIDE://Runs")
    }

    @Test
    fun anythingElseOpensToday() {
        listOf(
            null,
            "",
            "not a link",
            "https://stride.example/runs",
            "stride://",
            "stride://nowhere",
            "stride://today/extra",
            "stride://runs/0",
            "stride://runs/-3",
            "stride://runs/abc",
            "stride://runs/1/2",
            "stride://progress/runs/x",
            "stride://progress/metric/notAMetric",
            "stride://progress/metric",
            "stride://progress/records/1",
            "stride://progress/overview/1",
            "stride://fitness/1",
            "stride://plan/day/2026-1-17",
            "stride://plan/day/yyyy-MM-dd",
            "stride://plan/methods/nope",
            "stride://plan/elsewhere",
            "stride://coach/metric/nope",
            "stride://coach/abc",
            "stride://you/elsewhere",
            "stride://you/profile/1"
        ).forEach { assertEquals(NavigationTarget.Home, DeepLink.target(it), "$it") }
    }

    @Test
    fun dayKeysAreCheckedByShapeOnly() {
        assertEquals(true, DeepLink.isDayKey("2026-02-30"))
        assertEquals(false, DeepLink.isDayKey("2026/12/17"))
        assertEquals(false, DeepLink.isDayKey("2026-12-170"))
    }
}
