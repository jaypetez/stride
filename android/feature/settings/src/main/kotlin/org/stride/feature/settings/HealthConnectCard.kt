package org.stride.feature.settings

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.PermissionController
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.stride.core.data.healthconnect.HealthConnectAvailability
import org.stride.core.data.healthconnect.HealthConnectPermission
import org.stride.core.designsystem.component.StrideCard
import org.stride.core.designsystem.component.StrideOutlinedButton
import org.stride.core.ui.Format
import org.stride.core.ui.LocalIs24HourClock

/** Test tag of the Health Connect switch row (INTEG-015). */
const val HEALTH_CONNECT_TAG = "settings-health-connect"

/** The Health Connect card with its ViewModel, the permission sheet and the ways into Health Connect. */
@Composable
fun HealthConnectSection(viewModel: HealthConnectViewModel = hiltViewModel()) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val permissions = rememberLauncherForActivityResult(PermissionController.createRequestPermissionResultContract()) {
        viewModel.permissionsAnswered()
    }
    LifecycleResumeEffect(viewModel) {
        viewModel.refresh()
        onPauseOrDispose { }
    }
    HealthConnectCard(
        state = state,
        onToggle = { on ->
            if (on) permissions.launch(state.access.requested.map { it.id }.toSet()) else viewModel.turnOff()
        },
        onOpen = { context.open(Intent(HealthConnectClient.ACTION_HEALTH_CONNECT_SETTINGS)) },
        onGet = { context.openStore() }
    )
}

@Composable
fun HealthConnectCard(state: HealthConnectUiState, onToggle: (Boolean) -> Unit, onOpen: () -> Unit, onGet: () -> Unit) {
    StrideCard {
        SwitchRow(
            title = stringResource(R.string.health_connect_title),
            subtitle = stringResource(R.string.health_connect_subtitle),
            checked = state.enabled,
            onChange = onToggle,
            modifier = Modifier.testTag(HEALTH_CONNECT_TAG),
            enabled = state.canToggle
        )
        // Demo mode never reads real health data, so nothing else applies there.
        if (state.demoMode) {
            Note(stringResource(R.string.health_connect_demo))
        } else if (state.loaded) {
            Details(state, onOpen, onGet)
        }
    }
}

@Composable
private fun Details(state: HealthConnectUiState, onOpen: () -> Unit, onGet: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        when (state.access.availability) {
            HealthConnectAvailability.UNAVAILABLE -> Note(stringResource(R.string.health_connect_unavailable))

            HealthConnectAvailability.UPDATE_REQUIRED -> {
                Note(stringResource(R.string.health_connect_update_needed))
                StrideOutlinedButton(text = stringResource(R.string.health_connect_update), onClick = onGet)
            }

            HealthConnectAvailability.AVAILABLE -> {
                state.noticeRes?.let { Note(stringResource(it)) }
                if (state.enabled) Reading(state)
                if (state.enabled || state.noticeRes == R.string.health_connect_nothing_allowed) {
                    StrideOutlinedButton(text = stringResource(R.string.health_connect_open), onClick = onOpen)
                }
            }
        }
    }
}

/** What is read, what is left out and why, and how the last read went. */
@Composable
private fun Reading(state: HealthConnectUiState) {
    val granted = state.access.granted
    if (state.access.canRead) {
        if (state.notAllowed.isNotEmpty()) {
            val parts = state.notAllowed.mapNotNull { it.labelRes() }.map { stringResource(it) }
            Note(stringResource(R.string.health_connect_not_allowed, parts.joinToString(", ")))
        }
        // An older Health Connect has the limits but not the permissions that lift them.
        val missing = state.access.missing
        if (HealthConnectPermission.HISTORY !in granted) {
            Note(stringResource(R.string.health_connect_last_30_days))
            if (HealthConnectPermission.HISTORY in missing) Note(stringResource(R.string.health_connect_allow_past_data))
        }
        if (HealthConnectPermission.BACKGROUND !in granted) {
            Note(stringResource(R.string.health_connect_only_open))
            if (HealthConnectPermission.BACKGROUND in missing) Note(stringResource(R.string.health_connect_allow_background))
        }
    }
    val lastRead = state.lastRead?.let { Format.dateTime(it, state.zone, LocalIs24HourClock.current) }
    Note(stringResource(R.string.health_connect_last_read, lastRead ?: stringResource(R.string.settings_never)))
    state.failure?.let { Note(stringResource(it.messageRes), MaterialTheme.colorScheme.error) }
}

@Composable
private fun Note(text: String, color: Color = MaterialTheme.colorScheme.onSurfaceVariant) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = color)
}

@StringRes
private fun HealthConnectPermission.labelRes(): Int? = when (this) {
    HealthConnectPermission.RUNS -> R.string.health_connect_part_runs
    HealthConnectPermission.DISTANCE -> R.string.health_connect_part_distance
    HealthConnectPermission.HEART_RATE -> R.string.health_connect_part_heart_rate
    HealthConnectPermission.SPEED -> R.string.health_connect_part_speed
    HealthConnectPermission.RESTING_HR -> R.string.health_connect_part_resting_hr
    HealthConnectPermission.HRV -> R.string.health_connect_part_hrv
    HealthConnectPermission.SLEEP -> R.string.health_connect_part_sleep
    HealthConnectPermission.HISTORY, HealthConnectPermission.BACKGROUND -> null
}

private const val PROVIDER = "com.google.android.apps.healthdata"

/** Health Connect in the Play Store (Android 13 and lower), or its web page on a phone without the store. */
private fun Context.openStore() {
    // The onboarding link brings the user back here once it is installed.
    val store = Intent(Intent.ACTION_VIEW, "market://details?id=$PROVIDER&url=healthconnect%3A%2F%2Fonboarding".toUri())
        .setPackage("com.android.vending")
        .putExtra("overlay", true)
        .putExtra("callerId", packageName)
    if (!open(store)) open(Intent(Intent.ACTION_VIEW, "https://play.google.com/store/apps/details?id=$PROVIDER".toUri()))
}

private fun Context.open(intent: Intent): Boolean = try {
    startActivity(intent)
    true
} catch (_: ActivityNotFoundException) {
    false
}
