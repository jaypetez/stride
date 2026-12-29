package org.stride.feature.today

import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.FitnessCenter
import androidx.compose.material.icons.outlined.Forum
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.stride.core.data.plan.CheckInHoldState
import org.stride.core.data.strength.StrengthToday
import org.stride.core.designsystem.component.ActionTile
import org.stride.core.designsystem.component.EmptyState
import org.stride.core.designsystem.component.ErrorState
import org.stride.core.designsystem.component.SectionHeader
import org.stride.core.designsystem.component.SkeletonScreen
import org.stride.core.designsystem.component.StrideCard
import org.stride.core.designsystem.component.StrideLargeTopAppBar
import org.stride.core.designsystem.component.StridePullToRefresh
import org.stride.core.designsystem.component.rememberStrideTopBarScroll
import org.stride.core.designsystem.icon.StrideIcon
import org.stride.core.designsystem.icon.vector
import org.stride.core.model.CheckInSymptom
import org.stride.core.navigation.ActivityDetailRoute
import org.stride.core.navigation.CoachRoute
import org.stride.core.navigation.ConnectGarminRoute
import org.stride.core.navigation.LocalNavigator
import org.stride.core.navigation.MetricDetailRoute
import org.stride.core.navigation.PlanEditRoute
import org.stride.core.navigation.PlanRoute
import org.stride.core.navigation.ReadinessRoute
import org.stride.core.navigation.SessionRoute
import org.stride.core.navigation.StrengthRoute
import org.stride.core.navigation.WeekRoute
import org.stride.core.science.coach.IllnessKind
import org.stride.core.science.plan.PainReport
import org.stride.core.science.strength.StrengthStatus
import org.stride.core.science.strength.StrengthTiming
import org.stride.core.shared.today.CheckInPhase
import org.stride.core.shared.widget.RaceCountdown
import org.stride.core.ui.Format
import org.stride.core.ui.LocalUnitSystem
import org.stride.core.ui.R as CoreUiR
import org.stride.core.ui.ScrollToTopOnReselect
import org.stride.core.ui.TestTags
import org.stride.core.ui.checkin.BodyCheckIn
import org.stride.core.ui.checkin.CheckInHeld
import org.stride.core.ui.checkin.CheckInHoldActions
import org.stride.core.ui.checkin.CheckInHoldCard
import org.stride.core.ui.checkin.CheckInSheet
import org.stride.core.ui.checkin.CheckInTopic
import org.stride.core.ui.checkin.DeleteSavedAnswers
import org.stride.core.ui.checkin.PainDuration
import org.stride.core.ui.checkin.PainHoldActions
import org.stride.core.ui.checkin.PainHoldCard
import org.stride.core.ui.checkin.PainNote
import org.stride.core.ui.checkin.SavedAnswers
import org.stride.core.ui.listContentPadding

/** Everything Today can do. */
class TodayActions(
    val onRefresh: () -> Unit = {},
    val onRetry: () -> Unit = {},
    val onOpenSession: (date: String, index: Int) -> Unit = { _, _ -> },
    val onOpenRun: (Long) -> Unit = {},
    val onOpenPlan: () -> Unit = {},
    val onEditPlan: () -> Unit = {},
    val onOpenReadiness: () -> Unit = {},
    val onRunReplacedSession: (Boolean) -> Unit = {},
    val onOpenStrength: (id: String) -> Unit = {},
    val onOpenWeek: () -> Unit = {},
    val onOpenMetric: (String) -> Unit = {},
    val onOpenCoach: (sessionDate: String?) -> Unit = {},
    val onConnect: () -> Unit = {},
    val onCheckInOpen: (Boolean) -> Unit = {},
    val onCheckIn: (CheckInSymptom) -> Unit = {},
    val onTakeBack: () -> Unit = {},
    val onCleared: () -> Unit = {},
    val onDeleteCheckIn: () -> Unit = {},
    val onPain: (PainReport, PainDuration) -> Unit = { _, _ -> },
    /** The note being typed there; the view model keeps it. */
    val painNote: PainNote = PainNote(),
    val onSign: (had: Boolean) -> Unit = {},
    val onApplyPain: () -> Unit = {},
    val onApplyKeptPain: () -> Unit = {},
    val onDeletePain: () -> Unit = {},
    val onDeleteAnswers: () -> Unit = {},
    /** Saves an answer that could not be saved before. */
    val onSaveAnswers: () -> Unit = {},
    /** Opens the check-in at the question about pain. */
    val onPainOpen: () -> Unit = {},
    val onSelfReport: (energy: Int, soreness: Int, stress: Int) -> Unit = { _, _, _ -> }
)

@Composable
fun TodayRoute(modifier: Modifier = Modifier, viewModel: TodayViewModel = hiltViewModel()) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val navigator = LocalNavigator.current
    val snackbar = remember { SnackbarHostState() }
    val holdFailed = stringResource(CoreUiR.string.check_in_change_failed)
    LaunchedEffect(viewModel, holdFailed) { viewModel.holdFailures.collect { snackbar.showSnackbar(holdFailed) } }
    TodayScreen(
        state = state,
        actions = TodayActions(
            onRefresh = viewModel::refresh,
            onRetry = viewModel::retry,
            onOpenSession = { date, index -> navigator.navigate(SessionRoute(date, index)) },
            onOpenRun = { navigator.navigate(ActivityDetailRoute(it)) },
            onOpenPlan = { navigator.navigate(PlanRoute) },
            onEditPlan = { navigator.navigate(PlanEditRoute) },
            onOpenReadiness = { navigator.navigate(ReadinessRoute) },
            onRunReplacedSession = viewModel::answerRunReplacedSession,
            onOpenStrength = { navigator.navigate(StrengthRoute(it)) },
            onOpenWeek = { navigator.navigate(WeekRoute()) },
            onOpenMetric = { navigator.navigate(MetricDetailRoute(it)) },
            onOpenCoach = { navigator.navigate(CoachRoute(sessionDate = it)) },
            onConnect = { navigator.navigate(ConnectGarminRoute) },
            onCheckInOpen = viewModel::setCheckInOpen,
            onCheckIn = viewModel::checkIn,
            onTakeBack = viewModel::takeBackCheckIn,
            onCleared = viewModel::confirmCleared,
            onDeleteCheckIn = viewModel::deleteCheckIn,
            onPain = viewModel::checkInPain,
            painNote = viewModel.painNote,
            onSign = viewModel::answerSign,
            onApplyPain = viewModel::applyPain,
            onApplyKeptPain = viewModel::applyKeptPain,
            onDeletePain = viewModel::deletePain,
            onDeleteAnswers = viewModel::deleteAnswers,
            onSaveAnswers = viewModel::saveAnswers,
            onPainOpen = viewModel::openPainCheckIn,
            onSelfReport = viewModel::saveSelfReport
        ),
        modifier = modifier,
        snackbarHostState = snackbar
    )
}

/**
 * Today (RVP-021): one hero with the day's single answer, then what the body says, a 10-second self-report, the last run,
 * the week and last night's readings. After a safety stop only the stop is shown.
 */
@Composable
fun TodayScreen(
    state: TodayUiState,
    modifier: Modifier = Modifier,
    actions: TodayActions = TodayActions(),
    snackbarHostState: SnackbarHostState = remember { SnackbarHostState() }
) {
    val scroll = rememberStrideTopBarScroll()
    val list = rememberLazyListState()
    var adjusting by rememberSaveable { mutableStateOf(false) }
    val content = state.content
    ScrollToTopOnReselect(list)
    CompositionLocalProvider(LocalUnitSystem provides state.units) {
        Scaffold(
            modifier = modifier.nestedScroll(scroll.nestedScrollConnection),
            snackbarHost = { SnackbarHost(snackbarHostState) },
            topBar = {
                StrideLargeTopAppBar(
                    title = stringResource(R.string.today_title),
                    subtitle = content?.let { subtitle(it) },
                    scrollBehavior = scroll,
                    actions = {
                        if (content != null && !content.halted) {
                            IconButton(
                                onClick = { actions.onOpenCoach(content.answer.date.takeIf { content.answer.session != null }) },
                                modifier = Modifier.testTag(COACH_TAG)
                            ) { Icon(Icons.Outlined.Forum, contentDescription = stringResource(R.string.today_ask_coach)) }
                        }
                    }
                )
            }
        ) { padding ->
            StridePullToRefresh(
                refreshing = state.isRefreshing,
                onRefresh = actions.onRefresh,
                modifier = Modifier.fillMaxSize().padding(padding)
            ) {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxSize()
                        // The benchmarks measure start-up to this tag: only once there is an answer to read.
                        .then(if (content != null) Modifier.testTag(TestTags.TODAY_READY) else Modifier),
                    state = list,
                    // The skeleton brings its own margins.
                    contentPadding = if (state.isLoading) PaddingValues() else listContentPadding(),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    when {
                        state.loadFailed -> item(key = "error") {
                            ErrorState(
                                title = stringResource(CoreUiR.string.load_error_title),
                                message = stringResource(CoreUiR.string.load_error_message),
                                onRetry = actions.onRetry
                            )
                        }

                        state.isLoading -> item(key = "loading") { SkeletonScreen(label = stringResource(R.string.today_loading)) }

                        content == null -> {
                            syncItem(state, actions)
                            holdItem(state, actions)
                            item(key = "empty") {
                                EmptyState(
                                    title = stringResource(R.string.today_empty_title),
                                    message = stringResource(R.string.today_empty_message),
                                    actionLabel = stringResource(R.string.today_sync_now),
                                    onAction = actions.onRefresh
                                )
                            }
                        }

                        content.halted -> {
                            item(key = "hero") { Hero(content, state.hold, actions, onAdjust = {}) }
                            holdItem(state, actions)
                        }

                        else -> todayItems(state, content, actions, onAdjust = { adjusting = true })
                    }
                }
            }
            CheckInSheet(
                state = state.checkIn,
                onCheckIn = actions.onCheckIn,
                onDismiss = { actions.onCheckInOpen(false) },
                body = BodyCheckIn(
                    pain = state.pain,
                    report = content?.selfReport,
                    reportFailed = state.selfReportFailed,
                    start = if (state.painFirst) CheckInTopic.PAIN else CheckInTopic.ILLNESS,
                    note = actions.painNote,
                    painUnsaved = state.hold.painUnsaved,
                    onSaveAnswers = actions.onSaveAnswers,
                    onPain = actions.onPain,
                    onSign = actions.onSign,
                    onApplyPain = actions.onApplyPain,
                    onSelfReport = actions.onSelfReport
                ),
                hold = state.hold.hold?.let { kept ->
                    CheckInHeld(stopped = kept.phase == CheckInPhase.STOPPED) { emergency -> HoldCard(state.hold, actions, emergency) }
                },
                saved = state.savedAnswers(actions)
            )
            val session = content?.answer?.session?.takeIf { !content.halted }
            if (adjusting && content != null && session != null) {
                AdjustSheet(
                    onDismiss = { adjusting = false },
                    onOpenSession = { actions.onOpenSession(content.answer.date, session.index) },
                    onCheckIn = { actions.onCheckInOpen(true) },
                    onEditPlan = actions.onEditPlan
                )
            }
        }
    }
}

private fun LazyListScope.syncItem(state: TodayUiState, actions: TodayActions) {
    item(key = "sync") { SyncStatus(state.sync, onConnect = actions.onConnect) }
}

/**
 * The check-ins that still count, the one that holds more first: what is paused, why, since when, and how it ends. The
 * unreadable one is the hero itself.
 */
private fun LazyListScope.holdItem(state: TodayUiState, actions: TodayActions) {
    if (state.hold.painHoldsMore) {
        painItem(state, actions)
        illnessItem(state, actions)
    } else {
        illnessItem(state, actions)
        painItem(state, actions)
    }
}

private fun LazyListScope.illnessItem(state: TodayUiState, actions: TodayActions) {
    // The stop hero already says when to call for help; without that hero the card must.
    val emergency = state.content?.halted != true
    if (state.hold.hold != null) item(key = "hold") { HoldCard(state.hold, actions, emergency) }
    // Nothing on a cardiac stop opens the check-in, where a pain answer kept beside it could be deleted.
    if (state.hold.hold?.phase == CheckInPhase.STOPPED && state.hold.deletable != null) {
        item(key = "saved") { DeleteSavedAnswers(state.savedAnswers(actions)) }
    }
}

private fun LazyListScope.painItem(state: TodayUiState, actions: TodayActions) {
    val emergency = state.content?.halted != true
    val pain = state.hold.pain ?: return
    // A stop only a clinician ends stands alone; the unreadable answer is the hero, unless there is none.
    if (state.hold.illness == IllnessKind.CARDIAC || (pain.unreadable && !emergency)) return
    if (pain.unreadable || pain.hold != null) {
        item(key = "pain") {
            PainHoldCard(
                hold = pain.hold,
                unreadable = pain.unreadable,
                actions = PainHoldActions(actions.onApplyKeptPain, actions.onDeletePain, actions.onPainOpen, actions.onSaveAnswers),
                unsaved = state.hold.painUnsaved
            )
        }
    }
}

private fun TodayUiState.savedAnswers(actions: TodayActions): SavedAnswers? =
    hold.deletable?.let { SavedAnswers(it, actions.onDeleteAnswers) }

@Composable
private fun HoldCard(hold: CheckInHoldState, actions: TodayActions, emergency: Boolean) = CheckInHoldCard(
    hold = hold.hold,
    unreadable = false,
    canTakeBack = hold.canTakeBack,
    painToo = hold.painPhase != null,
    emergency = emergency,
    unsaved = hold.unsaved,
    actions = CheckInHoldActions(
        onCleared = actions.onCleared,
        onTakeBack = actions.onTakeBack,
        onDelete = actions.onDeleteCheckIn,
        onCheckIn = { actions.onCheckInOpen(true) },
        onSave = actions.onSaveAnswers
    )
)

@Composable
private fun Hero(content: TodayContent, hold: CheckInHoldState, actions: TodayActions, onAdjust: () -> Unit) {
    val session = content.answer.session
    if (content.askIfDone && session != null) {
        RanTodayHero(session, runDistance = content.screen.lastRun?.distance, onAnswer = actions.onRunReplacedSession)
        return
    }
    // The illness stop comes first: a pain answer cannot end it.
    val painStop = hold.pain?.stopped == true && hold.illness != IllnessKind.CARDIAC
    TodayHero(
        answer = content.answer,
        hasPlan = content.hasPlan,
        actions = TodayHeroActions(
            onOpenSession = actions.onOpenSession,
            onOpenRun = actions.onOpenRun,
            onOpenPlan = actions.onOpenPlan,
            onAdjust = onAdjust,
            ranToday = content.ranToday,
            unreadable = hold.unreadable,
            painUnreadable = painStop && hold.pain?.unreadable == true,
            painStop = painStop,
            onCheckInAgain = { if (painStop) actions.onPainOpen() else actions.onCheckInOpen(true) }
        )
    )
}

private fun LazyListScope.todayItems(state: TodayUiState, content: TodayContent, actions: TodayActions, onAdjust: () -> Unit) {
    syncItem(state, actions)
    if (content.planUnreadable) {
        item(key = "unreadable") {
            StrideCard(
                title = stringResource(R.string.today_plan_unreadable_title),
                subtitle = stringResource(R.string.today_plan_unreadable_message),
                onClick = actions.onOpenPlan,
                modifier = Modifier.testTag(PLAN_UNREADABLE_TAG)
            ) {}
        }
    }
    item(key = "hero") { Hero(content, state.hold, actions, onAdjust) }
    holdItem(state, actions)
    item(key = "readiness") {
        ReadyCard(
            content.readiness,
            onOpen = actions.onOpenReadiness,
            rest = state.hold.restsToday,
            runBehind = content.runBehind
        )
    }
    item(key = "feel") { FeelCard(content.selfReport, failed = state.selfReportFailed, onSave = actions.onSelfReport) }
    content.strength?.let { s -> item(key = "strength") { StrengthTile(s, onOpen = { actions.onOpenStrength(s.session.id) }) } }
    item(key = "help") {
        Row(modifier = Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            ActionTile(
                title = stringResource(R.string.today_check_in),
                subtitle = stringResource(R.string.today_check_in_hint),
                icon = StrideIcon.Thermometer.vector,
                onClick = { actions.onCheckInOpen(true) },
                modifier = Modifier.weight(1f).fillMaxHeight().testTag(TestTags.TODAY_CHECK_IN)
            )
            ActionTile(
                title = stringResource(R.string.today_ask_coach),
                subtitle = stringResource(R.string.today_ask_coach_hint),
                icon = Icons.Outlined.Forum,
                onClick = { actions.onOpenCoach(content.answer.date.takeIf { content.answer.session != null }) },
                modifier = Modifier.weight(1f).fillMaxHeight().testTag(ASK_COACH_TAG)
            )
        }
    }
    item(key = "week") { WeekCard(content.week, race = raceText(content.race), onOpen = actions.onOpenWeek) }
    content.screen.lastRun?.let { run ->
        item(key = "last") {
            SectionHeader(stringResource(R.string.today_last_run))
            LastRunCard(run, content.lastRunStatus, onOpen = actions.onOpenRun)
        }
    }
    content.screen.wellness?.let { w ->
        item(key = "body") {
            SectionHeader(stringResource(R.string.today_wellness, Format.day(w.date)))
            BodyTiles(w.tiles, onOpenMetric = actions.onOpenMetric)
        }
    }
}

/** "Thu 24 Dec · Week 9 of 17 · 66 days to race". */
@Composable
private fun subtitle(content: TodayContent): String {
    // One line: with a large font only the date fits, and the week card says the rest.
    if (LocalDensity.current.fontScale >= LARGE_FONT) return Format.day(content.answer.date)
    val week = content.race?.let { r -> r.weekNumber?.let { n -> r.weekCount?.let { n to it } } }
        ?: content.week.weekNumber?.let { n -> content.week.weekCount?.let { n to it } }
    val parts = listOfNotNull(
        Format.day(content.answer.date),
        week?.takeIf { !content.halted }?.let { (n, of) -> stringResource(R.string.today_week_of, n, of) },
        raceText(content.race?.takeIf { !content.halted })
    )
    return parts.joinToString(" · ")
}

/** The countdown. A race a check-in holds is not counted down to, and its day is not called race day. */
@Composable
private fun raceText(race: RaceCountdown?): String? {
    val days = race?.daysToGo ?: return null
    return when {
        race.held -> if (days == 0) stringResource(R.string.today_race_held) else null
        days == 0 -> stringResource(R.string.today_race_today)
        else -> pluralStringResource(R.plurals.today_days_to_race, days, days)
    }
}

/** Today's strength session, placed around the run. */
@Composable
private fun StrengthTile(strength: StrengthToday, onOpen: () -> Unit) {
    val whenToDoIt = when {
        strength.day.status == StrengthStatus.DONE -> R.string.today_strength_done
        strength.day.timing == StrengthTiming.AFTER_RUN -> R.string.today_strength_after_run
        else -> R.string.today_strength_any_time
    }
    ActionTile(
        title = strength.session.name,
        subtitle = stringResource(R.string.today_strength_line, strength.session.minutes, stringResource(whenToDoIt)),
        icon = Icons.Outlined.FitnessCenter,
        onClick = onOpen,
        modifier = Modifier.fillMaxWidth().testTag(STRENGTH_TAG)
    )
}

internal const val STRENGTH_TAG = "today.strength"
internal const val COACH_TAG = "today.coach"
internal const val ASK_COACH_TAG = "today.coach.ask"
internal const val PLAN_UNREADABLE_TAG = "today.plan.unreadable"
