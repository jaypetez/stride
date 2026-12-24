package org.stride.core.data.plan

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.preferencesDataStoreFile
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import java.io.File
import javax.inject.Qualifier
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import org.stride.core.common.ApplicationScope
import org.stride.core.common.StrideLog

@Qualifier
@Retention(AnnotationRetention.BINARY)
annotation class PlanStore

/**
 * The plan's DataStore. A damaged file would otherwise throw on every read, for ever: it is replaced by an empty store
 * that keeps the file's readable text, so [PlanRepository.saved] can say the plan was lost and offer what is left of it.
 */
fun planPreferencesDataStore(scope: CoroutineScope, produceFile: () -> File): DataStore<Preferences> = PreferenceDataStoreFactory.create(
    corruptionHandler = ReplaceFileCorruptionHandler { e ->
        StrideLog.w("PlanStore", "the plan file is damaged; its text is kept", e)
        PlanRepository.damagedStore(runCatching { produceFile().readText() }.getOrDefault(""))
    },
    scope = scope,
    produceFile = produceFile
)

@Module
@InstallIn(SingletonComponent::class)
object PlanModule {
    @Provides
    @Singleton
    @PlanStore
    fun planDataStore(@ApplicationContext context: Context, @ApplicationScope scope: CoroutineScope): DataStore<Preferences> =
        planPreferencesDataStore(scope) { context.preferencesDataStoreFile(PlanRepository.FILE_NAME) }
}
