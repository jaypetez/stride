package org.stride.feature.settings

import androidx.lifecycle.ViewModel
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.components.ActivityRetainedComponent
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.components.SingletonComponent
import dagger.multibindings.IntoSet
import dagger.multibindings.Multibinds
import javax.inject.Inject
import org.stride.core.navigation.AboutRoute
import org.stride.core.navigation.AppearanceRoute
import org.stride.core.navigation.ConnectionsRoute
import org.stride.core.navigation.DataPrivacyRoute
import org.stride.core.navigation.EntryProviderInstaller
import org.stride.core.navigation.GoalRoute
import org.stride.core.navigation.LicencesRoute
import org.stride.core.navigation.NotificationsRoute
import org.stride.core.navigation.ProfileEditRoute
import org.stride.core.navigation.SettingsRoute
import org.stride.core.navigation.ShoesRoute
import org.stride.core.navigation.YouEntry

@Module
@InstallIn(ActivityRetainedComponent::class)
object SettingsEntries {
    @Provides
    @IntoSet
    fun settings(): EntryProviderInstaller = {
        entry<SettingsRoute> { YouFlow() }
        entry<ProfileEditRoute> { ProfileEditFlow() }
        entry<GoalRoute> { GoalFlow() }
        entry<AppearanceRoute> { AppearanceFlow() }
        entry<NotificationsRoute> { NotificationsFlow() }
        entry<ConnectionsRoute> { ConnectionsFlow() }
        entry<DataPrivacyRoute> { DataPrivacyFlow() }
        entry<AboutRoute> { AboutFlow() }
        entry<LicencesRoute> { LicencesFlow() }
        entry<ShoesRoute> { ShoesFlow() }
    }
}

/** Declares the (empty in release builds) set of extra You rows. */
@Module
@InstallIn(SingletonComponent::class)
abstract class YouEntriesModule {
    @Multibinds
    abstract fun youEntries(): Set<@JvmSuppressWildcards YouEntry>
}

/** The extra rows of the You tab, for [YouFlow]. */
@HiltViewModel
class YouEntriesViewModel @Inject constructor(entries: Set<@JvmSuppressWildcards YouEntry>) : ViewModel() {
    val entries: List<YouEntry> = entries.sortedBy { it.testTag }
}
