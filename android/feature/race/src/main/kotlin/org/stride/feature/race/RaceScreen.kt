package org.stride.feature.race

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.TrendingUp
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.RadioButtonUnchecked
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.time.LocalDate
import org.stride.core.data.race.RaceHub
import org.stride.core.designsystem.component.EmptyState
import org.stride.core.designsystem.component.HeroButton
import org.stride.core.designsystem.component.HeroNumber
import org.stride.core.designsystem.component.StatusPill
import org.stride.core.designsystem.component.StrideCard
import org.stride.core.designsystem.component.StrideHero
import org.stride.core.designsystem.icon.StrideIcon
import org.stride.core.designsystem.icon.vector
import org.stride.core.designsystem.theme.StrideTheme
import org.stride.core.designsystem.theme.StrideTone
import org.stride.core.designsystem.theme.markColor
import org.stride.core.designsystem.theme.textColor
import org.stride.core.navigation.FuelRoute
import org.stride.core.navigation.LocalNavigator
import org.stride.core.navigation.PlanEditRoute
import org.stride.core.navigation.PlanRoute
import org.stride.core.navigation.RaceDayRoute
import org.stride.core.navigation.RacePacingRoute
import org.stride.core.navigation.RacesRoute
import org.stride.core.science.plan.EXTRA_LONG_RUN_STOP
import org.stride.core.shared.race.CockpitItem
import org.stride.core.shared.race.CockpitStatus
import org.stride.core.shared.race.CockpitTaper
import org.stride.core.shared.race.RaceClocks
import org.stride.core.shared.race.RaceCockpit
import org.stride.core.shared.race.RaceOutcome
import org.stride.core.ui.Format

/** Where the race page can send the runner, and what it can change. */
class RaceActions(
    val onRetry: () -> Unit = {},
    val onOutcome: (RaceOutcome?) -> Unit = {},
    val onRecovery: (Boolean) -> Unit = {},
    val onPlan: () -> Unit = {},
    val onEditGoal: () -> Unit = {},
    val onRaces: () -> Unit = {},
    val onPacing: () -> Unit = {},
    val onFuel: () -> Unit = {},
    val onRaceDay: () -> Unit = {}
)

@Composable
internal fun RaceFlow(modifier: Modifier = Modifier, viewModel: RaceViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val navigator = LocalNavigator.current
    RaceScreen(
        state = state,
        actions = RaceActions(
            onRetry = viewModel::retry,
            onOutcome = viewModel::setOutcome,
            onRecovery = viewModel::setRecovery,
            onPlan = { navigator.navigate(PlanRoute) },
            onEditGoal = { navigator.navigate(PlanEditRoute) },
            onRaces = { navigator.navigate(RacesRoute) },
            onPacing = { navigator.navigate(RacePacingRoute) },
            onFuel = { navigator.navigate(FuelRoute) },
            onRaceDay = { navigator.navigate(RaceDayRoute) }
        ),
        onBack = { navigator.goBack() },
        modifier = modifier
    )
}

@Composable
fun RaceScreen(state: RaceUiState, actions: RaceActions, onBack: () -> Unit, modifier: Modifier = Modifier) {
    RacePage(
        title = stringResource(R.string.race_title),
        onBack = onBack,
        modifier = modifier,
        isLoading = state.isLoading,
        loadFailed = state.loadFailed,
        onRetry = actions.onRetry
    ) {
        when (val hub = state.hub) {
            null -> Unit
            is RaceHub.NoRace -> NoRace(hub.hasPlan, actions.onPlan)
            is RaceHub.Ahead -> Ahead(hub, actions)
            is RaceHub.Passed -> PassedRace(hub, actions)
        }
    }
}

@Composable
internal fun NoRace(hasPlan: Boolean, onPlan: () -> Unit, modifier: Modifier = Modifier) {
    EmptyState(
        title = stringResource(R.string.race_none_title),
        message = stringResource(if (hasPlan) R.string.race_none_build else R.string.race_none_message),
        icon = StrideIcon.FlagCheckered.vector,
        actionLabel = stringResource(if (hasPlan) R.string.race_none_open_plan else R.string.race_none_action),
        onAction = onPlan,
        modifier = modifier.testTag(RaceTags.CREATE_PLAN)
    )
}

@Composable
private fun Ahead(hub: RaceHub.Ahead, actions: RaceActions, modifier: Modifier = Modifier) {
    val cockpit = hub.cockpit
    if (hub.halted) {
        Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(StrideTheme.spacing.lg)) { HealthStop() }
        return
    }
    val hold = hub.hold
    if (hold?.coversRace == true) {
        Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(StrideTheme.spacing.lg)) { HoldStop(hold) }
        return
    }
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(StrideTheme.spacing.lg)) {
        hold?.let { HoldNotice(it) }
        CountdownHero(cockpit, hub.week.isRaceWeek, actions)
        GoalCard(cockpit)
        BuildCard(hub, actions)
        ChecklistCard(hub, actions)
        cockpit.taper?.let { TaperCard(it) }
        // Without a rating there is nothing to call the goal too fast by.
        val advisories = cockpit.advisories.filter { cockpit.goal.rating != null || it.id != GOAL_AHEAD }
        if (advisories.isNotEmpty()) {
            StrideCard(title = stringResource(R.string.race_worth_knowing)) {
                advisories.forEach { note ->
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Icon(
                            imageVector = Icons.Outlined.WarningAmber,
                            contentDescription = null,
                            tint = StrideTone.Caution.markColor(),
                            modifier = Modifier.size(20.dp)
                        )
                        BodyText(note.text, muted = false)
                    }
                }
            }
        }
        Footnote(stringResource(R.string.race_estimate_note))
    }
}

private const val GOAL_AHEAD = "goal_ahead"

@Composable
private fun CountdownHero(cockpit: RaceCockpit, isRaceWeek: Boolean, actions: RaceActions) {
    val days = cockpit.daysToRace
    val name = cockpit.eventName ?: cockpit.raceName
    val date = Format.dayWithYear(LocalDate.parse(cockpit.raceDate))
    val details = listOfNotNull(cockpit.raceName.takeIf { it != name }, date).joinToString(" · ")
    StrideHero(
        modifier = Modifier.testTag(RaceTags.HERO),
        tag = stringResource(if (isRaceWeek) R.string.race_tag_week else R.string.race_tag),
        title = name,
        supporting = details,
        number = {
            if (days == 0) {
                HeroNumber(value = stringResource(R.string.race_today))
            } else {
                HeroNumber(
                    value = days.toString(),
                    unit = pluralStringResource(R.plurals.race_days_unit, days),
                    contentDescription = cockpit.countdownText
                )
            }
        },
        visual = { PredictionRange(cockpit.goal, cockpit.prediction, Modifier.testTag(RaceTags.PREDICTION)) },
        actions = {
            if (isRaceWeek) {
                val label = if (days == 0) R.string.race_open_day else R.string.race_open_week
                HeroButton(text = stringResource(label), onClick = actions.onRaceDay, modifier = Modifier.testTag(RaceTags.OPEN_DAY))
            } else {
                HeroButton(
                    text = stringResource(R.string.race_open_pacing),
                    onClick = actions.onPacing,
                    quiet = true,
                    modifier = Modifier.testTag(RaceTags.OPEN_PACING)
                )
            }
        }
    )
}

@Composable
private fun GoalCard(cockpit: RaceCockpit) {
    val goal = cockpit.goal
    val tone = when (goal.rating) {
        "realistic" -> StrideTone.Positive
        "stretch", "unrealistic" -> StrideTone.Caution
        else -> StrideTone.Neutral
    }
    StrideCard(
        title = goal.timeText?.let { stringResource(R.string.race_goal_title, it) } ?: stringResource(R.string.race_goal_none_title),
        subtitle = goal.paceText?.let { stringResource(R.string.race_goal_pace, it) },
        trailing = if (stacks()) null else ({ StatusPill(text = goal.ratingText, color = tone.markColor()) })
    ) {
        if (stacks()) StatusPill(text = goal.ratingText, color = tone.markColor())
        BodyText(listOfNotNull(goal.gapText?.let { "$it." }, goal.summary).joinToString(" "), muted = false)
        Footnote(cockpit.prediction?.basisText ?: stringResource(R.string.race_prediction_none_help))
    }
}

/** Long runs, marathon pace, fuel practice and the taper: what the build has done so far. */
@Composable
private fun BuildCard(hub: RaceHub.Ahead, actions: RaceActions) {
    val runs = hub.cockpit.longRuns
    StrideCard(title = stringResource(R.string.race_build_title)) {
        FactRow(
            label = stringResource(R.string.race_longest),
            value = runs.longestText ?: stringResource(R.string.race_none_yet),
            caption = if (runs.count + runs.plannedCount > 0) "${runs.countText}. ${runs.plannedText}." else null,
            fraction = share(runs.count, runs.count + runs.plannedCount)
        )
        runs.longerText?.let {
            FactRow(label = stringResource(R.string.race_longer_runs), value = it, caption = EXTRA_LONG_RUN_STOP)
        }
        runs.marathonPaceText?.let { text ->
            FactRow(
                label = stringResource(R.string.race_marathon_pace),
                value = RaceClocks.durationText(runs.marathonPaceDoneSec),
                caption = "$text.",
                fraction = (runs.marathonPaceDoneSec / runs.marathonPacePlannedSec).toFloat()
            )
        }
        hub.fuel.practice?.let { practice ->
            FactRow(
                label = stringResource(R.string.race_fuel_practice),
                value = pluralStringResource(R.plurals.race_practice_count, practice.total, practice.done, practice.total),
                fraction = share(practice.done, practice.total),
                onClick = actions.onFuel
            )
        }
        hub.cockpit.taper?.let { FactRow(label = stringResource(R.string.race_taper), value = it.startText) }
    }
}

private fun share(part: Int, whole: Int): Float? = if (whole <= 0) null else part.toFloat() / whole

@Composable
private fun TaperCard(taper: CockpitTaper) {
    StrideCard(title = stringResource(R.string.race_taper), subtitle = taper.summary) {
        taper.weeks.forEach { week ->
            FactRow(
                label = stringResource(R.string.race_taper_week, week.weekNumber),
                value = week.volumeText,
                caption = week.cutText,
                fraction = (1 - week.cut).toFloat()
            )
        }
    }
}

private class Todo(
    val id: String,
    val title: String,
    val status: CockpitStatus,
    val statusText: String,
    val text: String,
    val onClick: () -> Unit
)

@Composable
private fun ChecklistCard(hub: RaceHub.Ahead, actions: RaceActions) {
    val todos = hub.cockpit.checklist.map { item -> item.toTodo(actions) } + listOfNotNull(fuelTodo(hub, actions), weekTodo(hub, actions))
    // What needs doing first; things that are done stay visible at the end.
    val sorted = todos.sortedBy { it.status.order() }
    val done = todos.count { it.status == CockpitStatus.DONE }
    StrideCard(
        modifier = Modifier.testTag(RaceTags.CHECKLIST),
        title = stringResource(R.string.race_todo_title),
        subtitle = pluralStringResource(R.plurals.race_todo_count, todos.size, done, todos.size)
    ) {
        Column {
            sorted.forEachIndexed { i, todo ->
                if (i > 0) HorizontalDivider(color = MaterialTheme.colorScheme.surfaceContainerHighest)
                TodoRow(todo)
            }
        }
    }
}

private fun CockpitStatus.order(): Int = when (this) {
    CockpitStatus.ATTENTION -> 0
    CockpitStatus.TO_DO -> 1
    CockpitStatus.ON_TRACK -> 2
    CockpitStatus.LATER -> 3
    CockpitStatus.DONE -> 4
}

private fun CockpitItem.toTodo(actions: RaceActions) = Todo(
    id = id,
    title = title,
    status = status,
    statusText = statusText,
    text = text,
    onClick = when (id) {
        "goal_time" -> actions.onEditGoal
        "fitness_check" -> actions.onRaces
        "pacing_plan", "forecast" -> actions.onPacing
        else -> actions.onPlan
    }
)

@Composable
private fun fuelTodo(hub: RaceHub.Ahead, actions: RaceActions): Todo? {
    val practice = hub.fuel.practice ?: return null
    val status = when {
        practice.done >= practice.total -> CockpitStatus.DONE
        hub.fuel.draft != null -> CockpitStatus.TO_DO
        else -> CockpitStatus.ON_TRACK
    }
    val text = if (hub.fuel.draft != null) {
        stringResource(R.string.race_todo_fuel_log)
    } else {
        pluralStringResource(R.plurals.race_todo_fuel, practice.total, practice.done, practice.total)
    }
    return Todo("fuel", stringResource(R.string.race_fuel_practice), status, status.label, text, actions.onFuel)
}

@Composable
private fun weekTodo(hub: RaceHub.Ahead, actions: RaceActions): Todo {
    val week = hub.week.week
    val status = when {
        week.doneCount == week.itemCount -> CockpitStatus.DONE
        hub.week.isRaceWeek -> CockpitStatus.TO_DO
        else -> CockpitStatus.LATER
    }
    val text = pluralStringResource(R.plurals.race_todo_week, week.itemCount, week.doneCount, week.itemCount)
    return Todo("race_week", stringResource(R.string.raceday_week_title), status, status.label, text, actions.onRaceDay)
}

@Composable
private fun TodoRow(todo: Todo) {
    val tone = when (todo.status) {
        CockpitStatus.DONE, CockpitStatus.ON_TRACK -> StrideTone.Positive
        CockpitStatus.TO_DO -> StrideTone.Accent
        CockpitStatus.LATER -> StrideTone.Neutral
        CockpitStatus.ATTENTION -> StrideTone.Caution
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(role = Role.Button, onClick = todo.onClick)
            .semantics(mergeDescendants = true) {}
            .testTag(RaceTags.todo(todo.id))
            .heightIn(min = 48.dp)
            .padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Icon(imageVector = todo.status.icon(), contentDescription = null, tint = tone.markColor(), modifier = Modifier.size(24.dp))
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            if (stacks()) {
                Text(text = todo.title, style = MaterialTheme.typography.bodyLarge)
                Text(text = todo.statusText, style = MaterialTheme.typography.labelMedium, color = tone.textColor())
            } else {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(text = todo.title, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                    Text(text = todo.statusText, style = MaterialTheme.typography.labelMedium, color = tone.textColor())
                }
            }
            Footnote(todo.text)
        }
        Chevron()
    }
}

private fun CockpitStatus.icon(): ImageVector = when (this) {
    CockpitStatus.DONE -> Icons.Outlined.CheckCircle
    CockpitStatus.ON_TRACK -> Icons.AutoMirrored.Outlined.TrendingUp
    CockpitStatus.TO_DO -> Icons.Outlined.RadioButtonUnchecked
    CockpitStatus.LATER -> Icons.Outlined.Schedule
    CockpitStatus.ATTENTION -> Icons.Outlined.WarningAmber
}
