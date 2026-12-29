package org.stride.feature.plan

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Forum
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.unit.dp
import org.stride.core.designsystem.component.ErrorState
import org.stride.core.designsystem.component.SegmentedSwitch
import org.stride.core.designsystem.component.SkeletonScreen
import org.stride.core.designsystem.component.StrideCard
import org.stride.core.designsystem.component.StrideLargeTopAppBar
import org.stride.core.designsystem.component.StrideTextButton
import org.stride.core.designsystem.component.isolated
import org.stride.core.designsystem.component.rememberStrideTopBarScroll
import org.stride.core.model.CheckInSymptom
import org.stride.core.science.coach.IllnessKind
import org.stride.core.science.model.PlanKind
import org.stride.core.science.model.PlanProgressAction
import org.stride.core.science.model.RaceDistance
import org.stride.core.science.model.TrainingPlan
import org.stride.core.ui.Format
import org.stride.core.ui.LocalUnitSystem
import org.stride.core.ui.R as CoreUiR
import org.stride.core.ui.TestTags
import org.stride.core.ui.checkin.CheckInHeld
import org.stride.core.ui.checkin.CheckInHoldActions
import org.stride.core.ui.checkin.CheckInHoldCard
import org.stride.core.ui.checkin.CheckInSheet
import org.stride.core.ui.checkin.PainHoldActions
import org.stride.core.ui.checkin.PainHoldCard
import org.stride.core.ui.checkin.SavedAnswers
import org.stride.core.ui.listContentPadding

/** Callbacks of the plan screen, bundled to keep signatures short. */
data class PlanActions(
    val onRetry: () -> Unit = {},
    /** Open the session at an index on a date (YYYY-MM-DD). */
    val onOpenSession: (String, Int) -> Unit = { _, _ -> },
    val onOpenRace: () -> Unit = {},
    /** Open the page that changes the plan. */
    val onEdit: () -> Unit = {},
    /** Open the coach about the plan. */
    val onAskCoach: () -> Unit = {},
    /** PLAN-067: share the plan as an `.ics` file. */
    val onShareCalendar: () -> Unit = {},
    val onDelete: () -> Unit = {},
    /** "Why this pace?" and friends (PLAN-066): open the bundled methods page at an anchor. */
    val onWhy: (MethodsAnchor) -> Unit = {},
    /** PLAN-064: mark session `<date>.<index>` done, skipped or unlinked. */
    val onMark: (String, PlanProgressAction) -> Unit = { _, _ -> },
    /** PLAN-064: rebuild the rest of the plan from today. */
    val onReplan: () -> Unit = {},
    /** PLAN-064: restore the previous version. */
    val onUndo: () -> Unit = {},
    /** PLAN-064: open or close the illness check-in. */
    val onCheckInOpen: (Boolean) -> Unit = {},
    /** PLAN-064: run the illness check-in for an answer. */
    val onCheckIn: (CheckInSymptom) -> Unit = {},
    /** What the check-in's hold card offers. */
    val hold: CheckInHoldActions = CheckInHoldActions({}, {}, {}, {}),
    /** What the kept pain answer's card offers. */
    val pain: PainHoldActions = PainHoldActions(),
    val onDeleteAnswers: () -> Unit = {},
    /** Open or close the list of what was changed to keep the plan safe. */
    val onSafety: (Boolean) -> Unit = {}
)

/** The plan's three pages. */
internal enum class PlanSegment(val label: Int, val tag: String) {
    WEEK(R.string.plan_segment_week, "plan.segment.week"),
    SEASON(R.string.plan_segment_season, "plan.segment.season"),
    PACES(R.string.plan_segment_paces, "plan.segment.paces")
}

/** The saved plan: this week, the season and the paces, with the plan's own actions in the top bar. */
@Composable
internal fun PlanScreen(
    state: PlanUiState,
    paces: PlanPacesUiState,
    actions: PlanActions,
    paceActions: PaceActions,
    modifier: Modifier = Modifier,
    snackbarHostState: SnackbarHostState = remember { SnackbarHostState() },
    initialSegment: PlanSegment = PlanSegment.WEEK,
    safetyOpen: Boolean = false
) {
    var confirmDelete by rememberSaveable { mutableStateOf(false) }
    var segment by rememberSaveable { mutableStateOf(initialSegment) }
    // The week picked by hand; a new plan, and a new day, go back to the week that matters.
    var pickedWeek by rememberSaveable(state.plan?.id, state.openWeek) { mutableStateOf<Int?>(null) }
    val bar = rememberStrideTopBarScroll()
    CompositionLocalProvider(LocalUnitSystem provides state.units) {
        Scaffold(
            modifier = modifier.testTag(TestTags.PLAN_SCREEN).nestedScroll(bar.nestedScrollConnection),
            snackbarHost = { SnackbarHost(snackbarHostState, modifier = Modifier.testTag(TestTags.PLAN_MESSAGE)) },
            topBar = {
                StrideLargeTopAppBar(
                    title = state.plan?.let { planName(it) } ?: stringResource(R.string.plan_title),
                    subtitle = state.plan?.takeIf { !state.paused }?.let { planLine(it, raceHeld = state.countdown?.held == true) },
                    scrollBehavior = bar,
                    actions = { if (state.plan != null) PlanBarActions(actions, state.paused, onDelete = { confirmDelete = true }) }
                )
            }
        ) { padding ->
            when {
                state.loadFailed -> ErrorState(
                    title = stringResource(CoreUiR.string.load_error_title),
                    message = stringResource(CoreUiR.string.load_error_message),
                    onRetry = actions.onRetry,
                    modifier = Modifier.padding(padding)
                )

                state.paused -> PausedPage(state, actions, Modifier.padding(padding))

                state.isLoading || state.plan == null -> SkeletonScreen(modifier = Modifier.padding(padding))

                else -> Column(modifier = Modifier.fillMaxSize().padding(padding)) {
                    SegmentedSwitch(
                        options = PlanSegment.entries,
                        selected = segment,
                        onSelect = { segment = it },
                        label = { stringResource(it.label) },
                        optionTag = { it.tag },
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                    )
                    when (segment) {
                        PlanSegment.WEEK -> PlanWeekPage(
                            state = state,
                            weekNumber = pickedWeek ?: state.openWeek,
                            onWeek = { pickedWeek = it },
                            actions = actions
                        )

                        PlanSegment.SEASON -> PlanSeasonPage(
                            state = state,
                            onOpenWeek = {
                                pickedWeek = it
                                segment = PlanSegment.WEEK
                            },
                            onWhy = actions.onWhy,
                            onSafety = { actions.onSafety(true) }
                        )

                        PlanSegment.PACES -> PlanPacesPage(state = paces, actions = paceActions, onWhy = actions.onWhy)
                    }
                }
            }
            CheckInSheet(
                state = state.checkIn,
                onCheckIn = actions.onCheckIn,
                onDismiss = { actions.onCheckInOpen(false) },
                hold = state.hold.hold?.let {
                    CheckInHeld(state.hold.illness == IllnessKind.CARDIAC) { emergency -> HoldCard(state, actions, emergency) }
                },
                saved = state.hold.deletable?.let { SavedAnswers(it, actions.onDeleteAnswers) }
            )
            if (safetyOpen && !state.paused && state.safety.isNotEmpty()) {
                PlanSafetySheet(state.safety, onDismiss = { actions.onSafety(false) })
            }
            if (confirmDelete) {
                DeleteDialog(
                    onDismiss = { confirmDelete = false },
                    onDelete = {
                        confirmDelete = false
                        actions.onDelete()
                    }
                )
            }
        }
    }
}

/** What the check-in holds, why, how it ends, and what the runner can do about it. */
@Composable
internal fun HoldCard(state: PlanUiState, actions: PlanActions, emergency: Boolean = true) = CheckInHoldCard(
    hold = state.hold.hold,
    unreadable = state.hold.unreadable,
    canTakeBack = state.hold.canTakeBack,
    painToo = state.hold.painPhase != null,
    actions = actions.hold,
    emergency = emergency,
    unsaved = state.hold.unsaved
)

/** The kept pain answer: a new one is given on Today. A stop only a clinician ends stands alone. */
internal fun LazyListScope.painItem(state: PlanUiState, actions: PlanActions) {
    val pain = state.hold.pain?.takeIf { state.hold.illness != IllnessKind.CARDIAC } ?: return
    if (pain.unreadable || pain.hold != null) {
        item(key = "pain") {
            PainHoldCard(hold = pain.hold, unreadable = pain.unreadable, actions = actions.pain, unsaved = state.hold.painUnsaved)
        }
    }
}

/** The cards of the kept answers that are asked for, the one that holds more first. */
internal fun LazyListScope.holdItems(state: PlanUiState, actions: PlanActions, illness: Boolean, pain: Boolean) {
    val painFirst = state.hold.painHoldsMore
    if (pain && painFirst) painItem(state, actions)
    if (illness) item(key = "hold") { HoldCard(state, actions) }
    if (pain && !painFirst) painItem(state, actions)
}

/** A check-in has stopped training: what stopped it and what ends it, and no target, date or workout of the plan. */
@Composable
private fun PausedPage(state: PlanUiState, actions: PlanActions, modifier: Modifier = Modifier) {
    LazyColumn(
        modifier = modifier.fillMaxSize().testTag("plan.paused"),
        contentPadding = listContentPadding(),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        holdItems(state, actions, illness = state.hold.hold != null || state.hold.unreadable, pain = true)
        item(key = "waits") {
            StrideCard(title = stringResource(R.string.plan_paused_title)) {
                Text(
                    text = isolated(stringResource(if (state.plan == null) R.string.plan_paused_none else R.string.plan_paused_text)),
                    style = MaterialTheme.typography.bodyLarge
                )
            }
        }
    }
}

/** "10K plan", "12-week fitness plan". */
@Composable
private fun planName(plan: TrainingPlan): String = if (plan.kind == PlanKind.BUILD) {
    pluralStringResource(R.plurals.plan_name_build, plan.weeks.size, plan.weeks.size)
} else {
    stringResource(R.string.plan_name_race, raceName(plan))
}

/** The race's own name when it has one, else its distance. */
@Composable
internal fun raceName(plan: TrainingPlan): String {
    val goal = plan.goal
    val units = LocalUnitSystem.current
    return goal.name?.takeIf { it.isNotBlank() }
        ?: RACE_DISTANCES.firstOrNull { it.first == goal.distance }?.second?.let { stringResource(it) }
        ?: goal.customDistanceM?.takeIf { goal.distance == RaceDistance.CUSTOM }?.let { Format.distanceWithUnit(it, units, 1) }
        ?: stringResource(R.string.plan_race_other_name)
}

/** "Sat 15 Mar · goal 45:00", or how long a fitness plan runs. */
@Composable
private fun planLine(plan: TrainingPlan, raceHeld: Boolean): String? {
    if (plan.kind == PlanKind.BUILD) return plan.endDate?.let { stringResource(R.string.plan_until, Format.day(it)) }
    // A race a check-in holds has no time to chase.
    val goalTime = plan.goal.goalTimeSec?.takeIf { !raceHeld }?.let { stringResource(R.string.plan_goal, Format.duration(it)) }
    return listOfNotNull(plan.goal.date?.let { Format.day(it) }, goalTime).joinToString(" · ").ifEmpty { null }
}

@Composable
private fun PlanBarActions(actions: PlanActions, paused: Boolean, onDelete: () -> Unit) {
    var menu by rememberSaveable { mutableStateOf(false) }
    Row {
        if (!paused) {
            IconButton(onClick = actions.onAskCoach, modifier = Modifier.testTag("plan.coach")) {
                Icon(imageVector = Icons.Outlined.Forum, contentDescription = stringResource(R.string.plan_ask_coach))
            }
            IconButton(onClick = actions.onEdit, modifier = Modifier.testTag("plan.edit")) {
                Icon(imageVector = Icons.Outlined.Edit, contentDescription = stringResource(R.string.plan_edit))
            }
        }
        Box {
            IconButton(onClick = { menu = true }, modifier = Modifier.testTag("plan.more")) {
                Icon(imageVector = Icons.Outlined.MoreVert, contentDescription = stringResource(R.string.plan_more))
            }
            DropdownMenu(
                expanded = menu,
                onDismissRequest = { menu = false },
                // A window of its own: its tags are resource ids only when it says so too.
                modifier = Modifier.semantics { testTagsAsResourceId = true }
            ) {
                if (!paused) {
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.plan_add_to_calendar)) },
                        onClick = {
                            menu = false
                            actions.onShareCalendar()
                        },
                        modifier = Modifier.testTag("plan.calendar")
                    )
                }
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.plan_delete)) },
                    onClick = {
                        menu = false
                        onDelete()
                    },
                    modifier = Modifier.testTag(TestTags.PLAN_DELETE)
                )
            }
        }
    }
}

/** "Rebuild from today" when that puts moved runs back: said before, not after. */
@Composable
internal fun RebuildDialog(onDismiss: () -> Unit, onRebuild: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        // A window of its own: its tags are resource ids only when it says so too.
        modifier = Modifier.semantics { testTagsAsResourceId = true },
        title = { Text(stringResource(R.string.plan_rebuild_title)) },
        text = { Text(stringResource(R.string.plan_rebuild_text)) },
        confirmButton = {
            StrideTextButton(
                text = stringResource(R.string.plan_rebuild_confirm),
                onClick = onRebuild,
                modifier = Modifier.testTag("plan.replan.confirm")
            )
        },
        dismissButton = { StrideTextButton(text = stringResource(CoreUiR.string.common_cancel), onClick = onDismiss) }
    )
}

@Composable
private fun DeleteDialog(onDismiss: () -> Unit, onDelete: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        // A window of its own: its tags are resource ids only when it says so too.
        modifier = Modifier.semantics { testTagsAsResourceId = true },
        title = { Text(stringResource(R.string.plan_delete_title)) },
        text = { Text(stringResource(R.string.plan_delete_text)) },
        confirmButton = {
            StrideTextButton(
                text = stringResource(R.string.plan_delete_confirm),
                onClick = onDelete,
                modifier = Modifier.testTag(TestTags.PLAN_DELETE_CONFIRM)
            )
        },
        dismissButton = { StrideTextButton(text = stringResource(CoreUiR.string.common_cancel), onClick = onDismiss) }
    )
}
