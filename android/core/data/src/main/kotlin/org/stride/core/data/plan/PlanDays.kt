package org.stride.core.data.plan

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStoreFile
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import java.io.File
import java.io.IOException
import javax.inject.Inject
import javax.inject.Qualifier
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.Json
import org.stride.core.common.ApplicationScope
import org.stride.core.common.StrideLog

/** Where the real plan's [PlanDayLog] is kept. Its writer is [PlanRepository], one at a time. */
interface PlanDays {
    val log: Flow<PlanDayLog>

    suspend fun save(log: PlanDayLog)

    /** "Delete all data". */
    suspend fun clear()
}

/** Lasts as long as the process (tests). */
class InMemoryPlanDays : PlanDays {
    override val log = MutableStateFlow(PlanDayLog())

    override suspend fun save(log: PlanDayLog) {
        this.log.value = log
    }

    override suspend fun clear() {
        log.value = PlanDayLog()
    }
}

/** The log on this phone, in its own app-private file ([FILE_NAME]): left out of backups and device transfer, as the check-in is. */
@Singleton
class SavedPlanDays @Inject constructor(@PlanDaysFile private val file: DataStore<Preferences>) : PlanDays {
    private val json = Json { ignoreUnknownKeys = true }

    override val log: Flow<PlanDayLog> = file.data.map { p -> p[DAYS]?.let(::decode) ?: PlanDayLog() }
        .catch { e ->
            if (e !is IOException) throw e
            StrideLog.w(TAG, "the day log could not be read: ${e::class.simpleName}")
            emit(PlanDayLog())
        }
        .distinctUntilChanged()

    // Never the text itself in the log.
    private fun decode(raw: String): PlanDayLog? = runCatching { json.decodeFromString(PlanDayLog.serializer(), raw) }
        .onFailure { StrideLog.w(TAG, "the day log does not decode: ${it::class.simpleName}") }
        .getOrNull()

    override suspend fun save(log: PlanDayLog) {
        file.edit { it[DAYS] = json.encodeToString(PlanDayLog.serializer(), log) }
    }

    override suspend fun clear() {
        file.edit { it.clear() }
    }

    companion object {
        const val FILE_NAME = "stride_plan_days"
        private const val TAG = "PlanDays"
        private val DAYS = stringPreferencesKey("days")
    }
}

@Qualifier
@Retention(AnnotationRetention.BINARY)
annotation class PlanDaysFile

@Module
@InstallIn(SingletonComponent::class)
object PlanDaysModule {
    @Provides
    @Singleton
    @PlanDaysFile
    fun file(@ApplicationContext context: Context, @ApplicationScope scope: CoroutineScope): DataStore<Preferences> =
        planDaysDataStore(scope) { context.preferencesDataStoreFile(SavedPlanDays.FILE_NAME) }

    @Provides
    @Singleton
    fun planDays(saved: SavedPlanDays): PlanDays = saved
}

/** A damaged file starts over: past days are then unknown, which breaks no week. */
fun planDaysDataStore(scope: CoroutineScope, produceFile: () -> File): DataStore<Preferences> = PreferenceDataStoreFactory.create(
    corruptionHandler = ReplaceFileCorruptionHandler { e ->
        StrideLog.w("PlanDays", "the day log is damaged: ${e::class.simpleName}")
        emptyPreferences()
    },
    scope = scope,
    produceFile = produceFile
)
