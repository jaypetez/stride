package org.stride.core.data.plan

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.MutablePreferences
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
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.retryWhen
import kotlinx.coroutines.flow.update
import org.stride.core.common.ApplicationScope
import org.stride.core.common.StrideLog
import org.stride.core.shared.fuel.PainDays
import org.stride.core.shared.today.CheckInAnswer
import org.stride.core.shared.today.CheckInTexts
import org.stride.core.shared.today.SickDays
import org.stride.core.shared.today.inReach

/** What is kept of the last check-in. */
sealed interface KeptCheckIn {
    data object None : KeptCheckIn

    data class Answer(val answer: CheckInAnswer) : KeptCheckIn

    /** Something was saved and cannot be read: it may have been a stop, so it never counts as "no answer". */
    data object Unreadable : KeptCheckIn
}

/** What is kept of the last pain check-in. */
sealed interface KeptPain {
    data object None : KeptPain

    data class Answer(val answer: DayPain) : KeptPain

    /** Something was saved and cannot be read: it may have been a stop, so it never counts as "no pain". */
    data object Unreadable : KeptPain
}

/** What the file itself holds: what is left once the app was closed. */
data class SavedAnswers(val checkIn: KeptCheckIn, val pain: KeptPain)

/** The answers that could not be saved and hold only until the app closes. */
data class UnsavedAnswers(val checkIn: Boolean = false, val pain: Boolean = false)

/**
 * Keeps the last check-in (#1134, #1135). It belongs to the runner: nothing here knows a plan. Demo mode has its own
 * copy, or an answer tried out there would stop the real training.
 */
interface CheckInStore {
    /** What is kept, and again after each change. Never fails: what cannot be read is [KeptCheckIn.Unreadable]. */
    fun kept(demo: Boolean): Flow<KeptCheckIn>

    /** The days of the answers before it, written with [write]. Never fails: what cannot be read is left out. */
    fun sickDays(demo: Boolean): Flow<List<SickDays>>

    /**
     * Keeps [kept] and the [sick] days before it, in place of all that was kept. If saving fails it still holds until the app
     * closes, and the failure is thrown. [cleared] counts one more confirmed clearance, saved together with it.
     * [onlyIfSaved]: for what ends or eases a hold. If saving fails, all stays as it was.
     */
    suspend fun write(
        kept: KeptCheckIn,
        demo: Boolean,
        cleared: Boolean = false,
        sick: List<SickDays> = emptyList(),
        onlyIfSaved: Boolean = false
    )

    /**
     * How many clearances the runner has confirmed, or null when it cannot be read. A stop kept elsewhere remembers this
     * number: when it has grown, a clearance came after that stop. Counted, not timed, so a changed clock cannot mislead it.
     */
    suspend fun clearances(demo: Boolean): Int?

    /** The last pain answer, as [kept]. */
    fun keptPain(demo: Boolean): Flow<KeptPain>

    /** The days that hurt before "no pain", written with [writePain]. Never fails: what cannot be read is left out. */
    fun painDays(demo: Boolean): Flow<List<PainDays>>

    /** Keeps [kept] and the [days] before it, in place of all that was kept of pain, as [write]. */
    suspend fun writePain(kept: KeptPain, demo: Boolean, days: List<PainDays> = emptyList(), onlyIfSaved: Boolean = false)

    /** The answers without what could not be saved and holds only until the app closes. What cannot be read is unreadable. */
    suspend fun saved(demo: Boolean): SavedAnswers

    /** Which answers a write failed to save, until one succeeds. Not while a first write is still under way. */
    fun unsavedAnswers(demo: Boolean): Flow<UnsavedAnswers>

    /** Forgets the days of earlier answers that no recovery block can count on [today] any more, real and demo. */
    suspend fun forgetOldDays(today: String)

    /** "Delete all data": forgets every answer. */
    suspend fun clear()
}

/** This with the days of the answers before it as far back as they are kept. */
private fun KeptPain.inReach(today: String): KeptPain =
    if (this is KeptPain.Answer) KeptPain.Answer(answer.inReach(today)) else this

/** Lasts as long as the process (tests). */
class InMemoryCheckInStore : CheckInStore {
    private val answers = MutableStateFlow<Map<Boolean, KeptCheckIn>>(emptyMap())

    override fun kept(demo: Boolean): Flow<KeptCheckIn> = answers.map { it[demo] ?: KeptCheckIn.None }.distinctUntilChanged()

    private val cleared = MutableStateFlow<Map<Boolean, Int>>(emptyMap())

    private val sick = MutableStateFlow<Map<Boolean, List<SickDays>>>(emptyMap())

    override fun sickDays(demo: Boolean): Flow<List<SickDays>> = sick.map { it[demo].orEmpty() }.distinctUntilChanged()

    override suspend fun write(kept: KeptCheckIn, demo: Boolean, cleared: Boolean, sick: List<SickDays>, onlyIfSaved: Boolean) {
        if (cleared) this.cleared.update { it + (demo to (it[demo] ?: 0) + 1) }
        this.sick.update { it + (demo to sick) }
        answers.update { it + (demo to kept) }
    }

    override suspend fun clearances(demo: Boolean): Int = cleared.value[demo] ?: 0

    private val pains = MutableStateFlow<Map<Boolean, KeptPain>>(emptyMap())

    override fun keptPain(demo: Boolean): Flow<KeptPain> = pains.map { it[demo] ?: KeptPain.None }.distinctUntilChanged()

    private val painDays = MutableStateFlow<Map<Boolean, List<PainDays>>>(emptyMap())

    override fun painDays(demo: Boolean): Flow<List<PainDays>> = painDays.map { it[demo].orEmpty() }.distinctUntilChanged()

    override suspend fun writePain(kept: KeptPain, demo: Boolean, days: List<PainDays>, onlyIfSaved: Boolean) {
        painDays.update { it + (demo to days) }
        pains.update { it + (demo to kept) }
    }

    override suspend fun saved(demo: Boolean) =
        SavedAnswers(answers.value[demo] ?: KeptCheckIn.None, pains.value[demo] ?: KeptPain.None)

    override fun unsavedAnswers(demo: Boolean): Flow<UnsavedAnswers> = flowOf(UnsavedAnswers())

    override suspend fun forgetOldDays(today: String) {
        sick.update { it.mapValues { (_, days) -> days.inReach(today) } }
        painDays.update { it.mapValues { (_, days) -> days.inReach(today) } }
        pains.update { it.mapValues { (_, kept) -> kept.inReach(today) } }
    }

    override suspend fun clear() {
        answers.value = emptyMap()
        sick.value = emptyMap()
        pains.value = emptyMap()
        painDays.value = emptyMap()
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

    override fun kept(demo: Boolean): Flow<KeptCheckIn> =
        combine(read(KeptCheckIn.Unreadable) { decode(it[key(demo)]) }, unsaved) { s, u -> u[demo] ?: s }.distinctUntilChanged()

    /** Sick days the file has not taken. */
    private val unsavedSick = MutableStateFlow<Map<Boolean, List<SickDays>>>(emptyMap())

    override fun sickDays(demo: Boolean): Flow<List<SickDays>> {
        val saved = read(emptyList()) { decodeSick(it[sickKey(demo)]) }
        return combine(saved, unsavedSick) { s, u -> u[demo] ?: s }.distinctUntilChanged()
    }

    /** Pain answers the file has not taken. */
    private val unsavedPain = MutableStateFlow<Map<Boolean, KeptPain>>(emptyMap())

    override fun keptPain(demo: Boolean): Flow<KeptPain> =
        combine(read(KeptPain.Unreadable) { decodePain(it[painKey(demo)]) }, unsavedPain) { s, u -> u[demo] ?: s }.distinctUntilChanged()

    /** Days that hurt the file has not taken. */
    private val unsavedPainDays = MutableStateFlow<Map<Boolean, List<PainDays>>>(emptyMap())

    override fun painDays(demo: Boolean): Flow<List<PainDays>> {
        val saved = read(emptyList()) { decodeHurt(it[painDaysKey(demo)]) }
        return combine(saved, unsavedPainDays) { s, u -> u[demo] ?: s }.distinctUntilChanged()
    }

    override suspend fun writePain(kept: KeptPain, demo: Boolean, days: List<PainDays>, onlyIfSaved: Boolean) {
        if (!onlyIfSaved) {
            unsavedPainDays.update { it + (demo to days) }
            unsavedPain.update { it + (demo to kept) }
        }
        edit(demo, painFailed, onlyIfSaved) { p ->
            when (kept) {
                KeptPain.None -> p.remove(painKey(demo))
                KeptPain.Unreadable -> p[painKey(demo)] = UNREADABLE
                is KeptPain.Answer -> p[painKey(demo)] = CheckInTexts.pain(kept.answer)
            }
            p.keep(painDaysKey(demo), CheckInTexts.painDays(days))
        }
        unsavedPain.update { it - demo }
        unsavedPainDays.update { it - demo }
    }

    override suspend fun saved(demo: Boolean): SavedAnswers = onFile(demo).first()

    private fun onFile(demo: Boolean): Flow<SavedAnswers> = read(SavedAnswers(KeptCheckIn.Unreadable, KeptPain.Unreadable)) {
        SavedAnswers(decode(it[key(demo)]), decodePain(it[painKey(demo)]))
    }

    /** Demo or real, where the last write of an answer that holds at once failed. */
    private val checkInFailed = MutableStateFlow<Set<Boolean>>(emptySet())
    private val painFailed = MutableStateFlow<Set<Boolean>>(emptySet())

    /** An answer the file has already is not lost, also when writing it once more failed. */
    override fun unsavedAnswers(demo: Boolean): Flow<UnsavedAnswers> =
        combine(onFile(demo), unsaved, unsavedPain, checkInFailed, painFailed) { saved, checkIns, pains, checkInFailed, painFailed ->
            UnsavedAnswers(
                checkIn = demo in checkInFailed && checkIns[demo].let { it != null && it != saved.checkIn },
                pain = demo in painFailed && pains[demo].let { it != null && it != saved.pain }
            )
        }.distinctUntilChanged()

    /** Writes [change] and notes in [failed] when it did not reach the file. With [onlyIfSaved] nothing changed then. */
    private suspend fun edit(
        demo: Boolean,
        failed: MutableStateFlow<Set<Boolean>>,
        onlyIfSaved: Boolean,
        change: (MutablePreferences) -> Unit
    ) {
        var done = false
        try {
            file.edit { change(it) }
            done = true
        } finally {
            if (done) {
                failed.update { it - demo }
            } else if (!onlyIfSaved) {
                failed.update { it + demo }
            }
        }
    }

    /** The file through [decode], [unreadable] while it cannot be read at all. */
    private fun <T> read(unreadable: T, decode: (Preferences) -> T): Flow<T> = file.data.map(decode).retryWhen { e, _ ->
        if (e !is IOException) return@retryWhen false
        StrideLog.w(TAG, "the check-in could not be read: ${e::class.simpleName}")
        emit(unreadable)
        delay(RETRY_MS)
        true
    }

    override suspend fun write(kept: KeptCheckIn, demo: Boolean, cleared: Boolean, sick: List<SickDays>, onlyIfSaved: Boolean) {
        if (!onlyIfSaved) {
            unsavedSick.update { it + (demo to sick) }
            unsaved.update { it + (demo to kept) }
        }
        edit(demo, checkInFailed, onlyIfSaved) { p ->
            when (kept) {
                KeptCheckIn.None -> p.remove(key(demo))
                KeptCheckIn.Unreadable -> p[key(demo)] = UNREADABLE
                is KeptCheckIn.Answer -> p[key(demo)] = CheckInTexts.illness(kept.answer)
            }
            p.keep(sickKey(demo), CheckInTexts.sickDays(sick))
            if (cleared) p[clearedKey(demo)] = (p[clearedKey(demo)] ?: 0) + 1
        }
        unsaved.update { it - demo }
        unsavedSick.update { it - demo }
    }

    private fun MutablePreferences.keep(key: Preferences.Key<String>, days: String?) {
        if (days == null) remove(key) else this[key] = days
    }

    override suspend fun forgetOldDays(today: String) {
        unsavedSick.update { it.mapValues { (_, days) -> days.inReach(today) } }
        unsavedPainDays.update { it.mapValues { (_, days) -> days.inReach(today) } }
        unsavedPain.update { it.mapValues { (_, kept) -> kept.inReach(today) } }
        file.edit { p ->
            for (demo in listOf(false, true)) {
                p.keep(sickKey(demo), CheckInTexts.sickDays(decodeSick(p[sickKey(demo)]).inReach(today)))
                p.keep(painDaysKey(demo), CheckInTexts.painDays(decodeHurt(p[painDaysKey(demo)]).inReach(today)))
                val kept = decodePain(p[painKey(demo)])
                val recent = kept.inReach(today)
                if (recent != kept && recent is KeptPain.Answer) {
                    p[painKey(demo)] = CheckInTexts.pain(recent.answer)
                }
            }
        }
    }

    override suspend fun clearances(demo: Boolean): Int? = try {
        file.data.first()[clearedKey(demo)] ?: 0
    } catch (e: IOException) {
        StrideLog.w(TAG, "the clearances could not be read: ${e::class.simpleName}")
        null
    }

    override suspend fun clear() {
        checkInFailed.value = emptySet()
        painFailed.value = emptySet()
        unsaved.value = emptyMap()
        unsavedSick.value = emptyMap()
        unsavedPain.value = emptyMap()
        unsavedPainDays.value = emptyMap()
        file.edit { it.clear() }
    }

    private fun decode(text: String?): KeptCheckIn {
        if (text == null) return KeptCheckIn.None
        return try {
            KeptCheckIn.Answer(CheckInTexts.illness(text))
        } catch (e: IllegalArgumentException) {
            // The exception's message quotes the answer: log only its type.
            StrideLog.w(TAG, "the check-in is unreadable: ${e::class.simpleName}")
            KeptCheckIn.Unreadable
        }
    }

    private fun decodeSick(text: String?) = decodeDays(text) { CheckInTexts.sickDays(it) }

    private fun decodeHurt(text: String?) = decodeDays(text) { CheckInTexts.painDays(it) }

    /** The kept days in [text]; none when they cannot be read. */
    private fun <T> decodeDays(text: String?, read: (String) -> List<T>): List<T> = try {
        text?.let(read).orEmpty()
    } catch (e: IllegalArgumentException) {
        // The exception's message quotes the dates: log only its type.
        StrideLog.w(TAG, "the kept days are unreadable: ${e::class.simpleName}")
        emptyList()
    }

    private fun decodePain(text: String?): KeptPain {
        if (text == null) return KeptPain.None
        return try {
            KeptPain.Answer(CheckInTexts.pain(text))
        } catch (e: IllegalArgumentException) {
            // The exception's message quotes the answer: log only its type.
            StrideLog.w(TAG, "the pain answer is unreadable: ${e::class.simpleName}")
            KeptPain.Unreadable
        }
    }

    companion object {
        const val FILE_NAME = "stride_checkin"
        private const val TAG = "CheckInStore"
        private const val RETRY_MS = 30_000L

        private const val UNREADABLE = CheckInTexts.UNREADABLE
        private val REAL = stringPreferencesKey("answer")
        private val DEMO = stringPreferencesKey("demo_answer")

        private val PAIN = stringPreferencesKey("pain")
        private val DEMO_PAIN = stringPreferencesKey("demo_pain")
        private val SICK_DAYS = stringPreferencesKey("sick_days")
        private val DEMO_SICK_DAYS = stringPreferencesKey("demo_sick_days")
        private val PAIN_DAYS = stringPreferencesKey("pain_days")
        private val DEMO_PAIN_DAYS = stringPreferencesKey("demo_pain_days")
        private val REAL_CLEARED = intPreferencesKey("clearances")
        private val DEMO_CLEARED = intPreferencesKey("demo_clearances")

        private fun key(demo: Boolean) = if (demo) DEMO else REAL

        private fun painKey(demo: Boolean) = if (demo) DEMO_PAIN else PAIN

        private fun sickKey(demo: Boolean) = if (demo) DEMO_SICK_DAYS else SICK_DAYS

        private fun painDaysKey(demo: Boolean) = if (demo) DEMO_PAIN_DAYS else PAIN_DAYS

        private fun clearedKey(demo: Boolean) = if (demo) DEMO_CLEARED else REAL_CLEARED

        /** What replaces a damaged file: every answer may have been in it. */
        internal fun damaged(): Preferences =
            preferencesOf(REAL to UNREADABLE, DEMO to UNREADABLE, PAIN to UNREADABLE, DEMO_PAIN to UNREADABLE)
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
