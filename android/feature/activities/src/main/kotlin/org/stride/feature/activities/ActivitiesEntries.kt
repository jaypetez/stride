package org.stride.feature.activities

import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.components.ActivityRetainedComponent
import dagger.multibindings.IntoSet
import org.stride.core.navigation.ActivitiesRoute
import org.stride.core.navigation.ActivityDetailRoute
import org.stride.core.navigation.ActivityRouteMapRoute
import org.stride.core.navigation.EntryProviderInstaller
import org.stride.core.navigation.RacesRoute

@Module
@InstallIn(ActivityRetainedComponent::class)
object ActivitiesEntries {
    @Provides
    @IntoSet
    fun activities(): EntryProviderInstaller = {
        entry<ActivitiesRoute> { ActivitiesRoute() }
        // Must call the *screen* (ActivityDetailFlow): `ActivityDetailRoute(...)` would build the route key and render nothing.
        entry<ActivityDetailRoute> { key -> ActivityDetailFlow(activityId = key.activityId) }
        entry<ActivityRouteMapRoute> { key -> RouteMapFlow(activityId = key.activityId) }
        entry<RacesRoute> { RacesFlow() }
    }
}
