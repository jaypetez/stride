package org.stride.feature.fitness

import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.components.ActivityRetainedComponent
import dagger.multibindings.IntoSet
import org.stride.core.navigation.EntryProviderInstaller
import org.stride.core.navigation.FitnessRoute
import org.stride.core.navigation.MetricDetailRoute
import org.stride.core.navigation.ProgressPane
import org.stride.core.navigation.WeekRoute

@Module
@InstallIn(ActivityRetainedComponent::class)
object FitnessEntries {
    @Provides
    @IntoSet
    fun fitness(): EntryProviderInstaller = {
        // The hub and a metric page are the list and detail panes on expanded windows (NAV-023).
        entry<FitnessRoute>(metadata = ProgressPane.list()) { FitnessRoute() }
        // Must call the *screen* (MetricDetailFlow): `MetricDetailRoute(...)` would build the route key and render nothing.
        entry<MetricDetailRoute>(metadata = ProgressPane.detail()) { key -> MetricDetailFlow(metricId = key.metricId) }
        entry<WeekRoute> { key -> WeekReviewFlow(weekStart = key.weekStart) }
    }
}
