package org.stride.feature.plan

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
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
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.format.TextStyle
import org.stride.core.data.plan.UnreadablePlanReason
import org.stride.core.data.plan.raceDistanceM
import org.stride.core.designsystem.component.HeroNumber
import org.stride.core.designsystem.component.HeroNumberSize
import org.stride.core.designsystem.component.StrideButton
import org.stride.core.designsystem.component.StrideCard
import org.stride.core.designsystem.component.StrideHero
import org.stride.core.designsystem.component.StrideLargeTopAppBar
import org.stride.core.designsystem.component.StrideOutlinedButton
import org.stride.core.designsystem.component.StrideTextButton
import org.stride.core.designsystem.component.isolated
import org.stride.core.designsystem.component.rememberStrideTopBarScroll
import org.stride.core.designsystem.icon.StrideIcon
import org.stride.core.designsystem.icon.vector
import org.stride.core.designsystem.theme.StrideTheme
import org.stride.core.model.UnitSystem
import org.stride.core.science.model.PlanKind
import org.stride.core.science.model.RaceDistance
import org.stride.core.science.plan.BUILD_MAX_WEEKS
import org.stride.core.science.plan.BUILD_MIN_WEEKS
import org.stride.core.science.plan.FitnessSeed
import org.stride.core.shared.plan.LongRunSwitch
import org.stride.core.ui.Format
import org.stride.core.ui.LocalUnitSystem
import org.stride.core.ui.R as CoreUiR
import org.stride.core.ui.ScrollToTopOnReselect
import org.stride.core.ui.TestTags
import org.stride.core.ui.formInsets

/** Callbacks of the plan builder. */
data class PlanBuilderActions(
    val onDistance: (RaceDistance) -> Unit = {},
    val onCustomDistance: (String) -> Unit = {},
    val onRaceDate: (LocalDate) -> Unit = {},
    val onGoalTime: (String) -> Unit = {},
    val onKind: (PlanKind) -> Unit = {},
    val onBuildWeeks: (Int) -> Unit = {},
    val onRunDays: (Int) -> Unit = {},
    val onLongRunDay: (Int) -> Unit = {},
    val onExtraLongRuns: (Boolean) -> Unit = {},
    val onCreate: () -> Unit = {},
    /** Save the text of a stored plan that could not be read. */
    val onSaveUnreadableCopy: () -> Unit = {},
    /** The answers to "replace the plan that could not be read?". */
    val onReplaceConfirmed: () -> Unit = {},
    val onReplaceDismissed: () -> Unit = {}
)

/** Test tags of the "Your plan could not be read" card and its button. */
const val PLAN_UNREADABLE_TAG = "plan.unreadable"
const val PLAN_UNREADABLE_SAVE_TAG = "plan.unreadable.save"

/** Test tag of the switch for longer long runs. */
const val PLAN_LONG_RUNS_TAG = "plan.longRuns"

/** Test tag of the button that lets a new plan take the unreadable one's place. */
const val PLAN_REPLACE_CONFIRM_TAG = "plan.unreadable.replace"

/**
 * The Plan tab without a plan: one page with every choice already made, a hero that says what the plan will be, and
 * "Build my plan" always in reach. Above it, what happened to a plan that could not be read.
 */
@Composable
fun PlanBuilderScreen(
    state: PlanBuilderUiState,
    actions: PlanBuilderActions,
    modifier: Modifier = Modifier,
    snackbarHostState: SnackbarHostState = remember { SnackbarHostState() }
) {
    val bar = rememberStrideTopBarScroll()
    val scroll = rememberScrollState()
    ScrollToTopOnReselect(scroll)
    // A refusal is explained at the top of the page.
    LaunchedEffect(state.refusals) { if (state.refusals.isNotEmpty()) scroll.animateScrollTo(0) }
    if (state.confirmReplace) ReplaceDialog(onDismiss = actions.onReplaceDismissed, onReplace = actions.onReplaceConfirmed)
    CompositionLocalProvider(LocalUnitSystem provides state.units) {
        Scaffold(
            modifier = modifier.testTag(TestTags.PLAN_SCREEN).nestedScroll(bar.nestedScrollConnection),
            topBar = {
                StrideLargeTopAppBar(
                    title = stringResource(R.string.plan_builder_title),
                    subtitle = stringResource(R.string.plan_builder_subtitle),
                    scrollBehavior = bar
                )
            },
            bottomBar = { CreateBar(state, actions.onCreate) },
            snackbarHost = { SnackbarHost(snackbarHostState, modifier = Modifier.testTag(TestTags.PLAN_MESSAGE)) }
        ) { padding ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .verticalScroll(scroll)
                    .formInsets()
                    .padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                state.unreadable?.let { UnreadablePlanCard(it, onSaveCopy = actions.onSaveUnreadableCopy) }
                if (state.refusals.isNotEmpty()) RefusedCard(state.refusals)
                PlanToBe(state)
                GoalCard(state, actions)
                if (state.form.kind == PlanKind.BUILD) LengthCard(state, actions) else RaceCard(state, actions)
                WeekCard(state, actions)
                state.longRuns?.let { LongRunsCard(it, asked = state.form.extraLongRuns, onChange = actions.onExtraLongRuns) }
            }
        }
    }
}

@Composable
private fun CreateBar(state: PlanBuilderUiState, onCreate: () -> Unit) {
    Surface(color = MaterialTheme.colorScheme.surfaceContainerLow) {
        Column(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            state.error?.let {
                Text(
                    text = isolated(it.resolve()),
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
                )
            }
            StrideButton(
                text = stringResource(if (state.creating) R.string.plan_creating else R.string.plan_create),
                onClick = onCreate,
                loading = state.creating,
                modifier = Modifier.fillMaxWidth().testTag(TestTags.PLAN_CREATE)
            )
        }
    }
}

/** What the choices below add up to; the number rolls as they change. */
@Composable
private fun PlanToBe(state: PlanBuilderUiState) {
    val form = state.form
    val locale = LocalConfiguration.current.locales[0]
    val longDay = DayOfWeek.of(form.longRunDay).getDisplayName(TextStyle.FULL, locale)
    val build = form.kind == PlanKind.BUILD
    StrideHero(
        modifier = Modifier.testTag("plan.builder.hero"),
        title = if (build) {
            stringResource(R.string.plan_builder_build_title)
        } else {
            stringResource(R.string.plan_builder_race_title, form.raceName(state.units), Format.day(form.raceDate))
        },
        supporting = stringResource(
            R.string.plan_builder_summary,
            pluralStringResource(R.plurals.plan_builder_runs, form.runDays, form.runDays),
            longDay,
            Format.day(state.startDate)
        ),
        number = {
            HeroLine(tag = stringResource(R.string.plan_builder_tag)) {
                HeroNumber(
                    value = "${state.weeks}",
                    unit = pluralStringResource(R.plurals.plan_weeks_unit, state.weeks),
                    size = HeroNumberSize.Metric
                )
            }
        }
    )
}

@Composable
private fun PlanForm.raceName(units: UnitSystem): String = when (distance) {
    RaceDistance.CUSTOM -> if (customDistance.isBlank()) {
        stringResource(R.string.plan_race_other_name)
    } else {
        "${customDistance.trim()} ${Format.distanceUnit(units)}"
    }

    else -> stringResource(RACE_DISTANCES.first { it.first == distance }.second)
}

/** The tile for "no race" is not a distance, so the grid's values are the form's kind and distance together. */
private data class Target(val kind: PlanKind, val distance: RaceDistance?)

@Composable
private fun GoalCard(state: PlanBuilderUiState, actions: PlanBuilderActions) {
    val units = state.units
    val races = RACE_DISTANCES.map { (distance, name) ->
        Choice(
            value = Target(PlanKind.RACE, distance),
            title = stringResource(if (distance == RaceDistance.HALF) R.string.plan_race_half else name),
            supporting = Format.distanceWithUnit(raceDistanceM(distance), units, 1),
            tag = "plan.goal.${distance.wire}"
        )
    }
    val other = Choice(
        value = Target(PlanKind.RACE, RaceDistance.CUSTOM),
        title = stringResource(R.string.plan_race_other),
        supporting = stringResource(R.string.plan_race_other_hint),
        tag = "plan.goal.custom"
    )
    val none = Choice(
        value = Target(PlanKind.BUILD, null),
        title = stringResource(R.string.plan_no_race),
        supporting = stringResource(R.string.plan_no_race_hint),
        tag = "plan.goal.none"
    )
    val form = state.form
    val selected = if (form.kind == PlanKind.BUILD) none.value else Target(PlanKind.RACE, form.distance)
    val large = LocalDensity.current.fontScale >= LARGE_FONT
    StrideCard(title = stringResource(R.string.plan_goal_question)) {
        ChoiceTiles(
            choices = races + other + none,
            selected = selected,
            onSelect = { t -> t.distance?.let(actions.onDistance) ?: actions.onKind(t.kind) },
            columns = if (large) 2 else 3
        )
        if (form.kind == PlanKind.RACE && form.distance == RaceDistance.CUSTOM) {
            OutlinedTextField(
                value = form.customDistance,
                onValueChange = actions.onCustomDistance,
                label = { Text(stringResource(R.string.plan_custom_distance)) },
                suffix = { Text(isolated(Format.distanceUnit(units))) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                modifier = Modifier.fillMaxWidth().testTag("plan.customDistance")
            )
        }
    }
}

private const val LARGE_FONT = 1.3f

@Composable
private fun RaceCard(state: PlanBuilderUiState, actions: PlanBuilderActions) {
    var pickDate by rememberSaveable { mutableStateOf(false) }
    val form = state.form
    StrideCard(title = stringResource(R.string.plan_race_question)) {
        OpenRow(
            title = Format.dayWithYear(form.raceDate),
            supporting = stringResource(R.string.plan_race_date_hint),
            icon = StrideIcon.Calendar.vector,
            onClick = { pickDate = true },
            modifier = Modifier.testTag("plan.raceDate")
        )
        OutlinedTextField(
            value = form.goalTime,
            onValueChange = actions.onGoalTime,
            label = { Text(stringResource(R.string.plan_goal_time)) },
            placeholder = { Text(stringResource(R.string.plan_goal_time_placeholder)) },
            supportingText = { Text(stringResource(R.string.plan_goal_time_hint)) },
            singleLine = true,
            keyboardOptions = GoalTimeKeyboardOptions,
            modifier = Modifier.fillMaxWidth().testTag("plan.goalTime")
        )
    }
    if (pickDate) {
        PlanDatePicker(
            initial = form.raceDate,
            earliest = state.earliestRaceDate,
            onPick = {
                pickDate = false
                actions.onRaceDate(it)
            },
            onDismiss = { pickDate = false }
        )
    }
}

/**
 * The goal time is typed as h:mm:ss, and number keypads have no ':' (#915): a text keyboard without autocorrect.
 * The goal-time parser still rejects anything but digits and colons.
 */
internal val GoalTimeKeyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii, autoCorrectEnabled = false)

/** A fitness build's length (MVP-026). */
@Composable
private fun LengthCard(state: PlanBuilderUiState, actions: PlanBuilderActions) {
    val weeks = state.form.buildWeeks
    StrideCard(title = stringResource(R.string.plan_build_length), subtitle = stringResource(R.string.plan_build_intro)) {
        Stepper(
            text = pluralStringResource(R.plurals.plan_build_weeks, weeks, weeks),
            less = stringResource(R.string.plan_build_fewer_weeks),
            more = stringResource(R.string.plan_build_more_weeks),
            onLess = { actions.onBuildWeeks(weeks - 1) }.takeIf { weeks > BUILD_MIN_WEEKS },
            onMore = { actions.onBuildWeeks(weeks + 1) }.takeIf { weeks < BUILD_MAX_WEEKS }
        )
    }
}

/** When the athlete can run (PLAN-050), and the recent running the plan starts from (MVP-025). */
@Composable
private fun WeekCard(state: PlanBuilderUiState, actions: PlanBuilderActions) {
    StrideCard(title = stringResource(R.string.plan_week_question), subtitle = state.seed.words()) {
        FieldLabel(stringResource(R.string.plan_run_days))
        RunDaysPicker(selected = state.form.runDays, onSelect = actions.onRunDays, range = MIN_RUN_DAYS..MAX_RUN_DAYS)
        FieldLabel(stringResource(R.string.plan_long_run_day))
        WeekdayPicker(selected = state.form.longRunDay, onSelect = actions.onLongRunDay)
        MutedText(stringResource(R.string.plan_availability_hint))
    }
}

/**
 * The switch for longer marathon long runs (#1219), after the choices that decide whether they fit. It stays off, and says
 * why, when they do not.
 */
@Composable
private fun LongRunsCard(longRuns: LongRunSwitch, asked: Boolean, onChange: (Boolean) -> Unit) {
    StrideCard {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .toggleable(value = longRuns.on, enabled = longRuns.available, role = Role.Switch, onValueChange = onChange)
                // The switch the runner turned on went off again: say so.
                .semantics { if (asked && !longRuns.available) liveRegion = LiveRegionMode.Polite }
                .testTag(PLAN_LONG_RUNS_TAG),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Icon(StrideIcon.RoadHorizon.vector, contentDescription = null, modifier = Modifier.size(24.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(text = isolated(longRuns.title), style = MaterialTheme.typography.titleSmall)
                Text(text = isolated(longRuns.detail), style = MaterialTheme.typography.bodyMedium)
            }
            Switch(checked = longRuns.on, onCheckedChange = null, enabled = longRuns.available)
        }
        MutedText(longRuns.needs)
    }
}

@Composable
private fun FitnessSeed?.words(): String = if (this == null) {
    stringResource(R.string.plan_build_no_seed)
} else {
    stringResource(
        R.string.plan_build_seed,
        Format.durationShort(weeklyMinutes * SECONDS_PER_MINUTE),
        Format.durationShort(longestRunMin * SECONDS_PER_MINUTE)
    )
}

private const val SECONDS_PER_MINUTE = 60.0

/** A plan is stored but cannot be read: say so, offer its text, and point at the form below to build a new one. */
@Composable
private fun UnreadablePlanCard(reason: UnreadablePlanReason, onSaveCopy: () -> Unit, modifier: Modifier = Modifier) {
    StrideCard(modifier = modifier.testTag(PLAN_UNREADABLE_TAG), title = stringResource(R.string.plan_unreadable_title)) {
        Text(
            text = isolated(
                stringResource(
                    when (reason) {
                        UnreadablePlanReason.DAMAGED_FILE -> R.string.plan_unreadable_damaged
                        UnreadablePlanReason.UNDECODABLE -> R.string.plan_unreadable_undecodable
                        UnreadablePlanReason.FAILS_GUARDRAILS -> R.string.plan_unreadable_guardrails
                    }
                )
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
private fun ReplaceDialog(onDismiss: () -> Unit, onReplace: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        // A window of its own: its tags are resource ids only when it says so too.
        modifier = Modifier.semantics { testTagsAsResourceId = true },
        title = { Text(stringResource(R.string.plan_replace_title)) },
        text = { Text(stringResource(R.string.plan_replace_text)) },
        confirmButton = {
            StrideTextButton(
                text = stringResource(R.string.plan_replace_confirm),
                onClick = onReplace,
                modifier = Modifier.testTag(PLAN_REPLACE_CONFIRM_TAG)
            )
        },
        dismissButton = { StrideTextButton(text = stringResource(CoreUiR.string.common_cancel), onClick = onDismiss) }
    )
}

/** The plan broke a training limit even after easing: nothing was saved, and what to change. */
@Composable
private fun RefusedCard(reasons: List<String>, modifier: Modifier = Modifier) {
    StrideCard(modifier = modifier.testTag("plan.refused"), title = stringResource(R.string.plan_not_saved)) {
        reasons.forEach { Text(text = isolated(it), style = MaterialTheme.typography.bodyMedium) }
        Text(
            text = stringResource(R.string.plan_not_saved_hint),
            style = MaterialTheme.typography.bodyMedium,
            color = StrideTheme.colors.warning
        )
    }
}
