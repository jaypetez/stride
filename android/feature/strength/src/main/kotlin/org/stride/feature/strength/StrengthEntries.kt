package org.stride.feature.strength

import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.components.ActivityRetainedComponent
import dagger.multibindings.IntoSet
import org.stride.core.navigation.EntryProviderInstaller
import org.stride.core.navigation.StrengthRoute

@Module
@InstallIn(ActivityRetainedComponent::class)
object StrengthEntries {
    @Provides
    @IntoSet
    fun strength(): EntryProviderInstaller = {
        entry<StrengthRoute> { key ->
            val sessionId = key.sessionId
            if (sessionId == null) StrengthOverviewFlow() else StrengthSessionFlow(sessionId)
        }
    }
}
