package org.stride.feature.settings

import android.Manifest
import android.content.pm.PackageManager
import android.content.res.Resources
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.DeleteForever
import androidx.compose.material.icons.outlined.FileDownload
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.Sync
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation3.runtime.NavKey
import java.time.LocalTime
import org.stride.core.designsystem.component.ErrorState
import org.stride.core.designsystem.component.LoadingState
import org.stride.core.designsystem.component.SectionHeader
import org.stride.core.designsystem.component.StatusPill
import org.stride.core.designsystem.component.StrideAvatar
import org.stride.core.designsystem.component.StrideButton
import org.stride.core.designsystem.component.StrideCard
import org.stride.core.designsystem.component.StrideOutlinedButton
import org.stride.core.designsystem.component.StrideTopAppBar
import org.stride.core.designsystem.component.ThemePreviews
import org.stride.core.designsystem.theme.StrideTheme
import org.stride.core.model.UnitSystem
import org.stride.core.navigation.CoachRoute
import org.stride.core.navigation.ConnectGarminRoute
import org.stride.core.navigation.LicencesRoute
import org.stride.core.navigation.LocalNavigator
import org.stride.core.navigation.MethodsRoute
import org.stride.core.navigation.ProfileEditRoute
import org.stride.core.navigation.TodayRoute
import org.stride.core.navigation.YouEntry
import org.stride.core.science.coach.DISCLAIMER
import org.stride.core.science.route.Polyline
import org.stride.core.ui.Format
import org.stride.core.ui.LocalIs24HourClock
import org.stride.core.ui.R as CoreUiR
import org.stride.core.ui.ScrollToTopOnReselect
import org.stride.core.ui.TestTags

/** Stateful "You" tab. */
@Composable
fun SettingsFlow(
    modifier: Modifier = Modifier,
    viewModel: SettingsViewModel = hiltViewModel(),
    extras: YouEntriesViewModel = hiltViewModel()
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val navigator = LocalNavigator.current
    val exportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) viewModel.export(uri)
    }
    // MVP-028: turning the morning report on asks for the notification permission first (Android 13+).
    val context = LocalContext.current
    val notificationPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        viewModel.onEvent(if (granted) SettingsEvent.MorningReportChanged(true) else SettingsEvent.MorningReportPermissionDenied)
    }
    val onEvent: (SettingsEvent) -> Unit = { event ->
        val needsPermission = event == SettingsEvent.MorningReportChanged(true) &&
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        if (needsPermission) notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS) else viewModel.onEvent(event)
    }
    LaunchedEffect(viewModel, navigator) {
        viewModel.effects.collect { effect ->
            when (effect) {
                // Preferences are wiped too, so the shell swaps to onboarding; clear every tab's stack.
                SettingsEffect.DataWiped -> navigator.resetTo(TodayRoute)
            }
        }
    }
    SettingsScreen(
        state = state,
        onEvent = onEvent,
        onNavigate = navigator::navigate,
        onExport = { exportLauncher.launch(viewModel.exportFileName()) },
        modifier = modifier,
        healthConnect = { HealthConnectSection() },
        extraEntries = extras.entries
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(
    state: SettingsUiState,
    onEvent: (SettingsEvent) -> Unit,
    onNavigate: (NavKey) -> Unit,
    onExport: () -> Unit,
    modifier: Modifier = Modifier,
    /** The Health Connect card (INTEG-015), which has its own state: [HealthConnectSection]. */
    healthConnect: @Composable () -> Unit = {},
    /** Rows other modules add below the profile; none in release builds. */
    extraEntries: List<YouEntry> = emptyList()
) {
    val snackbar = remember { SnackbarHostState() }
    val scroll = rememberScrollState()
    ScrollToTopOnReselect(scroll)
    val message = state.message?.resolve()
    LaunchedEffect(message) {
        message?.let {
            snackbar.showSnackbar(it)
            onEvent(SettingsEvent.MessageShown)
        }
    }
    Scaffold(
        modifier = modifier,
        topBar = { StrideTopAppBar(title = stringResource(R.string.settings_title)) },
        snackbarHost = { SnackbarHost(snackbar) }
    ) { padding ->
        if (state.loadFailed) {
            ErrorState(
                title = stringResource(CoreUiR.string.load_error_title),
                message = stringResource(CoreUiR.string.load_error_message),
                onRetry = { onEvent(SettingsEvent.Retry) },
                modifier = Modifier.padding(padding)
            )
            return@Scaffold
        }
        if (state.loading) {
            LoadingState(Modifier.padding(padding).fillMaxSize())
            return@Scaffold
        }
        Column(
            modifier = Modifier
                .padding(padding)
                .fillMaxSize()
                .testTag(TestTags.YOU_SCREEN)
                .verticalScroll(scroll)
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            StrideCard(onClick = { onNavigate(ProfileEditRoute) }) {
                ListItem(
                    headlineContent = { Text(state.profile.name.ifBlank { stringResource(R.string.settings_your_profile) }) },
                    supportingContent = { Text(profileSummary(LocalResources.current, state)) },
                    leadingContent = { StrideAvatar(name = state.profile.name.ifBlank { "?" }) },
                    trailingContent = {
                        Icon(
                            Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                            contentDescription = stringResource(R.string.settings_edit_profile)
                        )
                    },
                    colors = ListItemDefaults.colors(containerColor = Color.Transparent)
                )
            }
            extraEntries.forEach { entry ->
                StrideCard(
                    modifier = Modifier.testTag(entry.testTag),
                    title = stringResource(entry.title),
                    subtitle = stringResource(entry.subtitle),
                    onClick = { onNavigate(entry.route) }
                ) {}
            }

            SectionHeader(stringResource(R.string.settings_display))
            StrideCard {
                Text(stringResource(R.string.settings_units), style = MaterialTheme.typography.titleSmall)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    UnitSystem.entries.forEach { units ->
                        FilterChip(
                            selected = state.units == units,
                            onClick = { onEvent(SettingsEvent.UnitsChanged(units)) },
                            label = {
                                Text(
                                    stringResource(
                                        if (units ==
                                            UnitSystem.METRIC
                                        ) {
                                            CoreUiR.string.units_kilometres
                                        } else {
                                            CoreUiR.string.units_miles
                                        }
                                    )
                                )
                            }
                        )
                    }
                }
                // MAP-003: the choices and their wording come from the engine, the same on every app.
                Text(stringResource(R.string.settings_route_trim), style = MaterialTheme.typography.titleSmall)
                Text(
                    stringResource(R.string.settings_route_trim_subtitle),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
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
                SwitchRow(
                    title = stringResource(R.string.settings_dynamic_colour),
                    subtitle = stringResource(R.string.settings_dynamic_colour_subtitle),
                    checked = state.dynamicColor,
                    onChange = { onEvent(SettingsEvent.DynamicColorChanged(it)) }
                )
            }

            SectionHeader(stringResource(R.string.settings_connections))
            StrideCard(
                title = stringResource(R.string.settings_garmin_connect),
                subtitle = when {
                    state.garminKeyRejected -> stringResource(R.string.settings_garmin_rejected)
                    state.garminConnected -> stringResource(R.string.settings_garmin_connected)
                    else -> stringResource(R.string.settings_garmin_not_connected)
                },
                onClick = { onNavigate(ConnectGarminRoute) },
                trailing = {
                    StatusPill(
                        text = stringResource(
                            if (state.garminConnected &&
                                !state.garminKeyRejected
                            ) {
                                R.string.settings_on
                            } else {
                                R.string.settings_off
                            }
                        ),
                        color = if (state.garminKeyRejected) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
                    )
                }
            ) {}
            healthConnect()
            StrideCard {
                Text(stringResource(R.string.settings_sync_history), style = MaterialTheme.typography.titleSmall)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SYNC_WINDOWS.forEach { days ->
                        FilterChip(
                            selected = state.syncWindowDays == days,
                            onClick = { onEvent(SettingsEvent.SyncWindowChanged(days)) },
                            label = {
                                Text(
                                    if (days ==
                                        365
                                    ) {
                                        stringResource(R.string.settings_one_year)
                                    } else {
                                        pluralStringResource(R.plurals.settings_days, days, days)
                                    }
                                )
                            }
                        )
                    }
                }
                val lastSync = state.lastSync?.let { Format.dateTime(it, state.zone, LocalIs24HourClock.current) }
                // Garmin's: Health Connect's card shows its own last read.
                if (lastSync != null || !state.healthConnectOn || state.garminConnected) {
                    Text(
                        stringResource(R.string.settings_last_sync, lastSync ?: stringResource(R.string.settings_never)),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                state.syncStatus?.let { Text(it.resolve(), style = MaterialTheme.typography.bodySmall) }
                StrideOutlinedButton(
                    text = stringResource(R.string.settings_sync_now),
                    onClick = { onEvent(SettingsEvent.SyncNow) },
                    enabled = state.canSync && !state.syncing && !state.demoMode,
                    leadingIcon = Icons.Outlined.Sync
                )
            }
            MorningReportCard(state, onEvent)

            SectionHeader(stringResource(R.string.settings_demo_mode))
            StrideCard(
                subtitle = stringResource(if (state.demoMode) R.string.settings_demo_on else R.string.settings_demo_off)
            ) {
                if (state.demoMode) {
                    StrideOutlinedButton(
                        text = stringResource(R.string.settings_exit_demo),
                        onClick = { onEvent(SettingsEvent.ExitDemo) },
                        enabled = !state.busy
                    )
                } else {
                    StrideOutlinedButton(
                        text = stringResource(R.string.settings_try_demo),
                        onClick = { onEvent(SettingsEvent.EnterDemo) },
                        enabled = !state.busy
                    )
                }
            }

            SectionHeader(stringResource(R.string.settings_ai_coach))
            StrideCard(
                subtitle = stringResource(if (state.coachEnabled) R.string.settings_coach_on else R.string.settings_coach_off)
            ) {
                StrideButton(text = stringResource(R.string.settings_ask_coach), onClick = { onNavigate(CoachRoute()) })
                if (state.coachEnabled) {
                    StrideOutlinedButton(text = stringResource(R.string.settings_turn_off_coach), onClick = {
                        onEvent(SettingsEvent.TurnOffCoach)
                    })
                }
            }

            SectionHeader(stringResource(R.string.settings_your_data))
            StrideCard {
                ActionRow(
                    Icons.Outlined.FileDownload,
                    stringResource(R.string.settings_export),
                    stringResource(R.string.settings_export_subtitle),
                    onClick = onExport
                )
                ActionRow(
                    Icons.Outlined.DeleteForever,
                    stringResource(R.string.settings_delete),
                    stringResource(R.string.settings_delete_subtitle),
                    modifier = Modifier.testTag(TestTags.YOU_DELETE)
                ) {
                    onEvent(SettingsEvent.DeleteClicked)
                }
            }

            SectionHeader(stringResource(R.string.settings_about))
            StrideCard {
                Text(stringResource(R.string.settings_version, state.version), style = MaterialTheme.typography.titleSmall)
                Text(stringResource(CoreUiR.string.privacy_note), style = MaterialTheme.typography.bodyMedium)
                Text(DISCLAIMER, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(
                    stringResource(CoreUiR.string.garmin_attribution),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                // The methods page moved here from the old tabs too (NAV-021); Plan's "why" links still open it.
                ActionRow(null, stringResource(R.string.settings_methods), stringResource(R.string.settings_methods_subtitle)) {
                    onNavigate(MethodsRoute())
                }
                ActionRow(null, stringResource(R.string.settings_licences), null) { onNavigate(LicencesRoute) }
            }
        }
        if (state.confirmDelete) DeleteDialog(onEvent)
    }
}

/** Test tag of the morning report's switch row (MVP-028). */
const val MORNING_REPORT_TAG = "settings-morning-report"

/** Test tag of the morning report's time row. */
const val MORNING_REPORT_TIME_TAG = "settings-morning-report-time"

/** Morning report (MVP-028): the switch, and the time it syncs at. */
@Composable
private fun MorningReportCard(state: SettingsUiState, onEvent: (SettingsEvent) -> Unit) {
    var pickingTime by rememberSaveable { mutableStateOf(false) }
    val time = LocalTime.ofSecondOfDay(state.morningReportMinute * SECONDS_PER_MINUTE)
    val is24Hour = LocalIs24HourClock.current
    StrideCard {
        SwitchRow(
            title = stringResource(R.string.settings_morning_report),
            subtitle = stringResource(R.string.settings_morning_report_subtitle),
            checked = state.morningReportEnabled,
            onChange = { onEvent(SettingsEvent.MorningReportChanged(it)) },
            modifier = Modifier.testTag(MORNING_REPORT_TAG)
        )
        ListItem(
            headlineContent = { Text(stringResource(R.string.settings_morning_report_time)) },
            supportingContent = { Text(Format.time(time, is24Hour)) },
            leadingContent = { Icon(Icons.Outlined.Schedule, contentDescription = null) },
            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
            modifier = Modifier.fillMaxWidth().clickable { pickingTime = true }.testTag(MORNING_REPORT_TIME_TAG)
        )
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MorningReportTimeDialog(time: LocalTime, is24Hour: Boolean, onPick: (LocalTime) -> Unit, onDismiss: () -> Unit) {
    val picker = rememberTimePickerState(initialHour = time.hour, initialMinute = time.minute, is24Hour = is24Hour)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.settings_morning_report_time_title)) },
        text = { TimePicker(state = picker) },
        confirmButton = {
            TextButton(onClick = { onPick(LocalTime.of(picker.hour, picker.minute)) }) { Text(stringResource(CoreUiR.string.common_ok)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(CoreUiR.string.common_cancel)) } }
    )
}

private const val SECONDS_PER_MINUTE = 60L
private const val MINUTES_PER_HOUR = 60

/** Test tag of the privacy trim chip for [metres] (MAP-003). */
fun routeTrimTag(metres: Int) = "settings-route-trim-$metres"

private fun profileSummary(res: Resources, state: SettingsUiState): String {
    val p = state.profile
    val parts = buildList {
        p.birthYear?.let { add(res.getString(R.string.settings_born, it)) }
        add(res.getString(if (p.unitSystem == UnitSystem.IMPERIAL) CoreUiR.string.units_miles else CoreUiR.string.units_kilometres))
        p.maxHr?.let { add(res.getString(R.string.settings_max_hr, it)) }
        p.raceGoal?.let { add(res.getString(R.string.settings_race, Format.day(it.date))) }
    }
    return parts.joinToString(" · ")
}

/**
 * One focus target with the switch role (AUD-035): the whole row toggles and
 * TalkBack reads title, subtitle and state together; the Switch itself is
 * not separately focusable (onCheckedChange = null).
 */
@Composable
internal fun SwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true
) {
    ListItem(
        headlineContent = { Text(title) },
        supportingContent = { Text(subtitle) },
        trailingContent = { Switch(checked = checked, onCheckedChange = null, enabled = enabled) },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        modifier = modifier.fillMaxWidth().toggleable(value = checked, enabled = enabled, role = Role.Switch, onValueChange = onChange)
    )
}

@Composable
private fun ActionRow(icon: ImageVector?, title: String, subtitle: String?, modifier: Modifier = Modifier, onClick: () -> Unit) {
    ListItem(
        headlineContent = { Text(title) },
        supportingContent = subtitle?.let { { Text(it) } },
        leadingContent = icon?.let { { Icon(it, contentDescription = null) } },
        trailingContent = { Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, contentDescription = null) },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        modifier = modifier.fillMaxWidth().clickable(onClick = onClick)
    )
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

@ThemePreviews
@Composable
private fun SettingsPreview() {
    StrideTheme {
        SettingsScreen(state = SettingsUiState(loading = false, version = "0.1.0"), onEvent = {}, onNavigate = {}, onExport = {})
    }
}
