package org.stride.feature.race

import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.time.LocalDate
import java.time.LocalTime
import org.stride.core.data.repository.OwnedShoe
import org.stride.core.designsystem.component.ChecklistRow
import org.stride.core.designsystem.component.EmptyState
import org.stride.core.designsystem.component.HeroNumber
import org.stride.core.designsystem.component.LeanProgress
import org.stride.core.designsystem.component.PickerButtons
import org.stride.core.designsystem.component.StrideCard
import org.stride.core.designsystem.component.StrideHero
import org.stride.core.designsystem.component.StrideOutlinedButton
import org.stride.core.designsystem.component.StrideTextButton
import org.stride.core.designsystem.component.StrideTimePicker
import org.stride.core.designsystem.component.isolated
import org.stride.core.designsystem.icon.StrideIcon
import org.stride.core.designsystem.icon.vector
import org.stride.core.navigation.FuelRoute
import org.stride.core.navigation.LocalNavigator
import org.stride.core.navigation.PlanRoute
import org.stride.core.navigation.RacePacingRoute
import org.stride.core.navigation.RaceRoute
import org.stride.core.science.plan.RACE_CHECKLIST
import org.stride.core.science.plan.RACE_WEEK_DAYS
import org.stride.core.science.plan.RaceChecklistItem
import org.stride.core.science.plan.RaceWeekPhase
import org.stride.core.science.plan.RaceWeekViewDay
import org.stride.core.shared.plan.SessionModel
import org.stride.core.shared.plan.SessionStepModel
import org.stride.core.shared.race.RaceDayModel
import org.stride.core.shared.race.RaceHub
import org.stride.core.shared.race.RaceTarget
import org.stride.core.shared.race.RaceTargetSource
import org.stride.core.ui.Format
import org.stride.core.ui.LocalIs24HourClock
import org.stride.core.ui.LocalUnitSystem
import org.stride.core.ui.R as CoreUiR

class RaceDayActions(
    val onRetry: () -> Unit = {},
    val onPlan: () -> Unit = {},
    val onRace: () -> Unit = {},
    val onPacing: () -> Unit = {},
    val onFuel: () -> Unit = {},
    val onTick: (String, Boolean) -> Unit = { _, _ -> },
    val onEdit: (String, String?, Int) -> Unit = { _, _, _ -> },
    val onAdd: (String, Int) -> Unit = { _, _ -> },
    val onRemove: (String, Boolean) -> Unit = { _, _ -> },
    val onStartTime: (LocalTime) -> Unit = {},
    val onStart: () -> Unit = {},
    val onUndoStart: () -> Unit = {},
    val onFinish: () -> Unit = {}
)

@Composable
internal fun RaceDayFlow(modifier: Modifier = Modifier, viewModel: RaceDayViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val navigator = LocalNavigator.current
    if (state.isRaceDay) LightSystemIcons()
    RaceDayScreen(
        state = state,
        actions = RaceDayActions(
            onRetry = viewModel::retry,
            onPlan = { navigator.navigate(PlanRoute) },
            onRace = { navigator.navigate(RaceRoute) },
            onPacing = { navigator.navigate(RacePacingRoute) },
            onFuel = { navigator.navigate(FuelRoute) },
            onTick = viewModel::tick,
            onEdit = viewModel::editItem,
            onAdd = viewModel::addItem,
            onRemove = viewModel::removeItem,
            onStartTime = viewModel::setStartTime,
            onStart = viewModel::start,
            onUndoStart = viewModel::undoStart,
            onFinish = {
                viewModel.finish()
                navigator.navigate(RaceRoute)
            }
        ),
        onBack = { navigator.goBack() },
        modifier = modifier
    )
}

/** Race day is black in both themes, so the clock and battery icons must be white while it is open. */
@Composable
private fun LightSystemIcons() {
    val activity = LocalActivity.current
    val view = LocalView.current
    DisposableEffect(activity, view) {
        val bars = activity?.window?.let { WindowCompat.getInsetsController(it, view) }
        val before = bars?.isAppearanceLightStatusBars
        bars?.isAppearanceLightStatusBars = false
        onDispose { if (before != null) bars.isAppearanceLightStatusBars = before }
    }
}

@Composable
fun RaceDayScreen(state: RaceDayUiState, actions: RaceDayActions, onBack: () -> Unit, modifier: Modifier = Modifier) {
    val ahead = state.race.ahead
    // Kept when the phone is turned; the item itself comes from the list again.
    var editingId by rememberSaveable { mutableStateOf<String?>(null) }
    val editing = ahead?.week?.week?.days.orEmpty().flatMap { it.items }.firstOrNull { it.id == editingId }
    var adding by rememberSaveable { mutableStateOf(false) }
    var pickingTime by rememberSaveable { mutableStateOf(false) }
    if (ahead != null && state.isRaceDay) {
        LiveRaceDay(ahead, state.clock, actions, onPickTime = { pickingTime = true }, onBack = onBack, modifier = modifier)
    } else {
        RacePage(
            title = stringResource(R.string.raceday_week_title),
            onBack = onBack,
            modifier = modifier,
            isLoading = state.race.isLoading,
            loadFailed = state.race.loadFailed,
            onRetry = actions.onRetry
        ) {
            when (val hub = state.race.hub) {
                null -> Unit

                is RaceHub.NoRace -> NoRace(hub.hasPlan, actions.onPlan)

                is RaceHub.Passed -> EmptyState(
                    title = stringResource(R.string.raceday_over_title),
                    message = stringResource(R.string.raceday_over_message),
                    icon = StrideIcon.FlagCheckered.vector,
                    actionLabel = stringResource(R.string.raceday_over_action),
                    onAction = actions.onRace
                )

                is RaceHub.Ahead -> {
                    val hold = hub.hold
                    when {
                        hub.halted -> HealthStop()

                        hold?.coversRace == true -> HoldStop(hold)

                        else -> {
                            hold?.let { HoldNotice(it) }
                            RaceWeek(hub, state.shoes, actions, { pickingTime = true }, { editingId = it.id }, { adding = true })
                        }
                    }
                }
            }
        }
    }
    editing?.let { item ->
        ItemDialog(
            item = item,
            onSave = { text, day -> actions.onEdit(item.id, text, day) },
            onRemove = { actions.onRemove(item.id, item.isOwn) },
            onDismiss = { editingId = null }
        )
    }
    if (adding) {
        ItemDialog(item = null, onSave = { text, day -> actions.onAdd(text.orEmpty(), day) }, onRemove = null, onDismiss = {
            adding =
                false
        })
    }
    if (pickingTime) StartTimeDialog(ahead?.inputs?.startTime, actions.onStartTime, onDismiss = { pickingTime = false })
}

private const val M_PER_KM = 1000.0

private val RaceChecklistItem.isOwn: Boolean get() = RACE_CHECKLIST.none { it.id == id }

/** "09:30" the way the phone shows times. */
@Composable
internal fun startTimeText(time: String?): String? {
    val parsed = time?.let { runCatching { LocalTime.parse(it) }.getOrNull() } ?: return null
    return Format.time(parsed, LocalIs24HourClock.current)
}

@Composable
private fun RaceWeek(
    hub: RaceHub.Ahead,
    shoes: List<OwnedShoe>,
    actions: RaceDayActions,
    onPickTime: () -> Unit,
    onEdit: (RaceChecklistItem) -> Unit,
    onAdd: () -> Unit
) {
    val week = hub.week.week
    val before = week.phase == RaceWeekPhase.BEFORE
    val days = week.daysToRace
    StrideHero(
        modifier = Modifier.testTag(RaceTags.DAY_WEEK),
        tag = stringResource(if (before) R.string.race_tag else R.string.race_tag_week),
        number = {
            HeroNumber(
                value = days.toString(),
                unit = pluralStringResource(R.plurals.race_days_unit, days),
                contentDescription = hub.cockpit.countdownText
            )
        },
        title = hub.cockpit.eventName ?: hub.cockpit.raceName,
        supporting = if (before) {
            stringResource(R.string.raceday_week_starts, Format.day(week.days.first().date))
        } else {
            Format.dayWithYear(LocalDate.parse(hub.cockpit.raceDate))
        }
    ) {
        Text(
            text = pluralStringResource(R.plurals.raceday_done_count, week.itemCount, week.doneCount, week.itemCount),
            style = MaterialTheme.typography.labelLarge
        )
        if (week.itemCount > 0) LeanProgress(week.doneCount.toFloat() / week.itemCount, onHero = true)
    }
    StrideCard(title = stringResource(R.string.raceday_details)) {
        FactRow(
            label = stringResource(R.string.raceday_start_time),
            value = startTimeText(hub.inputs.startTime) ?: stringResource(R.string.raceday_set),
            onClick = onPickTime,
            modifier = Modifier.testTag(RaceTags.DAY_START_TIME)
        )
        hub.pacing?.let { pacing ->
            FactRow(
                label = stringResource(R.string.pacing_title),
                value = if (pacing.byEffort) stringResource(R.string.raceday_by_feel) else pacing.targetText,
                caption = if (pacing.byEffort) null else "${pacing.averagePaceText} · ${targetSource(hub.target, pacing)}",
                onClick = actions.onPacing,
                modifier = Modifier.testTag(RaceTags.OPEN_PACING)
            )
        }
        hub.week.fuel?.let { fuel ->
            FactRow(
                label = stringResource(R.string.fuel_title),
                value = stringResource(R.string.fuel_grams, fuel.targetG),
                onClick = actions.onFuel,
                modifier = Modifier.testTag(RaceTags.OPEN_FUEL)
            )
        }
        shoes.forEach { shoe ->
            FactRow(
                label = stringResource(R.string.raceday_shoes),
                value = isolated(Format.distanceWithUnit(shoe.mileage.distanceKm * M_PER_KM, LocalUnitSystem.current, 0)),
                caption = shoe.mileage.name,
                modifier = Modifier.testTag(RaceTags.DAY_SHOES)
            )
        }
    }
    // Each kind of run is explained once, on its first day.
    val explained = week.days.flatMap { hub.sessions[it.date].orEmpty() }.distinctBy { it.type }.map { it.key }.toSet()
    week.days.forEach { day ->
        DayCard(
            day,
            hub.sessions[day.date].orEmpty(),
            actions.onTick,
            explained = explained,
            was = hub.todayWas.takeIf { day.isToday },
            onEdit = onEdit
        )
    }
    StrideOutlinedButton(
        text = stringResource(R.string.raceday_add),
        onClick = onAdd,
        modifier = Modifier.testTag(RaceTags.DAY_ADD)
    )
    Footnote(stringResource(R.string.race_not_medical))
}

/** One day of race week: the planned run, then what to tick off. A day with neither is left out. */
@Composable
internal fun DayCard(
    day: RaceWeekViewDay,
    sessions: List<SessionModel>,
    onTick: (String, Boolean) -> Unit,
    modifier: Modifier = Modifier,
    explained: Set<String> = emptySet(),
    was: String? = null,
    onEdit: ((RaceChecklistItem) -> Unit)? = null
) {
    if (day.items.isEmpty() && sessions.isEmpty()) return
    val name = Format.day(day.date)
    val title = when {
        day.isToday -> stringResource(R.string.raceday_today, name)
        day.daysBefore == 0 -> stringResource(R.string.raceday_race_day, name)
        else -> name
    }
    val planned = sessions.joinToString(" + ") { listOfNotNull(it.title, it.totalsText).joinToString(" · ") }
    StrideCard(modifier = modifier, title = title, subtitle = planned.ifEmpty { null }) {
        if (was != null) BodyText(stringResource(R.string.raceday_changed, was), muted = false)
        sessions.forEach { SessionDetail(it, explain = it.key in explained) }
        if (day.items.isNotEmpty()) {
            Column {
                day.items.forEach { item ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        ChecklistRow(
                            text = item.wording(),
                            checked = item.done,
                            onCheckedChange = { onTick(item.id, it) },
                            supporting = if (item.overdue) stringResource(R.string.raceday_overdue) else null,
                            modifier = Modifier.weight(1f).testTag(RaceTags.item(item.id))
                        )
                        if (onEdit != null) {
                            IconButton(onClick = { onEdit(item) }, modifier = Modifier.testTag(RaceTags.DAY_EDIT)) {
                                Icon(
                                    imageVector = Icons.Outlined.Edit,
                                    contentDescription = stringResource(R.string.raceday_edit_item, item.wording()),
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/** What the session is for, and its steps when there is more to it than one steady run. */
@Composable
private fun SessionDetail(session: SessionModel, explain: Boolean) {
    val steps = session.steps.takeIf { all -> all.size > 1 || all.any { it.repeat > 1 } }.orEmpty()
    if (!explain && steps.isEmpty()) return
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (explain) BodyText(session.purpose)
        steps.forEach { BodyText(stepText(it), muted = false) }
    }
}

/** "Warm-up: 3.2 km easy", or "4 times: 800 m comfortably hard, then 2 min slow jog". */
@Composable
private fun stepText(step: SessionStepModel): String {
    val name = if (step.repeat > 1) {
        pluralStringResource(R.plurals.raceday_times, step.repeat, step.repeat)
    } else {
        step.parts.first().name
    }
    val parts = step.parts.map { part -> listOfNotNull("${part.amountText} ${part.effort}", part.paceText).joinToString(", ") }
    var text = parts.first()
    parts.drop(1).forEach { text = stringResource(R.string.raceday_step_then, text, it) }
    return stringResource(R.string.raceday_step, name, text)
}

/** Which time is being paced for: a goal that is too fast is never used without saying so. */
@Composable
internal fun targetSource(target: RaceTarget?, pacing: RaceDayModel): String {
    val source = stringResource(
        when (target?.source) {
            RaceTargetSource.GOAL -> if (target?.goalTooFast == true) R.string.raceday_source_goal_fast else R.string.raceday_source_goal
            RaceTargetSource.PREDICTION -> R.string.raceday_source_prediction
            RaceTargetSource.CHOSEN, null -> R.string.raceday_source_chosen
        }
    )
    val slowed = pacing.targetText != pacing.goalText
    return if (slowed) stringResource(R.string.raceday_source_heat, source) else source
}

/** The runner's wording, else the app's for a default item. */
@Composable
internal fun RaceChecklistItem.wording(): String = text ?: itemWording(id)?.let { stringResource(it) } ?: id

private fun itemWording(id: String): Int? = when (id) {
    "race_details" -> R.string.raceday_item_race_details
    "travel" -> R.string.raceday_item_travel
    "pace_plan" -> R.string.raceday_item_pace_plan
    "kit_check" -> R.string.raceday_item_kit_check
    "fuel_stock" -> R.string.raceday_item_fuel_stock
    "forecast" -> R.string.raceday_item_forecast
    "familiar_food" -> R.string.raceday_item_familiar_food
    "sleep" -> R.string.raceday_item_sleep
    "bib" -> R.string.raceday_item_bib
    "lay_out_kit" -> R.string.raceday_item_lay_out_kit
    "charge_watch" -> R.string.raceday_item_charge_watch
    "alarm" -> R.string.raceday_item_alarm
    "breakfast" -> R.string.raceday_item_breakfast
    "pack_fuel" -> R.string.raceday_item_pack_fuel
    "drink_to_thirst" -> R.string.raceday_item_drink_to_thirst
    "feel_well" -> R.string.raceday_item_feel_well
    "start_easy" -> R.string.raceday_item_start_easy
    else -> null
}

/** Every default item has its words; a test checks it against the engine's list. */
internal fun hasWording(id: String): Boolean = itemWording(id) != null

/** Dialogs are their own window, so their tags need this to be ids for UI tests. */
@OptIn(ExperimentalComposeUiApi::class)
internal fun Modifier.dialogTags(): Modifier = semantics { testTagsAsResourceId = true }

/** Adds an item ([item] null) or changes one: its words and its day. */
@Composable
private fun ItemDialog(item: RaceChecklistItem?, onSave: (String?, Int) -> Unit, onRemove: (() -> Unit)?, onDismiss: () -> Unit) {
    val shown = item?.wording().orEmpty()
    var text by rememberSaveable { mutableStateOf(shown) }
    var day by rememberSaveable { mutableIntStateOf(item?.daysBefore ?: 1) }
    FormDialog(
        title = stringResource(if (item == null) R.string.raceday_add else R.string.raceday_edit),
        onDismiss = onDismiss,
        confirm = {
            StrideTextButton(
                text = stringResource(R.string.race_save),
                enabled = text.isNotBlank(),
                modifier = Modifier.testTag("raceday.item.save"),
                onClick = {
                    // Unchanged default words stay the app's own, so they follow the phone's language.
                    val own = text.takeUnless { item != null && item.text == null && it == shown }
                    onSave(own, day)
                    onDismiss()
                }
            )
        }
    ) {
        ItemForm(
            text = text,
            day = day,
            onText = { text = it },
            onDay = { day = it },
            onRemove = onRemove?.let {
                {
                    it()
                    onDismiss()
                }
            }
        )
    }
}

/** The words and the day of a checklist item. */
@Composable
internal fun ItemForm(text: String, day: Int, onText: (String) -> Unit, onDay: (Int) -> Unit, onRemove: (() -> Unit)?) {
    val onRaceDay = stringResource(R.string.raceday_on_day)
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        OutlinedTextField(
            value = text,
            onValueChange = onText,
            label = { Text(stringResource(R.string.raceday_item_label)) },
            modifier = Modifier.fillMaxWidth().testTag("raceday.item.text")
        )
        Stepper(
            label = stringResource(R.string.raceday_when),
            value = if (day == 0) onRaceDay else pluralStringResource(R.plurals.raceday_days_before, day, day),
            lessLabel = stringResource(R.string.raceday_later),
            moreLabel = stringResource(R.string.raceday_earlier),
            onLess = { onDay(day - 1) },
            onMore = { onDay(day + 1) },
            lessEnabled = day > 0,
            moreEnabled = day < RACE_WEEK_DAYS,
            stacked = true
        )
        if (onRemove != null) {
            StrideTextButton(text = stringResource(R.string.raceday_remove), onClick = onRemove)
        }
    }
}

@Composable
private fun StartTimeDialog(current: String?, onPick: (LocalTime) -> Unit, onDismiss: () -> Unit) {
    val from = current?.let { runCatching { LocalTime.parse(it) }.getOrNull() } ?: LocalTime.of(DEFAULT_START_HOUR, 0)
    StrideTimePicker(
        title = stringResource(R.string.raceday_start_time),
        initial = from,
        is24Hour = LocalIs24HourClock.current,
        buttons = PickerButtons(
            confirm = stringResource(R.string.race_save),
            dismiss = stringResource(CoreUiR.string.common_cancel),
            confirmModifier = Modifier.testTag("raceday.startTime.save")
        ),
        onPick = {
            onPick(it)
            onDismiss()
        },
        onDismiss = onDismiss,
        // A start time is known exactly.
        typed = true
    )
}

/** Where the time picker opens before a start time is set. */
private const val DEFAULT_START_HOUR = 9
