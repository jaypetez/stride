package org.stride.feature.race

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import org.stride.core.designsystem.component.HeroButton
import org.stride.core.designsystem.component.LeanTag
import org.stride.core.designsystem.component.StrideOutlinedButton
import org.stride.core.designsystem.component.StrideTextButton
import org.stride.core.designsystem.component.TabularNumber
import org.stride.core.designsystem.theme.StrideTheme
import org.stride.core.designsystem.theme.rememberStrideHaptics
import org.stride.core.science.fuel.FuelIntake
import org.stride.core.shared.race.RaceClock
import org.stride.core.shared.race.RaceClockPhase
import org.stride.core.shared.race.RaceClocks
import org.stride.core.shared.race.RaceHub
import org.stride.core.shared.race.RaceSplits
import org.stride.core.shared.race.RaceStopSigns
import org.stride.core.ui.R as CoreUiR

/**
 * Race day: black in both themes, a few very large numbers, read at arm's length. It counts from the phone's clock and
 * the plan alone: no location, no coaching, and the words say so.
 */
@Composable
internal fun LiveRaceDay(
    hub: RaceHub.Ahead,
    clock: RaceClock,
    actions: RaceDayActions,
    onPickTime: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    var screenOn by rememberSaveable { mutableStateOf(true) }
    var signsOpen by rememberSaveable { mutableStateOf(false) }
    // Nothing of the race stays open over a stop.
    val stopped = hub.halted || hub.hold?.coversRace == true
    LaunchedEffect(stopped) { if (stopped) signsOpen = false }
    KeepScreenOn(screenOn)
    StrideTheme(darkTheme = true) {
        Surface(modifier = modifier.fillMaxSize().testTag(RaceTags.DAY_LIVE), color = Color.Black, contentColor = Color.White) {
            Column(modifier = Modifier.safeDrawingPadding()) {
                // Above what scrolls, so the signs are one tap away wherever the page is.
                TopRow(onBack, onSigns = { signsOpen = true }.takeUnless { stopped })
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = StrideTheme.spacing.screen)
                        .padding(top = StrideTheme.spacing.xl, bottom = StrideTheme.spacing.section),
                    verticalArrangement = Arrangement.spacedBy(StrideTheme.spacing.xl)
                ) {
                    LivePage(hub, clock, actions, onPickTime, screenOn, onScreenOn = { screenOn = it })
                }
            }
        }
        if (signsOpen && !stopped) RaceSignsSheet(RaceStopSigns.list, onDismiss = { signsOpen = false })
    }
}

/** Back, the day, and the signs to stop for ([onSigns]; null while only a stop is shown). They wrap when the text is large. */
@Composable
private fun TopRow(onBack: () -> Unit, onSigns: (() -> Unit)?) {
    FlowRow(
        modifier = Modifier.fillMaxWidth().padding(horizontal = StrideTheme.spacing.screen),
        horizontalArrangement = Arrangement.SpaceBetween,
        itemVerticalAlignment = Alignment.CenterVertically
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = stringResource(R.string.race_back))
            }
            LeanTag(text = stringResource(R.string.race_today))
        }
        if (onSigns != null) {
            StrideOutlinedButton(
                text = stringResource(R.string.raceday_signs),
                onClick = onSigns,
                modifier = Modifier.testTag(RaceTags.DAY_SIGNS)
            )
        }
    }
}

/** What race day says now: only the stop while there is one, else the clock. */
@Composable
private fun ColumnScope.LivePage(
    hub: RaceHub.Ahead,
    clock: RaceClock,
    actions: RaceDayActions,
    onPickTime: () -> Unit,
    screenOn: Boolean,
    onScreenOn: (Boolean) -> Unit
) {
    if (hub.halted) {
        LiveHealthStop()
        return
    }
    hub.hold?.takeIf { it.coversRace }?.let {
        LiveHoldStop(it)
        return
    }
    when (clock.phase) {
        RaceClockPhase.RUNNING -> Running(hub, clock, actions, onPickTime)
        RaceClockPhase.OVER -> Over(hub, clock, actions, onPickTime)
        RaceClockPhase.UNSET, RaceClockPhase.BEFORE -> BeforeStart(hub, clock, actions, onPickTime)
    }
    ScreenOnRow(screenOn, onScreenOn)
    Text(
        text = stringResource(R.string.raceday_not_live),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
    if (clock.phase != RaceClockPhase.RUNNING) {
        val day = hub.week.week.days.last()
        DayCard(day, hub.sessions[day.date].orEmpty(), actions.onTick)
    }
}

@Composable
private fun ColumnScope.BeforeStart(hub: RaceHub.Ahead, clock: RaceClock, actions: RaceDayActions, onPickTime: () -> Unit) {
    val start = startTimeText(hub.inputs.startTime)
    if (start == null) {
        Big(label = stringResource(R.string.raceday_start_time), value = stringResource(R.string.raceday_not_set))
        HeroButton(
            text = stringResource(R.string.raceday_set_time),
            onClick = onPickTime,
            quiet = false,
            modifier = Modifier.testTag(RaceTags.DAY_START_TIME)
        )
    } else {
        Big(
            label = clock.toStartText?.let {
                stringResource(R.string.raceday_starts_in, it)
            } ?: stringResource(R.string.raceday_start_time),
            value = start
        )
    }
    val pacing = hub.pacing
    when {
        pacing == null -> Unit

        pacing.byEffort -> Medium(
            stringResource(R.string.raceday_target),
            stringResource(R.string.raceday_by_feel),
            stringResource(R.string.pacing_too_hot)
        )

        else -> {
            Medium(
                stringResource(R.string.raceday_target),
                pacing.targetText,
                "${targetSource(hub.target, pacing)} · ${pacing.averagePaceText}"
            )
            RaceSplits.firstMark(pacing.splits)?.let { first ->
                Medium(
                    stringResource(R.string.raceday_split_by, first.label, paceUnit(pacing.averagePaceText)),
                    first.cumulativeText,
                    stringResource(R.string.raceday_start_calm)
                )
            }
        }
    }
    hub.week.fuel?.intakes?.firstOrNull()?.let { intake ->
        Medium(stringResource(R.string.raceday_first_fuel), RaceClocks.atText(intake.atMin), servings(intake))
    }
    val haptics = rememberStrideHaptics()
    HeroButton(
        text = stringResource(R.string.raceday_start),
        onClick = {
            haptics.confirm()
            actions.onStart()
        },
        modifier = Modifier.fillMaxWidth().heightIn(min = 64.dp).testTag(RaceTags.DAY_START)
    )
    if (start != null) LinkButton(text = stringResource(R.string.raceday_change_time), onClick = onPickTime)
}

/** "km" or "mi" from the engine's "4:59 /km", so the split label follows the splits' own unit. */
private fun paceUnit(pace: String): String = pace.substringAfterLast('/')

@Composable
private fun ColumnScope.Running(hub: RaceHub.Ahead, clock: RaceClock, actions: RaceDayActions, onPickTime: () -> Unit) {
    Column {
        Big(label = stringResource(R.string.raceday_elapsed), value = clock.elapsedText.orEmpty())
        hub.pacing?.takeUnless { it.byEffort }?.let { pacing ->
            Text(
                text = stringResource(R.string.raceday_pacing_for, pacing.targetText, targetSource(hub.target, pacing)),
                style = MaterialTheme.typography.titleMedium
            )
        }
    }
    val fuel = clock.nextFuel
    if (fuel != null) {
        val at = clock.nextFuelAtText.orEmpty()
        val due = clock.nextFuelInText.orEmpty()
        Medium(stringResource(R.string.raceday_next_fuel), due, stringResource(R.string.raceday_fuel_at, servings(fuel), at), lime = true)
    }
    clock.nextSplit?.let { split ->
        Medium(stringResource(R.string.raceday_next_split, split.label, paceUnit(split.paceText)), split.cumulativeText, split.paceText)
    }
    // Quiet, so nothing competes with the numbers; a wrong tap can be put right on the race page.
    StrideOutlinedButton(
        text = stringResource(R.string.raceday_finish),
        onClick = actions.onFinish,
        modifier = Modifier.fillMaxWidth().heightIn(min = 64.dp).testTag(RaceTags.DAY_FINISH)
    )
    CorrectStart(hub, clock, actions, onPickTime)
}

/** Long past the target: the clock has stopped, and what is left is to say how it went. Never a new start as the way on. */
@Composable
private fun ColumnScope.Over(hub: RaceHub.Ahead, clock: RaceClock, actions: RaceDayActions, onPickTime: () -> Unit) {
    Text(
        text = stringResource(R.string.race_ask_title_unnamed),
        style = MaterialTheme.typography.displayMedium,
        modifier = Modifier.semantics { heading() }
    )
    Text(text = stringResource(R.string.raceday_clock_stopped), style = MaterialTheme.typography.titleLarge)
    HeroButton(
        text = stringResource(R.string.raceday_finish),
        onClick = actions.onFinish,
        modifier = Modifier.fillMaxWidth().heightIn(min = 64.dp).testTag(RaceTags.DAY_FINISH)
    )
    CorrectStart(hub, clock, actions, onPickTime)
}

@Composable
private fun ColumnScope.CorrectStart(hub: RaceHub.Ahead, clock: RaceClock, actions: RaceDayActions, onPickTime: () -> Unit) {
    var correcting by rememberSaveable { mutableStateOf(false) }
    // Behind a question: one wrong tap must not wipe the race time.
    LinkButton(
        text = stringResource(R.string.raceday_correct),
        onClick = { correcting = true },
        modifier = Modifier.testTag(RaceTags.DAY_CORRECT)
    )
    if (correcting) CorrectStartDialog(hub, clock, actions, onPickTime, onDismiss = { correcting = false })
}

/** Ways to put the start right; nothing changes until one is chosen. */
@Composable
private fun CorrectStartDialog(
    hub: RaceHub.Ahead,
    clock: RaceClock,
    actions: RaceDayActions,
    onPickTime: () -> Unit,
    onDismiss: () -> Unit
) {
    val planned = startTimeText(hub.inputs.startTime)
    AlertDialog(
        modifier = Modifier.dialogTags(),
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.raceday_correct)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    clock.elapsedText?.let { stringResource(R.string.raceday_correct_message, it) }
                        ?: stringResource(R.string.raceday_correct_message_stopped)
                )
                StrideTextButton(
                    text = stringResource(R.string.raceday_correct_type),
                    onClick = {
                        onDismiss()
                        onPickTime()
                    }
                )
                // Only when the clock runs from a tap: otherwise it already counts from the planned start.
                if (planned != null && hub.inputs.startedAt != null) {
                    StrideTextButton(
                        text = stringResource(R.string.raceday_correct_planned, planned),
                        onClick = {
                            actions.onUndoStart()
                            onDismiss()
                        }
                    )
                }
                StrideTextButton(
                    text = stringResource(R.string.raceday_start_now),
                    modifier = Modifier.testTag(RaceTags.DAY_START),
                    onClick = {
                        actions.onStart()
                        onDismiss()
                    }
                )
            }
        },
        confirmButton = { StrideTextButton(text = stringResource(CoreUiR.string.common_cancel), onClick = onDismiss) }
    )
}

@Composable
internal fun servings(intake: FuelIntake): String =
    if (intake.servings == 1) intake.name else stringResource(R.string.fuel_servings, intake.servings, intake.name)

/** The one number of race day, as wide as the screen; it does not follow the font scale because it already fills it. */
@Composable
private fun Big(label: String, value: String) {
    Column(modifier = Modifier.semantics(mergeDescendants = true) {}) {
        Text(text = label, style = MaterialTheme.typography.titleLarge)
        FixedNumber(value, sizeDp = 136, color = Color.White)
    }
}

@Composable
private fun Medium(label: String, value: String, detail: String, lime: Boolean = false) {
    Column(modifier = Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}) {
        Text(text = label, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        FixedNumber(value, sizeDp = 72, color = if (lime) StrideTheme.colors.achievement else Color.White)
        Text(text = detail, style = MaterialTheme.typography.titleMedium)
    }
}

@Composable
private fun FixedNumber(value: String, sizeDp: Int, color: Color) {
    val size = with(LocalDensity.current) { sizeDp.dp.toSp() }
    TabularNumber(value, StrideTheme.numerals.hero.copy(fontSize = size, lineHeight = size), color = color)
}

@Composable
private fun ScreenOnRow(on: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .toggleable(value = on, role = Role.Switch, onValueChange = onChange)
            .testTag(RaceTags.DAY_SCREEN_ON),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = stringResource(R.string.raceday_screen_on),
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.weight(1f)
        )
        Switch(checked = on, onCheckedChange = null)
    }
}

/** Holds the screen on while this is shown and [on]; the window flag is cleared when the runner leaves. */
@Composable
private fun KeepScreenOn(on: Boolean) {
    val view = LocalView.current
    DisposableEffect(view, on) {
        view.keepScreenOn = on
        onDispose { view.keepScreenOn = false }
    }
}
