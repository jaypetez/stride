package org.stride.app.navigation

import androidx.navigation3.runtime.NavKey
import java.time.LocalDate
import kotlin.test.assertEquals
import org.junit.Test
import org.stride.core.navigation.AboutRoute
import org.stride.core.navigation.ActivityDetailRoute
import org.stride.core.navigation.AppearanceRoute
import org.stride.core.navigation.CoachRoute
import org.stride.core.navigation.ConnectGarminRoute
import org.stride.core.navigation.ConnectHealthRoute
import org.stride.core.navigation.ConnectionsRoute
import org.stride.core.navigation.DataPrivacyRoute
import org.stride.core.navigation.FuelRoute
import org.stride.core.navigation.GoalRoute
import org.stride.core.navigation.LicencesRoute
import org.stride.core.navigation.MethodsRoute
import org.stride.core.navigation.MetricDetailRoute
import org.stride.core.navigation.NotificationsRoute
import org.stride.core.navigation.PlanEditRoute
import org.stride.core.navigation.ProfileEditRoute
import org.stride.core.navigation.ProgressView
import org.stride.core.navigation.RaceDayRoute
import org.stride.core.navigation.RaceRoute
import org.stride.core.navigation.ReadinessRoute
import org.stride.core.navigation.SessionRoute
import org.stride.core.navigation.StrengthRoute
import org.stride.core.navigation.WeekRoute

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
        assertOpens(plan.copy(path = listOf(MethodsRoute())), "stride://plan/methods")
        assertOpens(plan.copy(path = listOf(MethodsRoute("paces"))), "stride://plan/methods/paces")
        assertOpens(progress(ProgressView.Overview), "stride://progress")
        assertOpens(progress(ProgressView.Overview), "stride://progress/overview")
        assertOpens(progress(ProgressView.Overview, MetricDetailRoute("loadRatio")), "stride://progress/metric/loadRatio")
        assertOpens(progress(ProgressView.Overview, MetricDetailRoute("runningLoad")), "stride://progress/metric/runningLoad")
        assertOpens(progress(ProgressView.Overview, MetricDetailRoute("durability")), "stride://progress/metric/durability")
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
    fun theSubPagesOfYouOpen() {
        val pages = mapOf(
            "goal" to GoalRoute,
            "appearance" to AppearanceRoute,
            "notifications" to NotificationsRoute,
            "connections" to ConnectionsRoute,
            "data" to DataPrivacyRoute,
            "about" to AboutRoute
        )
        pages.forEach { (path, route) -> assertOpens(you.copy(path = listOf(route)), "stride://you/$path") }
        assertOpens(you.copy(path = listOf(ConnectionsRoute, ConnectHealthRoute)), "stride://you/health")
        assertOpens(today, "stride://you/health/1")
        assertOpens(today, "stride://you/data/1")
    }

    @Test
    fun theRevampPagesOpen() {
        val session = plan.copy(path = listOf(SessionRoute("2026-12-17")))
        assertOpens(session, "stride://plan/day/2026-12-17")
        assertOpens(plan.copy(path = listOf(SessionRoute("2026-12-17", 1))), "stride://plan/day/2026-12-17/1")
        assertEquals(session, DeepLink.target("stride://plan/day/today", LocalDate.parse("2026-12-17")))
        assertOpens(plan.copy(path = listOf(WeekRoute())), "stride://plan/week")
        // Any day of the week opens its Monday.
        assertOpens(plan.copy(path = listOf(WeekRoute("2026-12-14"))), "stride://plan/week/2026-12-17")
        assertOpens(plan.copy(path = listOf(WeekRoute("2026-12-14"))), "stride://plan/week/2026-12-14")
        assertOpens(plan.copy(path = listOf(PlanEditRoute)), "stride://plan/edit")
        assertOpens(plan.copy(path = listOf(FuelRoute)), "stride://plan/fuel")
        assertOpens(plan.copy(path = listOf(StrengthRoute())), "stride://plan/strength")
        assertOpens(plan.copy(path = listOf(StrengthRoute("hips-a"))), "stride://plan/strength/hips-a")
        for (race in listOf("stride://race", "stride://plan/race")) {
            assertOpens(plan.copy(path = listOf(RaceRoute)), race)
            assertOpens(plan.copy(path = listOf(RaceRoute, RaceDayRoute)), "$race/day")
        }
        assertOpens(today.copy(path = listOf(ReadinessRoute)), "stride://today/readiness")
        assertOpens(today.copy(checkIn = true), "stride://today/checkin")
        assertOpens(today.copy(path = listOf(CoachRoute(sessionDate = "2026-12-17"))), "stride://coach/session/2026-12-17")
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
            "stride://plan/day",
            "stride://plan/day/2026-02-30",
            "stride://plan/day/2026-12-17/-1",
            "stride://plan/day/2026-12-17/100",
            "stride://plan/day/2026-12-17/0/0",
            "stride://plan/day/tomorrow",
            "stride://plan/week/2026-13-01",
            "stride://plan/week/2026-12-14/2",
            "stride://plan/edit/1",
            "stride://plan/fuel/1",
            "stride://plan/strength/a/b",
            "stride://plan/strength/a%20b",
            "stride://plan/race/week",
            "stride://race/day/1",
            "stride://today/checkin/1",
            "stride://coach/session/2026-02-30",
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
