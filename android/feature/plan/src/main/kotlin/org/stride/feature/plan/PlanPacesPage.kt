package org.stride.feature.plan

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import java.time.LocalDate
import kotlin.math.roundToInt
import org.stride.core.designsystem.component.EmptyState
import org.stride.core.designsystem.component.SectionHeader
import org.stride.core.designsystem.component.SkeletonScreen
import org.stride.core.designsystem.component.StrideButton
import org.stride.core.designsystem.component.StrideCard
import org.stride.core.designsystem.component.StrideOutlinedButton
import org.stride.core.designsystem.component.StrideSheet
import org.stride.core.designsystem.component.StrideTextButton
import org.stride.core.designsystem.component.isolated
import org.stride.core.designsystem.icon.StrideIcon
import org.stride.core.designsystem.icon.vector
import org.stride.core.designsystem.theme.StrideTheme
import org.stride.core.model.UnitSystem
import org.stride.core.science.plan.VisualZone
import org.stride.core.science.vdot.VdotTimeTrial
import org.stride.core.shared.race.HeatStatus
import org.stride.core.ui.Format
import org.stride.core.ui.LocalUnitSystem
import org.stride.core.ui.ScrollToTopOnReselect
import org.stride.core.ui.listContentPadding

/** Callbacks of the paces page. */
data class PaceActions(
    val onHeat: (Boolean) -> Unit = {},
    /** Temperature and dew point, °C. */
    val onTemp: (Double) -> Unit = {},
    val onDewPoint: (Double) -> Unit = {},
    val onTrialOpen: (Boolean) -> Unit = {},
    val onTrialEdit: ((TrialForm) -> TrialForm) -> Unit = {},
    val onTrialSave: () -> Unit = {},
    val onTrialRemove: (VdotTimeTrial) -> Unit = {},
    /** Opens the form on a logged trial. */
    val onTrialChange: (VdotTimeTrial) -> Unit = {}
)

/** Plan → Paces: what each pace is and when to run it, the same paces on a hot day, and time trials. */
@Composable
internal fun PlanPacesPage(state: PlanPacesUiState, actions: PaceActions, onWhy: (MethodsAnchor) -> Unit, modifier: Modifier = Modifier) {
    if (state.isLoading) {
        SkeletonScreen(modifier = modifier)
        return
    }
    val list = rememberLazyListState()
    ScrollToTopOnReselect(list)
    LazyColumn(
        state = list,
        modifier = modifier.fillMaxSize().testTag("plan.paces"),
        contentPadding = listContentPadding(),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        if (state.rows.isEmpty()) {
            item(key = "none") {
                EmptyState(title = stringResource(R.string.plan_paces_none), message = stringResource(R.string.plan_paces_none_text))
            }
        } else {
            item(key = "paces") { PacesCard(state, onWhy) }
            item(key = "heat") { HeatCard(state, actions) }
        }
        item(key = "trials") { TrialsHeader(onAdd = { actions.onTrialOpen(true) }) }
        items(state.trials, key = { it.id }) {
            TrialRow(it, onChange = { actions.onTrialChange(it) }, onRemove = { actions.onTrialRemove(it) })
        }
    }
    state.trial?.let { form -> TrialSheet(form, state.today, actions) }
}

/** The five paces, slow to fast: what each is called, how it should feel, its range, and where it sits next to the rest. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PacesCard(state: PlanPacesUiState, onWhy: (MethodsAnchor) -> Unit) {
    StrideCard(
        title = stringResource(R.string.plan_paces_title),
        subtitle = state.vdot?.let { stringResource(R.string.plan_paces_subtitle, it) }
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
            state.rows.forEach { PaceLine(it, state.paceUnit, byFeel = state.heat?.status == HeatStatus.TOO_HOT) }
        }
        FlowRow {
            WhyLink(stringResource(R.string.plan_why_pace)) { onWhy(MethodsAnchor.PACES) }
            WhyLink(stringResource(R.string.plan_why_vdot)) { onWhy(MethodsAnchor.VDOT) }
        }
    }
}

@Composable
private fun VisualZone.feel(): String = stringResource(
    when (this) {
        VisualZone.E -> R.string.plan_feel_easy
        VisualZone.M -> R.string.plan_feel_marathon
        VisualZone.T -> R.string.plan_feel_threshold
        VisualZone.I -> R.string.plan_feel_interval
        VisualZone.R -> R.string.plan_feel_repetition
    }
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PaceLine(row: PaceRow, unit: String, byFeel: Boolean) {
    val color = StrideTheme.colors.zones[row.zone.zoneIndex]
    Row(
        modifier = Modifier.fillMaxWidth().testTag("plan.pace.${row.zone.name}").semantics(mergeDescendants = true) {},
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        BandLetter(row.zone.name, row.zone.zoneIndex)
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            FlowRow(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(text = isolated(row.zone.label()), style = MaterialTheme.typography.titleSmall, modifier = Modifier.alignByBaseline())
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.alignByBaseline()) {
                    Text(
                        text = isolated(if (byFeel) stringResource(R.string.plan_pace_by_feel) else row.inHeat ?: row.range),
                        style = StrideTheme.numerals.row,
                        modifier = Modifier.alignByBaseline()
                    )
                    if (!byFeel) MutedText(unit, Modifier.alignByBaseline())
                }
            }
            LadderLane(row, color)
            FlowRow(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                MutedText(row.zone.feel())
                MutedText(if (byFeel || row.inHeat != null) stringResource(R.string.plan_pace_usual, row.range) else row.per400)
            }
        }
    }
}

/** The pace's place on the shared axis, slow to fast; decorative, the numbers say the same. */
@Composable
private fun LadderLane(row: PaceRow, color: Color) {
    val width = (row.to - row.from).coerceIn(MIN_LANE, 1f)
    val room = 1f - width
    val at = if (room <= 0f) 0f else (row.from / room).coerceIn(0f, 1f)
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(6.dp)
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.surfaceContainerHighest)
            .clearAndSetSemantics { },
        contentAlignment = BiasAlignment(at * 2 - 1, 0f)
    ) {
        Box(Modifier.fillMaxWidth(width).height(6.dp).background(color, CircleShape))
    }
}

private const val MIN_LANE = 0.04f

/** "Running in the heat?": the day's temperature and dew point slow every pace above, never the other way. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun HeatCard(state: PlanPacesUiState, actions: PaceActions) {
    val on = state.conditions != null
    StrideCard(modifier = Modifier.testTag("plan.heat")) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .toggleable(value = on, role = Role.Switch, onValueChange = actions.onHeat)
                .testTag("plan.heat.switch"),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Icon(StrideIcon.Thermometer.vector, contentDescription = null, modifier = Modifier.size(24.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(text = isolated(stringResource(R.string.plan_heat_title)), style = MaterialTheme.typography.titleSmall)
                MutedText(stringResource(R.string.plan_heat_text))
            }
            Switch(checked = on, onCheckedChange = null)
        }
        val c = state.conditions ?: return@StrideCard
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                FieldLabel(stringResource(R.string.plan_heat_temp))
                Stepper(
                    text = temperature(c.tempC),
                    less = stringResource(R.string.plan_heat_cooler),
                    more = stringResource(R.string.plan_heat_warmer),
                    onLess = { actions.onTemp(c.tempC - 1) }.takeIf { c.tempC > PlanPacesViewModel.MIN_TEMP_C },
                    onMore = { actions.onTemp(c.tempC + 1) }.takeIf { c.tempC < PlanPacesViewModel.MAX_TEMP_C }
                )
            }
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                FieldLabel(stringResource(R.string.plan_heat_dew))
                Stepper(
                    text = temperature(c.dewPointC),
                    less = stringResource(R.string.plan_heat_drier),
                    more = stringResource(R.string.plan_heat_wetter),
                    onLess = { actions.onDewPoint(c.dewPointC - 1) }.takeIf { c.dewPointC > PlanPacesViewModel.MIN_DEW_C },
                    onMore = { actions.onDewPoint(c.dewPointC + 1) }.takeIf { c.dewPointC < c.tempC }
                )
            }
        }
        MutedText(stringResource(R.string.plan_heat_dew_hint))
        state.heat?.let {
            Column(modifier = Modifier.semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }) {
                Text(text = isolated(it.statusText), style = MaterialTheme.typography.titleSmall)
                Text(text = isolated(it.note), style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

/** A temperature in the runner's units; the engine works in °C. */
@Composable
private fun temperature(celsius: Double): String = if (LocalUnitSystem.current == UnitSystem.IMPERIAL) {
    stringResource(R.string.plan_heat_fahrenheit, (celsius * 9 / 5 + 32).roundToInt())
} else {
    stringResource(R.string.plan_heat_celsius, celsius.roundToInt())
}

@Composable
private fun TrialsHeader(onAdd: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SectionHeader(stringResource(R.string.plan_trials_title))
        MutedText(stringResource(R.string.plan_trials_text))
        StrideOutlinedButton(
            text = stringResource(R.string.plan_trial_add),
            onClick = onAdd,
            leadingIcon = StrideIcon.Timer.vector,
            modifier = Modifier.fillMaxWidth().testTag("plan.trial.add")
        )
    }
}

@Composable
private fun TrialRow(trial: VdotTimeTrial, onChange: () -> Unit, onRemove: () -> Unit) {
    val distance = trialDistance(trial.distanceM)
    val day = Format.day(trial.date)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.medium)
            .background(MaterialTheme.colorScheme.surfaceContainerLow)
            .padding(start = 16.dp, top = 8.dp, bottom = 8.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f).semantics(mergeDescendants = true) {}) {
            Text(
                text = isolated(stringResource(R.string.plan_trial_line, distance, Format.duration(trial.timeSec))),
                style = StrideTheme.numerals.row
            )
            MutedText(day)
        }
        IconButton(onClick = onChange, modifier = Modifier.size(48.dp).testTag("plan.trial.edit")) {
            Icon(Icons.Outlined.Edit, contentDescription = stringResource(R.string.plan_trial_edit, distance, day))
        }
        IconButton(onClick = onRemove, modifier = Modifier.size(48.dp).testTag("plan.trial.remove")) {
            Icon(Icons.Outlined.Delete, contentDescription = stringResource(R.string.plan_trial_remove, distance, day))
        }
    }
}

@Composable
private fun trialDistance(metres: Double): String {
    val known = TRIAL_DISTANCES_M.firstOrNull { it == metres }
    return if (known != null) "${(known / 1_000).roundToInt()} km" else Format.distanceWithUnit(metres, LocalUnitSystem.current, 2)
}

@Composable
private fun TrialSheet(form: TrialForm, today: LocalDate, actions: PaceActions) {
    StrideSheet(onDismiss = { actions.onTrialOpen(false) }, containerColor = MaterialTheme.colorScheme.surfaceContainerLow) {
        TrialContent(form, today, actions)
    }
}

/** The time-trial form: the distance, the time, the day and, when it was warm, the temperature. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TrialContent(form: TrialForm, today: LocalDate, actions: PaceActions, modifier: Modifier = Modifier) {
    var pickDate by rememberSaveable { mutableStateOf(false) }
    val units = LocalUnitSystem.current
    Column(
        modifier = modifier
            .fillMaxWidth()
            .testTag("plan.trial.sheet")
            .verticalScroll(rememberScrollState())
            .imePadding()
            .navigationBarsPadding()
            .padding(start = 24.dp, end = 24.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Text(
            text = stringResource(if (form.editing == null) R.string.plan_trial_title else R.string.plan_trial_title_edit),
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.semantics { heading() }
        )
        Text(text = stringResource(R.string.plan_trial_text), style = MaterialTheme.typography.bodyMedium)
        ChoiceTiles(
            choices = TRIAL_DISTANCES_M.map {
                Choice<Double?>(
                    value = it,
                    title = trialDistance(it),
                    supporting = stringResource(R.string.plan_trial_laps, Format.number(it / TRACK_LAP_M, 1).removeSuffix(".0")),
                    tag = "plan.trial.${it.roundToInt()}"
                )
            } + Choice(null, stringResource(R.string.plan_race_other), stringResource(R.string.plan_race_other_hint), "plan.trial.other"),
            selected = form.distanceM,
            onSelect = { d -> actions.onTrialEdit { it.copy(distanceM = d) } },
            columns = 2
        )
        if (form.distanceM == null) {
            OutlinedTextField(
                value = form.customDistance,
                onValueChange = { v -> actions.onTrialEdit { it.copy(customDistance = v) } },
                label = { Text(stringResource(R.string.plan_custom_distance)) },
                suffix = { Text(isolated(Format.distanceUnit(units))) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                modifier = Modifier.fillMaxWidth().testTag("plan.trial.distance")
            )
        }
        OutlinedTextField(
            value = form.time,
            onValueChange = { v -> actions.onTrialEdit { it.copy(time = v) } },
            label = { Text(stringResource(R.string.plan_trial_time)) },
            placeholder = { Text(stringResource(R.string.plan_trial_time_placeholder)) },
            singleLine = true,
            isError = form.error != null,
            keyboardOptions = GoalTimeKeyboardOptions,
            modifier = Modifier.fillMaxWidth().testTag("plan.trial.time")
        )
        OpenRow(
            title = if (form.date == today) stringResource(R.string.plan_trial_today) else Format.dayWithYear(form.date),
            supporting = stringResource(R.string.plan_trial_date),
            icon = StrideIcon.Calendar.vector,
            onClick = { pickDate = true },
            modifier = Modifier.testTag("plan.trial.date")
        )
        TrialTemperature(form.tempC, onChange = { t -> actions.onTrialEdit { it.copy(tempC = t) } })
        form.error?.let {
            Text(
                text = isolated(it.resolve()),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
            )
        }
        StrideButton(
            text = stringResource(R.string.plan_trial_save),
            onClick = actions.onTrialSave,
            loading = form.saving,
            modifier = Modifier.fillMaxWidth().testTag("plan.trial.save")
        )
    }
    if (pickDate) {
        PlanDatePicker(
            initial = form.date,
            latest = today,
            onPick = { d ->
                pickDate = false
                actions.onTrialEdit { it.copy(date = d) }
            },
            onDismiss = { pickDate = false }
        )
    }
}

private const val TRACK_LAP_M = 400.0

/** The temperature it was run in, when the runner knows it: heat costs time, so the engine allows for it. */
@Composable
private fun TrialTemperature(tempC: Int?, onChange: (Int?) -> Unit) {
    if (tempC == null) {
        StrideTextButton(
            text = stringResource(R.string.plan_trial_add_temp),
            onClick = { onChange(TRIAL_TEMP_C) },
            modifier = Modifier.testTag("plan.trial.temp")
        )
        return
    }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        FieldLabel(stringResource(R.string.plan_heat_temp))
        Stepper(
            text = temperature(tempC.toDouble()),
            less = stringResource(R.string.plan_heat_cooler),
            more = stringResource(R.string.plan_heat_warmer),
            onLess = { onChange(tempC - 1) }.takeIf { tempC > MIN_TRIAL_TEMP_C },
            onMore = { onChange(tempC + 1) }.takeIf { tempC < PlanPacesViewModel.MAX_TEMP_C }
        )
    }
}

private const val TRIAL_TEMP_C = 20
private const val MIN_TRIAL_TEMP_C = -20
