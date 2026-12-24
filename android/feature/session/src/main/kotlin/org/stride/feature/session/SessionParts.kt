package org.stride.feature.session

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import org.stride.core.designsystem.component.LeanShape
import org.stride.core.designsystem.component.LeanTag
import org.stride.core.designsystem.component.StrideCard
import org.stride.core.designsystem.theme.StrideTheme
import org.stride.core.science.model.StepIntensity
import org.stride.core.science.model.StepKind
import org.stride.core.science.model.WorkoutSuggestion
import org.stride.core.shared.race.ExpectedConditions
import org.stride.core.shared.race.HeatSessionView
import org.stride.core.shared.race.HeatStatus
import org.stride.core.shared.race.HeatViews
import org.stride.core.shared.readiness.SessionChange
import org.stride.core.shared.session.SessionScreenModel
import org.stride.core.shared.session.SessionStepBlock
import org.stride.core.shared.session.SessionStepRow

@get:StringRes
private val StepIntensity.word: Int
    get() = when (this) {
        StepIntensity.E -> R.string.session_effort_e
        StepIntensity.M -> R.string.session_effort_m
        StepIntensity.T -> R.string.session_effort_t
        StepIntensity.I -> R.string.session_effort_i
        StepIntensity.R -> R.string.session_effort_r
        StepIntensity.JOG -> R.string.session_effort_jog
        StepIntensity.WALK -> R.string.session_effort_walk
        StepIntensity.REST -> R.string.session_effort_rest
    }

private val StepIntensity.hasZone: Boolean
    get() = this != StepIntensity.JOG && this != StepIntensity.WALK && this != StepIntensity.REST

/** The steps in order; a repeated group sits in its own panel under "3 times". */
@Composable
internal fun StepsCard(blocks: List<SessionStepBlock>, modifier: Modifier = Modifier) {
    StrideCard(modifier = modifier.testTag("session.steps"), title = stringResource(R.string.session_steps)) {
        blocks.forEach { block ->
            if (block.repeat > 1) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(MaterialTheme.colorScheme.surfaceContainerHigh, MaterialTheme.shapes.medium)
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    LeanTag(
                        text = pluralStringResource(R.plurals.session_repeat, block.repeat, block.repeat),
                        color = MaterialTheme.colorScheme.surfaceContainerHighest,
                        contentColor = MaterialTheme.colorScheme.onSurface
                    )
                    block.rows.forEach { StepRow(it) }
                }
            } else {
                block.rows.forEach { StepRow(it, Modifier.padding(horizontal = 12.dp)) }
            }
        }
    }
}

/** "2 km · Threshold · 4:20–4:12 /km", with the effort's colour as a leaning mark. One TalkBack stop. */
@Composable
private fun StepRow(step: SessionStepRow, modifier: Modifier = Modifier) {
    val large = LocalDensity.current.fontScale >= LARGE_FONT
    val pace = step.paceText
    Row(
        modifier = modifier.fillMaxWidth().semantics(mergeDescendants = true) {},
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        val mark = if (step.intensity.hasZone) StrideTheme.colors.routeBand(step.intensity.name) else MaterialTheme.colorScheme.outlineVariant
        Box(Modifier.width(14.dp).height(36.dp).clip(LeanShape).background(mark))
        Column(modifier = Modifier.weight(1f)) {
            Text(text = step.amount, style = StrideTheme.numerals.stat)
            Text(text = stepName(step), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (large && pace != null) Text(text = pace, style = MaterialTheme.typography.titleMedium)
            step.note?.let { Text(text = it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        if (!large && pace != null) Text(text = pace, style = MaterialTheme.typography.titleMedium)
    }
}

@Composable
private fun stepName(step: SessionStepRow): String {
    val effort = stringResource(step.intensity.word)
    val role = when (step.kind) {
        StepKind.WARMUP -> stringResource(R.string.session_kind_warmup)
        StepKind.COOLDOWN -> stringResource(R.string.session_kind_cooldown)
        else -> return effort
    }
    return "$role · $effort"
}

/** Why the engine chose this session, what the week is for, and what changed today. */
@Composable
internal fun WhyCard(model: SessionScreenModel, modifier: Modifier = Modifier) {
    val focus = model.weekFocus
    val why = model.why
    if (focus == null && why == null) return
    StrideCard(modifier = modifier.testTag("session.why"), title = stringResource(R.string.session_why)) {
        why?.let { Text(text = it, style = MaterialTheme.typography.bodyLarge) }
        focus?.let {
            Text(
                text = stringResource(R.string.session_week_focus, it),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

/** The planned session struck through, and the rule that changed it, on the hero. */
@Composable
internal fun ChangeLine(change: SessionChange) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        change.planned?.let {
            Text(
                text = it,
                style = MaterialTheme.typography.bodyMedium.copy(textDecoration = TextDecoration.LineThrough),
                color = StrideTheme.colors.onHeroMuted
            )
        }
        Text(text = change.sentence, style = MaterialTheme.typography.bodyMedium)
    }
}

/** Temperature and dew point to slower paces, by the engine's table. Nothing is stored. */
@Composable
internal fun HeatCard(session: WorkoutSuggestion, imperial: Boolean, modifier: Modifier = Modifier) {
    var temp by rememberSaveable { mutableStateOf("") }
    var dew by rememberSaveable { mutableStateOf("") }
    val conditions = conditions(temp, dew)
    val problem = conditions?.let(HeatViews::problem)
    val shown = conditions?.takeIf { problem == null }?.let { HeatViews.session(session, it, imperial) }
    StrideCard(
        modifier = modifier.testTag("session.heat"),
        title = stringResource(R.string.session_heat),
        subtitle = stringResource(R.string.session_heat_hint)
    ) {
        val stacked = LocalDensity.current.fontScale >= LARGE_FONT
        if (stacked) {
            DegreesField(temp, { temp = it }, R.string.session_heat_temp, TEMP_TAG, ImeAction.Next, Modifier.fillMaxWidth())
            DegreesField(dew, { dew = it }, R.string.session_heat_dew, DEW_TAG, ImeAction.Done, Modifier.fillMaxWidth())
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                DegreesField(temp, { temp = it }, R.string.session_heat_temp, TEMP_TAG, ImeAction.Next, Modifier.weight(1f))
                DegreesField(dew, { dew = it }, R.string.session_heat_dew, DEW_TAG, ImeAction.Done, Modifier.weight(1f))
            }
        }
        Column(modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            when {
                shown != null -> HeatResult(shown)

                problem != null -> Text(problem, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)

                temp.isNotBlank() && dew.isNotBlank() -> Text(
                    stringResource(R.string.session_heat_invalid),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error
                )

                else -> Text(
                    stringResource(R.string.session_heat_dew_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun HeatResult(view: HeatSessionView) {
    val planned = view.plannedPaceText
    val pace = view.paceText
    Text(
        text = view.heat.statusText,
        style = MaterialTheme.typography.titleMedium,
        color = if (view.heat.status == HeatStatus.OK) Color.Unspecified else StrideTheme.colors.warning
    )
    when {
        view.swapped -> Text(stringResource(R.string.session_heat_instead, view.title), style = MaterialTheme.typography.bodyLarge)

        planned != null && pace != null && pace != planned ->
            Text(stringResource(R.string.session_heat_pace, planned, pace), style = MaterialTheme.typography.bodyLarge)
    }
    Text(view.note, style = MaterialTheme.typography.bodyMedium)
}

/** Both numbers, with a comma or a point; null until both read as numbers. */
private fun conditions(temp: String, dew: String): ExpectedConditions? {
    val t = temp.trim().replace(',', '.').toDoubleOrNull() ?: return null
    val d = dew.trim().replace(',', '.').toDoubleOrNull() ?: return null
    return ExpectedConditions(t, d)
}

@Composable
private fun DegreesField(
    value: String,
    onChange: (String) -> Unit,
    @StringRes label: Int,
    tag: String,
    ime: ImeAction,
    modifier: Modifier = Modifier
) {
    OutlinedTextField(
        value = value,
        onValueChange = { if (it.length <= MAX_DEGREES) onChange(it) },
        label = { Text(stringResource(label)) },
        singleLine = true,
        // Not Decimal: that keyboard has no minus sign on many phones.
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Text, imeAction = ime),
        modifier = modifier.heightIn(min = 56.dp).testTag(tag)
    )
}

internal const val TEMP_TAG = "session.heat.temp"
internal const val DEW_TAG = "session.heat.dewpoint"
private const val MAX_DEGREES = 5
private const val LARGE_FONT = 1.5f
