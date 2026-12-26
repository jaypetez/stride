package org.stride.core.datastore

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import java.io.IOException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.serialization.json.Json
import org.stride.core.common.StrideLog
import org.stride.core.model.AthleteProfile
import org.stride.core.model.UnitSystem

/** Non-secret app state (onboarding, profile, sync settings). Everything stays on the device. */
data class UserSettings(
    val onboardingComplete: Boolean = false,
    val disclaimerAccepted: Boolean = false,
    /** True when any PAR-Q answer was "yes" — the app shows see-a-professional guidance. */
    val parqFlagged: Boolean = false,
    val profile: AthleteProfile = AthleteProfile(),
    val demoMode: Boolean = false,
    val syncWindowDays: Int = DEFAULT_SYNC_WINDOW_DAYS,
    val dynamicColor: Boolean = false,
    /** You → Units and appearance (RVP-044): light, dark, or as the phone is set. */
    val theme: ThemeChoice = ThemeChoice.SYSTEM,
    val coachEnabled: Boolean = false,
    /** The version of the coach's note the runner accepted ([COACH_CONSENT_VERSION]); 0 before versions were kept. */
    val coachConsentVersion: Int = 0,
    val lastSyncEpochSec: Long? = null,
    /** Set when Garmin rejected the key during sync; the Connect screen shows it (MVP-008). */
    val garminKeyRejected: Boolean = false,
    /** Name of the last sync failure (SyncFailure), kept across process death; null after a successful sync (AUD-032). */
    val lastSyncFailure: String? = null,
    /**
     * The "Hide start and finish" privacy trim in metres (MAP-003): 0 (Off, the default), 200, 500 or 1000.
     * Read it through `Polyline.routeTrimSetting`; it changes what maps draw, never stored routes or totals.
     */
    val routeTrimM: Int = 0,
    /** Settings → Morning report (MVP-028): sync at [morningReportMinute] and notify when last night's sleep is in. */
    val morningReportEnabled: Boolean = false,
    /** The morning report's time as minutes after local midnight (default 06:30). */
    val morningReportMinute: Int = DEFAULT_MORNING_REPORT_MINUTE,
    /** The last day (YYYY-MM-DD) a morning report was posted: never twice for the same day. */
    val morningReportLastDate: String? = null,
    /** You → Health Connect (INTEG-015): read runs, resting HR, HRV and sleep from this phone. Off by default. */
    val healthConnectEnabled: Boolean = false,
    val healthConnectLastSyncEpochSec: Long? = null,
    /** Name of the last Health Connect failure (HealthConnectFailure); null after a successful read. */
    val healthConnectFailure: String? = null,
    /** You → Notifications: what a background sync may tell besides the morning report. All off by default. */
    val syncNotifications: Set<SyncNotification> = emptySet()
) {
    val unitSystem: UnitSystem get() = profile.unitSystem

    /** The runner agreed to the note as it is now, so the explanations may send all it names: readiness and the day's limit too. */
    val coachNoteAccepted: Boolean get() = coachEnabled && coachConsentVersion >= COACH_CONSENT_VERSION

    companion object {
        /** Raise it when the note names something new that is sent. 2: today's readiness. 3: the day's training limit. */
        const val COACH_CONSENT_VERSION = 3

        const val DEFAULT_SYNC_WINDOW_DAYS = 180

        /** 06:30. */
        const val DEFAULT_MORNING_REPORT_MINUTE = 6 * 60 + 30
    }
}

/** What a sync in the background may tell the runner, each with its own switch (RVP-024). Persisted by name. */
enum class SyncNotification { RUN_SYNCED, PLAN_CHANGED, KEY_EXPIRES }

/** The app's light or dark look; persisted by name. */
enum class ThemeChoice {
    SYSTEM,
    LIGHT,
    DARK;

    companion object {
        /** The persisted name back to a choice; unknown names follow the phone. */
        fun fromName(name: String?): ThemeChoice = entries.firstOrNull { it.name == name } ?: SYSTEM
    }
}

/** The two things read from Health Connect, each with its own changes token, so losing one never disturbs the other. */
enum class HealthConnectData { RUNS, WELLNESS }

/** How far a Health Connect read got (INTEG-015). Empty until the first full read. */
data class HealthConnectCursor(
    /** The changes token the next read continues from; null asks for a full read. */
    val token: String? = null,
    /** The permissions the last full read had: a change asks for a new one. */
    val scope: String? = null,
    /** The first day (YYYY-MM-DD) the last full read covered. */
    val from: String? = null
)

class UserPreferences(private val dataStore: DataStore<Preferences>) {
    private val json = Json { ignoreUnknownKeys = true }

    /** What the syncs remember between two of them. */
    val syncMemory = SyncMemory(dataStore)

    val settings: Flow<UserSettings> = dataStore.data.map { p ->
        UserSettings(
            onboardingComplete = p[ONBOARDED] ?: false,
            disclaimerAccepted = p[DISCLAIMER] ?: false,
            parqFlagged = p[PARQ_FLAGGED] ?: false,
            profile = p[PROFILE]?.let { runCatching { json.decodeFromString<AthleteProfile>(it) }.getOrNull() } ?: AthleteProfile(),
            demoMode = p[DEMO] ?: false,
            syncWindowDays = p[SYNC_WINDOW] ?: UserSettings.DEFAULT_SYNC_WINDOW_DAYS,
            dynamicColor = p[DYNAMIC_COLOR] ?: false,
            theme = ThemeChoice.fromName(p[THEME]),
            coachEnabled = p[COACH] ?: false,
            coachConsentVersion = p[COACH_CONSENT] ?: 0,
            lastSyncEpochSec = p[LAST_SYNC],
            garminKeyRejected = p[KEY_REJECTED] ?: false,
            lastSyncFailure = p[LAST_SYNC_FAILURE],
            routeTrimM = p[ROUTE_TRIM] ?: 0,
            morningReportEnabled = p[MORNING_REPORT] ?: false,
            morningReportMinute = p[MORNING_REPORT_MINUTE] ?: UserSettings.DEFAULT_MORNING_REPORT_MINUTE,
            morningReportLastDate = p[MORNING_REPORT_LAST_DATE],
            healthConnectEnabled = p[HEALTH_CONNECT] ?: false,
            healthConnectLastSyncEpochSec = p[HEALTH_CONNECT_LAST_SYNC],
            healthConnectFailure = p[HEALTH_CONNECT_FAILURE],
            syncNotifications = SyncNotification.entries.filter { p[it.key] == true }.toSet()
        )
    }

    private val reads = MutableStateFlow(0)

    /**
     * The settings, or null while the file cannot be read. Never the defaults: they would send a returning runner
     * through onboarding. [readAgain] tries once more; writes read the file first too, so none can replace settings
     * that are unread.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    val settingsOrNull: Flow<UserSettings?> = reads.flatMapLatest {
        settings.map<UserSettings, UserSettings?> { it }.catch { e ->
            if (e !is IOException) throw e
            StrideLog.w("UserPreferences", "the settings could not be read", e)
            emit(null)
        }
    }

    /** Reads the settings again after a failure ("Try again"). */
    fun readAgain() = reads.update { it + 1 }

    suspend fun current(): UserSettings = settings.first()

    /** [current], or null when the file cannot be read: background work then skips its run. */
    suspend fun currentOrNull(): UserSettings? = settingsOrNull.first()

    suspend fun completeOnboarding(profile: AthleteProfile, parqFlagged: Boolean) {
        dataStore.edit {
            it[PROFILE] = json.encodeToString(AthleteProfile.serializer(), profile)
            it[PARQ_FLAGGED] = parqFlagged
            it[DISCLAIMER] = true
            it[ONBOARDED] = true
        }
    }

    suspend fun updateProfile(profile: AthleteProfile) {
        dataStore.edit { it[PROFILE] = json.encodeToString(AthleteProfile.serializer(), profile) }
    }

    suspend fun setUnitSystem(units: UnitSystem) {
        updateProfile(current().profile.copy(unitSystem = units))
    }

    suspend fun setDemoMode(enabled: Boolean) {
        dataStore.edit { it[DEMO] = enabled }
    }

    suspend fun setSyncWindowDays(days: Int) {
        require(days in 28..730) { "sync window must be 28..730 days" }
        dataStore.edit { it[SYNC_WINDOW] = days }
    }

    suspend fun setDynamicColor(enabled: Boolean) {
        dataStore.edit { it[DYNAMIC_COLOR] = enabled }
    }

    suspend fun setTheme(theme: ThemeChoice) {
        dataStore.edit { it[THEME] = theme.name }
    }

    /** Off forgets which note was accepted: turning it on again asks again. */
    suspend fun setCoachEnabled(enabled: Boolean) {
        dataStore.edit {
            it[COACH] = enabled
            if (!enabled) it.remove(COACH_CONSENT)
        }
    }

    /** The runner read and accepted the coach's note as it is now: the explanations are on, with all it names. */
    suspend fun acceptCoachNote() {
        dataStore.edit {
            it[COACH] = true
            it[COACH_CONSENT] = UserSettings.COACH_CONSENT_VERSION
        }
    }

    suspend fun setLastSync(epochSec: Long) {
        dataStore.edit { it[LAST_SYNC] = epochSec }
    }

    suspend fun setGarminKeyRejected(rejected: Boolean) {
        dataStore.edit { it[KEY_REJECTED] = rejected }
    }

    /** Records why the last sync failed (a SyncFailure name), or clears it with null after a success. */
    suspend fun setLastSyncFailure(reason: String?) {
        dataStore.edit { if (reason == null) it.remove(LAST_SYNC_FAILURE) else it[LAST_SYNC_FAILURE] = reason }
    }

    /** Settings → Hide start and finish (MAP-003): metres trimmed from each end of every drawn route. */
    suspend fun setRouteTrimM(metres: Int) {
        require(metres >= 0) { "route trim must be >= 0 m" }
        dataStore.edit { it[ROUTE_TRIM] = metres }
    }

    /** Settings → Morning report on or off (MVP-028). */
    suspend fun setMorningReportEnabled(enabled: Boolean) {
        dataStore.edit { it[MORNING_REPORT] = enabled }
    }

    /** Settings → Morning report's time, minutes after local midnight (0 until 24 h). */
    suspend fun setMorningReportMinute(minute: Int) {
        require(minute in 0 until MINUTES_PER_DAY) { "morning report time must be 0..1439 minutes" }
        dataStore.edit { it[MORNING_REPORT_MINUTE] = minute }
    }

    /** Records that the morning report for [date] (YYYY-MM-DD) was posted. */
    suspend fun setMorningReportLastDate(date: String) {
        dataStore.edit { it[MORNING_REPORT_LAST_DATE] = date }
    }

    /** You → Health Connect on or off (INTEG-015). Off forgets the changes tokens, so turning it on reads everything again. */
    suspend fun setHealthConnectEnabled(enabled: Boolean) {
        dataStore.edit {
            it[HEALTH_CONNECT] = enabled
            it.remove(HEALTH_CONNECT_FAILURE)
            if (!enabled) HealthConnectData.entries.forEach { data -> it.remove(cursorKey(data, CURSOR_TOKEN)) }
        }
    }

    suspend fun setHealthConnectSynced(epochSec: Long) {
        dataStore.edit {
            it[HEALTH_CONNECT_LAST_SYNC] = epochSec
            it.remove(HEALTH_CONNECT_FAILURE)
        }
    }

    suspend fun setHealthConnectFailure(reason: String) {
        dataStore.edit { it[HEALTH_CONNECT_FAILURE] = reason }
    }

    suspend fun healthConnectCursor(data: HealthConnectData): HealthConnectCursor {
        val p = dataStore.data.first()
        return HealthConnectCursor(
            token = p[cursorKey(data, CURSOR_TOKEN)],
            scope = p[cursorKey(data, CURSOR_SCOPE)],
            from = p[cursorKey(data, CURSOR_FROM)]
        )
    }

    suspend fun setHealthConnectCursor(data: HealthConnectData, cursor: HealthConnectCursor) {
        dataStore.edit { p ->
            listOf(CURSOR_TOKEN to cursor.token, CURSOR_SCOPE to cursor.scope, CURSOR_FROM to cursor.from).forEach { (field, value) ->
                val key = cursorKey(data, field)
                if (value == null) p.remove(key) else p[key] = value
            }
        }
    }

    /** You → Notifications: one [kind] on or off. "Run synced" is about runs that start after [nowEpochSec], never the history. */
    suspend fun setSyncNotification(kind: SyncNotification, enabled: Boolean, nowEpochSec: Long) {
        dataStore.edit {
            it[kind.key] = enabled
            if (kind == SyncNotification.RUN_SYNCED && enabled) it[SyncMemory.RUNS_TOLD_UNTIL] = nowEpochSec
        }
    }

    /** The run the athlete said did not replace that day's session, so Today does not ask about it again. */
    val stillToDoFor: Flow<Long?> = dataStore.data.map { it[STILL_TO_DO_FOR] }.distinctUntilChanged()

    suspend fun setStillToDoFor(runId: Long) {
        dataStore.edit { it[STILL_TO_DO_FOR] = runId }
    }

    /** Settings → Delete all data. */
    suspend fun wipe() {
        dataStore.edit { it.clear() }
    }

    companion object {
        const val FILE_NAME = "stride_prefs"
        private val ONBOARDED = booleanPreferencesKey("onboarding_complete")
        private val DISCLAIMER = booleanPreferencesKey("disclaimer_accepted")
        private val PARQ_FLAGGED = booleanPreferencesKey("parq_flagged")
        private val PROFILE = stringPreferencesKey("profile_json")
        private val DEMO = booleanPreferencesKey("demo_mode")
        private val SYNC_WINDOW = intPreferencesKey("sync_window_days")
        private val DYNAMIC_COLOR = booleanPreferencesKey("dynamic_color")
        private val THEME = stringPreferencesKey("theme")
        private val COACH = booleanPreferencesKey("coach_enabled")
        private val COACH_CONSENT = intPreferencesKey("coach_consent_version")
        private val LAST_SYNC = longPreferencesKey("last_sync_epoch_sec")
        private val KEY_REJECTED = booleanPreferencesKey("garmin_key_rejected")
        private val LAST_SYNC_FAILURE = stringPreferencesKey("last_sync_failure")
        private val ROUTE_TRIM = intPreferencesKey("route_trim_m")
        private val MORNING_REPORT = booleanPreferencesKey("morning_report_enabled")
        private val MORNING_REPORT_MINUTE = intPreferencesKey("morning_report_minute")
        private val MORNING_REPORT_LAST_DATE = stringPreferencesKey("morning_report_last_date")
        private val HEALTH_CONNECT = booleanPreferencesKey("health_connect_enabled")
        private val HEALTH_CONNECT_LAST_SYNC = longPreferencesKey("health_connect_last_sync_epoch_sec")
        private val HEALTH_CONNECT_FAILURE = stringPreferencesKey("health_connect_failure")
        private val STILL_TO_DO_FOR = longPreferencesKey("still_to_do_for_run")
        private val SyncNotification.key get() = booleanPreferencesKey("notify_${name.lowercase()}")

        private const val CURSOR_TOKEN = "token"
        private const val CURSOR_SCOPE = "scope"
        private const val CURSOR_FROM = "from"

        private fun cursorKey(data: HealthConnectData, field: String) =
            stringPreferencesKey("health_connect_${data.name.lowercase()}_$field")

        private const val MINUTES_PER_DAY = 24 * 60
    }
}

/** Waits until the settings have been read, however many tries that takes. */
suspend fun UserPreferences.awaitReadable() {
    settingsOrNull.filterNotNull().first()
}
