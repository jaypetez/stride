package org.stride.feature.settings

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.DeleteForever
import androidx.compose.material.icons.outlined.FileDownload
import androidx.compose.material.icons.outlined.NotificationsNone
import androidx.compose.material.icons.outlined.Science
import androidx.compose.material.icons.outlined.Sync
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation3.runtime.NavKey
import java.time.LocalTime
import org.stride.core.datastore.SyncNotification
import org.stride.core.datastore.ThemeChoice
import org.stride.core.designsystem.component.ErrorState
import org.stride.core.designsystem.component.GroupItem
import org.stride.core.designsystem.component.LinkRow
import org.stride.core.designsystem.component.LoadingState
import org.stride.core.designsystem.component.PickerButtons
import org.stride.core.designsystem.component.RowGroup
import org.stride.core.designsystem.component.SectionHeader
import org.stride.core.designsystem.component.SegmentedSwitch
import org.stride.core.designsystem.component.StatusPill
import org.stride.core.designsystem.component.StrideMark
import org.stride.core.designsystem.component.StrideOutlinedButton
import org.stride.core.designsystem.component.StrideTimePicker
import org.stride.core.designsystem.component.StrideTopAppBar
import org.stride.core.designsystem.component.StrideWordmark
import org.stride.core.designsystem.component.SwitchRow
import org.stride.core.designsystem.icon.StrideIcon
import org.stride.core.designsystem.icon.vector
import org.stride.core.designsystem.theme.StrideTone
import org.stride.core.designsystem.theme.markColor
import org.stride.core.model.UnitSystem
import org.stride.core.navigation.ConnectGarminRoute
import org.stride.core.navigation.ConnectHealthRoute
import org.stride.core.navigation.LicencesRoute
import org.stride.core.navigation.LocalNavigator
import org.stride.core.navigation.TodayRoute
import org.stride.core.science.coach.DISCLAIMER
import org.stride.core.science.route.Polyline
import org.stride.core.ui.Format
import org.stride.core.ui.LocalIs24HourClock
import org.stride.core.ui.R as CoreUiR
import org.stride.core.ui.TestTags

/*
 * The pages behind the You hub (RVP-044). Each setting is on exactly one of them. They share SettingsViewModel; each page
 * on the back stack has its own.
 */

/** The frame the pages share: the title, the way back, messages, and what to show before the settings are read. */
@Composable
private fun SettingsPage(
    title: String,
    state: SettingsUiState,
    onEvent: (SettingsEvent) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit
) {
    val snackbar = remember { SnackbarHostState() }
    val message = state.message?.resolve()
    LaunchedEffect(message) {
        message?.let {
            snackbar.showSnackbar(it)
            onEvent(SettingsEvent.MessageShown)
        }
    }
    Scaffold(
        modifier = modifier,
        topBar = { StrideTopAppBar(title = title, onBack = onBack) },
        snackbarHost = { SnackbarHost(snackbar) }
    ) { padding ->
        when {
            state.loadFailed -> ErrorState(
                title = stringResource(CoreUiR.string.load_error_title),
                message = stringResource(CoreUiR.string.load_error_message),
                onRetry = { onEvent(SettingsEvent.Retry) },
                modifier = Modifier.padding(padding)
            )

            state.loading -> LoadingState(Modifier.padding(padding).fillMaxSize())

            else -> Column(
                modifier = Modifier
                    .padding(padding)
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                content = content
            )
        }
    }
}

@Composable
private fun Hint(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
fun AppearanceFlow(modifier: Modifier = Modifier, viewModel: SettingsViewModel = hiltViewModel()) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val navigator = LocalNavigator.current
    AppearanceScreen(state, viewModel::onEvent, onBack = { navigator.goBack() }, modifier = modifier)
}

/** Kilometres or miles, and how the app looks. */
@Composable
fun AppearanceScreen(state: SettingsUiState, onEvent: (SettingsEvent) -> Unit, onBack: () -> Unit, modifier: Modifier = Modifier) {
    SettingsPage(stringResource(R.string.settings_appearance), state, onEvent, onBack, modifier) {
        SectionHeader(stringResource(R.string.settings_units))
        SegmentedSwitch(
            options = UnitSystem.entries,
            selected = state.units,
            onSelect = { onEvent(SettingsEvent.UnitsChanged(it)) },
            label = { unitsLabel(it) },
            optionTag = { "you.units.${it.name.lowercase()}" }
        )
        Hint(stringResource(R.string.settings_units_hint))
        SectionHeader(stringResource(R.string.settings_theme))
        SegmentedSwitch(
            options = ThemeChoice.entries,
            selected = state.theme,
            onSelect = { onEvent(SettingsEvent.ThemeChanged(it)) },
            label = { themeLabel(it) },
            optionTag = { "you.theme.${it.name.lowercase()}" }
        )
        RowGroup(modifier = Modifier.padding(top = 4.dp)) {
            SwitchRow(
                title = stringResource(R.string.settings_dynamic_colour),
                subtitle = stringResource(R.string.settings_dynamic_colour_subtitle),
                checked = state.dynamicColor,
                onChange = { onEvent(SettingsEvent.DynamicColorChanged(it)) },
                modifier = Modifier.testTag("you.dynamicColour")
            )
        }
    }
}

/** Test tag of the morning report's switch row (MVP-028). */
const val MORNING_REPORT_TAG = "settings-morning-report"

/** Test tag of the morning report's time row. */
const val MORNING_REPORT_TIME_TAG = "settings-morning-report-time"

/** Test tag of the switch row of one of the other notifications. */
fun syncNotificationTag(kind: SyncNotification): String = "you.notifications.${kind.name.lowercase()}"

/** Turning any notification on asks for the permission first (Android 13+); nothing asks before that. */
@Composable
fun NotificationsFlow(modifier: Modifier = Modifier, viewModel: SettingsViewModel = hiltViewModel()) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val navigator = LocalNavigator.current
    val context = LocalContext.current
    // The notification the open permission question is for; null for the morning report.
    var asked by rememberSaveable { mutableStateOf<SyncNotification?>(null) }
    val notificationPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        viewModel.onEvent(notificationAnswer(asked, granted))
    }
    val onEvent: (SettingsEvent) -> Unit = { event ->
        val needsPermission = event.turnsNotificationOn &&
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        if (needsPermission) {
            asked = (event as? SettingsEvent.SyncNotificationChanged)?.kind
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            viewModel.onEvent(event)
        }
    }
    NotificationsScreen(
        state = state,
        onEvent = onEvent,
        onPhoneSettings = { context.openNotificationSettings() },
        onBack = { navigator.goBack() },
        modifier = modifier
    )
}

/** The switches that ask for the notification permission: each one, and only when it is turned on. */
internal val SettingsEvent.turnsNotificationOn: Boolean
    get() = this == SettingsEvent.MorningReportChanged(true) || (this is SettingsEvent.SyncNotificationChanged && enabled)

/** What the answer to the permission question means for the switch it was asked for ([asked]; null: the morning report). */
internal fun notificationAnswer(asked: SyncNotification?, granted: Boolean): SettingsEvent = when {
    asked == null -> if (granted) SettingsEvent.MorningReportChanged(true) else SettingsEvent.MorningReportPermissionDenied
    granted -> SettingsEvent.SyncNotificationChanged(asked, true)
    else -> SettingsEvent.SyncNotificationPermissionDenied
}

private fun Context.openNotificationSettings() {
    val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
    try {
        startActivity(intent)
    } catch (_: ActivityNotFoundException) {
        // A phone without that page: the system settings themselves still have it.
    }
}

private val SyncNotification.titleRes: Int
    @StringRes get() = when (this) {
        SyncNotification.RUN_SYNCED -> R.string.settings_notify_run
        SyncNotification.PLAN_CHANGED -> R.string.settings_notify_plan
        SyncNotification.KEY_EXPIRES -> R.string.settings_notify_key
    }

private val SyncNotification.textRes: Int
    @StringRes get() = when (this) {
        SyncNotification.RUN_SYNCED -> R.string.settings_notify_run_text
        SyncNotification.PLAN_CHANGED -> R.string.settings_notify_plan_text
        SyncNotification.KEY_EXPIRES -> R.string.settings_notify_key_text
    }

/**
 * Morning report (MVP-028): the switch, and the time it syncs at. Then one switch for each other notification (RVP-024);
 * the phone's own page has the rest.
 */
@Composable
fun NotificationsScreen(
    state: SettingsUiState,
    onEvent: (SettingsEvent) -> Unit,
    onPhoneSettings: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    var pickingTime by rememberSaveable { mutableStateOf(false) }
    val time = LocalTime.ofSecondOfDay(state.morningReportMinute * SECONDS_PER_MINUTE)
    val is24Hour = LocalIs24HourClock.current
    SettingsPage(stringResource(R.string.settings_notifications), state, onEvent, onBack, modifier) {
        RowGroup {
            SwitchRow(
                title = stringResource(R.string.settings_morning_report),
                subtitle = stringResource(R.string.settings_morning_report_subtitle),
                checked = state.morningReportEnabled,
                onChange = { onEvent(SettingsEvent.MorningReportChanged(it)) },
                modifier = Modifier.testTag(MORNING_REPORT_TAG)
            )
            LinkRow(
                title = stringResource(R.string.settings_morning_report_time),
                subtitle = Format.time(time, is24Hour),
                icon = StrideIcon.Timer.vector,
                onClick = { pickingTime = true },
                modifier = Modifier.testTag(MORNING_REPORT_TIME_TAG)
            )
        }
        Hint(stringResource(R.string.settings_notifications_hint))
        RowGroup {
            SyncNotification.entries.forEach { kind ->
                SwitchRow(
                    title = stringResource(kind.titleRes),
                    subtitle = stringResource(kind.textRes),
                    checked = kind in state.syncNotifications,
                    onChange = { onEvent(SettingsEvent.SyncNotificationChanged(kind, it)) },
                    modifier = Modifier.testTag(syncNotificationTag(kind))
                )
            }
        }
        RowGroup {
            LinkRow(
                title = stringResource(R.string.settings_notifications_phone),
                subtitle = stringResource(R.string.settings_notifications_phone_text),
                icon = Icons.Outlined.NotificationsNone,
                onClick = onPhoneSettings,
                modifier = Modifier.testTag("you.notifications.phone")
            )
        }
    }
    if (pickingTime) {
        MorningReportTimeDialog(
            time = time,
            is24Hour = is24Hour,
            onPick = {
                pickingTime = false
                onEvent(SettingsEvent.MorningReportTimeChanged(it.hour * MINUTES_PER_HOUR + it.minute))
            },
            onDismiss = { pickingTime = false }
        )
    }
}

private const val MINUTES_PER_HOUR = 60

@Composable
private fun MorningReportTimeDialog(time: LocalTime, is24Hour: Boolean, onPick: (LocalTime) -> Unit, onDismiss: () -> Unit) {
    StrideTimePicker(
        title = stringResource(R.string.settings_morning_report_time_title),
        initial = time,
        is24Hour = is24Hour,
        buttons = PickerButtons(stringResource(CoreUiR.string.common_ok), stringResource(CoreUiR.string.common_cancel)),
        onPick = onPick,
        onDismiss = onDismiss
    )
}

@Composable
fun ConnectionsFlow(modifier: Modifier = Modifier, viewModel: SettingsViewModel = hiltViewModel()) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val navigator = LocalNavigator.current
    ConnectionsScreen(state, viewModel::onEvent, navigator::navigate, onBack = { navigator.goBack() }, modifier = modifier)
}

/** Where runs and health data come from, how each source is doing, how far back to sync, and the demo. */
@Composable
fun ConnectionsScreen(
    state: SettingsUiState,
    onEvent: (SettingsEvent) -> Unit,
    onNavigate: (NavKey) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    SettingsPage(stringResource(R.string.settings_connections), state, onEvent, onBack, modifier) {
        RowGroup {
            GarminRow(state, onClick = { onNavigate(ConnectGarminRoute) })
            HealthConnectRow(state, onClick = { onNavigate(ConnectHealthRoute) })
        }
        SectionHeader(stringResource(R.string.settings_sync))
        SyncGroup(state, onEvent)
        SectionHeader(stringResource(R.string.settings_demo_mode))
        RowGroup {
            GroupItem {
                Text(
                    stringResource(if (state.demoMode) R.string.settings_demo_on else R.string.settings_demo_off),
                    style = MaterialTheme.typography.bodyMedium
                )
                StrideOutlinedButton(
                    text = stringResource(if (state.demoMode) R.string.settings_exit_demo else R.string.settings_try_demo),
                    onClick = { onEvent(if (state.demoMode) SettingsEvent.ExitDemo else SettingsEvent.EnterDemo) },
                    enabled = !state.busy,
                    leadingIcon = Icons.Outlined.Science,
                    modifier = Modifier.testTag("you.demo")
                )
            }
        }
    }
}

/** A source's state in a word, with a dot in its colour. */
@Composable
private fun SourcePill(@StringRes text: Int, tone: StrideTone) = StatusPill(stringResource(text), tone.markColor())

@Composable
private fun GarminRow(state: SettingsUiState, onClick: () -> Unit) {
    val lastSync = state.lastSync?.let { Format.dateTime(it, state.zone, LocalIs24HourClock.current) }
    val problem = state.attention?.takeIf { it != ConnectionAttention.HEALTH_CONNECT }
    LinkRow(
        title = stringResource(R.string.settings_garmin_connect),
        subtitle = when {
            problem != null -> stringResource(problem.titleRes)
            state.garminConnected -> stringResource(R.string.settings_last_sync, lastSync ?: stringResource(R.string.settings_never))
            else -> stringResource(R.string.settings_garmin_not_connected)
        },
        icon = StrideIcon.Watch.vector,
        onClick = onClick,
        trailing = {
            when {
                problem != null -> SourcePill(problem.statusRes, problem.tone)
                state.garminConnected -> SourcePill(R.string.settings_on, StrideTone.Positive)
                else -> SourcePill(R.string.settings_off, StrideTone.Neutral)
            }
        },
        modifier = Modifier.testTag("you.garmin")
    )
}

@Composable
private fun HealthConnectRow(state: SettingsUiState, onClick: () -> Unit) {
    val lastRead = state.healthConnectLastRead?.let { Format.dateTime(it, state.zone, LocalIs24HourClock.current) }
    val failure = state.healthConnectFailure?.takeIf { state.healthConnectOn && !state.demoMode }
    LinkRow(
        title = stringResource(R.string.settings_health_connect),
        subtitle = when {
            failure != null -> stringResource(failure.messageRes)
            state.healthConnectOn -> stringResource(R.string.settings_last_read, lastRead ?: stringResource(R.string.settings_never))
            else -> stringResource(R.string.settings_health_connect_off)
        },
        icon = StrideIcon.Heartbeat.vector,
        onClick = onClick,
        trailing = {
            when {
                failure != null -> SourcePill(R.string.you_status_attention, StrideTone.Critical)
                state.healthConnectOn -> SourcePill(R.string.settings_on, StrideTone.Positive)
                else -> SourcePill(R.string.settings_off, StrideTone.Neutral)
            }
        },
        modifier = Modifier.testTag("you.health")
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SyncGroup(state: SettingsUiState, onEvent: (SettingsEvent) -> Unit) {
    RowGroup {
        GroupItem {
            Text(stringResource(R.string.settings_sync_history), style = MaterialTheme.typography.titleSmall)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SYNC_WINDOWS.forEach { days ->
                    FilterChip(
                        selected = state.syncWindowDays == days,
                        onClick = { onEvent(SettingsEvent.SyncWindowChanged(days)) },
                        label = {
                            Text(
                                if (days == DAYS_IN_YEAR) {
                                    stringResource(R.string.settings_one_year)
                                } else {
                                    pluralStringResource(R.plurals.settings_days, days, days)
                                }
                            )
                        },
                        modifier = Modifier.testTag("you.syncWindow.$days")
                    )
                }
            }
        }
        GroupItem {
            val status = when {
                state.demoMode -> stringResource(R.string.settings_sync_demo)
                !state.canSync -> stringResource(R.string.settings_sync_no_source)
                else -> state.syncStatus?.resolve()
            }
            status?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
            StrideOutlinedButton(
                text = stringResource(R.string.settings_sync_now),
                onClick = { onEvent(SettingsEvent.SyncNow) },
                enabled = state.canSync && !state.syncing && !state.demoMode,
                leadingIcon = Icons.Outlined.Sync,
                modifier = Modifier.testTag("you.sync")
            )
        }
    }
}

private const val DAYS_IN_YEAR = 365

@Composable
fun DataPrivacyFlow(modifier: Modifier = Modifier, viewModel: SettingsViewModel = hiltViewModel()) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val navigator = LocalNavigator.current
    val exportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) viewModel.export(uri)
    }
    LaunchedEffect(viewModel, navigator) {
        viewModel.effects.collect { effect ->
            when (effect) {
                // Preferences are wiped too, so the shell swaps to onboarding; clear every tab's stack.
                SettingsEffect.DataWiped -> navigator.resetTo(TodayRoute)
            }
        }
    }
    DataPrivacyScreen(
        state = state,
        onEvent = viewModel::onEvent,
        onExport = { exportLauncher.launch(viewModel.exportFileName()) },
        onBack = { navigator.goBack() },
        modifier = modifier
    )
}

private class StoredItem(val icon: StrideIcon, @StringRes val title: Int, @StringRes val text: Int)

/** What Stride keeps on the phone, for the person whose data it is. */
private val STORED = listOf(
    StoredItem(StrideIcon.Run, R.string.settings_stored_runs, R.string.settings_stored_runs_text),
    StoredItem(StrideIcon.Heartbeat, R.string.settings_stored_health, R.string.settings_stored_health_text),
    StoredItem(StrideIcon.Calendar, R.string.settings_stored_plan, R.string.settings_stored_plan_text),
    StoredItem(StrideIcon.User, R.string.settings_stored_you, R.string.settings_stored_you_text)
)

/** What is stored, what routes give away, a copy to keep, and at the very end the way to delete it all. */
@Composable
fun DataPrivacyScreen(
    state: SettingsUiState,
    onEvent: (SettingsEvent) -> Unit,
    onExport: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    SettingsPage(stringResource(R.string.settings_data_title), state, onEvent, onBack, modifier) {
        SectionHeader(stringResource(R.string.settings_stored))
        RowGroup {
            STORED.forEach { item ->
                GroupItem {
                    Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        Icon(
                            item.icon.vector,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(24.dp)
                        )
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(stringResource(item.title), style = MaterialTheme.typography.titleSmall)
                            Hint(stringResource(item.text))
                        }
                    }
                }
            }
        }
        RouteTrim(state, onEvent)
        SectionHeader(stringResource(R.string.settings_your_data))
        RowGroup {
            LinkRow(
                title = stringResource(R.string.settings_export),
                subtitle = stringResource(R.string.settings_export_subtitle),
                icon = Icons.Outlined.FileDownload,
                onClick = onExport,
                enabled = !state.busy,
                modifier = Modifier.testTag("you.export")
            )
        }
        RowGroup(modifier = Modifier.padding(bottom = 16.dp)) {
            LinkRow(
                title = stringResource(R.string.settings_delete),
                subtitle = stringResource(R.string.settings_delete_subtitle),
                icon = Icons.Outlined.DeleteForever,
                critical = true,
                onClick = { onEvent(SettingsEvent.DeleteClicked) },
                enabled = !state.busy,
                modifier = Modifier.testTag(TestTags.YOU_DELETE)
            )
        }
    }
    if (state.confirmDelete) DeleteDialog(onEvent)
}

/** Test tag of the privacy trim chip for [metres] (MAP-003). */
fun routeTrimTag(metres: Int) = "settings-route-trim-$metres"

/** MAP-003: the choices and their wording come from the engine, the same on every app. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ColumnScope.RouteTrim(state: SettingsUiState, onEvent: (SettingsEvent) -> Unit) {
    SectionHeader(stringResource(R.string.settings_route_maps))
    RowGroup {
        GroupItem {
            Text(stringResource(R.string.settings_route_trim), style = MaterialTheme.typography.titleSmall)
            Hint(stringResource(R.string.settings_route_trim_subtitle))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Polyline.ROUTE_TRIM_OPTIONS.forEach { option ->
                    FilterChip(
                        selected = state.routeTrimM == option.metres,
                        onClick = { onEvent(SettingsEvent.RouteTrimChanged(option.metres)) },
                        label = { Text(option.label) },
                        modifier = Modifier.testTag(routeTrimTag(option.metres))
                    )
                }
            }
        }
    }
}

@Composable
private fun DeleteDialog(onEvent: (SettingsEvent) -> Unit) {
    AlertDialog(
        onDismissRequest = { onEvent(SettingsEvent.DeleteDismissed) },
        // A window of its own: its tags are resource ids only when it says so too.
        modifier = Modifier.semantics { testTagsAsResourceId = true },
        title = { Text(stringResource(R.string.settings_delete_title)) },
        text = { Text(stringResource(R.string.settings_delete_text)) },
        confirmButton = {
            TextButton(
                onClick = { onEvent(SettingsEvent.DeleteConfirmed) },
                modifier = Modifier.testTag(TestTags.YOU_DELETE_CONFIRM)
            ) { Text(stringResource(R.string.settings_delete_confirm), color = MaterialTheme.colorScheme.error) }
        },
        dismissButton = {
            TextButton(
                onClick = { onEvent(SettingsEvent.DeleteDismissed) },
                modifier = Modifier.testTag(TestTags.YOU_DELETE_CANCEL)
            ) { Text(stringResource(CoreUiR.string.common_cancel)) }
        }
    )
}

@Composable
fun AboutFlow(modifier: Modifier = Modifier, viewModel: SettingsViewModel = hiltViewModel()) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val navigator = LocalNavigator.current
    AboutScreen(state, viewModel::onEvent, navigator::navigate, onBack = { navigator.goBack() }, modifier = modifier)
}

/** The version, the promises, and the licences of what Stride is built on. */
@Composable
fun AboutScreen(
    state: SettingsUiState,
    onEvent: (SettingsEvent) -> Unit,
    onNavigate: (NavKey) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    SettingsPage(stringResource(R.string.settings_about_title), state, onEvent, onBack, modifier) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(vertical = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            StrideMark(size = 88.dp)
            StrideWordmark(height = 22.dp)
            Text(stringResource(R.string.settings_version, state.version), style = MaterialTheme.typography.titleSmall)
        }
        RowGroup {
            GroupItem {
                Text(stringResource(R.string.settings_privacy), style = MaterialTheme.typography.titleSmall)
                Text(stringResource(CoreUiR.string.privacy_note), style = MaterialTheme.typography.bodyMedium)
            }
            GroupItem {
                Text(stringResource(R.string.settings_not_medical), style = MaterialTheme.typography.titleSmall)
                Text(DISCLAIMER, style = MaterialTheme.typography.bodyMedium)
            }
            LinkRow(
                title = stringResource(R.string.settings_licences),
                onClick = { onNavigate(LicencesRoute) },
                modifier = Modifier.testTag("you.licences")
            )
        }
        Hint(stringResource(CoreUiR.string.garmin_attribution))
    }
}
