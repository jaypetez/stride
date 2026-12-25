package org.stride.feature.race

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SelectableDates
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import org.stride.core.data.race.FuelHub
import org.stride.core.designsystem.component.HeroButton
import org.stride.core.designsystem.component.HeroNumber
import org.stride.core.designsystem.component.SegmentedSwitch
import org.stride.core.designsystem.component.StrideButton
import org.stride.core.designsystem.component.StrideCard
import org.stride.core.designsystem.component.StrideHero
import org.stride.core.designsystem.component.StrideOutlinedButton
import org.stride.core.designsystem.component.StrideTextButton
import org.stride.core.designsystem.theme.HeroTone
import org.stride.core.designsystem.theme.StrideTheme
import org.stride.core.designsystem.theme.StrideTone
import org.stride.core.designsystem.theme.markColor
import org.stride.core.designsystem.theme.rememberStrideHaptics
import org.stride.core.navigation.LocalNavigator
import org.stride.core.navigation.PlanRoute
import org.stride.core.science.fuel.FUEL_PRODUCT_MAX_CARBS_G
import org.stride.core.science.fuel.FUEL_PRODUCT_MIN_CARBS_G
import org.stride.core.science.fuel.FuelIntake
import org.stride.core.science.fuel.FuelProduct
import org.stride.core.science.fuel.FuelSchedule
import org.stride.core.science.fuel.FuelVisibility
import org.stride.core.science.fuel.GutChange
import org.stride.core.science.fuel.RaceFuel
import org.stride.core.science.fuel.StomachComfort
import org.stride.core.shared.fuel.FuelLogDraft
import org.stride.core.shared.fuel.FuelLogEntry
import org.stride.core.shared.fuel.FuelSessionModel
import org.stride.core.shared.race.RaceClocks
import org.stride.core.ui.Format
import org.stride.core.ui.LocalUnitSystem
import org.stride.core.ui.R as CoreUiR

class FuelActions(
    val onRetry: () -> Unit = {},
    val onPlan: () -> Unit = {},
    val onLog: (StomachComfort) -> Unit = {},
    val onLoggedShown: () -> Unit = {},
    val onSaveEntry: (FuelLogEntry) -> Unit = {},
    val onDeleteEntry: (String) -> Unit = {},
    val onSaveProduct: (String, Double, String?) -> Unit = { _, _, _ -> },
    val onDeleteProduct: (String) -> Unit = {},
    val onRate: (Double) -> Unit = {}
)

@Composable
internal fun FuelFlow(modifier: Modifier = Modifier, viewModel: FuelViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val navigator = LocalNavigator.current
    FuelScreen(
        state = state,
        actions = FuelActions(
            onRetry = viewModel::retry,
            onPlan = { navigator.navigate(PlanRoute) },
            onLog = viewModel::log,
            onLoggedShown = viewModel::loggedShown,
            onSaveEntry = viewModel::saveEntry,
            onDeleteEntry = viewModel::deleteEntry,
            onSaveProduct = viewModel::saveProduct,
            onDeleteProduct = viewModel::deleteProduct,
            onRate = viewModel::setRate
        ),
        onBack = { navigator.goBack() },
        modifier = modifier
    )
}

/** What a product dialog is open for: a new one, or an existing one. */
private data class ProductEdit(val product: FuelProduct?)

/** The open dialogs, kept when the phone is turned. An empty list is a closed one. */
private val ProductEditSaver = listSaver<ProductEdit?, Any?>(
    save = { edit -> if (edit == null) emptyList() else listOf(edit.product?.id, edit.product?.name, edit.product?.carbsG) },
    restore = { (id, name, carbsG) ->
        ProductEdit(if (id == null) null else FuelProduct(id as String, name as String, carbsG as Double))
    }
)

private val EntrySaver = listSaver<FuelLogEntry?, Any?>(
    save = { e ->
        if (e == null) {
            emptyList()
        } else {
            listOf(
                e.id,
                e.date,
                e.durationMin,
                e.plannedG,
                e.takenG,
                e.comfort.name,
                e.note,
                e.activityId,
                e.sessionKey,
                e.sweatLossMlPerHour
            )
        }
    },
    restore = {
        val at = it.iterator()
        FuelLogEntry(
            id = at.next() as String,
            date = at.next() as String,
            durationMin = at.next() as Double,
            plannedG = at.next() as Double,
            takenG = at.next() as Double,
            comfort = StomachComfort.valueOf(at.next() as String),
            note = at.next() as String?,
            activityId = at.next() as Long?,
            sessionKey = at.next() as String?,
            sweatLossMlPerHour = at.next() as Int?
        )
    }
)

@Composable
fun FuelScreen(state: FuelUiState, actions: FuelActions, onBack: () -> Unit, modifier: Modifier = Modifier) {
    val snackbar = remember { SnackbarHostState() }
    var entry by rememberSaveable(stateSaver = EntrySaver) { mutableStateOf(null) }
    var product by rememberSaveable(stateSaver = ProductEditSaver) { mutableStateOf(null) }
    LoggedMessage(state.justLogged, snackbar, onEdit = { entry = it }, onShown = actions.onLoggedShown)
    RacePage(
        title = stringResource(R.string.fuel_title),
        onBack = onBack,
        modifier = modifier,
        isLoading = state.isLoading,
        loadFailed = state.loadFailed,
        onRetry = actions.onRetry,
        snackbar = snackbar
    ) {
        val hub = state.hub ?: return@RacePage
        val model = hub.model
        val held = hub.hold?.takeIf { it.coversRace && model.visibility != FuelVisibility.STOP }
        if (held == null && model.visibility != FuelVisibility.STOP) hub.hold?.let { HoldNotice(it) }
        when {
            model.visibility == FuelVisibility.STOP -> HealthStop()

            held != null -> HoldStop(held)

            model.seeProfessional -> StrideHero(
                modifier = Modifier.testTag(RaceTags.FUEL_HERO),
                tone = HeroTone.Calm,
                title = stringResource(R.string.fuel_hidden_title),
                supporting = stringResource(R.string.fuel_hidden_message)
            )

            model.race == null -> StrideHero(
                modifier = Modifier.testTag(RaceTags.FUEL_HERO),
                tone = HeroTone.Calm,
                title = stringResource(if (hub.hasRace) R.string.fuel_no_time_title else R.string.fuel_no_race_title),
                supporting = stringResource(if (hub.hasRace) R.string.fuel_no_time_message else R.string.fuel_no_race_message),
                actions = { HeroButton(text = stringResource(R.string.race_none_open_plan), onClick = actions.onPlan) }
            )

            else -> NextRunHero(model.nextRun, model.products.isEmpty())
        }
        if (!model.seeProfessional && held == null) {
            hub.draft?.let { draft -> LogCard(draft, actions.onLog, onAmount = { entry = draft.toEntry(StomachComfort.GOOD) }) }
            Progression(hub)
            model.race?.let { RaceCard(it, model.raceSchedule, model.startsLowerAfterUpset, actions.onRate) }
            ProductsCard(model.products, onOpen = { product = ProductEdit(it) })
        }
        LogHistory(hub, onOpen = { entry = it })
        DrinkCard(model.hydration.ceilingMlPerHour)
        Footnote(stringResource(R.string.race_not_medical))
    }
    entry?.let { open ->
        EntryDialog(
            entry = open,
            today = LocalDate.parse(state.hub?.today ?: open.date),
            onSave = actions.onSaveEntry,
            onDelete = if (open.id.isBlank()) null else ({ actions.onDeleteEntry(open.id) }),
            onDismiss = { entry = null }
        )
    }
    product?.let { edit ->
        ProductDialog(edit.product, actions.onSaveProduct, actions.onDeleteProduct, onDismiss = { product = null })
    }
}

@Composable
private fun LoggedMessage(logged: FuelLogEntry?, snackbar: SnackbarHostState, onEdit: (FuelLogEntry) -> Unit, onShown: () -> Unit) {
    val message = logged?.let { stringResource(R.string.fuel_logged, Format.number(it.takenG, 0)) }
    val edit = stringResource(R.string.fuel_edit)
    LaunchedEffect(logged) {
        if (logged == null || message == null) return@LaunchedEffect
        val result = snackbar.showSnackbar(message, actionLabel = edit, duration = SnackbarDuration.Long)
        if (result == SnackbarResult.ActionPerformed) onEdit(logged)
        onShown()
    }
}

@Composable
private fun NextRunHero(next: FuelSessionModel?, noProducts: Boolean) {
    if (next == null) {
        StrideHero(
            modifier = Modifier.testTag(RaceTags.FUEL_HERO),
            tone = HeroTone.Calm,
            title = stringResource(R.string.fuel_none_title),
            supporting = stringResource(R.string.fuel_none_message)
        )
        return
    }
    val step = next.step
    val schedule = next.schedule
    val planned = if (schedule.plannedG > 0) schedule.plannedG else step.totalG.toDouble()
    StrideHero(
        modifier = Modifier.testTag(RaceTags.FUEL_HERO),
        tag = stringResource(R.string.fuel_next_run),
        number = {
            HeroNumber(
                value = Format.number(planned, 0),
                unit = stringResource(R.string.fuel_unit),
                contentDescription = stringResource(R.string.fuel_carbs_spoken, Format.number(planned, 0))
            )
        },
        title = stringResource(
            R.string.fuel_run_title,
            Format.day(step.date),
            RaceClocks.durationText(step.durationMin * SECONDS_PER_MINUTE)
        ),
        supporting = listOf(
            stringResource(R.string.fuel_rate_carbs, Format.number(step.gPerHour, 0)),
            changeText(step.change)
        ).joinToString(". ")
    ) {
        if (schedule.intakes.isEmpty()) {
            if (noProducts) {
                Text(
                    text = stringResource(R.string.fuel_no_products),
                    style = MaterialTheme.typography.bodyMedium,
                    color = StrideTheme.colors.onHeroMuted
                )
            }
        } else {
            FuelLane(
                marks = schedule.intakes.map { (it.atMin / step.durationMin).toFloat() },
                description = pluralStringResource(R.plurals.fuel_lane_spoken, schedule.intakes.size, schedule.intakes.size),
                track = Color.Black.copy(alpha = 0.24f),
                dot = StrideTheme.colors.achievement
            )
            Intakes(schedule.intakes)
            // Whole servings rarely add up to the target; say so rather than leave two numbers that disagree.
            if (Format.number(planned, 0) != schedule.targetG.toString()) {
                Text(
                    text = stringResource(R.string.fuel_target_near, schedule.targetG),
                    style = MaterialTheme.typography.bodySmall,
                    color = StrideTheme.colors.onHeroMuted
                )
            }
        }
    }
}

private const val SECONDS_PER_MINUTE = 60

@Composable
private fun changeText(change: GutChange): String = stringResource(
    when (change) {
        GutChange.START -> R.string.fuel_change_start
        GutChange.UP -> R.string.fuel_change_up
        GutChange.HOLD -> R.string.fuel_change_hold
        GutChange.DOWN -> R.string.fuel_change_down
    }
)

/** "0:30  Gel", one line per serving; with a distance in a race. */
@Composable
private fun Intakes(intakes: List<FuelIntake>) {
    val units = LocalUnitSystem.current
    val stacks = stacks()
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        intakes.forEach { intake ->
            if (stacks) {
                val at = listOfNotNull(RaceClocks.atText(intake.atMin), intake.atDistanceM?.let { Format.distanceWithUnit(it, units, 1) })
                Column(modifier = Modifier.semantics(mergeDescendants = true) {}) {
                    Text(text = at.joinToString(" · "), style = StrideTheme.numerals.row)
                    Text(text = servings(intake), style = MaterialTheme.typography.bodyLarge)
                }
                return@forEach
            }
            Row(
                modifier = Modifier.fillMaxWidth().semantics(mergeDescendants = true) {
                },
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(text = RaceClocks.atText(intake.atMin), style = StrideTheme.numerals.row, modifier = Modifier.widthIn(min = 56.dp))
                Text(text = servings(intake), style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                intake.atDistanceM?.let { Text(text = Format.distanceWithUnit(it, units, 1), style = StrideTheme.numerals.row) }
            }
        }
    }
}

/** Tap one opens the three answers, tap two saves the planned amount. With nothing planned, it asks for the amount. */
@Composable
private fun LogCard(draft: FuelLogDraft, onLog: (StomachComfort) -> Unit, onAmount: () -> Unit) {
    val planned = draft.plannedG > 0
    var asking by rememberSaveable(draft.run.activityId) { mutableStateOf(false) }
    val haptics = rememberStrideHaptics()
    StrideCard(
        title = stringResource(R.string.fuel_log_title, Format.day(draft.run.date)),
        subtitle = if (planned) stringResource(R.string.fuel_log_amount, Format.number(draft.plannedG, 0)) else null
    ) {
        if (!asking) {
            BodyText(stringResource(if (planned) R.string.fuel_log_help else R.string.fuel_log_help_unplanned))
            StrideButton(
                text = stringResource(R.string.fuel_log_action),
                onClick = { if (planned) asking = true else onAmount() },
                modifier = Modifier.testTag(RaceTags.FUEL_LOG)
            )
        } else {
            Text(text = stringResource(R.string.fuel_log_question), style = MaterialTheme.typography.bodyLarge)
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                StomachComfort.entries.forEach { comfort ->
                    StrideOutlinedButton(
                        text = comfortText(comfort),
                        onClick = {
                            haptics.confirm()
                            onLog(comfort)
                        },
                        modifier = Modifier.fillMaxWidth().testTag(RaceTags.comfort(comfort.wire))
                    )
                }
            }
        }
    }
}

@Composable
private fun comfortText(comfort: StomachComfort): String = stringResource(
    when (comfort) {
        StomachComfort.GOOD -> R.string.fuel_comfort_good
        StomachComfort.MILD -> R.string.fuel_comfort_mild
        StomachComfort.BAD -> R.string.fuel_comfort_bad
    }
)

private const val STEPS_SHOWN = 6

@Composable
private fun Progression(hub: FuelHub) {
    val training = hub.model.training ?: return
    if (training.steps.isEmpty() || training.goalGPerHour <= 0) return
    StrideCard(
        title = stringResource(R.string.fuel_progress_title),
        subtitle = hub.practice?.let { pluralStringResource(R.plurals.fuel_progress_count, it.total, it.done, it.total) }
    ) {
        BodyText(stringResource(R.string.fuel_progress_help, Format.number(training.goalGPerHour, 0)))
        training.steps.take(STEPS_SHOWN).forEach { step ->
            FactRow(
                label = Format.day(step.date),
                value = stringResource(R.string.fuel_rate, Format.number(step.gPerHour, 0)),
                caption = changeText(step.change),
                fraction = (step.gPerHour / training.goalGPerHour).toFloat()
            )
        }
        val more = training.steps.size - STEPS_SHOWN
        if (more > 0) Footnote(pluralStringResource(R.plurals.fuel_progress_more, more, more))
    }
}

/** Engineering default: the race rate moves in steps the gut plan also uses. */
private const val RATE_STEP = 5

@Composable
private fun RaceCard(race: RaceFuel, schedule: FuelSchedule?, afterUpset: Boolean, onRate: (Double) -> Unit) {
    val range = race.range
    StrideCard(
        title = stringResource(R.string.fuel_race_title),
        subtitle = stringResource(R.string.fuel_race_target, Format.number(race.raceGPerHour, 0))
    ) {
        if (range.highGPerHour == 0) {
            BodyText(stringResource(R.string.fuel_race_none))
            return@StrideCard
        }
        Stepper(
            label = stringResource(R.string.fuel_race_goal),
            value = stringResource(R.string.fuel_rate, Format.number(race.goalGPerHour, 0)),
            lessLabel = stringResource(R.string.fuel_rate_less),
            moreLabel = stringResource(R.string.fuel_rate_more),
            onLess = { onRate((race.goalGPerHour - RATE_STEP).coerceAtLeast(range.lowGPerHour.toDouble())) },
            onMore = { onRate((race.goalGPerHour + RATE_STEP).coerceAtMost(range.highGPerHour.toDouble())) },
            lessEnabled = race.goalGPerHour > range.lowGPerHour,
            moreEnabled = race.goalGPerHour < range.highGPerHour,
            tag = "fuel.rate"
        )
        BodyText(stringResource(R.string.fuel_race_range, range.lowGPerHour, range.highGPerHour))
        if (race.limitedByPractice) {
            val why = if (afterUpset) R.string.fuel_race_upset else R.string.fuel_race_limited
            BodyText(stringResource(why, Format.number(race.raceGPerHour, 0)), muted = false)
        }
        if (range.needsMixedSources) BodyText(stringResource(R.string.fuel_race_mixed))
        when {
            schedule == null -> Unit
            schedule.intakes.isEmpty() -> BodyText(stringResource(R.string.fuel_race_no_products, schedule.targetG))
            else -> Intakes(schedule.intakes)
        }
        if (schedule?.servingsTooLarge == true) Footnote(stringResource(R.string.fuel_servings_large))
    }
}

@Composable
private fun ProductsCard(products: List<FuelProduct>, onOpen: (FuelProduct?) -> Unit) {
    StrideCard(title = stringResource(R.string.fuel_products)) {
        if (products.isEmpty()) BodyText(stringResource(R.string.fuel_products_none))
        products.forEach { product ->
            FactRow(
                label = product.name,
                value = stringResource(R.string.fuel_grams_exact, Format.number(product.carbsG, 0)),
                onClick = { onOpen(product) },
                modifier = Modifier.testTag("fuel.product.${product.id}")
            )
        }
        StrideOutlinedButton(
            text = stringResource(R.string.fuel_product_add),
            onClick = { onOpen(null) },
            modifier = Modifier.testTag(RaceTags.FUEL_ADD_PRODUCT)
        )
    }
}

private const val LOG_SHOWN = 8
private const val MANUAL_MINUTES = 90.0

@Composable
private fun LogHistory(hub: FuelHub, onOpen: (FuelLogEntry) -> Unit) {
    var all by rememberSaveable { mutableStateOf(false) }
    val log = hub.model.log
    // Hidden targets leave the log as it was, but ask for nothing new.
    if (log.isEmpty() && hub.model.seeProfessional) return
    StrideCard(title = stringResource(R.string.fuel_history)) {
        if (log.isEmpty()) BodyText(stringResource(R.string.fuel_history_none))
        (if (all) log else log.take(LOG_SHOWN)).forEach { entry ->
            FactRow(
                label = Format.day(entry.date),
                value = stringResource(R.string.fuel_grams_exact, Format.number(entry.takenG, 0)),
                caption = "${RaceClocks.durationText(entry.durationMin * SECONDS_PER_MINUTE)} · ${comfortText(entry.comfort)}",
                onClick = { onOpen(entry) },
                modifier = Modifier.testTag("fuel.entry")
            )
        }
        if (!all &&
            log.size > LOG_SHOWN
        ) {
            LinkButton(text = stringResource(R.string.fuel_history_all, log.size), onClick = { all = true })
        }
        if (!hub.model.seeProfessional) {
            LinkButton(
                text = stringResource(R.string.fuel_history_add),
                onClick = { onOpen(FuelLogEntry("", hub.today, MANUAL_MINUTES, 0.0, 0.0, StomachComfort.GOOD)) },
                modifier = Modifier.testTag("fuel.log.manual")
            )
        }
    }
}

/** Always shown: drinking too much is the danger here, more than drinking too little. */
@Composable
private fun DrinkCard(ceilingMlPerHour: Double?) {
    StrideCard {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(imageVector = Icons.Outlined.WarningAmber, contentDescription = null, tint = StrideTone.Caution.markColor())
            Text(text = stringResource(R.string.fuel_drink_title), style = MaterialTheme.typography.titleMedium)
        }
        BodyText(stringResource(R.string.fuel_drink_message), muted = false)
        if (ceilingMlPerHour != null) BodyText(stringResource(R.string.fuel_drink_ceiling, Format.number(ceilingMlPerHour, 0)))
    }
}

private const val TAKEN_STEP = 5.0
private const val MINUTES_STEP = 5.0

@Composable
private fun EntryDialog(
    entry: FuelLogEntry,
    today: LocalDate,
    onSave: (FuelLogEntry) -> Unit,
    onDelete: (() -> Unit)?,
    onDismiss: () -> Unit
) {
    var date by rememberSaveable { mutableStateOf(entry.date) }
    var pickingDay by rememberSaveable { mutableStateOf(false) }
    if (pickingDay) DayPicker(LocalDate.parse(date), today, onPick = { date = it.toString() }, onDismiss = { pickingDay = false })
    var taken by rememberSaveable { mutableDoubleStateOf(entry.takenG) }
    var minutes by rememberSaveable { mutableDoubleStateOf(entry.durationMin) }
    var comfort by rememberSaveable { mutableStateOf(entry.comfort) }
    AlertDialog(
        modifier = Modifier.dialogTags(),
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.fuel_entry_title, Format.day(date))) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                // A run from the watch already knows its day and how long it took.
                if (entry.activityId == null) {
                    FactRow(
                        label = stringResource(R.string.fuel_entry_day),
                        value = Format.day(date),
                        onClick = { pickingDay = true },
                        modifier = Modifier.testTag("fuel.entry.day")
                    )
                }
                Stepper(
                    label = stringResource(R.string.fuel_entry_taken),
                    value = stringResource(R.string.fuel_grams_exact, Format.number(taken, 0)),
                    lessLabel = stringResource(R.string.fuel_entry_taken_less),
                    moreLabel = stringResource(R.string.fuel_entry_taken_more),
                    onLess = { taken = (taken - TAKEN_STEP).coerceAtLeast(0.0) },
                    onMore = { taken += TAKEN_STEP },
                    lessEnabled = taken > 0,
                    tag = "fuel.entry.taken"
                )
                if (entry.activityId == null) {
                    Stepper(
                        label = stringResource(R.string.fuel_entry_minutes),
                        value = RaceClocks.durationText(minutes * SECONDS_PER_MINUTE),
                        lessLabel = stringResource(R.string.fuel_entry_minutes_less),
                        moreLabel = stringResource(R.string.fuel_entry_minutes_more),
                        onLess = { minutes = (minutes - MINUTES_STEP).coerceAtLeast(MINUTES_STEP) },
                        onMore = { minutes += MINUTES_STEP },
                        lessEnabled = minutes > MINUTES_STEP
                    )
                }
                Text(text = stringResource(R.string.fuel_log_question), style = MaterialTheme.typography.bodyLarge)
                SegmentedSwitch(
                    options = StomachComfort.entries,
                    selected = comfort,
                    onSelect = { comfort = it },
                    label = { comfortText(it) }
                )
                if (onDelete != null) {
                    StrideTextButton(
                        text = stringResource(R.string.fuel_delete),
                        onClick = {
                            onDelete()
                            onDismiss()
                        }
                    )
                }
            }
        },
        confirmButton = {
            StrideTextButton(
                text = stringResource(R.string.race_save),
                modifier = Modifier.testTag(RaceTags.FUEL_SAVE_AMOUNT),
                onClick = {
                    onSave(entry.copy(date = date, takenG = taken, durationMin = minutes, comfort = comfort))
                    onDismiss()
                }
            )
        },
        dismissButton = { StrideTextButton(text = stringResource(CoreUiR.string.common_cancel), onClick = onDismiss) }
    )
}

/** Today or any day before it: nothing is logged ahead of the run. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DayPicker(initial: LocalDate, today: LocalDate, onPick: (LocalDate) -> Unit, onDismiss: () -> Unit) {
    val last = today.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
    val picker = rememberDatePickerState(
        initialSelectedDateMillis = initial.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli(),
        selectableDates = object : SelectableDates {
            override fun isSelectableDate(utcTimeMillis: Long) = utcTimeMillis <= last
        }
    )
    DatePickerDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            StrideTextButton(
                text = stringResource(CoreUiR.string.common_ok),
                onClick = {
                    picker.selectedDateMillis?.let { onPick(Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate()) }
                    onDismiss()
                }
            )
        },
        dismissButton = { StrideTextButton(text = stringResource(CoreUiR.string.common_cancel), onClick = onDismiss) }
    ) { DatePicker(state = picker) }
}

@Composable
private fun ProductDialog(
    product: FuelProduct?,
    onSave: (String, Double, String?) -> Unit,
    onDelete: (String) -> Unit,
    onDismiss: () -> Unit
) {
    var name by rememberSaveable { mutableStateOf(product?.name.orEmpty()) }
    var grams by rememberSaveable { mutableStateOf(product?.carbsG?.let { Format.number(it, 0) }.orEmpty()) }
    val carbs = grams.trim().replace(',', '.').toDoubleOrNull()
    val valid = name.isNotBlank() && carbs != null && carbs in FUEL_PRODUCT_MIN_CARBS_G..FUEL_PRODUCT_MAX_CARBS_G
    FormDialog(
        title = stringResource(if (product == null) R.string.fuel_product_add else R.string.fuel_product_edit),
        onDismiss = onDismiss,
        confirm = {
            StrideTextButton(
                text = stringResource(R.string.race_save),
                enabled = valid,
                modifier = Modifier.testTag("fuel.product.save"),
                onClick = {
                    if (carbs != null) onSave(name, carbs, product?.id)
                    onDismiss()
                }
            )
        }
    ) {
        ProductForm(
            name = name,
            grams = grams,
            valid = valid,
            onName = { name = it },
            onGrams = { grams = it },
            onDelete = product?.let {
                {
                    onDelete(it.id)
                    onDismiss()
                }
            }
        )
    }
}

/** A product: its name and the carbs printed on the pack. */
@Composable
internal fun ProductForm(
    name: String,
    grams: String,
    valid: Boolean,
    onName: (String) -> Unit,
    onGrams: (String) -> Unit,
    onDelete: (() -> Unit)?
) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        OutlinedTextField(
            value = name,
            onValueChange = onName,
            singleLine = true,
            label = { Text(stringResource(R.string.fuel_product_name)) },
            modifier = Modifier.fillMaxWidth().testTag("fuel.product.name")
        )
        OutlinedTextField(
            value = grams,
            onValueChange = onGrams,
            singleLine = true,
            isError = grams.isNotBlank() && !valid && name.isNotBlank(),
            label = { Text(stringResource(R.string.fuel_product_carbs)) },
            supportingText = { Text(stringResource(R.string.fuel_product_carbs_help)) },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
            modifier = Modifier.fillMaxWidth().testTag("fuel.product.carbs")
        )
        if (onDelete != null) StrideTextButton(text = stringResource(R.string.fuel_delete), onClick = onDelete)
    }
}
