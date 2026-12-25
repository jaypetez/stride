package org.stride.feature.plan

import android.content.ActivityNotFoundException
import android.content.Context
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Remove
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SelectableDates
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.format.TextStyle
import kotlinx.coroutines.launch
import org.stride.core.data.plan.UnreadablePlanReason
import org.stride.core.data.plan.stripEntries
import org.stride.core.designsystem.component.ErrorState
import org.stride.core.designsystem.component.LoadingState
import org.stride.core.designsystem.component.StrideButton
import org.stride.core.designsystem.component.StrideCard
import org.stride.core.designsystem.component.StrideOutlinedButton
import org.stride.core.designsystem.component.StrideTextButton
import org.stride.core.designsystem.component.StrideTopAppBar
import org.stride.core.designsystem.icon.StrideIcon
import org.stride.core.designsystem.icon.vector
import org.stride.core.designsystem.theme.StrideTheme
import org.stride.core.model.CheckInSymptom
import org.stride.core.navigation.LocalNavigator
import org.stride.core.navigation.MethodsRoute
import org.stride.core.science.model.GuardrailViolation
import org.stride.core.science.model.PlanKind
import org.stride.core.science.model.PlanMethodology
import org.stride.core.science.model.PlanProgressAction
import org.stride.core.science.model.RaceDistance
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.plan.BUILD_MAX_WEEKS
import org.stride.core.science.plan.BUILD_MIN_WEEKS
import org.stride.core.science.plan.FitnessSeed
import org.stride.core.ui.Format
import org.stride.core.ui.LocalUnitSystem
import org.stride.core.ui.R as CoreUiR
import org.stride.core.ui.ScrollToTopOnReselect
import org.stride.core.ui.TestTags
import org.stride.core.ui.checkin.CheckInSheet
import org.stride.core.ui.formInsets
import org.stride.core.ui.listContentPadding

@Composable
fun PlanRoute(modifier: Modifier = Modifier, viewModel: PlanViewModel = hiltViewModel()) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val chooserTitle = stringResource(R.string.plan_calendar_chooser)
    val exportError by rememberUpdatedState(stringResource(R.string.plan_calendar_error))
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(viewModel, context) {
        viewModel.effects.collect { effect ->
            when (effect) {
                is PlanEffect.ShareCalendar -> try {
                    context.startActivity(effect.intent)
                } catch (_: ActivityNotFoundException) {
                    Toast.makeText(context, exportError, Toast.LENGTH_LONG).show()
                }

                PlanEffect.CalendarExportFailed -> Toast.makeText(context, exportError, Toast.LENGTH_LONG).show()

                // PLAN-064: launched apart so a long snackbar never holds up the next effect.
                else -> launch { showAdaptEffect(effect, snackbar, context, onUndo = viewModel::undo) }
            }
        }
    }
    val navigator = LocalNavigator.current
    val copyLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) viewModel.saveUnreadableCopy(uri)
    }
    PlanScreen(
        state = state,
        actions = PlanActions(
            onDistance = viewModel::setDistance,
            onRaceDate = viewModel::setRaceDate,
            onGoalTime = viewModel::setGoalTime,
            onKind = viewModel::setKind,
            onBuildWeeks = viewModel::setBuildWeeks,
            onRunDays = viewModel::setRunDays,
            onLongRunDay = viewModel::setLongRunDay,
            onCreate = viewModel::create,
            onDelete = viewModel::delete,
            onRetry = viewModel::retry,
            onShareCalendar = { viewModel.shareCalendar(chooserTitle) },
            onWhy = { anchor -> navigator.navigate(MethodsRoute(anchor.id)) },
            onMark = viewModel::mark,
            onReplan = viewModel::replanNow,
            onUndo = viewModel::undo,
            onCheckInOpen = viewModel::setCheckInOpen,
            onCheckIn = viewModel::checkIn,
            onSaveUnreadableCopy = { copyLauncher.launch(UNREADABLE_COPY_FILE_NAME) }
        ),
        modifier = modifier,
        snackbarHostState = snackbar
    )
}

/** The snackbar for an adaptation effect (PLAN-064); "Re-plan now" offers Undo for as long as the snackbar shows. */
private suspend fun showAdaptEffect(effect: PlanEffect, snackbar: SnackbarHostState, context: Context, onUndo: () -> Unit) {
    when (effect) {
        is PlanEffect.Replanned -> {
            val message = effect.from?.let { context.getString(R.string.plan_replanned_from, Format.day(it)) }
                ?: context.getString(R.string.plan_replanned)
            val undo = context.getString(R.string.plan_undo)
            val result = snackbar.showSnackbar(message, actionLabel = undo, duration = SnackbarDuration.Long)
            if (result == SnackbarResult.ActionPerformed) onUndo()
        }

        is PlanEffect.ReplanRefused -> snackbar.showSnackbar(effect.message.resolve(context))

        PlanEffect.Undone -> snackbar.showSnackbar(context.getString(R.string.plan_undone))

        PlanEffect.MarkFailed -> snackbar.showSnackbar(context.getString(R.string.plan_mark_failed))

        is PlanEffect.UnreadableCopySaved -> snackbar.showSnackbar(
            context.getString(if (effect.ok) R.string.plan_unreadable_saved else R.string.plan_unreadable_save_failed)
        )

        is PlanEffect.ShareCalendar, PlanEffect.CalendarExportFailed -> Unit
    }
}

/** Callbacks of the plan screen, bundled to keep signatures short. */
data class PlanActions(
    val onDistance: (RaceDistance) -> Unit = {},
    val onRaceDate: (LocalDate) -> Unit = {},
    val onGoalTime: (String) -> Unit = {},
    val onKind: (PlanKind) -> Unit = {},
    val onBuildWeeks: (Int) -> Unit = {},
    val onRunDays: (Int) -> Unit = {},
    val onLongRunDay: (Int) -> Unit = {},
    val onCreate: () -> Unit = {},
    val onDelete: () -> Unit = {},
    val onRetry: () -> Unit = {},
    /** PLAN-067: share the plan as an `.ics` file. */
    val onShareCalendar: () -> Unit = {},
    /** "Why this pace?" and friends (PLAN-066): open the bundled methods page at an anchor. */
    val onWhy: (MethodsAnchor) -> Unit = {},
    /** PLAN-064: mark session `<date>.<index>` done, skipped or unlinked. */
    val onMark: (String, PlanProgressAction) -> Unit = { _, _ -> },
    /** PLAN-064: "Re-plan now". */
    val onReplan: () -> Unit = {},
    /** PLAN-064: restore the previous revision. */
    val onUndo: () -> Unit = {},
    /** PLAN-064: open or close the illness check-in. */
    val onCheckInOpen: (Boolean) -> Unit = {},
    /** PLAN-064: run the illness check-in for an answer. */
    val onCheckIn: (CheckInSymptom) -> Unit = {},
    /** Save the text of a stored plan that could not be read. */
    val onSaveUnreadableCopy: () -> Unit = {}
)

/** Suggested name of the saved copy; it can hold damaged text, so it is not named like an export. */
private const val UNREADABLE_COPY_FILE_NAME = "stride-plan-copy.json"

/** Test tags of the "Your plan could not be read" card and its button. */
const val PLAN_UNREADABLE_TAG = "plan.unreadable"
const val PLAN_UNREADABLE_SAVE_TAG = "plan.unreadable.save"

/** Plan tab (MVP-018): a race-goal form, or the saved plan week by week with today highlighted. */
@Composable
fun PlanScreen(
    state: PlanUiState,
    actions: PlanActions,
    modifier: Modifier = Modifier,
    snackbarHostState: SnackbarHostState = remember { SnackbarHostState() }
) {
    var confirmDelete by rememberSaveable { mutableStateOf(false) }
    CompositionLocalProvider(LocalUnitSystem provides state.units) {
        Scaffold(
            modifier = modifier.testTag(TestTags.PLAN_SCREEN),
            snackbarHost = { SnackbarHost(snackbarHostState, modifier = Modifier.testTag(TestTags.PLAN_MESSAGE)) },
            topBar = {
                StrideTopAppBar(
                    title = stringResource(R.string.plan_title),
                    actions = {
                        if (state.plan != null) {
                            IconButton(onClick = actions.onShareCalendar) {
                                Icon(
                                    imageVector = StrideIcon.Calendar.vector,
                                    contentDescription = stringResource(R.string.plan_add_to_calendar)
                                )
                            }
                            IconButton(onClick = { confirmDelete = true }, modifier = Modifier.testTag(TestTags.PLAN_DELETE)) {
                                Icon(imageVector = Icons.Outlined.Delete, contentDescription = stringResource(R.string.plan_delete))
                            }
                        }
                    }
                )
            }
        ) { padding ->
            val plan = state.plan
            when {
                state.loadFailed -> ErrorState(
                    title = stringResource(CoreUiR.string.load_error_title),
                    message = stringResource(CoreUiR.string.load_error_message),
                    onRetry = actions.onRetry,
                    modifier = Modifier.padding(padding)
                )

                state.isLoading -> LoadingState(modifier = Modifier.padding(padding))

                plan == null -> PlanFormContent(state, actions, Modifier.padding(padding))

                else -> PlanContent(
                    plan,
                    state,
                    actions = actions,
                    onDelete = { confirmDelete = true },
                    modifier = Modifier.padding(padding)
                )
            }
            CheckInSheet(state = state.checkIn, onCheckIn = actions.onCheckIn, onDismiss = { actions.onCheckInOpen(false) })
            if (confirmDelete) {
                AlertDialog(
                    onDismissRequest = { confirmDelete = false },
                    // A window of its own: its tags are resource ids only when it says so too.
                    modifier = Modifier.semantics { testTagsAsResourceId = true },
                    title = { Text(stringResource(R.string.plan_delete_title)) },
                    text = { Text(stringResource(R.string.plan_delete_text)) },
                    confirmButton = {
                        StrideTextButton(
                            text = stringResource(R.string.plan_delete_confirm),
                            onClick = {
                                confirmDelete = false
                                actions.onDelete()
                            },
                            modifier = Modifier.testTag(TestTags.PLAN_DELETE_CONFIRM)
                        )
                    },
                    dismissButton = {
                        StrideTextButton(text = stringResource(CoreUiR.string.common_cancel), onClick = {
                            confirmDelete =
                                false
                        })
                    }
                )
            }
        }
    }
}

@Composable
private fun PlanFormContent(state: PlanUiState, actions: PlanActions, modifier: Modifier = Modifier) {
    var pickDate by rememberSaveable { mutableStateOf(false) }
    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .formInsets()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        state.unreadable?.let { UnreadablePlanCard(it, onSaveCopy = actions.onSaveUnreadableCopy) }
        val build = state.form.kind == PlanKind.BUILD
        PlanKindToggle(selected = state.form.kind, onSelect = actions.onKind)
        Text(
            text = stringResource(if (build) R.string.plan_build_intro else R.string.plan_intro),
            style = MaterialTheme.typography.bodyMedium
        )
        if (build) {
            BuildFields(weeks = state.form.buildWeeks, seed = state.seed, onWeeks = actions.onBuildWeeks)
        } else {
            RaceFields(state, actions, onPickDate = { pickDate = true })
        }
        AvailabilityFields(state.form, actions)
        state.error?.let { Text(text = it.resolve(), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium) }
        if (state.violations.isNotEmpty()) ViolationsCard(state.violations)
        StrideButton(
            text = stringResource(R.string.plan_create),
            onClick = actions.onCreate,
            loading = state.creating,
            modifier = Modifier.fillMaxWidth().testTag(TestTags.PLAN_CREATE)
        )
        Text(
            text = if (build) {
                stringResource(R.string.plan_build_start_note)
            } else {
                stringResource(R.string.plan_start_note, Format.day(state.earliestRaceDate))
            },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        if (pickDate && !build) {
            RaceDatePicker(
                initial = state.form.raceDate,
                earliest = state.earliestRaceDate,
                onPick = {
                    pickDate = false
                    actions.onRaceDate(it)
                },
                onDismiss = { pickDate = false }
            )
        }
    }
}

/** Race | Build fitness (MVP-026): a single-choice segmented row; TalkBack announces each option and whether it is selected. */
@Composable
private fun PlanKindToggle(selected: PlanKind, onSelect: (PlanKind) -> Unit, modifier: Modifier = Modifier) {
    val options = listOf(PlanKind.RACE to R.string.plan_kind_race, PlanKind.BUILD to R.string.plan_kind_build)
    SingleChoiceSegmentedButtonRow(modifier = modifier.fillMaxWidth()) {
        options.forEachIndexed { index, (kind, text) ->
            SegmentedButton(
                selected = selected == kind,
                onClick = { onSelect(kind) },
                shape = SegmentedButtonDefaults.itemShape(index = index, count = options.size),
                label = { Text(stringResource(text)) }
            )
        }
    }
}

/** The race-plan fields: distance, race date and an optional goal time. */
@Composable
private fun RaceFields(state: PlanUiState, actions: PlanActions, onPickDate: () -> Unit) {
    Text(text = stringResource(R.string.plan_race_distance), style = MaterialTheme.typography.titleSmall)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        RACE_DISTANCES.forEach { (distance, label) ->
            FilterChip(selected = state.form.distance == distance, onClick = {
                actions.onDistance(distance)
            }, label = { Text(stringResource(label)) })
        }
    }
    Text(text = stringResource(R.string.plan_race_date), style = MaterialTheme.typography.titleSmall)
    val raceDateDescription = stringResource(R.string.plan_race_date_change, Format.day(state.form.raceDate))
    StrideOutlinedButton(
        text = Format.day(state.form.raceDate),
        onClick = onPickDate,
        leadingIcon = Icons.Outlined.CalendarMonth,
        modifier = Modifier.semantics { contentDescription = raceDateDescription }
    )
    OutlinedTextField(
        value = state.form.goalTime,
        onValueChange = actions.onGoalTime,
        label = { Text(stringResource(R.string.plan_goal_time)) },
        placeholder = { Text(stringResource(R.string.plan_goal_time_placeholder)) },
        singleLine = true,
        keyboardOptions = GoalTimeKeyboardOptions,
        modifier = Modifier.fillMaxWidth()
    )
}

/**
 * The goal time is typed as h:mm:ss, and number keypads have no ':' (#915): a text keyboard without autocorrect.
 * The goal-time parser still rejects anything but digits and colons.
 */
internal val GoalTimeKeyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii, autoCorrectEnabled = false)

/**
 * When the athlete can run (PLAN-050, the Daniels builder's `PlanPreferences`): run days per week (3-7) and the
 * long-run day (Monday-Sunday, in the locale's short weekday names). FilterChips keep a 48 dp touch target.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AvailabilityFields(form: PlanForm, actions: PlanActions) {
    val locale = LocalConfiguration.current.locales[0]
    Text(
        text = stringResource(R.string.plan_run_days),
        style = MaterialTheme.typography.titleSmall,
        modifier = Modifier.semantics { heading() }
    )
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for (n in MIN_RUN_DAYS..MAX_RUN_DAYS) {
            FilterChip(selected = form.runDays == n, onClick = { actions.onRunDays(n) }, label = { Text("$n") })
        }
    }
    Text(
        text = stringResource(R.string.plan_long_run_day),
        style = MaterialTheme.typography.titleSmall,
        modifier = Modifier.semantics { heading() }
    )
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        DayOfWeek.entries.forEach { d ->
            FilterChip(
                selected = form.longRunDay == d.value,
                onClick = { actions.onLongRunDay(d.value) },
                label = { Text(d.getDisplayName(TextStyle.SHORT, locale)) }
            )
        }
    }
    Text(
        text = stringResource(R.string.plan_availability_hint),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
}

/** The build-plan fields (MVP-026): a 4-16 week stepper and what the plan starts from. */
@Composable
private fun BuildFields(weeks: Int, seed: FitnessSeed?, onWeeks: (Int) -> Unit) {
    Text(
        text = stringResource(R.string.plan_build_length),
        style = MaterialTheme.typography.titleSmall,
        modifier = Modifier.semantics { heading() }
    )
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        IconButton(onClick = { onWeeks(weeks - 1) }, enabled = weeks > BUILD_MIN_WEEKS) {
            Icon(imageVector = Icons.Outlined.Remove, contentDescription = stringResource(R.string.plan_build_fewer_weeks))
        }
        Text(
            text = pluralStringResource(R.plurals.plan_build_weeks, weeks, weeks),
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
        )
        IconButton(onClick = { onWeeks(weeks + 1) }, enabled = weeks < BUILD_MAX_WEEKS) {
            Icon(imageVector = Icons.Outlined.Add, contentDescription = stringResource(R.string.plan_build_more_weeks))
        }
    }
    Text(
        text = seed?.let {
            stringResource(
                R.string.plan_build_seed,
                Format.number(it.weeklyMinutes / MINUTES_PER_HOUR, 1),
                Format.number(it.longestRunMin, 0)
            )
        } ?: stringResource(R.string.plan_build_no_seed),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
}

private const val MINUTES_PER_HOUR = 60.0

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RaceDatePicker(initial: LocalDate, earliest: LocalDate, onPick: (LocalDate) -> Unit, onDismiss: () -> Unit) {
    val earliestMillis = earliest.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
    val pickerState = rememberDatePickerState(
        initialSelectedDateMillis = initial.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli(),
        selectableDates = object : SelectableDates {
            override fun isSelectableDate(utcTimeMillis: Long) = utcTimeMillis >= earliestMillis
        }
    )
    DatePickerDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            StrideTextButton(text = stringResource(CoreUiR.string.common_ok), onClick = {
                pickerState.selectedDateMillis?.let { onPick(Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate()) } ?: onDismiss()
            })
        },
        dismissButton = { StrideTextButton(text = stringResource(CoreUiR.string.common_cancel), onClick = onDismiss) }
    ) {
        DatePicker(state = pickerState)
    }
}

/** A plan is stored but cannot be read: say so, offer its text, and point at the form below to build a new one. */
@Composable
private fun UnreadablePlanCard(reason: UnreadablePlanReason, onSaveCopy: () -> Unit, modifier: Modifier = Modifier) {
    StrideCard(modifier = modifier.testTag(PLAN_UNREADABLE_TAG), title = stringResource(R.string.plan_unreadable_title)) {
        Text(
            text = stringResource(
                when (reason) {
                    UnreadablePlanReason.DAMAGED_FILE -> R.string.plan_unreadable_damaged
                    UnreadablePlanReason.UNDECODABLE -> R.string.plan_unreadable_undecodable
                    UnreadablePlanReason.FAILS_GUARDRAILS -> R.string.plan_unreadable_guardrails
                }
            ),
            style = MaterialTheme.typography.bodyMedium
        )
        Text(text = stringResource(R.string.plan_unreadable_next), style = MaterialTheme.typography.bodyMedium)
        StrideOutlinedButton(
            text = stringResource(R.string.plan_unreadable_save),
            onClick = onSaveCopy,
            modifier = Modifier.fillMaxWidth().testTag(PLAN_UNREADABLE_SAVE_TAG)
        )
    }
}

@Composable
private fun ViolationsCard(violations: List<GuardrailViolation>, modifier: Modifier = Modifier) {
    StrideCard(
        modifier = modifier,
        title = stringResource(R.string.plan_not_saved),
        subtitle = stringResource(R.string.plan_not_saved_subtitle)
    ) {
        violations.forEach { v ->
            Text(
                text = v.weekNumber?.let { stringResource(R.string.plan_violation_week, it, v.message) }
                    ?: stringResource(R.string.plan_violation, v.message),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error
            )
        }
        Text(text = stringResource(R.string.plan_not_saved_hint), style = MaterialTheme.typography.bodySmall)
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun PlanContent(
    plan: TrainingPlan,
    state: PlanUiState,
    actions: PlanActions,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier
) {
    val listState = rememberLazyListState()
    ScrollToTopOnReselect(listState)
    val units = state.units
    val progress = state.progress
    val onWhy = actions.onWhy
    val visuals = remember(plan, state.today, units, progress) { planVisuals(plan, state.today, units, progress?.stripEntries()) }
    val raceWeek = visuals.strip.raceWeek
    val current = state.currentWeekIndex
    // PLAN-064: the re-plan banner opens the current week, under its header (or sits under the plan header when no
    // week is current).
    val banner: @Composable () -> Unit = {
        AdaptationBanner(
            state = state.adaptation,
            canReplan = plan.methodology == PlanMethodology.DANIELS,
            replanning = state.replanning,
            actions = AdaptActions(onReplan = actions.onReplan, onUndo = actions.onUndo, onCheckIn = { actions.onCheckInOpen(true) }),
            modifier = Modifier.padding(bottom = 12.dp).testTag(TestTags.PLAN_CHANGES)
        )
    }
    // Item indices: header, the overview cards, then per week its sticky header and one item per day; with a current
    // week the banner follows its header (the item the list scrolls to).
    val overview = listOfNotNull(
        "adapt".takeIf { current == null },
        "strip",
        visuals.focusCaps?.let { "caps" },
        visuals.ladder?.let { "ladder" }
    )
    val weekStart = plan.weeks.runningFold(1 + overview.size) { at, w -> at + 1 + w.days.size }
    LaunchedEffect(plan.id, current) {
        current?.let { listState.scrollToItem(weekStart[it]) }
    }
    LazyColumn(
        state = listState,
        modifier = modifier.fillMaxSize(),
        contentPadding = listContentPadding(),
        verticalArrangement = Arrangement.spacedBy(0.dp)
    ) {
        item(key = "header") { PlanHeader(plan, state.repairs, visuals.summary, Modifier.padding(bottom = 12.dp)) }
        if (current == null) item(key = "adapt") { banner() }
        item(key = "strip") {
            SeasonStripCard(visuals.strip, visuals.summary, onWhy, Modifier.padding(bottom = 12.dp), checkpoints = visuals.checkpoints)
        }
        visuals.focusCaps?.let { caps -> item(key = "caps") { CapsCard(caps, onWhy, Modifier.padding(bottom = 12.dp)) } }
        visuals.ladder?.let { ladder -> item(key = "ladder") { PaceLadderCard(ladder, onWhy, Modifier.padding(bottom = 12.dp)) } }
        plan.weeks.forEachIndexed { index, week ->
            stickyHeader(key = "week-${week.weekNumber}") {
                WeekHeader(
                    week,
                    isCurrent = index == state.currentWeekIndex,
                    isRaceWeek = week.weekNumber == raceWeek,
                    modifier = Modifier.testTag(TestTags.planWeek(week.weekNumber))
                )
            }
            if (index == current) item(key = "adapt") { banner() }
            items(week.days, key = { d -> "day-${week.weekNumber}-${d.day}" }) { day ->
                DayLane(
                    week.weekNumber,
                    day,
                    isToday = day.date == state.today,
                    visuals = visuals,
                    onWhy = onWhy,
                    progress = progress,
                    onMark = actions.onMark
                )
            }
        }
        item(key = "delete") {
            StrideOutlinedButton(
                text = stringResource(R.string.plan_delete),
                onClick = onDelete,
                leadingIcon = Icons.Outlined.Delete,
                modifier = Modifier.fillMaxWidth().padding(top = 12.dp)
            )
        }
    }
}

@Composable
private fun PlanHeader(plan: TrainingPlan, repairs: List<GuardrailViolation>, summary: String, modifier: Modifier = Modifier) {
    val goal = plan.goal
    val label = RACE_DISTANCES.firstOrNull { it.first == goal.distance }?.second?.let { stringResource(it) } ?: goal.distance.wire
    val build = plan.kind == PlanKind.BUILD
    val goalTime = goal.goalTimeSec
    StrideCard(
        modifier = modifier,
        title = if (build) {
            pluralStringResource(R.plurals.plan_build_title, plan.weeks.size, plan.weeks.size)
        } else {
            "$label · ${goal.date?.let { Format.day(it) }.orEmpty()}"
        },
        subtitle = when {
            build -> stringResource(R.string.plan_build_subtitle)
            goalTime != null -> stringResource(R.string.plan_goal, Format.duration(goalTime))
            else -> stringResource(R.string.plan_no_goal)
        }
    ) {
        // The computed sentence that names the plan view (core's planA11ySummary), e.g. "Week 3 of 12, phase I, ...".
        Text(text = summary, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
        plan.summary?.let { Text(text = it, style = MaterialTheme.typography.bodyMedium) }
        Text(
            text = stringResource(R.string.plan_dates, Format.day(plan.startDate), plan.endDate?.let { Format.day(it) }.orEmpty()),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        if (repairs.isNotEmpty()) {
            Text(
                text = stringResource(R.string.plan_repairs, repairs.joinToString("; ") { it.message }),
                style = MaterialTheme.typography.bodySmall,
                color = StrideTheme.colors.warning
            )
        }
    }
}

internal val RACE_DISTANCES = listOf(
    RaceDistance.FIVE_K to CoreUiR.string.race_5k,
    RaceDistance.TEN_K to CoreUiR.string.race_10k,
    RaceDistance.HALF to R.string.plan_race_half,
    RaceDistance.MARATHON to CoreUiR.string.race_marathon
)
