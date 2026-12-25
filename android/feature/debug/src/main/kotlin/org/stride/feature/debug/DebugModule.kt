package org.stride.feature.debug

import android.content.Context
import androidx.datastore.preferences.preferencesDataStoreFile
import androidx.navigation3.runtime.NavKey
import dagger.Binds
import dagger.Lazy
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.components.ActivityRetainedComponent
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import dagger.multibindings.IntoSet
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.serialization.Serializable
import org.stride.core.common.ApplicationScope
import org.stride.core.data.demo.DemoRows
import org.stride.core.data.demo.DemoScenarios
import org.stride.core.database.DatabaseHolder
import org.stride.core.datastore.PrefsOverlay
import org.stride.core.datastore.resilientPreferencesDataStore
import org.stride.core.navigation.EntryProviderInstaller
import org.stride.core.navigation.LinkInterceptor
import org.stride.core.navigation.YouEntry

/** You → Demo and debug (debug builds only). */
@Serializable
data object DemoAndDebugRoute : NavKey

/** The debug build's side of the hooks in core:datastore, core:data and core:navigation. */
@Module
@InstallIn(SingletonComponent::class)
abstract class DebugModule {
    @Binds
    abstract fun prefsOverlay(impl: ScenarioPrefs): PrefsOverlay

    @Binds
    abstract fun demoScenarios(impl: LoadedScenarios): DemoScenarios

    @Binds
    @IntoSet
    abstract fun linkInterceptor(impl: DemoSwitch): LinkInterceptor

    @Binds
    @IntoSet
    abstract fun scenarioRaceRows(impl: ScenarioRaceRows): DemoRows

    companion object {
        @Provides
        @Singleton
        fun scenarioPrefs(
            @ApplicationContext context: Context,
            @ApplicationScope scope: CoroutineScope,
            holder: Lazy<DatabaseHolder>
        ): ScenarioPrefs = ScenarioPrefs(
            resilientPreferencesDataStore(scope, ScenarioPrefs.FILE_NAME) { context.preferencesDataStoreFile(ScenarioPrefs.FILE_NAME) }
        ) { holder.get().switchTo(true) }

        @Provides
        @IntoSet
        fun youEntry(): YouEntry =
            YouEntry(R.string.debug_demo_title, R.string.debug_demo_entry, DemoAndDebugRoute, testTag = "you.demo-and-debug")
    }
}

@Module
@InstallIn(ActivityRetainedComponent::class)
object DebugEntries {
    @Provides
    @IntoSet
    fun demoAndDebug(): EntryProviderInstaller = {
        entry<DemoAndDebugRoute> { DemoAndDebugFlow() }
    }
}
