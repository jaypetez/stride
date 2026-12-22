package org.stride.core.datastore

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.Json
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
    val coachEnabled: Boolean = false,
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
    val morningReportLastDate: String? = null
) {
    val unitSystem: UnitSystem get() = profile.unitSystem

    companion object {
        const val DEFAULT_SYNC_WINDOW_DAYS = 180

        /** 06:30. */
        const val DEFAULT_MORNING_REPORT_MINUTE = 6 * 60 + 30
    }
}

class UserPreferences(private val dataStore: DataStore<Preferences>) {
    private val json = Json { ignoreUnknownKeys = true }

    val settings: Flow<UserSettings> = dataStore.data.map { p ->
        UserSettings(
            onboardingComplete = p[ONBOARDED] ?: false,
            disclaimerAccepted = p[DISCLAIMER] ?: false,
            parqFlagged = p[PARQ_FLAGGED] ?: false,
            profile = p[PROFILE]?.let { runCatching { json.decodeFromString<AthleteProfile>(it) }.getOrNull() } ?: AthleteProfile(),
            demoMode = p[DEMO] ?: false,
            syncWindowDays = p[SYNC_WINDOW] ?: UserSettings.DEFAULT_SYNC_WINDOW_DAYS,
            dynamicColor = p[DYNAMIC_COLOR] ?: false,
            coachEnabled = p[COACH] ?: false,
            lastSyncEpochSec = p[LAST_SYNC],
            garminKeyRejected = p[KEY_REJECTED] ?: false,
            lastSyncFailure = p[LAST_SYNC_FAILURE],
            routeTrimM = p[ROUTE_TRIM] ?: 0,
            morningReportEnabled = p[MORNING_REPORT] ?: false,
            morningReportMinute = p[MORNING_REPORT_MINUTE] ?: UserSettings.DEFAULT_MORNING_REPORT_MINUTE,
            morningReportLastDate = p[MORNING_REPORT_LAST_DATE]
        )
    }

    suspend fun current(): UserSettings = settings.first()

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

    suspend fun setCoachEnabled(enabled: Boolean) {
        dataStore.edit { it[COACH] = enabled }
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
        private val COACH = booleanPreferencesKey("coach_enabled")
        private val LAST_SYNC = longPreferencesKey("last_sync_epoch_sec")
        private val KEY_REJECTED = booleanPreferencesKey("garmin_key_rejected")
        private val LAST_SYNC_FAILURE = stringPreferencesKey("last_sync_failure")
        private val ROUTE_TRIM = intPreferencesKey("route_trim_m")
        private val MORNING_REPORT = booleanPreferencesKey("morning_report_enabled")
        private val MORNING_REPORT_MINUTE = intPreferencesKey("morning_report_minute")
        private val MORNING_REPORT_LAST_DATE = stringPreferencesKey("morning_report_last_date")
        private const val MINUTES_PER_DAY = 24 * 60
    }
}
