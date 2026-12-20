package org.stride.app.navigation

import androidx.navigation3.runtime.NavEntry
import androidx.navigation3.runtime.NavKey
import kotlin.test.assertEquals
import kotlin.test.assertNull
import org.junit.Test
import org.stride.core.navigation.ActivitiesRoute
import org.stride.core.navigation.CoachRoute
import org.stride.core.navigation.FitnessRoute
import org.stride.core.navigation.MetricDetailRoute
import org.stride.core.navigation.ProgressPane

/** NAV-023: which entries the expanded Progress layout puts side by side. */
class ProgressPanesTest {
    private fun entry(key: NavKey, metadata: Map<String, Any> = emptyMap()) = NavEntry(key, key.toString(), metadata) {}

    private val hub = entry(FitnessRoute, ProgressPane.list())
    private fun metric(id: String) = entry(MetricDetailRoute(id), ProgressPane.detail())

    @Test
    fun theHubAloneIsOnePane() {
        assertNull(progressPanes(listOf(hub)))
    }

    @Test
    fun aMetricOpenedFromTheHubSitsBesideIt() {
        val form = metric("form")
        assertEquals(ProgressPanes(hub, form), progressPanes(listOf(hub, form)))
    }

    @Test
    fun aRelatedMetricReplacesThePageBesideTheHub() {
        val fitness = metric("fitness")
        assertEquals(ProgressPanes(hub, fitness), progressPanes(listOf(hub, metric("form"), fitness)))
    }

    @Test
    fun anythingElseOnTopIsOnePane() {
        assertNull(progressPanes(listOf(hub, metric("form"), entry(CoachRoute(42)))))
        assertNull(progressPanes(listOf(entry(ActivitiesRoute), metric("form"))))
        assertNull(progressPanes(listOf(metric("form"))))
    }
}
