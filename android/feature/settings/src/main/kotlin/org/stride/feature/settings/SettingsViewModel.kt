package org.stride.feature.settings

import android.net.Uri
import androidx.annotation.StringRes
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.Instant
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import javax.inject.Inject
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.stride.core.common.AppInfo
import org.stride.core.common.Retryable
import org.stride.core.common.StrideClock
import org.stride.core.data.demo.DemoController
import org.stride.core.data.export.DataExporter
import org.stride.core.data.healthconnect.HealthConnectFailure
import org.stride.core.data.local.DataEraser
import org.stride.core.data.sync.MorningReportScheduling
import org.stride.core.data.sync.SyncProgress
import org.stride.core.data.sync.SyncScheduler
import org.stride.core.data.sync.orLastFailure
import org.stride.core.datastore.SecretStore
import org.stride.core.datastore.SyncNotification
import org.stride.core.datastore.ThemeChoice
import org.stride.core.datastore.UserPreferences
import org.stride.core.datastore.UserSettings
import org.stride.core.designsystem.theme.StrideTone
import org.stride.core.model.AthleteProfile
import org.stride.core.model.UnitSystem
import org.stride.core.science.route.Polyline
import org.stride.core.ui.UiText

/** Sync windows offered in Settings (UserPreferences accepts 28..730 days). */
val SYNC_WINDOWS = listOf(90, 180, 365)

data class SettingsUiState(
    val loading: Boolean = true,
    val profile: AthleteProfile = AthleteProfile(),
    val theme: ThemeChoice = ThemeChoice.SYSTEM,
    val dynamicColor: Boolean = false,
    /** The "Hide start and finish" privacy trim in metres (MAP-003), one of `Polyline.ROUTE_TRIM_OPTIONS`. */
    val routeTrimM: Int = Polyline.ROUTE_TRIM_DEFAULT_M,
    val demoMode: Boolean = false,
    val syncWindowDays: Int = 180,
    /** When the last sync succeeded (null before the first); the screen formats it for the device locale. */
    val lastSync: Instant? = null,
    val zone: ZoneId = ZoneId.systemDefault(),
    val garminConnected: Boolean = false,
    val garminKeyRejected: Boolean = false,
    /** The saved key could not be unlocked on this phone and must be pasted again (AUD-027). */
    val garminKeyLost: Boolean = false,
    /** Days until the Garmin key expires (negative once it has); null when unknown. */
    val garminKeyDaysLeft: Long? = null,
    /** Health Connect is on (INTEG-015); its page is in `feature:connect`. */
    val healthConnectOn: Boolean = false,
    val healthConnectLastRead: Instant? = null,
    val healthConnectFailure: HealthConnectFailure? = null,
    val coachEnabled: Boolean = false,
    /** Morning report (MVP-028): sync at [morningReportMinute] and notify when last night's sleep is in. */
    val morningReportEnabled: Boolean = false,
    /** Minutes after local midnight (default 06:30). */
    val morningReportMinute: Int = UserSettings.DEFAULT_MORNING_REPORT_MINUTE,
    /** What a sync in the background may tell (RVP-024). */
    val syncNotifications: Set<SyncNotification> = emptySet(),
    val syncing: Boolean = false,
    val syncStatus: UiText? = null,
    val version: String = "",
    val busy: Boolean = false,
    val confirmDelete: Boolean = false,
    val message: UiText? = null,
    /** Settings could not be read; the screen shows an error with "Try again" (AUD-032). */
    val loadFailed: Boolean = false
) {
    val units: UnitSystem get() = profile.unitSystem

    /** There is something to sync from. */
    val canSync: Boolean get() = garminConnected || healthConnectOn

    /** The connection that needs the user most, or null when all is well. Demo mode uses none of them. */
    val attention: ConnectionAttention?
        get() = when {
            demoMode -> null
            garminKeyLost && !garminConnected -> ConnectionAttention.KEY_LOST
            garminKeyRejected -> ConnectionAttention.KEY_REJECTED
            !garminConnected || garminKeyDaysLeft == null -> healthAttention
            garminKeyDaysLeft < 0 -> ConnectionAttention.KEY_EXPIRED
            healthAttention != null -> healthAttention
            garminKeyDaysLeft <= KEY_EXPIRY_WARNING_DAYS -> ConnectionAttention.KEY_EXPIRING
            else -> null
        }

    /** A read that failed for no lasting reason is tried again by itself; the page still says so. */
    private val healthAttention: ConnectionAttention?
        get() = ConnectionAttention.HEALTH_CONNECT.takeIf {
            healthConnectOn && healthConnectFailure != null && healthConnectFailure != HealthConnectFailure.UNEXPECTED
        }
}

/** When to start asking for a new Garmin key: the same two weeks as the Connect Garmin page. */
private const val KEY_EXPIRY_WARNING_DAYS = 14L

/** A connection problem only the user can fix, shown on the You page (RVP-044). */
enum class ConnectionAttention(@StringRes val titleRes: Int, @StringRes val textRes: Int) {
    KEY_LOST(R.string.you_attention_key_lost, R.string.you_attention_key_lost_text),
    KEY_REJECTED(R.string.you_attention_key_rejected, R.string.you_attention_key_text),
    KEY_EXPIRED(R.string.you_attention_key_expired, R.string.you_attention_key_text),
    KEY_EXPIRING(R.string.you_attention_key_expiring, R.string.you_attention_key_expiring_text),
    HEALTH_CONNECT(R.string.you_attention_health, R.string.you_attention_health_text);

    /** What the button on the You page says it does. */
    @get:StringRes
    val actionRes: Int get() = if (this == HEALTH_CONNECT) R.string.you_attention_health_action else R.string.you_attention_key_action

    /** Still working, but not for long, is a lesser worry than not working. */
    val tone: StrideTone get() = if (this == KEY_EXPIRING) StrideTone.Caution else StrideTone.Critical

    @get:StringRes
    val statusRes: Int get() = if (this == KEY_EXPIRING) R.string.you_status_expiring else R.string.you_status_attention
}

sealed interface SettingsEvent {
    data class UnitsChanged(val units: UnitSystem) : SettingsEvent

    data class ThemeChanged(val theme: ThemeChoice) : SettingsEvent

    data class DynamicColorChanged(val enabled: Boolean) : SettingsEvent

    data class RouteTrimChanged(val metres: Int) : SettingsEvent

    data class SyncWindowChanged(val days: Int) : SettingsEvent

    data object SyncNow : SettingsEvent

    /** Morning report on or off; on comes after the notification permission was granted (Android 13+). */
    data class MorningReportChanged(val enabled: Boolean) : SettingsEvent

    /** The morning report's time, minutes after local midnight. */
    data class MorningReportTimeChanged(val minuteOfDay: Int) : SettingsEvent

    /** The notification permission was refused: the morning report stays off. */
    data object MorningReportPermissionDenied : SettingsEvent

    /** One of the other notifications on or off; on comes after the permission was granted, as for the morning report. */
    data class SyncNotificationChanged(val kind: SyncNotification, val enabled: Boolean) : SettingsEvent

    /** The notification permission was refused: that notification stays off. */
    data object SyncNotificationPermissionDenied : SettingsEvent

    data object EnterDemo : SettingsEvent

    data object ExitDemo : SettingsEvent

    data object DeleteClicked : SettingsEvent

    data object DeleteDismissed : SettingsEvent

    data object DeleteConfirmed : SettingsEvent

    data object MessageShown : SettingsEvent

    data object Retry : SettingsEvent
}

/** One-shot effects for the screen. */
sealed interface SettingsEffect {
    /** Everything was deleted: reset navigation (the shell shows onboarding again). */
    data object DataWiped : SettingsEffect
}

@HiltViewModel
@Suppress("LongParameterList") // one injected collaborator per Settings section
class SettingsViewModel @Inject constructor(
    private val prefs: UserPreferences,
    private val secrets: SecretStore,
    private val sync: SyncScheduler,
    private val morningReport: MorningReportScheduling,
    private val demo: DemoController,
    private val exporter: DataExporter,
    private val eraser: DataEraser,
    private val writer: DocumentWriter,
    private val clock: StrideClock,
    appInfo: AppInfo,
    private val savedState: SavedStateHandle
) : ViewModel() {
    // The delete confirmation survives process death (AUD-033).
    private val state = MutableStateFlow(
        SettingsUiState(version = appInfo.versionName, confirmDelete = savedState.get<Boolean>(KEY_CONFIRM_DELETE) ?: false)
    )
    val uiState: StateFlow<SettingsUiState> = state.asStateFlow()

    private val retryable = Retryable()

    private val effectChannel = Channel<SettingsEffect>(Channel.BUFFERED)
    val effects: Flow<SettingsEffect> = effectChannel.receiveAsFlow()

    init {
        viewModelScope.launch {
            retryable.flow(onError = { null }) {
                combine(prefs.settings, secrets.garminConnection, sync.progress) { settings, garmin, progress ->
                    // Demo mode never syncs with Garmin, so a failure from a real sync does not apply to it.
                    Triple(settings, garmin, progress.orLastFailure(settings.lastSyncFailure.takeUnless { settings.demoMode }))
                }
            }.collect { loaded ->
                if (loaded == null) {
                    state.update { it.copy(loading = false, loadFailed = true) }
                    return@collect
                }
                val (settings, garmin, progress) = loaded
                state.update {
                    it.copy(
                        loading = false,
                        loadFailed = false,
                        profile = settings.profile,
                        theme = settings.theme,
                        dynamicColor = settings.dynamicColor,
                        routeTrimM = Polyline.routeTrimSetting(settings.routeTrimM),
                        demoMode = settings.demoMode,
                        syncWindowDays = settings.syncWindowDays,
                        lastSync = settings.lastSyncEpochSec?.let(Instant::ofEpochSecond),
                        zone = clock.zone(),
                        garminConnected = garmin.connected,
                        garminKeyRejected = settings.garminKeyRejected,
                        garminKeyLost = garmin.needsReentry,
                        garminKeyDaysLeft = garmin.keyExpiry?.let { day -> ChronoUnit.DAYS.between(clock.today(), day) },
                        healthConnectOn = settings.healthConnectEnabled,
                        healthConnectLastRead = settings.healthConnectLastSyncEpochSec?.let(Instant::ofEpochSecond),
                        healthConnectFailure = HealthConnectFailure.fromName(settings.healthConnectFailure),
                        coachEnabled = settings.coachEnabled,
                        morningReportEnabled = settings.morningReportEnabled,
                        morningReportMinute = settings.morningReportMinute,
                        syncNotifications = settings.syncNotifications,
                        syncing = progress is SyncProgress.Running,
                        syncStatus = progress.describe()
                    )
                }
            }
        }
        viewModelScope.launch { state.collect { savedState[KEY_CONFIRM_DELETE] = it.confirmDelete } }
    }

    fun onEvent(event: SettingsEvent) {
        when (event) {
            is SettingsEvent.UnitsChanged -> launch { prefs.setUnitSystem(event.units) }

            is SettingsEvent.ThemeChanged -> launch { prefs.setTheme(event.theme) }

            is SettingsEvent.DynamicColorChanged -> launch { prefs.setDynamicColor(event.enabled) }

            is SettingsEvent.RouteTrimChanged -> launch { prefs.setRouteTrimM(Polyline.routeTrimSetting(event.metres)) }

            is SettingsEvent.SyncWindowChanged -> launch {
                prefs.setSyncWindowDays(event.days)
                // A longer window back-fills on the next sync; start it now when there is a source.
                if (state.value.canSync) sync.syncNow()
            }

            SettingsEvent.SyncNow -> sync.syncNow()

            is SettingsEvent.MorningReportChanged,
            is SettingsEvent.MorningReportTimeChanged,
            SettingsEvent.MorningReportPermissionDenied -> onMorningReport(event)

            is SettingsEvent.SyncNotificationChanged -> launch {
                prefs.setSyncNotification(event.kind, event.enabled, clock.now().epochSecond)
            }

            SettingsEvent.SyncNotificationPermissionDenied ->
                state.update { it.copy(message = UiText(R.string.settings_notifications_denied)) }

            SettingsEvent.EnterDemo -> busy(UiText(R.string.settings_demo_loaded)) { demo.enter() }

            SettingsEvent.ExitDemo -> busy(UiText(R.string.settings_demo_removed)) { demo.exit() }

            SettingsEvent.DeleteClicked -> launch { if (secrets.mayDelete()) state.update { it.copy(confirmDelete = true) } }

            SettingsEvent.DeleteDismissed -> state.update { it.copy(confirmDelete = false) }

            SettingsEvent.DeleteConfirmed -> {
                state.update { it.copy(confirmDelete = false) }
                busy(null) {
                    eraser.wipeEverything()
                    effectChannel.send(SettingsEffect.DataWiped)
                }
            }

            SettingsEvent.MessageShown -> state.update { it.copy(message = null) }

            SettingsEvent.Retry -> {
                state.update { it.copy(loading = true, loadFailed = false) }
                retryable.retry()
            }
        }
    }

    /** Morning report (MVP-028): store the setting, then schedule, reschedule or cancel the job. */
    private fun onMorningReport(event: SettingsEvent) {
        when (event) {
            is SettingsEvent.MorningReportChanged -> launch {
                prefs.setMorningReportEnabled(event.enabled)
                if (event.enabled) morningReport.schedule(prefs.current().morningReportMinute) else morningReport.cancel()
            }

            is SettingsEvent.MorningReportTimeChanged -> launch {
                prefs.setMorningReportMinute(event.minuteOfDay)
                if (prefs.current().morningReportEnabled) morningReport.schedule(event.minuteOfDay)
            }

            else -> state.update { it.copy(message = UiText(R.string.settings_morning_report_denied)) }
        }
    }

    /** Writes the JSON export to the document the user picked (SAF). */
    fun export(uri: Uri) = busy(UiText(R.string.settings_export_saved)) {
        val json = exporter.exportJson()
        writer.write(uri, json)
    }

    fun exportFileName(): String = "stride-export-${clock.today()}.json"

    private fun launch(block: suspend () -> Unit) {
        viewModelScope.launch { block() }
    }

    private fun busy(success: UiText?, block: suspend () -> Unit) {
        if (state.value.busy) return
        state.update { it.copy(busy = true) }
        viewModelScope.launch {
            val result = runCatching { block() }
            state.update {
                it.copy(
                    busy = false,
                    message = if (result.isSuccess) success else UiText(R.string.settings_failed)
                )
            }
        }
    }
}

private const val KEY_CONFIRM_DELETE = "settings.confirmDelete"

private fun SyncProgress.describe(): UiText? = when (this) {
    SyncProgress.Idle -> null
    is SyncProgress.Running -> UiText(R.string.settings_syncing, UiText(phase.labelRes))
    is SyncProgress.Succeeded -> UiText.plural(R.plurals.settings_synced, newActivities, newActivities)
    is SyncProgress.Failed -> UiText(reason.messageRes)
}
