package org.stride.feature.plan

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Remove
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DatePickerState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SelectableDates
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.format.TextStyle
import org.stride.core.designsystem.component.LeanTag
import org.stride.core.designsystem.component.StepBar
import org.stride.core.designsystem.component.StrideTextButton
import org.stride.core.designsystem.component.isolated
import org.stride.core.designsystem.component.shrinkToFit
import org.stride.core.designsystem.theme.StrideTheme
import org.stride.core.designsystem.theme.rememberStrideHaptics
import org.stride.core.science.model.PlanPhase
import org.stride.core.science.model.RaceDistance
import org.stride.core.science.plan.GLYPH_LEVELS
import org.stride.core.science.plan.WorkoutGlyph
import org.stride.core.ui.R as CoreUiR

/* Pieces shared by the plan's pages: distances and phases in words, step bars, choice controls and the date picker. */

/** The races the forms offer, with their names. */
internal val RACE_DISTANCES = listOf(
    RaceDistance.FIVE_K to CoreUiR.string.race_5k,
    RaceDistance.TEN_K to CoreUiR.string.race_10k,
    RaceDistance.HALF to CoreUiR.string.race_half,
    RaceDistance.MARATHON to CoreUiR.string.race_marathon
)

@Composable
internal fun PlanPhase.label(): String = stringResource(
    when (this) {
        PlanPhase.BASE -> R.string.plan_phase_base
        PlanPhase.BUILD -> R.string.plan_phase_build
        PlanPhase.PEAK -> R.string.plan_phase_peak
        PlanPhase.TAPER -> R.string.plan_phase_taper
        PlanPhase.RECOVERY -> R.string.plan_phase_recovery
    }
)

/** What a phase is for, in one short sentence. */
@Composable
internal fun PlanPhase.purpose(): String = stringResource(
    when (this) {
        PlanPhase.BASE -> R.string.plan_phase_base_purpose
        PlanPhase.BUILD -> R.string.plan_phase_build_purpose
        PlanPhase.PEAK -> R.string.plan_phase_peak_purpose
        PlanPhase.TAPER -> R.string.plan_phase_taper_purpose
        PlanPhase.RECOVERY -> R.string.plan_phase_recovery_purpose
    }
)

/** A session's shape as step bars: the engine's segments, coloured by pace band; easy and recovery parts stay quiet. */
@Composable
internal fun WorkoutGlyph.stepBars(): List<StepBar> {
    val zones = StrideTheme.colors.zones
    return segments.map { s ->
        StepBar(
            durationSec = s.w,
            intensity = s.level / GLYPH_LEVELS.toFloat(),
            color = s.zoneIndex?.takeIf { it > 0 }?.let(zones::getOrNull) ?: Color.Unspecified
        )
    }
}

/** A pace band's letter on its colour: the letter carries the meaning. */
@Composable
internal fun BandLetter(letter: String, zoneIndex: Int, modifier: Modifier = Modifier) {
    val color = StrideTheme.colors.zones.getOrNull(zoneIndex) ?: StrideTheme.colors.axis
    Box(
        modifier = modifier
            .defaultMinSize(minWidth = 36.dp, minHeight = 36.dp)
            .background(color.copy(alpha = 0.18f), MaterialTheme.shapes.small),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = isolated(letter),
            style = StrideTheme.numerals.row,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface
        )
    }
}

/** A label over a group of controls, announced as a heading. */
@Composable
internal fun FieldLabel(text: String, modifier: Modifier = Modifier) {
    Text(
        text = isolated(text),
        style = MaterialTheme.typography.titleSmall,
        modifier = modifier.semantics { heading() }
    )
}

@Composable
internal fun MutedText(text: String, modifier: Modifier = Modifier) {
    Text(
        text = isolated(text),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier
    )
}

/** One option of a [ChoiceTiles] grid. */
@Immutable
internal data class Choice<T>(val value: T, val title: String, val supporting: String, val tag: String)

/** Big options in equal columns, one of them selected; rows of [columns]. */
@Composable
internal fun <T> ChoiceTiles(choices: List<Choice<T>>, selected: T?, onSelect: (T) -> Unit, columns: Int, modifier: Modifier = Modifier) {
    val haptics = rememberStrideHaptics()
    Column(modifier = modifier.fillMaxWidth().selectableGroup(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        choices.chunked(columns).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                row.forEach { choice ->
                    val on = choice.value == selected
                    val scheme = MaterialTheme.colorScheme
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 72.dp)
                            .clip(MaterialTheme.shapes.medium)
                            .background(if (on) scheme.secondaryContainer else scheme.surfaceContainerHigh)
                            .selectable(selected = on, role = Role.RadioButton) {
                                if (!on) haptics.tick()
                                onSelect(choice.value)
                            }
                            .testTag(choice.tag)
                            .padding(12.dp),
                        verticalArrangement = Arrangement.Center
                    ) {
                        Text(
                            text = isolated(choice.title),
                            style = StrideTheme.numerals.stat,
                            color = if (on) scheme.onSecondaryContainer else scheme.onSurface,
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier.shrinkToFit()
                        )
                        Text(
                            text = isolated(choice.supporting),
                            style = MaterialTheme.typography.bodySmall,
                            color = if (on) scheme.onSecondaryContainer else scheme.onSurfaceVariant
                        )
                    }
                }
                repeat(columns - row.size) { Box(Modifier.weight(1f)) }
            }
        }
    }
}

/** A round toggle of a few characters, 48 dp or wider: a number of days or a weekday. */
@Composable
private fun RoundChoice(text: String, spoken: String, on: Boolean, modifier: Modifier = Modifier, press: Modifier = Modifier) {
    val scheme = MaterialTheme.colorScheme
    Box(
        modifier = modifier
            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
            .clip(CircleShape)
            .then(press)
            .semantics { contentDescription = spoken }
            .padding(2.dp)
            .clip(CircleShape)
            .background(if (on) scheme.secondaryContainer else scheme.surfaceContainerHigh)
            .defaultMinSize(minWidth = 44.dp, minHeight = 44.dp)
            .padding(horizontal = 6.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = isolated(text),
            style = MaterialTheme.typography.labelLarge,
            fontWeight = if (on) FontWeight.Bold else FontWeight.Normal,
            maxLines = 1,
            color = if (on) scheme.onSecondaryContainer else scheme.onSurface
        )
    }
}

/** How many days a week to run, one of [range]. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun RunDaysPicker(selected: Int, onSelect: (Int) -> Unit, range: IntRange, modifier: Modifier = Modifier) {
    val haptics = rememberStrideHaptics()
    FlowRow(
        modifier = modifier.selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        range.forEach { n ->
            RoundChoice(
                text = "$n",
                spoken = pluralStringResource(R.plurals.plan_run_days_option, n, n),
                on = n == selected,
                press = Modifier.selectable(selected = n == selected, role = Role.RadioButton) {
                    haptics.tick()
                    onSelect(n)
                },
                modifier = Modifier.testTag("plan.runDays.$n")
            )
        }
    }
}

/** The big number of a compact hero with its tag at the other end; the tag drops under it when they do not fit. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun HeroLine(tag: String, modifier: Modifier = Modifier, number: @Composable () -> Unit) {
    FlowRow(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalArrangement = Arrangement.spacedBy(8.dp),
        itemVerticalAlignment = Alignment.CenterVertically
    ) {
        number()
        LeanTag(text = tag)
    }
}

/** Seven days in one row where each can be 48 dp wide, else wrapped. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DaysRow(modifier: Modifier = Modifier, day: @Composable (DayOfWeek, Modifier) -> Unit) {
    BoxWithConstraints(modifier = modifier) {
        if (maxWidth / DayOfWeek.entries.size >= 48.dp && LocalDensity.current.fontScale <= ONE_ROW_FONT_SCALE) {
            Row(modifier = Modifier.fillMaxWidth()) { DayOfWeek.entries.forEach { day(it, Modifier.weight(1f)) } }
        } else {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                DayOfWeek.entries.forEach { day(it, Modifier) }
            }
        }
    }
}

/** Up to this font size "Wed" fits a 48 dp circle. */
private const val ONE_ROW_FONT_SCALE = 1.15f

/** One weekday, 1 (Monday) to 7. */
@Composable
internal fun WeekdayPicker(selected: Int, onSelect: (Int) -> Unit, modifier: Modifier = Modifier) {
    val haptics = rememberStrideHaptics()
    val locale = LocalConfiguration.current.locales[0]
    DaysRow(modifier = modifier.selectableGroup()) { d, cell ->
        RoundChoice(
            text = d.getDisplayName(TextStyle.SHORT, locale),
            spoken = d.getDisplayName(TextStyle.FULL, locale),
            on = d.value == selected,
            press = Modifier.selectable(selected = d.value == selected, role = Role.RadioButton) {
                haptics.tick()
                onSelect(d.value)
            },
            modifier = cell.testTag("plan.longDay.${d.value}")
        )
    }
}

/** Any number of weekdays, 1 (Monday) to 7. */
@Composable
internal fun WeekdaysPicker(selected: Set<Int>, onChange: (Set<Int>) -> Unit, modifier: Modifier = Modifier) {
    val haptics = rememberStrideHaptics()
    val locale = LocalConfiguration.current.locales[0]
    DaysRow(modifier = modifier) { d, cell ->
        val on = d.value in selected
        RoundChoice(
            text = d.getDisplayName(TextStyle.SHORT, locale),
            spoken = d.getDisplayName(TextStyle.FULL, locale),
            on = on,
            press = Modifier.toggleable(value = on, role = Role.Checkbox) {
                haptics.toggle(it)
                onChange(if (it) selected + d.value else selected - d.value)
            },
            modifier = cell.testTag("plan.noRun.${d.value}")
        )
    }
}

/** A value with a button on either side; [text] is read out when it changes. */
@Composable
internal fun Stepper(
    text: String,
    less: String,
    more: String,
    onLess: (() -> Unit)?,
    onMore: (() -> Unit)?,
    modifier: Modifier = Modifier
) {
    Row(modifier = modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        FilledTonalIconButton(onClick = { onLess?.invoke() }, enabled = onLess != null, modifier = Modifier.size(48.dp)) {
            Icon(imageVector = Icons.Outlined.Remove, contentDescription = less)
        }
        Text(
            text = isolated(text),
            style = StrideTheme.numerals.stat,
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
        )
        FilledTonalIconButton(onClick = { onMore?.invoke() }, enabled = onMore != null, modifier = Modifier.size(48.dp)) {
            Icon(imageVector = Icons.Outlined.Add, contentDescription = more)
        }
    }
}

/** A field-like row that opens something: its value, a line under it and a chevron. */
@Composable
internal fun OpenRow(
    title: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    supporting: String? = null,
    icon: ImageVector? = null,
    enabled: Boolean = true
) {
    Surface(
        onClick = onClick,
        modifier = modifier.fillMaxWidth(),
        enabled = enabled,
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        contentColor = MaterialTheme.colorScheme.onSurface
    ) {
        Row(
            modifier = Modifier.heightIn(min = 56.dp).padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            if (icon != null) Icon(imageVector = icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
            Column(modifier = Modifier.weight(1f)) {
                Text(text = isolated(title), style = MaterialTheme.typography.titleSmall)
                if (supporting != null) MutedText(supporting)
            }
            Icon(
                imageVector = Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

private fun LocalDate.utcMillis(): Long = atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()

@OptIn(ExperimentalMaterial3Api::class)
internal fun Long.utcDate(): LocalDate = Instant.ofEpochMilli(this).atZone(ZoneOffset.UTC).toLocalDate()

/** A calendar that only offers the days from [earliest] to [latest]. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PlanDatePicker(
    initial: LocalDate,
    onPick: (LocalDate) -> Unit,
    onDismiss: () -> Unit,
    earliest: LocalDate? = null,
    latest: LocalDate? = null
) {
    val from = earliest?.utcMillis() ?: Long.MIN_VALUE
    val to = latest?.utcMillis() ?: Long.MAX_VALUE
    val picker: DatePickerState = rememberDatePickerState(
        initialSelectedDateMillis = initial.utcMillis(),
        selectableDates = object : SelectableDates {
            override fun isSelectableDate(utcTimeMillis: Long) = utcTimeMillis in from..to
        }
    )
    DatePickerDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.semantics { testTagsAsResourceId = true },
        confirmButton = {
            StrideTextButton(
                text = stringResource(CoreUiR.string.common_ok),
                onClick = { picker.selectedDateMillis?.utcDate()?.let(onPick) ?: onDismiss() },
                modifier = Modifier.testTag("plan.date.ok")
            )
        },
        dismissButton = { StrideTextButton(text = stringResource(CoreUiR.string.common_cancel), onClick = onDismiss) }
    ) {
        DatePicker(state = picker)
    }
}
