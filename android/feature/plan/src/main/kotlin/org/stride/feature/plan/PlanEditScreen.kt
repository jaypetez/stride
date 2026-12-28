package org.stride.feature.plan

import androidx.annotation.StringRes
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.time.LocalDate
import kotlinx.coroutines.launch
import org.stride.core.data.plan.raceDistanceM
import org.stride.core.designsystem.component.EmptyState
import org.stride.core.designsystem.component.ErrorState
import org.stride.core.designsystem.component.SkeletonScreen
import org.stride.core.designsystem.component.StrideButton
import org.stride.core.designsystem.component.StrideLargeTopAppBar
import org.stride.core.designsystem.component.isolated
import org.stride.core.designsystem.component.rememberStrideTopBarScroll
import org.stride.core.designsystem.icon.StrideIcon
import org.stride.core.designsystem.icon.vector
import org.stride.core.navigation.LocalNavigator
import org.stride.core.science.model.RaceDistance
import org.stride.core.ui.Format
import org.stride.core.ui.LocalUnitSystem
import org.stride.core.ui.R as CoreUiR
import org.stride.core.ui.TestTags
import org.stride.core.ui.formInsets

/** Callbacks of the page that changes the plan. */
data class PlanEditActions(
    val onBack: () -> Unit = {},
    val onRetry: () -> Unit = {},
    val onWeek: (Int) -> Unit = {},
    /** Move a day's run (YYYY-MM-DD) to another day. */
    val onMove: (String, String) -> Unit = { _, _ -> },
    val onEdit: ((EditForm) -> EditForm) -> Unit = {},
    val onTimeOff: () -> Unit = {},
    val onDays: () -> Unit = {},
    val onRace: () -> Unit = {},
    val onTuneUp: () -> Unit = {},
    val onRemoveTuneUp: (String) -> Unit = {},
    /** Move the race on a day (YYYY-MM-DD) to another one. */
    val onMoveTuneUp: (String, LocalDate) -> Unit = { _, _ -> },
    val onApply: () -> Unit = {},
    val onAlternative: () -> Unit = {},
    val onCancel: () -> Unit = {}
)

/** The changes the page offers, one open at a time. */
internal enum class EditSection(val title: Int, val text: Int, val tag: String) {
    MOVE(R.string.plan_edit_move, R.string.plan_edit_move_text, "plan.edit.move"),
    TIME_OFF(R.string.plan_edit_off, R.string.plan_edit_off_text, "plan.edit.timeOff"),
    DAYS(R.string.plan_edit_days, R.string.plan_edit_days_text, "plan.edit.days"),
    RACE(R.string.plan_edit_race, R.string.plan_edit_race_text, "plan.edit.race"),
    TUNE_UP(R.string.plan_edit_tuneup, R.string.plan_edit_tuneup_text, "plan.edit.tuneUp")
}

@Composable
fun PlanEditRoute(modifier: Modifier = Modifier, viewModel: PlanEditViewModel = hiltViewModel()) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val navigator = LocalNavigator.current
    val res = LocalResources.current
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(viewModel, res) {
        viewModel.effects.collect { effect ->
            launch {
                when (effect) {
                    is PlanEditEffect.Applied -> snackbar.offer(
                        res.getString(R.string.plan_edit_applied, effect.title),
                        res.getString(R.string.plan_undo),
                        viewModel::undo
                    )

                    PlanEditEffect.Undone -> snackbar.showSnackbar(res.getString(R.string.plan_undone))

                    PlanEditEffect.UndoneHeld -> snackbar.showSnackbar(res.getString(R.string.plan_undone_held))

                    is PlanEditEffect.UndoneLess ->
                        snackbar.showSnackbar(res.getString(undoneLess(effect.daysHeld), effect.why))

                    is PlanEditEffect.UndoStays -> snackbar.showSnackbar(res.getString(R.string.plan_undo_stays, effect.why))

                    PlanEditEffect.UndoRefused -> snackbar.showSnackbar(res.getString(R.string.plan_undo_refused))

                    PlanEditEffect.Failed -> snackbar.showSnackbar(res.getString(R.string.plan_edit_failed))
                }
            }
        }
    }
    PlanEditScreen(
        state = state,
        actions = PlanEditActions(
            onBack = { navigator.goBack() },
            onRetry = viewModel::retry,
            onWeek = viewModel::showWeek,
            onMove = viewModel::move,
            onEdit = viewModel::edit,
            onTimeOff = viewModel::previewTimeOff,
            onDays = viewModel::previewDays,
            onRace = viewModel::previewRace,
            onTuneUp = viewModel::previewTuneUp,
            onRemoveTuneUp = viewModel::previewRemoveTuneUp,
            onMoveTuneUp = viewModel::previewMoveTuneUp,
            onApply = viewModel::apply,
            onAlternative = viewModel::previewAlternative,
            onCancel = viewModel::cancel
        ),
        modifier = modifier,
        snackbarHostState = snackbar
    )
}

/** "Change your plan": each change is shown in plain words before it is made, and can be undone after. */
@Composable
internal fun PlanEditScreen(
    state: PlanEditUiState,
    actions: PlanEditActions,
    modifier: Modifier = Modifier,
    snackbarHostState: SnackbarHostState = remember { SnackbarHostState() },
    initialSection: EditSection? = EditSection.MOVE
) {
    val bar = rememberStrideTopBarScroll()
    var open by rememberSaveable { mutableStateOf(initialSection) }
    CompositionLocalProvider(LocalUnitSystem provides state.units) {
        Scaffold(
            modifier = modifier.testTag("plan.edit.screen").nestedScroll(bar.nestedScrollConnection),
            topBar = {
                StrideLargeTopAppBar(
                    title = stringResource(R.string.plan_edit),
                    subtitle = stringResource(R.string.plan_edit_subtitle),
                    onBack = actions.onBack,
                    scrollBehavior = bar
                )
            },
            snackbarHost = { SnackbarHost(snackbarHostState, modifier = Modifier.testTag(TestTags.PLAN_MESSAGE)) }
        ) { padding ->
            when {
                state.loadFailed -> ErrorState(
                    title = stringResource(CoreUiR.string.load_error_title),
                    message = stringResource(CoreUiR.string.load_error_message),
                    onRetry = actions.onRetry,
                    modifier = Modifier.padding(padding)
                )

                state.isLoading -> SkeletonScreen(modifier = Modifier.padding(padding))

                state.paused -> EmptyState(
                    title = stringResource(R.string.plan_paused_title),
                    message = stringResource(R.string.plan_paused_text),
                    actionLabel = stringResource(R.string.plan_edit_none_action),
                    onAction = actions.onBack,
                    modifier = Modifier.padding(padding).testTag("plan.paused")
                )

                !state.hasPlan -> EmptyState(
                    title = stringResource(R.string.plan_edit_none),
                    message = stringResource(R.string.plan_edit_none_text),
                    actionLabel = stringResource(R.string.plan_edit_none_action),
                    onAction = actions.onBack,
                    modifier = Modifier.padding(padding)
                )

                else -> Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(padding)
                        .verticalScroll(rememberScrollState())
                        .formInsets()
                        .padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 32.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    val toggle = { s: EditSection -> open = if (open == s) null else s }
                    SectionCard(EditSection.MOVE, StrideIcon.Repeat.vector, open, toggle) { MoveRuns(state, actions) }
                    SectionCard(EditSection.TIME_OFF, StrideIcon.Bed.vector, open, toggle) { TimeOffFields(state, actions) }
                    SectionCard(EditSection.DAYS, StrideIcon.Calendar.vector, open, toggle) { DaysFields(state, actions) }
                    if (state.hasRace) {
                        SectionCard(EditSection.RACE, StrideIcon.Target.vector, open, toggle) { RaceFields(state, actions) }
                        SectionCard(EditSection.TUNE_UP, StrideIcon.FlagCheckered.vector, open, toggle) { TuneUpFields(state, actions) }
                    }
                }
            }
            if (state.checking || state.preview != null) PreviewSheet(state, actions)
        }
    }
}

/** One kind of change: its name and what it does, opening to its controls. */
@Composable
private fun SectionCard(
    section: EditSection,
    icon: ImageVector,
    open: EditSection?,
    onToggle: (EditSection) -> Unit,
    content: @Composable ColumnScope.() -> Unit
) {
    val isOpen = open == section
    val spoken = stringResource(if (isOpen) R.string.plan_edit_open else R.string.plan_edit_closed)
    Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainerLow) {
        Column(modifier = Modifier.fillMaxWidth().animateContentSize()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(role = Role.Button) { onToggle(section) }
                    .testTag(section.tag)
                    .semantics {
                        heading()
                        stateDescription = spoken
                    }
                    .heightIn(min = 72.dp)
                    .padding(horizontal = 20.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                Icon(imageVector = icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                Column(modifier = Modifier.weight(1f)) {
                    Text(text = stringResource(section.title), style = MaterialTheme.typography.titleMedium)
                    MutedText(stringResource(section.text))
                }
                Icon(
                    imageVector = if (isOpen) Icons.Outlined.KeyboardArrowUp else Icons.Outlined.KeyboardArrowDown,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (isOpen) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, bottom = 20.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    content = content
                )
            }
        }
    }
}

@Composable
private fun PreviewButton(onClick: () -> Unit, enabled: Boolean, tag: String) {
    StrideButton(
        text = stringResource(R.string.plan_edit_preview),
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.fillMaxWidth().testTag(tag)
    )
}

/** A date with its label, opening the calendar between [earliest] and [latest]. */
@Composable
private fun DateField(
    label: String,
    date: LocalDate?,
    onPick: (LocalDate) -> Unit,
    earliest: LocalDate,
    latest: LocalDate?,
    tag: String
) {
    var picking by rememberSaveable { mutableStateOf(false) }
    OpenRow(
        title = date?.let { Format.day(it) } ?: stringResource(R.string.plan_edit_pick_date),
        supporting = label,
        icon = StrideIcon.Calendar.vector,
        onClick = { picking = true },
        modifier = Modifier.testTag(tag)
    )
    if (picking) {
        PlanDatePicker(
            initial = date ?: earliest,
            earliest = earliest,
            latest = latest,
            onPick = {
                picking = false
                onPick(it)
            },
            onDismiss = { picking = false }
        )
    }
}

@Composable
private fun TimeOffFields(state: PlanEditUiState, actions: PlanEditActions) {
    val f = state.form
    DateField(
        label = stringResource(R.string.plan_off_from),
        date = f.timeOffFrom,
        onPick = { d ->
            // The break keeps its length when its first day moves.
            actions.onEdit { it.copy(timeOffFrom = d, timeOffTo = d.plusDays(it.timeOffDays - 1L)) }
        },
        earliest = state.today,
        latest = state.planEnd,
        tag = "plan.off.from"
    )
    DateField(
        label = stringResource(R.string.plan_off_to),
        date = f.timeOffTo,
        onPick = { d -> actions.onEdit { it.copy(timeOffTo = d) } },
        earliest = f.timeOffFrom,
        latest = f.timeOffFrom.plusDays(MAX_TIME_OFF_DAYS - 1L),
        tag = "plan.off.to"
    )
    MutedText(pluralStringResource(R.plurals.plan_off_days, f.timeOffDays, f.timeOffDays))
    PreviewButton(actions.onTimeOff, enabled = !state.checking, tag = "plan.off.preview")
}

@Composable
private fun DaysFields(state: PlanEditUiState, actions: PlanEditActions) {
    val f = state.form
    val saved = state.preferences
    FieldLabel(stringResource(R.string.plan_run_days))
    RunDaysPicker(
        selected = f.runDays ?: saved.runDaysPerWeek,
        onSelect = { n -> actions.onEdit { it.copy(runDays = n) } },
        range = MIN_RUN_DAYS..MAX_RUN_DAYS
    )
    FieldLabel(stringResource(R.string.plan_long_run_day))
    WeekdayPicker(
        selected = f.longRunDay ?: saved.longRunDay,
        onSelect = { d -> actions.onEdit { it.copy(longRunDay = d) } }
    )
    FieldLabel(stringResource(R.string.plan_no_run_days))
    WeekdaysPicker(
        selected = f.noRunDays ?: saved.unavailableDays.orEmpty().toSet(),
        onChange = { d -> actions.onEdit { it.copy(noRunDays = d) } }
    )
    val changed = f.runDays != null || f.longRunDay != null || f.noRunDays != null
    PreviewButton(actions.onDays, enabled = changed && !state.checking, tag = "plan.days.preview")
}

@Composable
private fun ErrorText(state: PlanEditUiState) {
    val error = state.error ?: return
    Text(
        text = isolated(error.resolve()),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.error,
        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
    )
}

@Composable
private fun raceChoices(tag: String) = RACE_DISTANCES.map { (distance, name) ->
    Choice(
        value = distance,
        title = stringResource(if (distance == RaceDistance.HALF) R.string.plan_race_half else name),
        supporting = Format.distanceWithUnit(raceDistanceM(distance), LocalUnitSystem.current, 1),
        tag = "$tag.${distance.wire}"
    )
}

@Composable
private fun RaceFields(state: PlanEditUiState, actions: PlanEditActions) {
    val f = state.form
    val distance = f.distance ?: state.distance
    DateField(
        label = stringResource(R.string.plan_race_date),
        date = f.raceDate ?: state.raceDate,
        onPick = { d -> actions.onEdit { it.copy(raceDate = d) } },
        earliest = state.today.plusDays(1),
        latest = null,
        tag = "plan.race.date"
    )
    FieldLabel(stringResource(R.string.plan_race_distance))
    ChoiceTiles(
        choices = raceChoices("plan.race") + Choice(
            value = RaceDistance.CUSTOM,
            title = stringResource(R.string.plan_race_other),
            supporting = stringResource(R.string.plan_race_other_hint),
            tag = "plan.race.custom"
        ),
        selected = distance,
        onSelect = { d -> actions.onEdit { it.copy(distance = d) } },
        columns = 3
    )
    if (distance == RaceDistance.CUSTOM) {
        OutlinedTextField(
            value = f.customDistance ?: state.customDistance,
            onValueChange = { v -> actions.onEdit { it.copy(customDistance = v) } },
            label = { Text(stringResource(R.string.plan_custom_distance)) },
            suffix = { Text(isolated(Format.distanceUnit(state.units))) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
            modifier = Modifier.fillMaxWidth().testTag("plan.race.customDistance")
        )
    }
    OutlinedTextField(
        value = f.goalTime ?: state.goalTime,
        onValueChange = { v -> actions.onEdit { it.copy(goalTime = v) } },
        label = { Text(stringResource(R.string.plan_goal_time)) },
        placeholder = { Text(stringResource(R.string.plan_goal_time_placeholder)) },
        supportingText = { Text(stringResource(R.string.plan_goal_time_hint)) },
        singleLine = true,
        keyboardOptions = GoalTimeKeyboardOptions,
        modifier = Modifier.fillMaxWidth().testTag("plan.race.goalTime")
    )
    ErrorText(state)
    val changed = f.raceDate != null || f.distance != null || f.customDistance != null || f.goalTime != null
    PreviewButton(actions.onRace, enabled = changed && !state.checking, tag = "plan.race.preview")
}

@Composable
private fun TuneUpFields(state: PlanEditUiState, actions: PlanEditActions) {
    val f = state.form
    val earliest = state.today.plusDays(1)
    val latest = state.raceDate?.minusDays(1)
    state.tuneUps.forEach { t ->
        TuneUpLine(
            race = t,
            earliest = earliest,
            latest = latest,
            onMove = { d -> actions.onMoveTuneUp(t.date, d) },
            onRemove = { actions.onRemoveTuneUp(t.date) }
        )
    }
    DateField(
        label = stringResource(R.string.plan_race_date),
        date = f.tuneUpDate,
        onPick = { d -> actions.onEdit { it.copy(tuneUpDate = d) } },
        earliest = earliest,
        latest = latest,
        tag = "plan.tuneUp.date"
    )
    FieldLabel(stringResource(R.string.plan_race_distance))
    ChoiceTiles(
        choices = raceChoices("plan.tuneUp"),
        selected = f.tuneUpDistance,
        onSelect = { d -> actions.onEdit { it.copy(tuneUpDistance = d) } },
        columns = 2
    )
    OutlinedTextField(
        value = f.tuneUpName,
        onValueChange = { v -> actions.onEdit { it.copy(tuneUpName = v) } },
        label = { Text(stringResource(R.string.plan_tuneup_name)) },
        singleLine = true,
        modifier = Modifier.fillMaxWidth().testTag("plan.tuneUp.name")
    )
    PreviewButton(actions.onTuneUp, enabled = f.tuneUpDate != null && !state.checking, tag = "plan.tuneUp.preview")
}

@Composable
private fun TuneUpLine(race: TuneUpRow, earliest: LocalDate, latest: LocalDate?, onMove: (LocalDate) -> Unit, onRemove: () -> Unit) {
    var picking by rememberSaveable(race.date) { mutableStateOf(false) }
    val distance = Format.distanceWithUnit(race.distanceM, LocalUnitSystem.current, 1)
    val name = race.name?.takeIf { it.isNotBlank() } ?: distance
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(modifier = Modifier.weight(1f).semantics(mergeDescendants = true) {}) {
            Text(text = isolated(name), style = MaterialTheme.typography.titleSmall)
            MutedText(listOf(Format.day(race.date), distance).filter { it != name }.joinToString(" · "))
        }
        IconButton(onClick = { picking = true }, modifier = Modifier.size(48.dp).testTag("plan.tuneUp.move.${race.date}")) {
            Icon(StrideIcon.Calendar.vector, contentDescription = stringResource(R.string.plan_tuneup_move, name))
        }
        IconButton(onClick = onRemove, modifier = Modifier.size(48.dp).testTag("plan.tuneUp.remove.${race.date}")) {
            Icon(Icons.Outlined.Delete, contentDescription = stringResource(R.string.plan_tuneup_remove, name))
        }
    }
    if (picking) {
        PlanDatePicker(
            initial = LocalDate.parse(race.date),
            earliest = earliest,
            latest = latest,
            onPick = {
                picking = false
                onMove(it)
            },
            onDismiss = { picking = false }
        )
    }
}

/** What an undo without some longer long runs (#1219) says; [daysHeld]: the days a check-in holds stay easier too (#1277). */
@StringRes
internal fun undoneLess(daysHeld: Boolean): Int = if (daysHeld) R.string.plan_undone_less_held else R.string.plan_undone_less
