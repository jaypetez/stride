package org.stride.feature.race

import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.components.ActivityRetainedComponent
import dagger.multibindings.IntoSet
import org.stride.core.navigation.EntryProviderInstaller
import org.stride.core.navigation.FuelRoute
import org.stride.core.navigation.RaceDayRoute
import org.stride.core.navigation.RacePacingRoute
import org.stride.core.navigation.RaceRoute

@Module
@InstallIn(ActivityRetainedComponent::class)
object RaceEntries {
    @Provides
    @IntoSet
    fun race(): EntryProviderInstaller = {
        entry<RaceRoute> { RaceFlow() }
        entry<RacePacingRoute> { PacingFlow() }
        entry<RaceDayRoute> { RaceDayFlow() }
        entry<FuelRoute> { FuelFlow() }
    }
}
