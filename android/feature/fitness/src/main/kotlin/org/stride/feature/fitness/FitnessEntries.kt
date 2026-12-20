package org.stride.feature.fitness

import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.components.ActivityRetainedComponent
import dagger.multibindings.IntoSet
import org.stride.core.navigation.EntryProviderInstaller
import org.stride.core.navigation.FitnessRoute
import org.stride.core.navigation.MetricDetailRoute

@Module
@InstallIn(ActivityRetainedComponent::class)
object FitnessEntries {
    @Provides
    @IntoSet
    fun fitness(): EntryProviderInstaller = {
        entry<FitnessRoute> { FitnessRoute() }
        // Must call the *screen* (MetricDetailFlow): `MetricDetailRoute(...)` would build the route key and render nothing.
        entry<MetricDetailRoute> { key -> MetricDetailFlow(metricId = key.metricId) }
    }
}
