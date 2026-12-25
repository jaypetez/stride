package org.stride.feature.connect

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.RemoveCircleOutline
import androidx.compose.material.icons.outlined.Warning
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.PermissionController
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.stride.core.data.healthconnect.HealthConnectAvailability
import org.stride.core.data.healthconnect.HealthConnectPermission
import org.stride.core.designsystem.component.GroupItem
import org.stride.core.designsystem.component.HeroButton
import org.stride.core.designsystem.component.LinkRow
import org.stride.core.designsystem.component.NoticeCard
import org.stride.core.designsystem.component.RowGroup
import org.stride.core.designsystem.component.SectionHeader
import org.stride.core.designsystem.component.StrideButton
import org.stride.core.designsystem.component.StrideHero
import org.stride.core.designsystem.component.StrideOutlinedButton
import org.stride.core.designsystem.component.StrideTextButton
import org.stride.core.designsystem.component.StrideTopAppBar
import org.stride.core.designsystem.icon.StrideIcon
import org.stride.core.designsystem.icon.vector
import org.stride.core.designsystem.theme.HeroTone
import org.stride.core.designsystem.theme.StrideTone
import org.stride.core.designsystem.theme.textColor
import org.stride.core.navigation.LocalNavigator
import org.stride.core.ui.Format
import org.stride.core.ui.LocalIs24HourClock

/** Test tag of the button that turns Health Connect on, or off again (INTEG-015). */
const val HEALTH_CONNECT_TAG = "settings-health-connect"

/** What the Health Connect page can ask for. */
class HealthConnectActions(
    /** Asks for the permissions, then turns reading on. */
    val onTurnOn: () -> Unit = {},
    val onTurnOff: () -> Unit = {},
    /** Opens Health Connect's own settings. */
    val onOpen: () -> Unit = {},
    /** Gets or updates Health Connect in the Play Store. */
    val onGet: () -> Unit = {},
    val onBack: () -> Unit = {}
)

/** Stateful entry for [org.stride.core.navigation.ConnectHealthRoute]: the permission sheet and the ways into Health Connect. */
@Composable
fun ConnectHealthFlow(modifier: Modifier = Modifier, viewModel: HealthConnectViewModel = hiltViewModel()) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val navigator = LocalNavigator.current
    val permissions = rememberLauncherForActivityResult(PermissionController.createRequestPermissionResultContract()) {
        viewModel.permissionsAnswered()
    }
    LifecycleResumeEffect(viewModel) {
        viewModel.refresh()
        onPauseOrDispose { }
    }
    HealthConnectScreen(
        state = state,
        actions = HealthConnectActions(
            onTurnOn = { permissions.launch(state.access.requested.map { it.id }.toSet()) },
            onTurnOff = viewModel::turnOff,
            onOpen = { context.open(Intent(HealthConnectClient.ACTION_HEALTH_CONNECT_SETTINGS)) },
            onGet = { context.openStore() },
            onBack = { navigator.goBack() }
        ),
        modifier = modifier
    )
}

@Composable
fun HealthConnectScreen(state: HealthConnectUiState, actions: HealthConnectActions, modifier: Modifier = Modifier) {
    Scaffold(
        modifier = modifier,
        topBar = { StrideTopAppBar(title = stringResource(R.string.health_connect_title), onBack = actions.onBack) }
    ) { padding ->
        Column(
            modifier = Modifier
                .padding(padding)
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            if (state.enabled) On(state, actions) else Off(state, actions)
        }
    }
}

@Composable
private fun On(state: HealthConnectUiState, actions: HealthConnectActions) {
    val lastRead = state.lastRead?.let { Format.dateTime(it, state.zone, LocalIs24HourClock.current) }
    val failure = state.failure
    StrideHero(
        tone = if (failure == null) HeroTone.Go else HeroTone.Caution,
        tag = stringResource(if (failure == null) R.string.health_connect_on else R.string.health_connect_attention),
        title = stringResource(if (failure == null) R.string.health_connect_reading else R.string.health_connect_read_failed),
        supporting = failure?.let { stringResource(it.messageRes) }
            ?: lastRead?.let { stringResource(R.string.health_connect_last_read, it) }
            ?: stringResource(R.string.health_connect_first_read),
        actions = {
            HeroButton(stringResource(R.string.connect_done), onClick = actions.onBack, modifier = Modifier.testTag(CONNECT_DONE_TAG))
        }
    )
    if (failure != null && lastRead != null) Quiet(stringResource(R.string.health_connect_last_read, lastRead))
    if (state.demoMode) {
        NoticeCard(
            title = stringResource(R.string.health_connect_demo_title),
            text = stringResource(R.string.health_connect_demo),
            icon = Icons.Outlined.Info,
            tone = StrideTone.Neutral
        )
    } else if (state.loaded) {
        if (state.available) Permissions(state, actions) else Missing(state, actions)
    }
    StrideTextButton(
        text = stringResource(R.string.health_connect_turn_off),
        onClick = actions.onTurnOff,
        enabled = state.canToggle,
        modifier = Modifier.fillMaxWidth().testTag(HEALTH_CONNECT_TAG)
    )
    Quiet(stringResource(R.string.health_connect_turn_off_note))
}

/** What may be read, in words, and the two limits Health Connect sets by default. */
@Composable
private fun Permissions(state: HealthConnectUiState, actions: HealthConnectActions) {
    SectionHeader(stringResource(R.string.health_connect_may_read))
    RowGroup {
        GroupItem {
            HealthConnectPermission.entries.forEach { permission ->
                permission.labelRes()?.let { Allowed(stringResource(it), permission in state.access.granted) }
            }
        }
        LinkRow(
            title = stringResource(R.string.health_connect_open),
            subtitle = stringResource(R.string.health_connect_open_hint),
            onClick = actions.onOpen,
            modifier = Modifier.testTag("connect.health.open")
        )
    }
    if (!state.access.canRead) return
    val granted = state.access.granted
    // An older Health Connect has the limits but not the permissions that lift them.
    val missing = state.access.missing
    if (HealthConnectPermission.HISTORY !in granted) {
        Limit(
            R.string.health_connect_last_30_days,
            R.string.health_connect_allow_past_data.takeIf {
                HealthConnectPermission.HISTORY in
                    missing
            }
        )
    }
    if (HealthConnectPermission.BACKGROUND !in granted) {
        Limit(
            R.string.health_connect_only_open,
            R.string.health_connect_allow_background.takeIf {
                HealthConnectPermission.BACKGROUND in
                    missing
            }
        )
    }
}

@Composable
private fun Allowed(name: String, allowed: Boolean) {
    Row(
        modifier = Modifier.fillMaxWidth().heightIn(min = 28.dp).semantics(mergeDescendants = true) {},
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        val muted = MaterialTheme.colorScheme.onSurfaceVariant
        Icon(
            if (allowed) Icons.Outlined.CheckCircle else Icons.Outlined.RemoveCircleOutline,
            contentDescription = null,
            tint = if (allowed) StrideTone.Positive.textColor() else muted,
            modifier = Modifier.size(20.dp)
        )
        Text(name, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        Text(
            stringResource(if (allowed) R.string.health_connect_allowed else R.string.health_connect_not_allowed),
            style = MaterialTheme.typography.labelMedium,
            color = muted
        )
    }
}

@Composable
private fun Limit(@StringRes text: Int, @StringRes fix: Int?) {
    val line = stringResource(text)
    Quiet(if (fix == null) line else line + " " + stringResource(fix))
}

@Composable
private fun Off(state: HealthConnectUiState, actions: HealthConnectActions) {
    Text(stringResource(R.string.health_connect_subtitle), style = MaterialTheme.typography.bodyLarge)
    when {
        // Demo mode never reads real health data, so nothing else applies there.
        state.demoMode -> NoticeCard(
            title = stringResource(R.string.health_connect_demo_title),
            text = stringResource(R.string.health_connect_demo),
            icon = Icons.Outlined.Info,
            tone = StrideTone.Neutral
        )

        !state.loaded -> Unit

        !state.available -> Missing(state, actions)

        // Allowed in Health Connect meanwhile: the button below is all that is left.
        state.noticeRes == R.string.health_connect_nothing_allowed && !state.access.canRead -> Refused(actions)

        state.noticeRes == R.string.health_connect_turned_off -> NoticeCard(
            title = stringResource(R.string.health_connect_off_title),
            text = stringResource(R.string.health_connect_turned_off),
            icon = Icons.Outlined.Info,
            tone = StrideTone.Neutral
        )
    }
    if (!state.demoMode && (!state.loaded || state.available)) {
        StrideButton(
            text = stringResource(R.string.health_connect_turn_on),
            onClick = actions.onTurnOn,
            enabled = state.canToggle,
            modifier = Modifier.fillMaxWidth().testTag(HEALTH_CONNECT_TAG)
        )
    }
    Facts()
}

/** Every permission was refused: why it stays off, and the way to change it. */
@Composable
private fun Refused(actions: HealthConnectActions) {
    NoticeCard(
        title = stringResource(R.string.health_connect_refused_title),
        text = stringResource(R.string.health_connect_nothing_allowed),
        icon = Icons.Outlined.Warning,
        actions = {
            StrideOutlinedButton(
                text = stringResource(R.string.health_connect_open),
                onClick = actions.onOpen,
                modifier = Modifier.testTag("connect.health.open")
            )
        }
    )
}

/** Health Connect is not there, or too old to read from. */
@Composable
private fun Missing(state: HealthConnectUiState, actions: HealthConnectActions) {
    if (state.access.availability == HealthConnectAvailability.UNAVAILABLE) {
        NoticeCard(
            title = stringResource(R.string.health_connect_unavailable),
            text = stringResource(R.string.health_connect_unavailable_next),
            icon = Icons.Outlined.Info,
            tone = StrideTone.Neutral
        )
    } else {
        NoticeCard(
            title = stringResource(R.string.health_connect_update_needed),
            text = stringResource(R.string.health_connect_update_next),
            icon = Icons.Outlined.Warning,
            actions = {
                StrideButton(
                    text = stringResource(R.string.health_connect_update),
                    onClick = actions.onGet,
                    modifier = Modifier.testTag("connect.health.get")
                )
            }
        )
    }
}

/** What comes from Health Connect and what can't. */
@Composable
private fun Facts() {
    RowGroup {
        GroupItem { Fact(StrideIcon.Run, R.string.health_connect_gives_title, R.string.health_connect_gives) }
        GroupItem { Fact(StrideIcon.Path, R.string.health_connect_lacks_title, R.string.health_connect_lacks) }
        GroupItem { Fact(StrideIcon.Watch, R.string.health_connect_both_title, R.string.health_connect_both) }
    }
}

@Composable
internal fun Fact(icon: StrideIcon, @StringRes title: Int, @StringRes text: Int) {
    Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        Icon(icon.vector, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(24.dp))
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(stringResource(title), style = MaterialTheme.typography.titleSmall)
            Text(stringResource(text), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
internal fun Quiet(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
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
