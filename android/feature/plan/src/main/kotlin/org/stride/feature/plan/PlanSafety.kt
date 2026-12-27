package org.stride.feature.plan

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import org.stride.core.designsystem.component.StrideSheet
import org.stride.core.designsystem.component.isolated
import org.stride.core.shared.plan.SafetyLine
import org.stride.core.shared.plan.SafetyReason
import org.stride.core.ui.Format

/* What was changed to keep a new plan safe (#1088): which runs and weeks, and why. The list comes from core:shared. */

/** Opens the list. */
@Composable
internal fun PlanSafetyRow(count: Int, onOpen: () -> Unit, modifier: Modifier = Modifier) = OpenRow(
    title = stringResource(R.string.plan_safety_title),
    supporting = pluralStringResource(R.plurals.plan_safety_count, count, count),
    icon = Icons.Outlined.Shield,
    onClick = onOpen,
    modifier = modifier.testTag("plan.safety.open")
)

@Composable
internal fun PlanSafetySheet(lines: List<SafetyLine>, onDismiss: () -> Unit) {
    StrideSheet(onDismiss = onDismiss, containerColor = MaterialTheme.colorScheme.surfaceContainerLow) { PlanSafetyContent(lines) }
}

/** Each changed run or week: what it was, what it is now and why. */
@Composable
internal fun PlanSafetyContent(lines: List<SafetyLine>, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .testTag("plan.safety")
            .verticalScroll(rememberScrollState())
            .navigationBarsPadding()
            .padding(start = 24.dp, end = 24.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Text(
            text = isolated(stringResource(R.string.plan_safety_title)),
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.semantics { heading() }
        )
        Text(text = isolated(stringResource(R.string.plan_safety_text)), style = MaterialTheme.typography.bodyLarge)
        val rest = stringResource(R.string.plan_rest_day)
        lines.forEach { line ->
            ChangedDay(
                day = line.date?.let { stringResource(R.string.plan_safety_day, Format.day(it), line.weekNumber) }
                    ?: stringResource(R.string.plan_safety_week, line.weekNumber),
                before = line.before ?: rest,
                after = line.after ?: rest,
                reason = line.why(),
                modifier = Modifier.testTag("plan.safety.${line.date ?: "week${line.weekNumber}"}")
            )
        }
    }
}

@Composable
private fun SafetyLine.why(): String {
    val reasons = reasons.map { stringResource(it.textRes(wholeWeek = date == null)) }
    return (if (moved) reasons + stringResource(R.string.plan_safety_moved) else reasons).joinToString(" ")
}

@StringRes
private fun SafetyReason.textRes(wholeWeek: Boolean): Int = when (this) {
    SafetyReason.BUILD_UP -> if (wholeWeek) R.string.plan_safety_build_up else R.string.plan_safety_build_up_run
    SafetyReason.LONG_JUMP -> R.string.plan_safety_long_jump
    SafetyReason.WEEK_SHARE -> R.string.plan_safety_week_share
    SafetyReason.TIME_ON_FEET -> R.string.plan_safety_time_on_feet
    SafetyReason.SPACING -> R.string.plan_safety_spacing
    SafetyReason.HARD_RUNS -> R.string.plan_safety_hard_runs
    SafetyReason.HARD_PART -> R.string.plan_safety_hard_part
    SafetyReason.REST_DAY -> R.string.plan_safety_rest_day
    SafetyReason.LIMIT -> R.string.plan_safety_limit
}
