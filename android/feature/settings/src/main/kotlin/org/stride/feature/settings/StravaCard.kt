package org.stride.feature.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.stride.core.designsystem.component.StrideButton
import org.stride.core.designsystem.component.StrideCard
import org.stride.core.designsystem.component.StrideOutlinedButton
import org.stride.core.shared.strava.StravaApi
import org.stride.core.ui.Format
import org.stride.core.ui.LocalIs24HourClock
import org.stride.core.ui.R as CoreUiR
import org.stride.core.ui.StravaAttribution

/** Test tags of the Strava card (INTEG-016). */
const val STRAVA_CARD_TAG = "settings-strava"
const val STRAVA_CONNECT_TAG = "settings-strava-connect"
const val STRAVA_DISCONNECT_TAG = "settings-strava-disconnect"

/** The Strava card with its ViewModel; the consent page opens in the browser. */
@Composable
fun StravaSection(viewModel: StravaViewModel = hiltViewModel()) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val uri = LocalUriHandler.current
    LaunchedEffect(viewModel) { viewModel.openUrl.collect { uri.openUri(it) } }
    StravaCard(state, viewModel::onEvent)
}

@Composable
fun StravaCard(state: StravaUiState, onEvent: (StravaEvent) -> Unit) {
    val connection = state.connection
    StrideCard(
        title = stringResource(R.string.strava_title),
        subtitle = stringResource(
            when {
                connection.connected -> R.string.strava_subtitle_connected
                else -> R.string.strava_subtitle
            }
        ),
        modifier = Modifier.testTag(STRAVA_CARD_TAG)
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            when {
                // Demo mode never reads real data.
                state.demoMode -> Note(stringResource(R.string.strava_demo))

                !state.loaded -> Unit

                connection.connected -> Connected(state, onEvent)

                connection.hasApp -> AppSaved(state, onEvent)

                else -> AppForm(state, onEvent)
            }
            state.noticeRes?.let { Note(stringResource(it)) }
            // The rules Strava's terms set, said up front.
            Note(stringResource(R.string.strava_rules))
            StravaAttribution(viewUrl = null)
        }
    }
    if (state.confirmDisconnect) DisconnectDialog(onEvent)
}

@Composable
private fun AppForm(state: StravaUiState, onEvent: (StravaEvent) -> Unit) {
    Note(stringResource(R.string.strava_app_steps, StravaApi.API_SETTINGS_URL, StravaApi.CALLBACK_DOMAIN))
    OutlinedTextField(
        value = state.clientIdInput,
        onValueChange = { onEvent(StravaEvent.ClientIdChanged(it)) },
        label = { Text(stringResource(R.string.strava_client_id)) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, autoCorrectEnabled = false),
        isError = state.appInvalid,
        modifier = Modifier.fillMaxWidth()
    )
    OutlinedTextField(
        value = state.secretInput,
        onValueChange = { onEvent(StravaEvent.SecretChanged(it)) },
        label = { Text(stringResource(R.string.strava_client_secret)) },
        singleLine = true,
        visualTransformation = if (state.secretVisible) VisualTransformation.None else PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
        trailingIcon = {
            IconButton(onClick = { onEvent(StravaEvent.ToggleSecretVisible) }) {
                Icon(
                    if (state.secretVisible) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                    contentDescription = stringResource(
                        if (state.secretVisible) CoreUiR.string.common_hide_key else CoreUiR.string.common_show_key
                    )
                )
            }
        },
        isError = state.appInvalid,
        supportingText = if (state.appInvalid) {
            { Text(stringResource(R.string.strava_app_invalid)) }
        } else {
            null
        },
        modifier = Modifier.fillMaxWidth()
    )
    StrideButton(
        text = stringResource(R.string.strava_save_app),
        onClick = { onEvent(StravaEvent.SaveApp) },
        enabled = !state.busy && state.clientIdInput.isNotBlank() && state.secretInput.isNotBlank(),
        modifier = Modifier.fillMaxWidth()
    )
}

@Composable
private fun AppSaved(state: StravaUiState, onEvent: (StravaEvent) -> Unit) {
    Note(stringResource(R.string.strava_app_saved, state.connection.clientId.orEmpty()))
    StrideButton(
        text = stringResource(R.string.strava_connect),
        onClick = { onEvent(StravaEvent.Connect) },
        enabled = !state.busy,
        modifier = Modifier.fillMaxWidth().testTag(STRAVA_CONNECT_TAG)
    )
    StrideOutlinedButton(text = stringResource(R.string.strava_forget_app), onClick = {
        onEvent(StravaEvent.ForgetApp)
    }, enabled = !state.busy)
}

@Composable
private fun Connected(state: StravaUiState, onEvent: (StravaEvent) -> Unit) {
    state.athleteName?.let { Note(stringResource(R.string.strava_connected_as, it)) }
    val lastSync = state.lastSync?.let { Format.dateTime(it, state.zone, LocalIs24HourClock.current) }
    Note(stringResource(R.string.strava_last_sync, lastSync ?: stringResource(R.string.settings_never)))
    state.failure?.let { Note(stringResource(it.messageRes), MaterialTheme.colorScheme.error) }
    StrideOutlinedButton(text = stringResource(R.string.settings_sync_now), onClick = {
        onEvent(StravaEvent.SyncNow)
    }, enabled = !state.busy)
    StrideOutlinedButton(
        text = stringResource(R.string.strava_disconnect),
        onClick = { onEvent(StravaEvent.DisconnectClicked) },
        enabled = !state.busy,
        modifier = Modifier.testTag(STRAVA_DISCONNECT_TAG)
    )
}

@Composable
private fun DisconnectDialog(onEvent: (StravaEvent) -> Unit) {
    AlertDialog(
        onDismissRequest = { onEvent(StravaEvent.DisconnectDismissed) },
        title = { Text(stringResource(R.string.strava_disconnect_title)) },
        text = { Text(stringResource(R.string.strava_disconnect_text)) },
        confirmButton = {
            TextButton(onClick = { onEvent(StravaEvent.DisconnectConfirmed) }) {
                Text(stringResource(R.string.strava_disconnect), color = MaterialTheme.colorScheme.error)
            }
        },
        dismissButton = {
            TextButton(onClick = { onEvent(StravaEvent.DisconnectDismissed) }) { Text(stringResource(CoreUiR.string.common_cancel)) }
        }
    )
}

@Composable
private fun Note(text: String, color: Color = MaterialTheme.colorScheme.onSurfaceVariant) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = color)
}
