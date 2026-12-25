package org.stride.feature.coach

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.preferencesDataStoreFile
import dagger.Binds
import dagger.BindsOptionalOf
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.components.ActivityRetainedComponent
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import dagger.multibindings.IntoSet
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import okhttp3.OkHttpClient
import org.stride.core.common.ApplicationScope
import org.stride.core.common.Dispatcher
import org.stride.core.common.StrideDispatchers
import org.stride.core.data.demo.DemoRows
import org.stride.core.data.export.CoachChatExport
import org.stride.core.data.local.LocalDataCleaner
import org.stride.core.datastore.resilientPreferencesDataStore
import org.stride.core.navigation.CoachRoute
import org.stride.core.navigation.EntryProviderInstaller
import org.stride.core.shared.coach.CoachPlanPreview

@Module
@InstallIn(ActivityRetainedComponent::class)
object CoachEntries {
    @Provides
    @IntoSet
    fun coach(): EntryProviderInstaller = {
        entry<CoachRoute> { key ->
            CoachFlow(activityId = key.activityId, metricId = key.metricId, sessionDate = key.sessionDate, plan = key.plan)
        }
    }
}

@Module
@InstallIn(SingletonComponent::class)
object CoachModule {
    @Provides
    @Singleton
    fun coachLlm(http: OkHttpClient, @Dispatcher(StrideDispatchers.IO) io: CoroutineDispatcher): CoachLlm = OkHttpAnthropicClient(http, io)

    @Provides
    @Singleton
    fun chatLlm(http: OkHttpClient): ChatLlm = OkHttpChatLlm(http)

    @Provides
    @Singleton
    fun chatStore(@ApplicationContext context: Context, @ApplicationScope scope: CoroutineScope): ChatStore =
        ChatStore(file(context, scope, ChatStore.FILE_NAME), file(context, scope, ChatStore.DEMO_FILE_NAME))

    private fun file(context: Context, scope: CoroutineScope, name: String): DataStore<Preferences> =
        resilientPreferencesDataStore(scope, name) { context.preferencesDataStoreFile(name) }

    /** "Delete all data" deletes the conversations too. */
    @Provides
    @IntoSet
    fun chatCleaner(store: ChatStore): LocalDataCleaner = store
}

@Module
@InstallIn(SingletonComponent::class)
abstract class CoachBindings {
    @Binds
    abstract fun factsSource(impl: RepositoryCoachFactsSource): CoachFactsSource

    @Binds
    abstract fun chatFactsSource(impl: RepositoryChatFactsSource): ChatFactsSource

    @Binds
    @IntoSet
    abstract fun chatDemoReset(impl: ChatDemoReset): DemoRows

    @Binds
    @IntoSet
    abstract fun chatExport(impl: ChatExport): CoachChatExport

    @Binds
    abstract fun coachCheckIn(impl: PlanCoachCheckIn): CoachCheckIn

    /** Bound by the plan editor when there is one; until then the coach offers no plan changes. */
    @BindsOptionalOf
    abstract fun planPreview(): CoachPlanPreview
}
