package org.stride.app.navigation

import kotlin.test.assertEquals
import kotlin.test.assertNull
import org.junit.Test
import org.stride.core.navigation.ActivitiesRoute
import org.stride.core.navigation.ActivityDetailRoute
import org.stride.core.navigation.FitnessRoute
import org.stride.core.navigation.PlanRoute
import org.stride.core.navigation.ProgressView
import org.stride.core.navigation.RacesRoute
import org.stride.core.navigation.SettingsRoute
import org.stride.core.navigation.TodayRoute

/** NAV-021: four tabs, Progress rooted at any of its views, and the tab saved before NAV-021 restored to its new place. */
class TopLevelDestinationTest {
    @Test
    fun theBarIsTodayPlanProgressYou() {
        assertEquals(listOf("Today", "Plan", "Progress", "You"), TopLevelDestination.entries.map { it.name })
        assertEquals(TopLevelDestination.Today, TopLevelDestination.of(TodayRoute))
        assertEquals(TopLevelDestination.Plan, TopLevelDestination.of(PlanRoute))
        assertEquals(TopLevelDestination.You, TopLevelDestination.of(SettingsRoute))
        // The old Runs and Fitness tabs and the old Races page are the Progress views now.
        for (key in listOf(FitnessRoute, ActivitiesRoute, RacesRoute)) {
            assertEquals(TopLevelDestination.Progress, TopLevelDestination.of(key))
        }
        assertNull(TopLevelDestination.of(ActivityDetailRoute(1)))
    }

    @Test
    fun aTabSavedBeforeTheUpdateLandsOnItsNewPlace() {
        // Before NAV-021 the shell saved the index in Today, Runs, Fitness, Plan, You.
        assertEquals(NavigationTarget(TopLevelDestination.Today), restoreTab(0))
        assertEquals(NavigationTarget(TopLevelDestination.Progress, progressView = ProgressView.Runs), restoreTab(1))
        assertEquals(NavigationTarget(TopLevelDestination.Progress, progressView = ProgressView.Overview), restoreTab(2))
        assertEquals(NavigationTarget(TopLevelDestination.Plan), restoreTab(3))
        assertEquals(NavigationTarget(TopLevelDestination.You), restoreTab(4))
        assertEquals(NavigationTarget.Home, restoreTab(5))
        assertEquals(NavigationTarget.Home, restoreTab(-1))
        // The old enum names, should one ever have been saved.
        assertEquals(NavigationTarget(TopLevelDestination.Progress, progressView = ProgressView.Runs), restoreTab("Activities"))
        assertEquals(NavigationTarget(TopLevelDestination.Progress, progressView = ProgressView.Overview), restoreTab("Fitness"))
        assertEquals(NavigationTarget.Home, restoreTab(null))
        assertEquals(NavigationTarget.Home, restoreTab("Nowhere"))
    }

    @Test
    fun fromNowOnTheTabIsSavedByName() {
        for (destination in TopLevelDestination.entries) {
            val saved = saveTab(NavigationTarget(destination))
            assertEquals(destination.name, saved)
            assertEquals(NavigationTarget(destination), restoreTab(saved))
        }
    }
}
