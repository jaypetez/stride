package org.stride.core.data.plan

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.preferencesOf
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
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.retryWhen
import kotlinx.coroutines.flow.update
import kotlinx.serialization.json.Json
import org.stride.core.common.ApplicationScope
import org.stride.core.common.StrideLog
import org.stride.core.shared.today.CheckInAnswer
import org.stride.core.shared.today.checkInHold

/** What is kept of the last check-in. */
sealed interface KeptCheckIn {
    data object None : KeptCheckIn

    data class Answer(val answer: CheckInAnswer) : KeptCheckIn

    /** Something was saved and cannot be read: it may have been a stop, so it never counts as "no answer". */
    data object Unreadable : KeptCheckIn
}

/**
 * Keeps the last check-in (#1134, #1135). It belongs to the runner: nothing here knows a plan. Demo mode has its own
 * copy, or an answer tried out there would stop the real training.
 */
interface CheckInStore {
    /** What is kept, and again after each change. Never fails: what cannot be read is [KeptCheckIn.Unreadable]. */
    fun kept(demo: Boolean): Flow<KeptCheckIn>

    /**
     * Keeps [kept]. If saving fails it still holds until the app closes, and the failure is thrown. [cleared] counts one
     * more confirmed clearance, saved together with it.
     */
    suspend fun write(kept: KeptCheckIn, demo: Boolean, cleared: Boolean = false)

    /**
     * How many clearances the runner has confirmed, or null when it cannot be read. A stop kept elsewhere remembers this
     * number: when it has grown, a clearance came after that stop. Counted, not timed, so a changed clock cannot mislead it.
     */
    suspend fun clearances(demo: Boolean): Int?

    /** "Delete all data": forgets every answer. */
    suspend fun clear()
}

/** Lasts as long as the process (tests). */
class InMemoryCheckInStore : CheckInStore {
    private val answers = MutableStateFlow<Map<Boolean, KeptCheckIn>>(emptyMap())

    override fun kept(demo: Boolean): Flow<KeptCheckIn> = answers.map { it[demo] ?: KeptCheckIn.None }.distinctUntilChanged()

    private val cleared = MutableStateFlow<Map<Boolean, Int>>(emptyMap())

    override suspend fun write(kept: KeptCheckIn, demo: Boolean, cleared: Boolean) {
        if (cleared) this.cleared.update { it + (demo to (it[demo] ?: 0) + 1) }
        answers.update { it + (demo to kept) }
    }

    override suspend fun clearances(demo: Boolean): Int = cleared.value[demo] ?: 0

    override suspend fun clear() {
        answers.value = emptyMap()
        cleared.value = emptyMap()
    }
}

/**
 * The answer on this phone, in its own app-private file ([FILE_NAME]): left out of backups and device transfer
 * (`data_extraction_rules.xml`), never logged and never sent anywhere.
 */
@Singleton
class SavedCheckInStore @Inject constructor(@CheckInFile private val file: DataStore<Preferences>) : CheckInStore {
    /** Answers the file has not taken: they win over it. */
    private val unsaved = MutableStateFlow<Map<Boolean, KeptCheckIn>>(emptyMap())

    override fun kept(demo: Boolean): Flow<KeptCheckIn> {
        val saved = file.data.map { decode(it[key(demo)]) }.retryWhen { e, _ ->
            if (e !is IOException) return@retryWhen false
            StrideLog.w(TAG, "the check-in could not be read: ${e::class.simpleName}")
            emit(KeptCheckIn.Unreadable)
            delay(RETRY_MS)
            true
        }
        return combine(saved, unsaved) { s, u -> u[demo] ?: s }.distinctUntilChanged()
    }

    override suspend fun write(kept: KeptCheckIn, demo: Boolean, cleared: Boolean) {
        unsaved.update { it + (demo to kept) }
        file.edit { p ->
            when (kept) {
                KeptCheckIn.None -> p.remove(key(demo))
                KeptCheckIn.Unreadable -> p[key(demo)] = UNREADABLE
                is KeptCheckIn.Answer -> p[key(demo)] = Json.encodeToString(CheckInAnswer.serializer(), kept.answer)
            }
            if (cleared) p[clearedKey(demo)] = (p[clearedKey(demo)] ?: 0) + 1
        }
        unsaved.update { it - demo }
    }

    override suspend fun clearances(demo: Boolean): Int? = try {
        file.data.first()[clearedKey(demo)] ?: 0
    } catch (e: IOException) {
        StrideLog.w(TAG, "the clearances could not be read: ${e::class.simpleName}")
        null
    }

    override suspend fun clear() {
        unsaved.value = emptyMap()
        file.edit { it.clear() }
    }

    private fun decode(text: String?): KeptCheckIn {
        if (text == null) return KeptCheckIn.None
        return try {
            val answer = Json.decodeFromString(CheckInAnswer.serializer(), text)
            // Throws on a date that is not one, so a kept answer is always one the rule can read.
            checkInHold(answer, answer.answeredOn)
            KeptCheckIn.Answer(answer)
        } catch (e: IllegalArgumentException) {
            // The exception's message quotes the answer: log only its type.
            StrideLog.w(TAG, "the check-in is unreadable: ${e::class.simpleName}")
            KeptCheckIn.Unreadable
        }
    }

    companion object {
        const val FILE_NAME = "stride_checkin"
        private const val TAG = "CheckInStore"
        private const val RETRY_MS = 30_000L

        /** Not an answer, so it reads as [KeptCheckIn.Unreadable] until the next one. */
        private const val UNREADABLE = "unreadable"
        private val REAL = stringPreferencesKey("answer")
        private val DEMO = stringPreferencesKey("demo_answer")

        private val REAL_CLEARED = intPreferencesKey("clearances")
        private val DEMO_CLEARED = intPreferencesKey("demo_clearances")

        private fun key(demo: Boolean) = if (demo) DEMO else REAL

        private fun clearedKey(demo: Boolean) = if (demo) DEMO_CLEARED else REAL_CLEARED

        /** What replaces a damaged file: both answers may have been in it. */
        internal fun damaged(): Preferences = preferencesOf(REAL to UNREADABLE, DEMO to UNREADABLE)
    }
}

@Qualifier
@Retention(AnnotationRetention.BINARY)
annotation class CheckInFile

/** The check-in's DataStore. A damaged file is replaced by one that says so, never by an empty one. */
fun checkInDataStore(scope: CoroutineScope, produceFile: () -> File): DataStore<Preferences> = PreferenceDataStoreFactory.create(
    corruptionHandler = ReplaceFileCorruptionHandler { e ->
        StrideLog.w("CheckInStore", "the check-in file is damaged: ${e::class.simpleName}")
        SavedCheckInStore.damaged()
    },
    scope = scope,
    produceFile = produceFile
)

@Module
@InstallIn(SingletonComponent::class)
object CheckInModule {
    @Provides
    @Singleton
    @CheckInFile
    fun file(@ApplicationContext context: Context, @ApplicationScope scope: CoroutineScope): DataStore<Preferences> =
        checkInDataStore(scope) { context.preferencesDataStoreFile(SavedCheckInStore.FILE_NAME) }
}
