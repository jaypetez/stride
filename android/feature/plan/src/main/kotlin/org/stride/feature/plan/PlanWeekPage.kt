package org.stride.feature.plan

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import java.time.LocalDate
import kotlin.math.abs
import org.stride.core.designsystem.component.HeroNumber
import org.stride.core.designsystem.component.HeroNumberSize
import org.stride.core.designsystem.component.StepBar
import org.stride.core.designsystem.component.StepBars
import org.stride.core.designsystem.component.StrideCard
import org.stride.core.designsystem.component.StrideHero
import org.stride.core.designsystem.component.StrideOutlinedButton
import org.stride.core.designsystem.component.StrideTextButton
import org.stride.core.designsystem.component.isolated
import org.stride.core.designsystem.theme.HeroTone
import org.stride.core.designsystem.theme.StrideTheme
import org.stride.core.designsystem.theme.rememberStrideHaptics
import org.stride.core.science.model.PlanMethodology
import org.stride.core.science.model.PlanProgressAction
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.model.WorkoutSuggestion
import org.stride.core.shared.plan.FitWorkout
import org.stride.core.shared.plan.HeldChange
import org.stride.core.shared.plan.HeldChangeKind
import org.stride.core.shared.plan.HeldDay
import org.stride.core.shared.plan.HeldPlan
import org.stride.core.shared.plan.PlanHeroSubject
import org.stride.core.shared.plan.PlanWeekDay
import org.stride.core.shared.plan.PlanWeekModel
import org.stride.core.shared.plan.PlanWeekSession
import org.stride.core.shared.plan.SessionState
import org.stride.core.shared.plan.StepBar as PlanStepBar
import org.stride.core.shared.plan.change
import org.stride.core.shared.plan.planHeroSubject
import org.stride.core.shared.plan.raceWords
import org.stride.core.ui.Format
import org.stride.core.ui.ScrollToTopOnReselect
import org.stride.core.ui.TestTags
import org.stride.core.ui.listContentPadding
import org.stride.core.ui.watch.SendToWatchSheet

/** Plan → This week: how far the race is, then one week at a time, with a swipe or the arrows to the next. */
@Composable
internal fun PlanWeekPage(state: PlanUiState, weekNumber: Int, onWeek: (Int) -> Unit, actions: PlanActions, modifier: Modifier = Modifier) {
    val week = state.weeks.firstOrNull { it.weekNumber == weekNumber } ?: state.weeks.firstOrNull() ?: return
    val list = rememberLazyListState()
    val sessions = remember(state.held) { state.held.watchSessions() }
    ScrollToTopOnReselect(list)
    val first = state.weeks.first().weekNumber
    val last = state.weeks.last().weekNumber
    LazyColumn(
        state = list,
        modifier = modifier.fillMaxSize().weekSwipe(week.weekNumber, first..last, onWeek),
        contentPadding = listContentPadding(),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        item(key = "hero") { CountdownHero(state, actions) }
        state.held?.until?.let { until ->
            if (state.today <= week.endDate && until >= week.startDate) {
                holdItems(
                    state,
                    actions,
                    illness = state.hold.hold?.until?.let { it >= week.startDate } == true,
                    pain = state.hold.pain?.until?.let { it >= week.startDate } == true
                )
            }
        }
        if (state.adaptation.hasNews()) {
            item(key = "notice") { ChangeNotice(state.adaptation, busy = state.replanning, onUndo = actions.onUndo) }
        }
        item(key = "week") {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                WeekSwitcher(week, first..last, onWeek)
                WeekDays(week, sessions, state.held?.days.orEmpty(), actions)
            }
        }
        item(key = "changes") { NeedChangeCard(state, actions) }
        // The limits are shares of a full week: a week the check-in made smaller would look over them.
        val eased = state.held?.days.orEmpty().values.any { it.planned != it.now && it.date in week.startDate..week.endDate }
        state.visuals?.caps?.get(week.weekNumber)?.takeIf { !eased }?.let { caps ->
            item(key = "caps") { CapsCard(caps, actions.onWhy) }
        }
    }
}

/** A horizontal swipe turns the week, the way the arrows do; mirrored in RTL. */
@Composable
private fun Modifier.weekSwipe(week: Int, range: IntRange, onWeek: (Int) -> Unit): Modifier {
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val current by rememberUpdatedState(week)
    val pick by rememberUpdatedState(onWeek)
    val haptics = rememberStrideHaptics()
    return pointerInput(range, rtl) {
        var dragged = 0f
        detectHorizontalDragGestures(
            onDragStart = { dragged = 0f },
            onDragEnd = {
                if (abs(dragged) >= SwipeDistance.toPx()) {
                    val next = current + if ((dragged < 0) != rtl) 1 else -1
                    if (next in range) {
                        haptics.tick()
                        pick(next)
                    }
                }
            }
        ) { change, amount ->
            change.consume()
            dragged += amount
        }
    }
}

private val SwipeDistance = 56.dp

private fun PlanUiState.heroSubject(): PlanHeroSubject = planHeroSubject(weeks, today, countdown, raceRun)

/**
 * How far off the race is and what this part of the plan is for; it opens the race page. A race a check-in holds has the
 * held race's own words instead, one that was run gets no more advice for it, and a day that rests gets none to run.
 */
@Composable
private fun CountdownHero(state: PlanUiState, actions: PlanActions) {
    val now = state.weeks.firstOrNull { it.weekNumber == state.openWeek } ?: return
    val days = state.countdown?.daysToGo
    val started = state.today >= state.weeks.first().startDate
    val subject = state.heroSubject()
    val finished = subject == PlanHeroSubject.OVER || subject == PlanHeroSubject.RACE_RUN
    StrideHero(
        modifier = Modifier.testTag("plan.hero"),
        tone = if (subject == PlanHeroSubject.HELD_RACE || (finished && state.hold.rests)) HeroTone.Calm else HeroTone.Go,
        onClick = actions.onOpenRace.takeIf { state.countdown != null || subject == PlanHeroSubject.RACE_RUN },
        title = when (subject) {
            PlanHeroSubject.OVER -> stringResource(R.string.plan_hero_over_title)
            PlanHeroSubject.RACE_RUN -> stringResource(R.string.plan_hero_run_title)
            PlanHeroSubject.HELD_RACE -> stringResource(if (days == 0) R.string.plan_hero_held_today else R.string.plan_hero_held_title)
            PlanHeroSubject.RACE_DAY -> stringResource(R.string.plan_hero_race_title)
            PlanHeroSubject.PHASE -> now.phaseName
        },
        supporting = heroText(state, subject, now.weekNumber),
        number = {
            HeroLine(
                tag = when {
                    finished -> stringResource(R.string.plan_hero_over)
                    started -> now.title
                    else -> stringResource(R.string.plan_hero_starts, Format.day(state.weeks.first().startDate))
                }
            ) {
                // A held race day has no number: "Race day" would call the runner to it.
                val quiet = finished || (subject == PlanHeroSubject.HELD_RACE && days == 0)
                if (!quiet) CountdownNumber(days, weeksLeft = now.weekCount - now.weekNumber + 1)
            }
        }
    )
}

@Composable
private fun heroText(state: PlanUiState, subject: PlanHeroSubject, week: Int): String? = when (subject) {
    PlanHeroSubject.OVER -> stringResource(if (state.hold.rests) R.string.plan_hero_over_rest else R.string.plan_hero_over_text)
    PlanHeroSubject.RACE_RUN -> stringResource(R.string.plan_hero_run_text)
    PlanHeroSubject.HELD_RACE -> state.heldRaceWords() ?: stringResource(R.string.plan_held_race)
    PlanHeroSubject.RACE_DAY -> stringResource(R.string.plan_hero_race_text)
    PlanHeroSubject.PHASE -> state.plan?.weeks?.firstOrNull { it.weekNumber == week }?.phase?.purpose()
}

/** What the held plan says on its race; null when it says nothing of the hold. */
private fun PlanUiState.heldRaceWords(): String? = held?.raceWords(countdown?.raceDate)

/** The days to the race, or the weeks left of a plan without one. */
@Composable
private fun CountdownNumber(days: Int?, weeksLeft: Int) = when (days) {
    0 -> HeroNumber(value = stringResource(R.string.plan_hero_race_day), size = HeroNumberSize.Metric)

    null -> HeroNumber(
        value = "$weeksLeft",
        unit = pluralStringResource(R.plurals.plan_hero_weeks, weeksLeft),
        size = HeroNumberSize.Metric
    )

    else -> HeroNumber(value = "$days", unit = pluralStringResource(R.plurals.plan_hero_days, days), size = HeroNumberSize.Metric)
}

/** The week on show with an arrow either side; its distance planned and done under it. */
@Composable
private fun WeekSwitcher(week: PlanWeekModel, range: IntRange, onWeek: (Int) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(
                onClick = { onWeek(week.weekNumber - 1) },
                enabled = week.weekNumber > range.first,
                modifier = Modifier.testTag("plan.week.previous")
            ) {
                Icon(Icons.AutoMirrored.Outlined.KeyboardArrowLeft, contentDescription = stringResource(R.string.plan_week_previous))
            }
            Column(
                modifier = Modifier
                    .weight(1f)
                    .testTag(TestTags.planWeek(week.weekNumber))
                    .semantics(mergeDescendants = true) { heading() },
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    text = isolated(if (week.isCurrent) stringResource(R.string.plan_segment_week) else week.title),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center
                )
                MutedText(weekDates(week))
            }
            IconButton(
                onClick = { onWeek(week.weekNumber + 1) },
                enabled = week.weekNumber < range.last,
                modifier = Modifier.testTag("plan.week.next")
            ) {
                Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, contentDescription = stringResource(R.string.plan_week_next))
            }
        }
        val totals = week.totals
        val line = if (totals.doneRuns > 0) {
            stringResource(R.string.plan_week_done_of, totals.doneText, totals.plannedText)
        } else {
            pluralStringResource(
                R.plurals.plan_week_planned,
                totals.plannedRuns,
                totals.plannedText,
                totals.plannedRuns,
                totals.plannedTimeText
            )
        }
        Text(
            text = isolated(line),
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.fillMaxWidth(),
            textAlign = TextAlign.Center
        )
        if (totals.doneRuns > 0) {
            LinearProgressIndicator(
                progress = { totals.doneFraction.toFloat() },
                modifier = Modifier.fillMaxWidth().clearAndSetSemantics { },
                // Not the achievement lime: on a light page that is 1.3:1.
                color = StrideTheme.colors.form,
                trackColor = MaterialTheme.colorScheme.surfaceContainerHighest
            )
        }
    }
}

@Composable
internal fun weekDates(week: PlanWeekModel): String =
    stringResource(R.string.plan_week_dates, Format.shortDate(week.startDate), Format.shortDate(week.endDate))

/** The week's seven days; turning the week slides them the way the swipe went. */
@Composable
private fun WeekDays(week: PlanWeekModel, watch: Map<String, WorkoutSuggestion>, held: Map<String, HeldDay>, actions: PlanActions) {
    val motion = StrideTheme.motion
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    AnimatedContent(
        targetState = week,
        contentKey = { it.weekNumber },
        transitionSpec = {
            val forward = (targetState.weekNumber > initialState.weekNumber) != rtl
            val side = if (forward) 1 else -1
            (slideInHorizontally(motion.spatialFast()) { it / SLIDE_PART * side } + fadeIn(motion.effects())) togetherWith
                (slideOutHorizontally(motion.spatialFast()) { -it / SLIDE_PART * side } + fadeOut(motion.effects()))
        }
    ) { shown ->
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            shown.days.forEach { DayRow(it, watch, actions, held = held[it.date]) }
        }
    }
}

private const val SLIDE_PART = 4

/** The shown plan's sessions with a workout file, by session key: they can go to the watch. A held race cannot. */
internal fun HeldPlan?.watchSessions(): Map<String, WorkoutSuggestion> {
    val held = this?.takeIf { !it.stopped } ?: return emptyMap()
    return held.plan.watchSessions().filterKeys { held.days[it.take(DATE_KEY)]?.race != true }
}

internal fun TrainingPlan.watchSessions(): Map<String, WorkoutSuggestion> =
    weeks.flatMap { it.days }.flatMap { day ->
        day.sessions.mapIndexedNotNull { i, s ->
            val date = (day.date ?: s.date)?.take(DATE_KEY)
            if (date != null && FitWorkout.hasWorkout(s)) "$date.$i" to s else null
        }
    }.toMap()

private const val DATE_KEY = 10

/**
 * One day: its date, then each session with its shape, distance and status. A session opens its page; a rest day is a
 * quiet line. Today is filled and says so.
 */
@Composable
internal fun DayRow(
    day: PlanWeekDay,
    watch: Map<String, WorkoutSuggestion>,
    actions: PlanActions,
    modifier: Modifier = Modifier,
    held: HeldDay? = null
) {
    val colors = StrideTheme.colors
    val scheme = MaterialTheme.colorScheme
    val runs = day.sessions.withIndex().filter { it.value.state != SessionState.REST }
    val ink = if (day.isToday) colors.onToday else scheme.onSurface
    val muted = if (day.isToday) colors.onTodayMuted else scheme.onSurfaceVariant
    val fill = when {
        day.isToday -> colors.todayContainer
        runs.isEmpty() -> Color.Transparent
        else -> scheme.surfaceContainerLow
    }
    CompositionLocalProvider(LocalContentColor provides ink) {
        Column(modifier = modifier.fillMaxWidth().clip(MaterialTheme.shapes.medium).background(fill)) {
            if (runs.isEmpty()) {
                RestRow(day, muted, held?.words(0))
            } else {
                runs.forEachIndexed { i, (index, s) ->
                    SessionRow(
                        day = day,
                        s = s,
                        muted = muted,
                        showDate = i == 0,
                        watch = watch[s.key],
                        change = held?.words(index),
                        canBeDone = day.canBeDone(s, held?.change(index)),
                        onOpen = { actions.onOpenSession(day.date, index) },
                        actions = actions
                    )
                }
            }
        }
    }
}

/** "Planned: Threshold run. Easy running only for now."; null when the check-in left session [index] as it was. */
@Composable
private fun HeldDay.words(index: Int): String? {
    val change = change(index) ?: return null
    val most = change.maxMin ?: 0
    return when (change.kind) {
        HeldChangeKind.RACE -> stringResource(R.string.plan_held_race)
        HeldChangeKind.REST -> stringResource(R.string.plan_held_rest, change.planned)
        HeldChangeKind.SHORTER -> pluralStringResource(R.plurals.plan_held_shorter, most, change.planned, change.cutFrom ?: 0, most)
        HeldChangeKind.EASY -> stringResource(R.string.plan_held_easy, change.planned)
    }
}

@Composable
private fun RestRow(day: PlanWeekDay, muted: Color, change: String?) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .padding(start = 12.dp, end = 12.dp, top = 6.dp, bottom = 6.dp)
            .semantics(mergeDescendants = true) {},
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        DateColumn(day, muted)
        Column(modifier = Modifier.weight(1f)) {
            Text(text = stringResource(R.string.plan_rest_day), style = MaterialTheme.typography.bodyMedium, color = muted)
            change?.let { Text(text = isolated(it), style = MaterialTheme.typography.bodySmall, color = muted) }
            day.note?.let { Text(text = isolated(it), style = MaterialTheme.typography.bodySmall, color = muted) }
        }
        if (day.isToday) {
            Text(
                text = stringResource(R.string.plan_today),
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(end = 36.dp)
            )
        }
    }
}

/** "TUE" over "24"; today also says Today. */
@Composable
private fun DateColumn(day: PlanWeekDay, muted: Color) {
    val date = LocalDate.parse(day.date)
    val spoken = Format.day(date)
    Column(
        modifier = Modifier
            .defaultMinSize(minWidth = 44.dp)
            .clearAndSetSemantics { this.text = AnnotatedString(spoken) },
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(text = isolated(Format.weekday(date)), style = MaterialTheme.typography.labelMedium, color = muted)
        Text(text = isolated("${date.dayOfMonth}"), style = StrideTheme.numerals.row)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SessionRow(
    day: PlanWeekDay,
    s: PlanWeekSession,
    muted: Color,
    showDate: Boolean,
    watch: WorkoutSuggestion?,
    change: String?,
    canBeDone: Boolean,
    onOpen: () -> Unit,
    actions: PlanActions
) {
    var menu by remember { mutableStateOf(false) }
    // PLAN-069: a session with a structured workout can go to the watch as a FIT file.
    var sendToWatch by rememberSaveable(s.key) { mutableStateOf(false) }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(role = Role.Button, onClickLabel = stringResource(R.string.plan_session_open), onClick = onOpen)
            .testTag("plan.session.${s.key}")
            .padding(start = 12.dp, top = 12.dp, bottom = 12.dp),
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        if (showDate) DateColumn(day, muted) else Column(modifier = Modifier.defaultMinSize(minWidth = 44.dp)) {}
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(text = isolated(s.title), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                itemVerticalAlignment = Alignment.CenterVertically
            ) {
                Text(text = isolated(s.totalsText.orEmpty()), style = MaterialTheme.typography.bodyMedium, color = muted)
                // A past session that was run and that nothing else is known of any more has no mark.
                if (!day.isPast || s.state != SessionState.PLANNED || s.matchedRunId == null) {
                    StateMark(s.state, day.isPast, Modifier.testTag(TestTags.sessionStatus(day.date, s.state.status.name)))
                }
            }
            if (s.bars.isNotEmpty()) {
                StepBars(
                    steps = s.bars.toStepBars(),
                    contentDescription = "",
                    height = BAR_HEIGHT,
                    // An easy run is one low bar: the room its hard steps would need stays off the row.
                    modifier = Modifier
                        .fillMaxWidth(s.lengthFraction.toFloat().coerceIn(MIN_LENGTH, 1f))
                        .height(BAR_HEIGHT * s.bars.maxOf { it.height }.toFloat().coerceIn(MIN_BAR, 1f))
                        .wrapContentHeight(Alignment.Bottom, unbounded = true)
                        .clearAndSetSemantics { }
                )
            }
            s.stopText?.let { Text(text = isolated(it), style = MaterialTheme.typography.bodySmall) }
            change?.let { Text(text = isolated(it), style = MaterialTheme.typography.bodySmall, color = muted) }
            day.note?.let { Text(text = isolated(it), style = MaterialTheme.typography.bodySmall, color = muted) }
        }
        SessionActions(
            title = s.title,
            date = day.date,
            canUnlink = s.matchedRunId != null || s.state.status != SessionStatus.PENDING,
            expanded = menu,
            onExpanded = { menu = it },
            onMark = { action: PlanProgressAction -> actions.onMark(s.key, action) },
            canBeDone = canBeDone,
            onMove = actions.onEdit.takeIf { day.canEdit },
            onSendToWatch = if (watch != null) ({ sendToWatch = true }) else null
        )
    }
    if (sendToWatch && watch != null) SendToWatchSheet(session = watch, date = day.date, onDismiss = { sendToWatch = false })
}

private const val MIN_LENGTH = 0.12f

/** The race's [PlanWeekSession.type]. */
private const val RACE = "race"

/** The matcher takes no race as done before its day (#1280), and one a check-in holds is not to be run: a run is matched by itself. */
internal fun PlanWeekDay.canBeDone(s: PlanWeekSession, change: HeldChange?): Boolean =
    s.type != RACE || ((isPast || isToday) && change?.kind != HeldChangeKind.RACE)

/** The engine's bars in the pace bands' colours; easy running and recoveries stay quiet, so the work stands out. */
@Composable
internal fun List<PlanStepBar>.toStepBars(): List<StepBar> {
    val zones = StrideTheme.colors.zones
    return map { b -> StepBar(b.width, b.height.toFloat(), b.zoneIndex?.takeIf { it > 0 }?.let(zones::getOrNull) ?: Color.Unspecified) }
}

private val BAR_HEIGHT = 22.dp

/** The lowest a step is drawn, as a share of the bar's height. */
private const val MIN_BAR = 0.3f

/** The stored progress behind a session's state. */
internal val SessionState.status: SessionStatus
    get() = when (this) {
        SessionState.DONE -> SessionStatus.COMPLETED
        SessionState.PARTLY_DONE -> SessionStatus.PARTIAL
        SessionState.MISSED -> SessionStatus.MISSED
        SessionState.SKIPPED -> SessionStatus.SKIPPED
        SessionState.TODAY, SessionState.PLANNED, SessionState.REST -> SessionStatus.PENDING
    }

/**
 * Where a session stands, a glyph and its word. One still to come says only "Today" or "Planned"; one whose day is over
 * ([past]) is "Not matched yet" until the next sync finds its run or marks it missed.
 */
@Composable
private fun StateMark(state: SessionState, past: Boolean, modifier: Modifier = Modifier) {
    val word = when {
        state == SessionState.TODAY -> R.string.plan_today
        past && state == SessionState.PLANNED -> R.string.plan_status_unmatched
        else -> state.status.labelRes()
    }
    Row(modifier = modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        StatusGlyph(state.status)
        Text(
            text = isolated(stringResource(word)),
            style = MaterialTheme.typography.labelMedium,
            fontWeight = if (state == SessionState.TODAY) FontWeight.Bold else null
        )
    }
}

/** Everything that changes the plan, in one place: the edit page, a rebuild, the illness check-in and one undo. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun NeedChangeCard(state: PlanUiState, actions: PlanActions) {
    var asking by remember { mutableStateOf(false) }
    if (asking) {
        RebuildDialog(
            onDismiss = { asking = false },
            onRebuild = {
                asking = false
                actions.onReplan()
            }
        )
    }
    StrideCard(
        modifier = Modifier.testTag(TestTags.PLAN_CHANGES),
        title = stringResource(R.string.plan_change_title),
        subtitle = stringResource(R.string.plan_change_text)
    ) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            StrideOutlinedButton(
                text = stringResource(R.string.plan_edit),
                onClick = actions.onEdit,
                modifier = Modifier.testTag("plan.changes.edit")
            )
            StrideOutlinedButton(
                text = stringResource(R.string.plan_check_in),
                onClick = { actions.onCheckInOpen(true) },
                modifier = Modifier.testTag(TestTags.PLAN_CHECK_IN)
            )
            // Older plans have no steps to rebuild from.
            if (state.plan?.methodology == PlanMethodology.DANIELS) {
                StrideTextButton(
                    text = stringResource(R.string.plan_replan_now),
                    onClick = { if (state.adaptation?.movedDays.isNullOrEmpty()) actions.onReplan() else asking = true },
                    enabled = !state.replanning,
                    modifier = Modifier.testTag(TestTags.PLAN_REPLAN)
                )
            }
            if (state.adaptation?.canUndo == true) {
                StrideTextButton(
                    text = stringResource(R.string.plan_undo_last),
                    onClick = actions.onUndo,
                    enabled = !state.replanning,
                    modifier = Modifier.testTag(TestTags.PLAN_UNDO)
                )
            }
        }
    }
}
