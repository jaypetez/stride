package org.stride.feature.session

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.ContentCut
import androidx.compose.material.icons.outlined.EditCalendar
import androidx.compose.material.icons.outlined.Forum
import androidx.compose.material.icons.outlined.Restaurant
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.stride.core.designsystem.component.ActionTile
import org.stride.core.designsystem.component.EmptyState
import org.stride.core.designsystem.component.ErrorState
import org.stride.core.designsystem.component.HeroButton
import org.stride.core.designsystem.component.HeroNumber
import org.stride.core.designsystem.component.SkeletonScreen
import org.stride.core.designsystem.component.StrideHero
import org.stride.core.designsystem.component.StrideLargeTopAppBar
import org.stride.core.designsystem.component.StrideOutlinedButton
import org.stride.core.designsystem.component.rememberStrideTopBarScroll
import org.stride.core.designsystem.theme.HeroTone
import org.stride.core.designsystem.theme.rememberStrideHaptics
import org.stride.core.designsystem.theme.strideSharedBounds
import org.stride.core.model.UnitSystem
import org.stride.core.navigation.ActivityDetailRoute
import org.stride.core.navigation.CoachRoute
import org.stride.core.navigation.FuelRoute
import org.stride.core.navigation.LocalNavigator
import org.stride.core.navigation.PlanRoute
import org.stride.core.science.model.PlanProgressAction
import org.stride.core.science.model.PlanSessionStatus
import org.stride.core.science.model.WorkoutType
import org.stride.core.shared.session.SessionScreenModel
import org.stride.core.shared.session.SessionScreenState
import org.stride.core.shared.session.SessionSource
import org.stride.core.shared.today.TodaySessionView
import org.stride.core.ui.Format
import org.stride.core.ui.R as CoreUiR
import org.stride.core.ui.listContentPadding
import org.stride.core.ui.session.SessionBars
import org.stride.core.ui.session.SessionKeys
import org.stride.core.ui.watch.SendToWatchButton

/** Everything the session page can do. */
class SessionActions(
    val onBack: () -> Unit = {},
    val onRetry: () -> Unit = {},
    val onMark: (key: String, action: PlanProgressAction) -> Unit = { _, _ -> },
    val onOpenRun: (Long) -> Unit = {},
    val onOpenPlan: () -> Unit = {},
    val onEdit: (SessionEditKind) -> Unit = {},
    val edit: SessionEditActions = SessionEditActions(),
    val onOpenFuel: () -> Unit = {},
    val onOpenCoach: () -> Unit = {}
)

@Composable
fun SessionFlow(
    date: String,
    index: Int,
    modifier: Modifier = Modifier,
    viewModel: SessionViewModel = hiltViewModel<SessionViewModel, SessionViewModel.Factory>(
        key = "session-$date-$index",
        creationCallback = { it.create(date, index) }
    )
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val navigator = LocalNavigator.current
    val snackbar = remember { SnackbarHostState() }
    val haptics = rememberStrideHaptics()
    val resources = LocalResources.current
    LaunchedEffect(viewModel) {
        viewModel.effects.collect { effect ->
            val refused = when (effect) {
                SessionEffect.Failed, SessionEffect.PlanChanged, SessionEffect.UndoRefused, is SessionEffect.UndoStays -> true
                else -> false
            }
            if (refused) haptics.reject() else haptics.confirm()
            val edited = effect as? SessionEffect.Edited
            val answer = snackbar.showSnackbar(
                message = when (effect) {
                    is SessionEffect.Edited -> effect.title
                    is SessionEffect.UndoneLess -> resources.getString(effect.message, effect.why)
                    is SessionEffect.UndoStays -> resources.getString(effect.message, effect.why)
                    else -> resources.getString(effect.message)
                },
                actionLabel = if (edited != null) resources.getString(R.string.session_undo) else null,
                duration = if (edited != null) SnackbarDuration.Long else SnackbarDuration.Short
            )
            if (edited != null && answer == SnackbarResult.ActionPerformed) viewModel.undoEdit(edited)
        }
    }
    SessionScreen(
        date = state.date ?: date,
        index = index,
        state = state,
        snackbar = snackbar,
        actions = SessionActions(
            onBack = { navigator.goBack() },
            onRetry = viewModel::retry,
            onMark = viewModel::mark,
            onOpenRun = { navigator.navigate(ActivityDetailRoute(it)) },
            onOpenPlan = { navigator.navigate(PlanRoute) },
            onEdit = viewModel::openEdit,
            edit = SessionEditActions(
                onClose = viewModel::closeEdit,
                onMoveTo = viewModel::previewMove,
                onShorten = viewModel::previewShorter,
                onApply = viewModel::applyEdit,
                onAlternative = viewModel::previewAlternative
            ),
            onOpenFuel = { navigator.navigate(FuelRoute) },
            onOpenCoach = { navigator.navigate(CoachRoute(sessionDate = state.date ?: date)) }
        ),
        modifier = modifier
    )
}

@get:StringRes
private val SessionEffect.message: Int
    get() = when (this) {
        SessionEffect.Done -> R.string.session_marked_done
        SessionEffect.Skipped -> R.string.session_marked_skipped
        SessionEffect.Cleared -> R.string.session_marked_cleared
        is SessionEffect.Edited -> R.string.session_edited
        SessionEffect.Undone -> R.string.session_undone
        SessionEffect.UndoneHeld -> R.string.session_undone_held
        is SessionEffect.UndoneLess -> if (daysHeld) R.string.session_undone_less_held else R.string.session_undone_less
        is SessionEffect.UndoStays -> R.string.session_undo_stays
        SessionEffect.UndoRefused -> R.string.session_undo_refused
        SessionEffect.PlanChanged -> R.string.session_plan_changed
        SessionEffect.Failed -> R.string.session_mark_failed
    }

/** The session page (RVP-022): what to run, step by step, why, and what to do with it. After a safety stop, only the stop. */
@Composable
fun SessionScreen(
    date: String,
    index: Int,
    state: SessionUiState,
    modifier: Modifier = Modifier,
    actions: SessionActions = SessionActions(),
    snackbar: SnackbarHostState = remember { SnackbarHostState() }
) {
    val scroll = rememberStrideTopBarScroll()
    Scaffold(
        modifier = modifier.nestedScroll(scroll.nestedScrollConnection),
        topBar = {
            StrideLargeTopAppBar(
                title = stringResource(R.string.session_title),
                subtitle = Format.day(date),
                onBack = actions.onBack,
                scrollBehavior = scroll
            )
        },
        snackbarHost = { SnackbarHost(snackbar) }
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .then(if (state.screen != null) Modifier.testTag(SESSION_PAGE_TAG) else Modifier),
            // The skeleton brings its own margins.
            contentPadding = if (state.screen == null && !state.loadFailed) PaddingValues() else listContentPadding(),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            val screen = state.screen
            when {
                state.loadFailed -> item(key = "error") {
                    ErrorState(
                        title = stringResource(CoreUiR.string.load_error_title),
                        message = stringResource(CoreUiR.string.load_error_message),
                        onRetry = actions.onRetry
                    )
                }

                screen == null -> item(key = "loading") { SkeletonScreen(label = stringResource(R.string.session_loading)) }

                screen is SessionScreenState.Halted -> item(key = "stop") { StopHero(screen.messages) }

                screen is SessionScreenState.Waiting -> item(key = "waiting") {
                    StrideHero(
                        tone = HeroTone.Calm,
                        title = stringResource(R.string.session_waiting_title),
                        supporting = stringResource(R.string.session_waiting_message)
                    )
                }

                screen is SessionScreenState.None -> item(key = "none") {
                    EmptyState(
                        title = stringResource(R.string.session_none_title),
                        message = screen.reason ?: stringResource(R.string.session_none_message),
                        actionLabel = stringResource(R.string.session_open_plan),
                        onAction = actions.onOpenPlan
                    )
                }

                screen is SessionScreenState.Session -> sessionItems(screen.model, index, state.units == UnitSystem.IMPERIAL, actions)
            }
        }
        val model = (state.screen as? SessionScreenState.Session)?.model
        if (state.edit != null && model != null) SessionEditSheet(state.edit, model, actions.edit)
    }
}

private fun LazyListScope.sessionItems(model: SessionScreenModel, index: Int, imperial: Boolean, actions: SessionActions) {
    item(key = "hero") { SessionHero(model, index, actions) }
    item(key = "actions") { SecondActions(model, actions) }
    if (model.detail.steps.isNotEmpty()) item(key = "steps") { StepsCard(model.detail.steps) }
    // A held race: the hero says not to race, and what a race is for would say how to start it.
    val heldRace = model.isHeldRace
    if (!heldRace) item(key = "why") { WhyCard(model) }
    // Only for a run still to come: heat after the fact changes nothing.
    val open = !model.session.done && (model.status == null || model.status == PlanSessionStatus.MISSED)
    if (open && !model.isPast && model.session.session.targetPaceSecPerKm != null) {
        item(key = "heat") { HeatCard(model.session.session, imperial) }
    }
    if (model.needsFuel && open && !heldRace) {
        item(key = "fuel") {
            ActionTile(
                title = stringResource(R.string.session_fuel),
                subtitle = stringResource(R.string.session_fuel_hint),
                icon = Icons.Outlined.Restaurant,
                onClick = actions.onOpenFuel,
                modifier = Modifier.fillMaxWidth().testTag("session.fuel")
            )
        }
    }
    if (model.moveDays.isNotEmpty() || model.shorterMinutes.isNotEmpty()) {
        item(key = "change") {
            Row(modifier = Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                if (model.moveDays.isNotEmpty()) {
                    ActionTile(
                        title = stringResource(R.string.session_move),
                        subtitle = stringResource(R.string.session_move_tile_hint),
                        icon = Icons.Outlined.EditCalendar,
                        onClick = { actions.onEdit(SessionEditKind.MOVE) },
                        modifier = Modifier.weight(1f).fillMaxHeight().testTag("session.move")
                    )
                }
                if (model.shorterMinutes.isNotEmpty()) {
                    ActionTile(
                        title = stringResource(R.string.session_shorten),
                        subtitle = stringResource(R.string.session_shorten_tile_hint),
                        icon = Icons.Outlined.ContentCut,
                        onClick = { actions.onEdit(SessionEditKind.SHORTEN) },
                        modifier = Modifier.weight(1f).fillMaxHeight().testTag("session.shorten")
                    )
                }
            }
        }
    }
    item(key = "coach") {
        ActionTile(
            title = stringResource(R.string.session_coach),
            subtitle = stringResource(R.string.session_coach_hint),
            icon = Icons.Outlined.Forum,
            onClick = actions.onOpenCoach,
            modifier = Modifier.fillMaxWidth().testTag("session.coach")
        )
    }
}

@StringRes
private fun tag(model: SessionScreenModel): Int = when (model.status) {
    PlanSessionStatus.COMPLETED -> R.string.session_tag_done

    PlanSessionStatus.PARTIAL -> R.string.session_tag_partial

    PlanSessionStatus.SKIPPED -> R.string.session_tag_skipped

    PlanSessionStatus.MISSED -> R.string.session_tag_missed

    null -> when {
        // Run in a week too long ago to know more: "Planned" would be wrong, and "Done" or "Partly done" a guess.
        model.session.done -> R.string.session_tag_run

        model.change != null -> R.string.session_tag_changed

        model.session.session.type == WorkoutType.RACE -> R.string.session_tag_race

        model.source == SessionSource.SUGGESTION -> R.string.session_tag_suggested

        model.isToday -> R.string.session_tag_today

        else -> R.string.session_tag_planned
    }
}

@Composable
private fun SessionHero(model: SessionScreenModel, index: Int, actions: SessionActions) {
    val s = model.session
    val change = model.change
    val run = s.runId
    val key = model.key
    val done = s.done
    // As on Today: a day without the race.
    val rest = model.isHeldRace
    val title = change?.word?.takeIf { rest } ?: s.title
    StrideHero(
        modifier = Modifier.testTag("session.hero").strideSharedBounds(SessionKeys.hero(model.date, index)),
        tone = when {
            rest -> HeroTone.Calm
            change != null -> HeroTone.Caution
            model.status == PlanSessionStatus.SKIPPED || model.status == PlanSessionStatus.MISSED -> HeroTone.Calm
            else -> HeroTone.Go
        },
        tag = stringResource(tag(model)),
        title = title,
        supporting = supporting(s, done),
        number = when {
            rest -> {
                { HeroNumber(value = stringResource(R.string.session_rest_word)) }
            }

            else -> s.number?.let { n -> { HeroNumber(value = n, unit = s.unit) } }
        },
        visual = s.steps.takeIf { it.isNotEmpty() }?.let { steps -> { SessionBars(steps, spoken = s.description, height = 72.dp) } },
        actions = when {
            done && run != null -> {
                {
                    HeroButton(
                        stringResource(R.string.session_see_run),
                        onClick = { actions.onOpenRun(run) },
                        modifier = Modifier.testTag("session.run")
                    )
                }
            }

            key != null && !done && model.status != PlanSessionStatus.SKIPPED && (model.isToday || model.isPast) -> {
                {
                    HeroButton(
                        stringResource(R.string.session_done),
                        onClick = { actions.onMark(key, PlanProgressAction.DONE) },
                        leadingIcon = Icons.Outlined.Check,
                        modifier = Modifier.testTag(DONE_TAG)
                    )
                    HeroButton(
                        stringResource(R.string.session_skip),
                        onClick = { actions.onMark(key, PlanProgressAction.SKIPPED) },
                        quiet = true,
                        modifier = Modifier.testTag(SKIP_TAG)
                    )
                }
            }

            else -> null
        },
        content = change?.let { { ChangeLine(it, title) } }
    )
}

@Composable
private fun supporting(session: TodaySessionView, done: Boolean): String? {
    val time = session.durationText
    val pace = session.paceText
    val work = session.workText
    return when {
        done -> listOfNotNull(time, pace).joinToString(", ").ifEmpty { null }
        time != null && pace != null && work != null -> stringResource(R.string.session_supporting_work, time, work, pace)
        time != null && pace != null -> stringResource(R.string.session_supporting, time, pace)
        time != null -> stringResource(R.string.session_supporting_time, time)
        pace != null -> stringResource(R.string.session_supporting_pace, pace)
        else -> null
    }
}

/** Send to watch while the run is still to come; clear a mark; skip a session ahead. Empty when none applies. */
@Composable
private fun SecondActions(model: SessionScreenModel, actions: SessionActions) {
    val key = model.key
    val open = model.status == null && !model.isPast
    FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (open && model.canSend) SendToWatchButton(model.session.session, model.date)
        if (key != null && open && !model.isToday) {
            StrideOutlinedButton(
                text = stringResource(R.string.session_skip),
                onClick = { actions.onMark(key, PlanProgressAction.SKIPPED) },
                modifier = Modifier.testTag(SKIP_TAG)
            )
        }
        val marked = model.status != null && model.status != PlanSessionStatus.MISSED
        if (key != null && (marked || model.session.runId != null)) {
            StrideOutlinedButton(
                text = stringResource(R.string.session_clear),
                onClick = { actions.onMark(key, PlanProgressAction.UNLINK) },
                modifier = Modifier.testTag(CLEAR_TAG)
            )
        }
    }
}

@Composable
private fun StopHero(messages: List<String>) {
    StrideHero(
        modifier = Modifier.testTag("session.stop").semantics { liveRegion = LiveRegionMode.Assertive },
        tone = HeroTone.Stop,
        tag = stringResource(R.string.session_tag_stop),
        title = stringResource(CoreUiR.string.checkin_stop_title),
        content = {
            Text(text = stringResource(CoreUiR.string.checkin_emergency), style = MaterialTheme.typography.titleMedium)
            messages.forEach { Text(text = it, style = MaterialTheme.typography.bodyLarge) }
        }
    )
}

internal const val SESSION_PAGE_TAG = "session.page"
internal const val DONE_TAG = "session.done"
internal const val SKIP_TAG = "session.skip"
internal const val CLEAR_TAG = "session.clear"
