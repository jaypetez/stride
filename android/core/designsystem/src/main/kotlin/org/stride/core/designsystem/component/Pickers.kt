package org.stride.core.designsystem.component

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDefaults
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.SelectableDates
import androidx.compose.material3.Text
import androidx.compose.material3.TimeInput
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneOffset

/** The days a date picker offers, from [earliest] to [latest]; null leaves that side open. */
@Immutable
data class StrideDays(val earliest: LocalDate? = null, val latest: LocalDate? = null) {
    operator fun contains(day: LocalDate): Boolean = (earliest == null || day >= earliest) && (latest == null || day <= latest)

    fun hasYear(year: Int): Boolean = (earliest == null || year >= earliest.year) && (latest == null || year <= latest.year)
}

/** The labels of a picker's two buttons. [confirmModifier] is for the confirm button's test tag. */
class PickerButtons(val confirm: String, val dismiss: String, val confirmModifier: Modifier = Modifier)

/**
 * A calendar in a dialog that only offers [days]. Confirming calls [onPick] with the chosen day, or [onDismiss] when
 * none is chosen; the caller closes the dialog.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StrideDatePicker(
    initial: LocalDate?,
    buttons: PickerButtons,
    onPick: (LocalDate) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    days: StrideDays = StrideDays()
) {
    val years = DatePickerDefaults.YearRange
    val picker = rememberDatePickerState(
        initialSelectedDateMillis = initial?.utcMillis(),
        // Never without the year it opens on, which Material refuses.
        yearRange = minOf(
            days.earliest?.year ?: years.first,
            initial?.year ?: years.last
        )..maxOf(days.latest?.year ?: years.last, initial?.year ?: years.first),
        selectableDates = SelectableDays(days)
    )
    DatePickerDialog(
        onDismissRequest = onDismiss,
        modifier = modifier.semantics { testTagsAsResourceId = true },
        confirmButton = {
            StrideTextButton(
                text = buttons.confirm,
                onClick = { picker.selectedDateMillis?.utcDate()?.let(onPick) ?: onDismiss() },
                modifier = buttons.confirmModifier
            )
        },
        dismissButton = { StrideTextButton(text = buttons.dismiss, onClick = onDismiss) }
    ) { DatePicker(state = picker) }
}

/**
 * A time in a dialog: the clock face, or with [typed] two number fields, for a time that is known exactly (the clock's
 * edge numbers are smaller than a finger). The caller closes the dialog.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StrideTimePicker(
    title: String,
    initial: LocalTime,
    is24Hour: Boolean,
    buttons: PickerButtons,
    onPick: (LocalTime) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    typed: Boolean = false
) {
    val picker = rememberTimePickerState(initialHour = initial.hour, initialMinute = initial.minute, is24Hour = is24Hour)
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = modifier.semantics { testTagsAsResourceId = true },
        title = { Text(title) },
        text = { if (typed) TimeInput(state = picker) else TimePicker(state = picker) },
        confirmButton = {
            StrideTextButton(
                text = buttons.confirm,
                onClick = { onPick(LocalTime.of(picker.hour, picker.minute)) },
                modifier = buttons.confirmModifier
            )
        },
        dismissButton = { StrideTextButton(text = buttons.dismiss, onClick = onDismiss) }
    )
}

/** [StrideDays] for Material, which hands over midnight UTC of a day. */
@OptIn(ExperimentalMaterial3Api::class)
internal class SelectableDays(private val days: StrideDays) : SelectableDates {
    override fun isSelectableDate(utcTimeMillis: Long): Boolean = utcTimeMillis.utcDate() in days

    override fun isSelectableYear(year: Int): Boolean = days.hasYear(year)
}

internal fun LocalDate.utcMillis(): Long = atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()

internal fun Long.utcDate(): LocalDate = Instant.ofEpochMilli(this).atZone(ZoneOffset.UTC).toLocalDate()
