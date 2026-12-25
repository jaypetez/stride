package org.stride.feature.today

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.DirectionsRun
import androidx.compose.material.icons.outlined.EditCalendar
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.unit.dp
import org.stride.core.designsystem.icon.StrideIcon
import org.stride.core.designsystem.icon.vector

/** "Adjust": the three ways to change today, each on the page that does it. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AdjustSheet(onDismiss: () -> Unit, onOpenSession: () -> Unit, onCheckIn: () -> Unit, onEditPlan: () -> Unit) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        modifier = Modifier.testTag(ADJUST_SHEET_TAG).semantics { testTagsAsResourceId = true }
    ) {
        AdjustContent(
            onOpenSession = {
                onDismiss()
                onOpenSession()
            },
            onCheckIn = {
                onDismiss()
                onCheckIn()
            },
            onEditPlan = {
                onDismiss()
                onEditPlan()
            }
        )
    }
}

@Composable
internal fun AdjustContent(onOpenSession: () -> Unit, onCheckIn: () -> Unit, onEditPlan: () -> Unit, modifier: Modifier = Modifier) {
    Column(modifier = modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
        Text(
            text = stringResource(R.string.today_adjust_title),
            style = MaterialTheme.typography.titleLarge,
            modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp).semantics { heading() }
        )
        Choice(
            title = stringResource(R.string.today_adjust_session),
            hint = stringResource(R.string.today_adjust_session_hint),
            icon = Icons.Outlined.DirectionsRun,
            tag = "$ADJUST_TAG.session",
            onClick = onOpenSession
        )
        Choice(
            title = stringResource(R.string.today_adjust_check_in),
            hint = stringResource(R.string.today_adjust_check_in_hint),
            icon = StrideIcon.Thermometer.vector,
            tag = "$ADJUST_TAG.checkin",
            onClick = onCheckIn
        )
        Choice(
            title = stringResource(R.string.today_adjust_plan),
            hint = stringResource(R.string.today_adjust_plan_hint),
            icon = Icons.Outlined.EditCalendar,
            tag = "$ADJUST_TAG.plan",
            onClick = onEditPlan
        )
    }
}

@Composable
private fun Choice(title: String, hint: String, icon: ImageVector, tag: String, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 64.dp)
            .clickable(role = Role.Button, onClick = onClick)
            .testTag(tag)
            .padding(horizontal = 24.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(24.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(text = title, style = MaterialTheme.typography.titleMedium)
            Text(text = hint, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

internal const val ADJUST_SHEET_TAG = "today.adjust.sheet"
