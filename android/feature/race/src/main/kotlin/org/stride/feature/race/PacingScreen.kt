package org.stride.feature.race

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import org.stride.core.designsystem.component.HeroButton
import org.stride.core.designsystem.component.HeroNumber
import org.stride.core.designsystem.component.SegmentedSwitch
import org.stride.core.designsystem.component.StatusPill
import org.stride.core.designsystem.component.StrideButton
import org.stride.core.designsystem.component.StrideCard
import org.stride.core.designsystem.component.StrideHero
import org.stride.core.designsystem.component.StrideOutlinedButton
import org.stride.core.designsystem.component.StrideTextButton
import org.stride.core.designsystem.component.TabularNumber
import org.stride.core.designsystem.theme.HeroTone
import org.stride.core.designsystem.theme.StrideTheme
import org.stride.core.designsystem.theme.StrideTone
import org.stride.core.designsystem.theme.markColor
import org.stride.core.designsystem.theme.rememberStrideHaptics
import org.stride.core.model.UnitSystem
import org.stride.core.navigation.LocalNavigator
import org.stride.core.navigation.PlanRoute
import org.stride.core.shared.race.CockpitGoal
import org.stride.core.shared.race.ExpectedConditions
import org.stride.core.shared.race.HeatStatus
import org.stride.core.shared.race.HeatView
import org.stride.core.shared.race.RaceDayModel
import org.stride.core.shared.race.RaceDayOutcome
import org.stride.core.shared.race.RaceDaySplit
import org.stride.core.shared.race.RaceHub
import org.stride.core.shared.race.RaceSplits
import org.stride.core.shared.race.RaceTarget
import org.stride.core.shared.race.RaceTargetSource
import org.stride.core.ui.Format
import org.stride.core.ui.LocalUnitSystem
import org.stride.core.ui.R as CoreUiR
import org.stride.core.ui.UiText

class PacingActions(
    val onRetry: () -> Unit = {},
    val onPlan: () -> Unit = {},
    val onTarget: (Double?) -> Unit = {},
    val onStep: (Int) -> Unit = {},
    val onNegativeSplit: (Boolean) -> Unit = {},
    val onMiles: (Boolean) -> Unit = {},
    val onConditions: (ExpectedConditions?) -> Unit = {},
    val onImport: () -> Unit = {},
    val onRemoveCourse: () -> Unit = {},
    val onReady: (Boolean) -> Unit = {},
    val onShareText: (String) -> Unit = {},
    val onShareImage: suspend (ImageBitmap) -> Unit = {}
)

@Composable
internal fun PacingFlow(modifier: Modifier = Modifier, viewModel: PacingViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val navigator = LocalNavigator.current
    val context = LocalContext.current
    val chooser = stringResource(R.string.pacing_share_chooser)
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) viewModel.importCourse(displayName(context, uri)) { context.contentResolver.openInputStream(uri) }
    }
    PacingScreen(
        state = state,
        actions = PacingActions(
            onRetry = viewModel::retry,
            onPlan = { navigator.navigate(PlanRoute) },
            onTarget = viewModel::setTarget,
            onStep = viewModel::stepTarget,
            onNegativeSplit = viewModel::setNegativeSplit,
            onMiles = viewModel::setMiles,
            onConditions = viewModel::setConditions,
            // File managers disagree about GPX's type, so every file is offered and the reader checks the content.
            onImport = { picker.launch(arrayOf("*/*")) },
            onRemoveCourse = viewModel::removeCourse,
            onReady = viewModel::setReady,
            onShareText = { text ->
                val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
                context.startActivity(Intent.createChooser(send, chooser))
            },
            onShareImage = { image -> context.startActivity(paceBandShare(context, image, chooser)) }
        ),
        onBack = { navigator.goBack() },
        modifier = modifier
    )
}

/** The picked file's own name; null when the provider does not say. */
private fun displayName(context: Context, uri: Uri): String? = try {
    context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { row ->
        if (row.moveToFirst()) row.getString(0) else null
    }
} catch (_: SecurityException) {
    null
}

@Composable
fun PacingScreen(state: PacingUiState, actions: PacingActions, onBack: () -> Unit, modifier: Modifier = Modifier) {
    val race = state.race
    RacePage(
        title = stringResource(R.string.pacing_title),
        onBack = onBack,
        modifier = modifier,
        isLoading = race.isLoading,
        loadFailed = race.loadFailed,
        onRetry = actions.onRetry
    ) {
        // Without a race there is no course card to say it on.
        if (race.hub != null && race.ahead == null) CourseProblem(state.courseError)
        when (val hub = race.hub) {
            null -> Unit
            is RaceHub.NoRace -> NoRace(hub.hasPlan, actions.onPlan)
            is RaceHub.Passed -> BodyText(stringResource(R.string.pacing_passed))
            is RaceHub.Ahead -> Pacing(hub, state, actions)
        }
    }
}

@Composable
private fun Pacing(hub: RaceHub.Ahead, state: PacingUiState, actions: PacingActions) {
    if (hub.halted) {
        HealthStop()
        return
    }
    val hold = hub.hold
    if (hold?.coversRace == true) {
        HoldStop(hold)
        return
    }
    hold?.let { HoldNotice(it) }
    val model = hub.pacing
    TargetHero(hub, model, actions)
    (hub.outcome as? RaceDayOutcome.Invalid)?.let { BodyText(it.message, muted = false) }
    if (model == null) return
    // Too hot is already the hero's whole message, and leaves no target to warn about.
    val cautions = if (model.byEffort) emptyList() else model.notes.filter { it.id != GENERAL_NOTE }
    if (cautions.isNotEmpty()) {
        StrideCard {
            StatusPill(text = stringResource(R.string.pacing_heads_up), color = StrideTone.Caution.markColor())
            cautions.forEach { BodyText(it.text, muted = false) }
        }
    }
    if (!model.byEffort) {
        StrideCard(title = stringResource(R.string.pacing_strategy)) {
            SegmentedSwitch(
                options = listOf(false, true),
                selected = hub.inputs.negativeSplit,
                onSelect = actions.onNegativeSplit,
                label = { stringResource(if (it) R.string.pacing_negative else R.string.pacing_even) },
                optionTag = { if (it) "pacing.strategy.negative" else "pacing.strategy.even" }
            )
            BodyText(stringResource(if (hub.inputs.negativeSplit) R.string.pacing_negative_help else R.string.pacing_even_help))
            model.halves?.let { Footnote("${it.text}.") }
        }
    }
    CourseCard(hub, model, state, actions)
    WeatherCard(hub.inputs.conditions, model.heat, actions.onConditions)
    if (!model.byEffort) {
        SplitsCard(hub, model, actions)
        BandCard(model, actions)
    }
    model.form?.let { form ->
        StrideCard(title = stringResource(R.string.pacing_form_title), subtitle = stringResource(R.string.pacing_form_estimate)) {
            Text(
                text = stringResource(R.string.pacing_form_value, form.statusText, form.formText),
                style = MaterialTheme.typography.titleMedium
            )
            BodyText(form.note)
        }
    }
    Footnote(model.notes.firstOrNull { it.id == GENERAL_NOTE }?.text ?: stringResource(R.string.race_not_medical))
}

/** Why the picked course file is not used; nothing without a reason. */
@Composable
private fun CourseProblem(error: UiText?, modifier: Modifier = Modifier) {
    if (error == null) return
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        StatusPill(text = stringResource(R.string.pacing_course_problem), color = StrideTone.Critical.markColor())
        BodyText(error.resolve(), muted = false)
    }
}

private const val GENERAL_NOTE = "general"

@Composable
private fun TargetHero(hub: RaceHub.Ahead, model: RaceDayModel?, actions: PacingActions) {
    val haptics = rememberStrideHaptics()
    val ready = hub.inputs.splitsReady
    var confirming by rememberSaveable { mutableStateOf(false) }
    if (confirming) {
        FastGoalDialog(
            goal = hub.cockpit.goal,
            onUse = { actions.onTarget(hub.cockpit.goal.timeSec) },
            onDismiss = { confirming = false }
        )
    }
    StrideHero(
        modifier = Modifier.testTag(RaceTags.PACING_TARGET),
        tone = if (model?.byEffort == true) HeroTone.Stop else HeroTone.Go,
        tag = stringResource(R.string.pacing_estimate),
        title = when {
            model == null -> stringResource(R.string.pacing_no_target_title)
            model.byEffort -> stringResource(R.string.pacing_too_hot_title)
            else -> stringResource(R.string.pacing_average, model.averagePaceText)
        },
        supporting = when {
            model == null -> stringResource(R.string.pacing_no_target)

            model.byEffort -> stringResource(R.string.pacing_too_hot)

            else -> listOfNotNull(
                hub.target?.let { pacedFor(it, hub.cockpit.goal.timeText.orEmpty()) },
                hub.cockpit.prediction?.let { stringResource(R.string.pacing_predicted, it.rangeText) }
                    ?: stringResource(R.string.pacing_no_prediction)
            ).joinToString(" ")
        },
        number = if (model == null || model.byEffort) null else ({ HeroNumber(value = model.targetText) }),
        actions = if (model == null || model.byEffort) {
            null
        } else {
            {
                HeroStep(
                    stringResource(R.string.pacing_minus_short),
                    stringResource(R.string.pacing_minus),
                    RaceTags.PACING_TARGET + ".less"
                ) {
                    haptics.tick()
                    actions.onStep(-1)
                }
                HeroStep(
                    stringResource(R.string.pacing_plus_short),
                    stringResource(R.string.pacing_plus),
                    RaceTags.PACING_TARGET + ".more"
                ) {
                    haptics.tick()
                    actions.onStep(1)
                }
                val goal = hub.cockpit.goal.timeSec
                val likely = hub.cockpit.prediction?.medianSec
                val tooFast = hub.target?.goalTooFast == true
                // Null is the default: the goal, or the likely time while the goal is too fast.
                if (goal != null && hub.target?.source != RaceTargetSource.GOAL) {
                    HeroStep(stringResource(R.string.pacing_use_goal), null, RaceTags.PACING_USE_GOAL) {
                        if (tooFast) confirming = true else actions.onTarget(null)
                    }
                }
                if (likely != null && goal != null && hub.target?.source != RaceTargetSource.PREDICTION) {
                    HeroStep(stringResource(R.string.pacing_use_prediction), null, "pacing.target.prediction") {
                        actions.onTarget(likely.takeUnless { tooFast })
                    }
                }
            }
        }
    ) {
        if (model != null && ready) Text(text = stringResource(R.string.pacing_saved), style = MaterialTheme.typography.labelLarge)
    }
}

/** Which time the splits are for. */
@Composable
private fun pacedFor(target: RaceTarget, goalText: String): String = when (target.source) {
    RaceTargetSource.GOAL ->
        if (target.goalTooFast) stringResource(R.string.pacing_from_goal_fast, goalText) else stringResource(R.string.pacing_from_goal)

    RaceTargetSource.PREDICTION -> if (target.goalTooFast) {
        stringResource(R.string.pacing_from_prediction_fast, goalText)
    } else {
        stringResource(R.string.pacing_from_prediction)
    }

    RaceTargetSource.CHOSEN -> stringResource(R.string.pacing_from_chosen)
}

/** A goal rated too fast is only raced on purpose. */
@Composable
private fun FastGoalDialog(goal: CockpitGoal, onUse: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        modifier = Modifier.dialogTags(),
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.pacing_goal_confirm, goal.timeText.orEmpty())) },
        text = { Text(stringResource(R.string.pacing_goal_confirm_message, goal.gapText ?: goal.ratingText)) },
        confirmButton = {
            StrideTextButton(
                text = stringResource(R.string.pacing_use_goal),
                modifier = Modifier.testTag(RaceTags.PACING_USE_GOAL + ".confirm"),
                onClick = {
                    onUse()
                    onDismiss()
                }
            )
        },
        dismissButton = { StrideTextButton(text = stringResource(CoreUiR.string.common_cancel), onClick = onDismiss) }
    )
}

@Composable
private fun HeroStep(text: String, spoken: String?, tag: String, onClick: () -> Unit) {
    HeroButton(
        text = text,
        onClick = onClick,
        quiet = true,
        modifier = Modifier.testTag(tag).then(if (spoken == null) Modifier else Modifier.semantics { contentDescription = spoken })
    )
}

@Composable
private fun CourseCard(hub: RaceHub.Ahead, model: RaceDayModel, state: PacingUiState, actions: PacingActions) {
    val course = hub.inputs.course
    StrideCard(
        title = stringResource(R.string.pacing_course),
        subtitle = if (course ==
            null
        ) {
            null
        } else {
            listOfNotNull(hub.inputs.courseName, model.course?.text).joinToString(" · ").ifEmpty { null }
        }
    ) {
        if (course == null) {
            BodyText(stringResource(R.string.pacing_course_help))
        } else {
            CourseChart(course, model.splits.takeUnless { model.byEffort }.orEmpty())
        }
        CourseProblem(state.courseError)
        StrideOutlinedButton(
            text = stringResource(
                when {
                    state.isImporting -> R.string.pacing_course_reading
                    course == null -> R.string.pacing_course_import
                    else -> R.string.pacing_course_replace
                }
            ),
            onClick = actions.onImport,
            enabled = !state.isImporting,
            modifier = Modifier.testTag(RaceTags.PACING_IMPORT)
        )
        if (course != null) {
            LinkButton(
                text = stringResource(R.string.pacing_course_remove),
                onClick = actions.onRemoveCourse,
                modifier = Modifier.testTag(RaceTags.PACING_REMOVE)
            )
        }
        Footnote(stringResource(R.string.pacing_course_private))
    }
}

/** Where the steppers start, an ordinary cool spring morning; the runner then sets the forecast. */
private val FIRST_CONDITIONS = ExpectedConditions(tempC = 12.0, dewPointC = 7.0)

@Composable
private fun WeatherCard(conditions: ExpectedConditions?, heat: HeatView?, onChange: (ExpectedConditions?) -> Unit) {
    StrideCard(title = stringResource(R.string.pacing_weather), modifier = Modifier.testTag(RaceTags.PACING_WEATHER)) {
        if (conditions == null) {
            BodyText(stringResource(R.string.pacing_weather_help))
            StrideOutlinedButton(
                text = stringResource(R.string.pacing_weather_add),
                onClick = { onChange(FIRST_CONDITIONS) },
                modifier = Modifier.testTag("pacing.weather.add")
            )
            return@StrideCard
        }
        val temp = conditions.tempC
        val dew = conditions.dewPointC
        Stepper(
            label = stringResource(R.string.pacing_temp),
            value = stringResource(R.string.pacing_degrees, Format.number(temp, 0)),
            lessLabel = stringResource(R.string.pacing_temp_less),
            moreLabel = stringResource(R.string.pacing_temp_more),
            // The dew point can never be above the temperature.
            onLess = { onChange(ExpectedConditions(temp - 1, minOf(dew, temp - 1))) },
            onMore = { onChange(ExpectedConditions(temp + 1, dew)) },
            tag = "pacing.temp"
        )
        Stepper(
            label = stringResource(R.string.pacing_dew),
            value = stringResource(R.string.pacing_degrees, Format.number(dew, 0)),
            lessLabel = stringResource(R.string.pacing_dew_less),
            moreLabel = stringResource(R.string.pacing_dew_more),
            onLess = { onChange(ExpectedConditions(temp, dew - 1)) },
            onMore = { onChange(ExpectedConditions(temp, dew + 1)) },
            moreEnabled = dew + 1 <= temp,
            tag = "pacing.dew"
        )
        if (heat != null) {
            val tone = when (heat.status) {
                HeatStatus.OK -> StrideTone.Positive
                HeatStatus.SLOWER -> StrideTone.Caution
                HeatStatus.TOO_HOT -> StrideTone.Critical
            }
            StatusPill(text = heat.statusText, color = tone.markColor())
            BodyText(heat.note)
        }
        Footnote(stringResource(R.string.pacing_dew_help))
        LinkButton(text = stringResource(R.string.pacing_weather_remove), onClick = { onChange(null) })
    }
}

private const val BRIEF_EVERY = 5

/** Up to this many splits are all shown at once. */
private const val BRIEF_FROM = 12

@Composable
private fun SplitsCard(hub: RaceHub.Ahead, model: RaceDayModel, actions: PacingActions) {
    var all by rememberSaveable { mutableStateOf(false) }
    val miles = hub.inputs.mileSplits ?: (LocalUnitSystem.current == UnitSystem.IMPERIAL)
    val many = model.splits.size > BRIEF_FROM
    val shown = if (all || !many) model.splits else RaceSplits.stretches(model.splits, BRIEF_EVERY, imperial = miles)
    StrideCard(title = stringResource(R.string.pacing_splits)) {
        SegmentedSwitch(
            options = listOf(false, true),
            selected = miles,
            onSelect = actions.onMiles,
            label = { stringResource(if (it) R.string.pacing_per_mile else R.string.pacing_per_km) },
            optionTag = { if (it) "pacing.unit.mi" else "pacing.unit.km" }
        )
        Column {
            val large = stacks()
            SplitCells(
                listOf(if (miles) "mi" else "km", stringResource(R.string.pacing_col_pace), stringResource(R.string.pacing_col_time)),
                header = true
            )
            shown.forEach { split ->
                HorizontalDivider(color = MaterialTheme.colorScheme.surfaceContainerHighest)
                SplitCells(listOf(split.label, split.paceCell(large), split.cumulativeText))
            }
        }
        if (many) {
            LinkButton(
                text = if (all) stringResource(R.string.pacing_show_few) else stringResource(R.string.pacing_show_all, model.splits.size),
                onClick = { all = !all },
                modifier = Modifier.testTag(RaceTags.PACING_ALL_SPLITS)
            )
        }
        val haptics = rememberStrideHaptics()
        if (hub.inputs.splitsReady) {
            StrideOutlinedButton(
                text = stringResource(R.string.pacing_saved),
                leadingIcon = Icons.Outlined.Check,
                onClick = { actions.onReady(false) },
                modifier = Modifier.testTag(RaceTags.PACING_SAVE)
            )
        } else {
            StrideButton(
                text = stringResource(R.string.pacing_save),
                onClick = {
                    haptics.confirm()
                    actions.onReady(true)
                },
                modifier = Modifier.testTag(RaceTags.PACING_SAVE)
            )
        }
    }
}

/** "4:59 /km +1.2%"; the slope is dropped at a large font, where the chart still shows it. */
private fun RaceDaySplit.paceCell(large: Boolean): String = if (large) paceText else listOfNotNull(paceText, gradeText).joinToString("  ")

private val CELL_WEIGHTS = listOf(0.7f, 1.8f, 1.2f)

@Composable
private fun SplitCells(cells: List<String>, header: Boolean = false) {
    val style = if (header) MaterialTheme.typography.labelMedium else StrideTheme.numerals.row
    val color = if (header) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface
    Row(
        modifier = Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}.padding(vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        cells.forEachIndexed { i, cell ->
            val end = i > 0
            val room = Modifier.weight(CELL_WEIGHTS[i])
            if (header) {
                Text(text = cell, style = style, color = color, textAlign = if (end) TextAlign.End else TextAlign.Start, modifier = room)
            } else {
                TabularNumber(cell, style, room.wrapContentWidth(if (end) Alignment.End else Alignment.Start), color)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun BandCard(model: RaceDayModel, actions: PacingActions) {
    val layer = rememberGraphicsLayer()
    val scope = rememberCoroutineScope()
    val estimate = stringResource(R.string.pacing_band_estimate)
    StrideCard(title = stringResource(R.string.pacing_band), subtitle = stringResource(R.string.pacing_band_help)) {
        PaceBand(
            text = model.bandText,
            footer = estimate,
            layer = layer,
            modifier = Modifier.align(Alignment.CenterHorizontally).testTag(RaceTags.PACING_BAND)
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            StrideOutlinedButton(
                text = stringResource(R.string.pacing_share_image),
                leadingIcon = Icons.Outlined.Image,
                onClick = { scope.launch { actions.onShareImage(layer.toImageBitmap()) } },
                modifier = Modifier.testTag(RaceTags.PACING_SHARE_IMAGE)
            )
            StrideOutlinedButton(
                text = stringResource(R.string.pacing_share_text),
                leadingIcon = Icons.Outlined.Share,
                onClick = { actions.onShareText("${model.bandText}\n$estimate") },
                modifier = Modifier.testTag(RaceTags.PACING_SHARE_TEXT)
            )
        }
    }
}
