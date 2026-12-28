package org.stride.feature.plan

import android.content.ActivityNotFoundException
import android.content.Context
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import org.stride.core.navigation.CoachRoute
import org.stride.core.navigation.LocalNavigator
import org.stride.core.navigation.MethodsRoute
import org.stride.core.navigation.PlanEditRoute
import org.stride.core.navigation.RaceRoute
import org.stride.core.navigation.SessionRoute
import org.stride.core.ui.Format
import org.stride.core.ui.R as CoreUiR
import org.stride.core.ui.checkin.CheckInHoldActions
import org.stride.core.ui.checkin.PainHoldActions

/** Suggested name of the saved copy; it can hold damaged text, so it is not named like an export. */
private const val UNREADABLE_COPY_FILE_NAME = "stride-plan-copy.json"

/**
 * The Plan tab: the saved plan, or the builder while there is none. The view models live side by side, so what the
 * builder says about a new plan still shows once the plan has taken its place.
 */
@Composable
fun PlanRoute(
    modifier: Modifier = Modifier,
    viewModel: PlanViewModel = hiltViewModel(),
    builder: PlanBuilderViewModel = hiltViewModel(),
    paces: PlanPacesViewModel = hiltViewModel()
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val builderState by builder.uiState.collectAsStateWithLifecycle()
    val pacesState by paces.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(viewModel, context) {
        // Launched apart, so a long snackbar never holds up the next effect.
        viewModel.effects.collect { launch { snackbar.show(it, context, viewModel) } }
    }
    var safetyOpen by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(builder, context) {
        builder.effects.collect { launch { snackbar.show(it, context, onSafety = { safetyOpen = true }) } }
    }
    LaunchedEffect(paces, context) {
        paces.effects.collect { launch { snackbar.show(it, context, paces, onRebuild = viewModel::replanNow) } }
    }
    val navigator = LocalNavigator.current
    val copyLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) builder.saveUnreadableCopy(uri)
    }
    val chooserTitle = stringResource(R.string.plan_calendar_chooser)
    if (state.building) {
        PlanBuilderScreen(
            state = builderState,
            actions = builder.actions(onSaveUnreadableCopy = { copyLauncher.launch(UNREADABLE_COPY_FILE_NAME) }),
            modifier = modifier,
            snackbarHostState = snackbar
        )
    } else {
        PlanScreen(
            state = state,
            paces = pacesState,
            actions = PlanActions(
                onRetry = viewModel::retry,
                onOpenSession = { date, index -> navigator.navigate(SessionRoute(date, index)) },
                onOpenRace = { navigator.navigate(RaceRoute) },
                onEdit = { navigator.navigate(PlanEditRoute) },
                onAskCoach = { navigator.navigate(CoachRoute(plan = true)) },
                onShareCalendar = { viewModel.shareCalendar(chooserTitle) },
                onDelete = viewModel::delete,
                onWhy = { anchor -> navigator.navigate(MethodsRoute(anchor.id)) },
                onMark = viewModel::mark,
                onReplan = viewModel::replanNow,
                onUndo = { viewModel.undo() },
                onCheckInOpen = viewModel::setCheckInOpen,
                onCheckIn = viewModel::checkIn,
                hold = CheckInHoldActions(
                    onCleared = viewModel::confirmCleared,
                    onTakeBack = viewModel::takeBackCheckIn,
                    onDelete = viewModel::deleteCheckIn,
                    onCheckIn = { viewModel.setCheckInOpen(true) },
                    onSave = viewModel::saveAnswers
                ),
                pain = PainHoldActions(viewModel::applyPain, viewModel::deletePain, onSave = viewModel::saveAnswers),
                onDeleteAnswers = viewModel::deleteAnswers,
                onSafety = { safetyOpen = it }
            ),
            paceActions = paces.actions(),
            modifier = modifier,
            snackbarHostState = snackbar,
            safetyOpen = safetyOpen
        )
    }
}

private fun PlanBuilderViewModel.actions(onSaveUnreadableCopy: () -> Unit) = PlanBuilderActions(
    onDistance = ::setDistance,
    onCustomDistance = ::setCustomDistance,
    onRaceDate = ::setRaceDate,
    onGoalTime = ::setGoalTime,
    onKind = ::setKind,
    onBuildWeeks = ::setBuildWeeks,
    onRunDays = ::setRunDays,
    onLongRunDay = ::setLongRunDay,
    onExtraLongRuns = ::setExtraLongRuns,
    onCreate = ::create,
    onReplaceConfirmed = ::confirmReplace,
    onReplaceDismissed = ::dismissReplace,
    onSaveUnreadableCopy = onSaveUnreadableCopy
)

private fun PlanPacesViewModel.actions() = PaceActions(
    onHeat = ::setHeatOn,
    onTemp = ::setTemp,
    onDewPoint = ::setDewPoint,
    onTrialOpen = ::openTrial,
    onTrialEdit = ::editTrial,
    onTrialSave = ::saveTrial,
    onTrialRemove = ::removeTrial,
    onTrialChange = ::changeTrial
)

/** Shows [message] with an action for as long as a long snackbar stays, and runs [onAction] when it is tapped. */
internal suspend fun SnackbarHostState.offer(message: String, action: String, onAction: () -> Unit) {
    val result = showSnackbar(message, actionLabel = action, duration = SnackbarDuration.Long)
    if (result == SnackbarResult.ActionPerformed) onAction()
}

private suspend fun SnackbarHostState.show(effect: PlanEffect, context: Context, viewModel: PlanViewModel) {
    val undo = context.getString(R.string.plan_undo)
    when (effect) {
        is PlanEffect.ShareCalendar -> try {
            context.startActivity(effect.intent)
        } catch (_: ActivityNotFoundException) {
            showSnackbar(context.getString(R.string.plan_calendar_error))
        }

        PlanEffect.CalendarExportFailed -> showSnackbar(context.getString(R.string.plan_calendar_error))

        is PlanEffect.Replanned -> offer(
            message = effect.from?.let { context.getString(R.string.plan_replanned_from, Format.day(it)) }
                ?: context.getString(R.string.plan_replanned),
            action = undo,
            onAction = { viewModel.undo(effect.revision) }
        )

        is PlanEffect.ReplanRefused -> showSnackbar(effect.message.resolve(context))

        PlanEffect.Undone -> showSnackbar(context.getString(R.string.plan_undone))

        PlanEffect.UndoneHeld -> showSnackbar(context.getString(R.string.plan_undone_held))

        is PlanEffect.UndoneLess -> showSnackbar(context.getString(undoneLess(effect.daysHeld), effect.why))

        is PlanEffect.UndoStays -> showSnackbar(context.getString(R.string.plan_undo_stays, effect.why))

        PlanEffect.UndoRefused -> showSnackbar(context.getString(R.string.plan_undo_refused))

        PlanEffect.HoldNotChanged -> showSnackbar(context.getString(CoreUiR.string.check_in_change_failed))

        PlanEffect.MarkFailed -> showSnackbar(context.getString(R.string.plan_mark_failed))

        PlanEffect.Deleted -> offer(context.getString(R.string.plan_deleted), undo, viewModel::restore)

        is PlanEffect.Restored -> showSnackbar(context.getString(if (effect.ok) R.string.plan_restored else R.string.plan_restore_failed))
    }
}

internal suspend fun SnackbarHostState.show(effect: PlanBuilderEffect, context: Context, onSafety: () -> Unit) {
    when (effect) {
        is PlanBuilderEffect.Created -> {
            val message = when {
                effect.withoutLongRuns -> R.string.plan_created_normal_long_runs
                effect.changed -> R.string.plan_created_changed
                else -> R.string.plan_created
            }
            if (effect.changed) {
                offer(context.getString(message), context.getString(R.string.plan_created_see), onSafety)
            } else {
                showSnackbar(context.getString(message))
            }
        }

        is PlanBuilderEffect.UnreadableCopySaved -> showSnackbar(
            context.getString(if (effect.ok) R.string.plan_unreadable_saved else R.string.plan_unreadable_save_failed)
        )
    }
}

private suspend fun SnackbarHostState.show(
    effect: PlanPacesEffect,
    context: Context,
    viewModel: PlanPacesViewModel,
    onRebuild: () -> Unit
) {
    when (effect) {
        PlanPacesEffect.TrialSaved -> offer(
            context.getString(R.string.plan_trial_saved),
            context.getString(R.string.plan_trial_saved_rebuild),
            onRebuild
        )

        is PlanPacesEffect.TrialChanged -> offer(
            context.getString(R.string.plan_trial_changed),
            context.getString(R.string.plan_undo)
        ) { viewModel.undoChange(effect.from, effect.to) }

        is PlanPacesEffect.TrialRemoved -> offer(
            context.getString(R.string.plan_trial_removed),
            context.getString(R.string.plan_undo)
        ) { viewModel.restoreTrial(effect.trial) }

        PlanPacesEffect.Failed -> showSnackbar(context.getString(R.string.plan_trial_error_save))
    }
}
