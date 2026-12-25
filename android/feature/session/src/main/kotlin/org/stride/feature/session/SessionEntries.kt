package org.stride.feature.session

import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.components.ActivityRetainedComponent
import dagger.multibindings.IntoSet
import org.stride.core.navigation.EntryProviderInstaller
import org.stride.core.navigation.SessionRoute

@Module
@InstallIn(ActivityRetainedComponent::class)
object SessionEntries {
    @Provides
    @IntoSet
    fun session(): EntryProviderInstaller = {
        // Must call the *screen*: `SessionRoute(...)` would build the route key and render nothing.
        entry<SessionRoute> { key -> SessionFlow(date = key.date, index = key.index) }
    }
}
