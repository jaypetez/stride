package org.stride.core.ui.profile

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import org.stride.core.designsystem.component.SectionHeader
import org.stride.core.designsystem.component.StrideOutlinedButton
import org.stride.core.designsystem.icon.StrideIcon
import org.stride.core.designsystem.icon.vector
import org.stride.core.model.Sex
import org.stride.core.model.UnitSystem
import org.stride.core.ui.Format
import org.stride.core.ui.R
import org.stride.core.ui.TestTags
import org.stride.core.ui.UiText

/** The parts of [ProfileForm], so each question has one place (RVP-044): the form shows the ones it is given, in this order. */
enum class ProfileSection {
    /** Name, birth year and sex. */
    ABOUT,
    UNITS,
    HEART_RATE,
    GOAL
}

/**
 * The local profile form shared by onboarding and You (profile and zones, goal race). [sections] picks its parts.
 * Stateless: [state] in, [onChange] out; [errors] are shown under their fields.
 */
@Composable
fun ProfileForm(
    state: ProfileFormState,
    onChange: (ProfileFormState) -> Unit,
    modifier: Modifier = Modifier,
    errors: Map<ProfileField, UiText> = emptyMap(),
    sections: Set<ProfileSection> = ProfileSection.entries.toSet()
) {
    // Edits build on the last form sent, not on [state]: two edits before the parent redraws (autofill, or a test
    // that sets fields directly) would otherwise each start from the same old form, and the second would undo the first.
    // A new [state] from the parent starts again from it.
    val sent = remember(state) { SentForm(state) }
    val edit = { change: (ProfileFormState) -> ProfileFormState -> onChange(sent.next(change)) }
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        // With one part only, the page's own title already names it.
        val titled = sections.size > 1
        if (ProfileSection.ABOUT in sections) AboutFields(state, edit, errors)
        if (ProfileSection.UNITS in sections) UnitsField(state, edit)
        if (ProfileSection.HEART_RATE in sections) HeartRateFields(state, edit, errors)
        if (ProfileSection.GOAL in sections) GoalFields(state, edit, errors, titled)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AboutFields(
    state: ProfileFormState,
    edit: ((ProfileFormState) -> ProfileFormState) -> Unit,
    errors: Map<ProfileField, UiText>
) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        FormField(
            label = stringResource(R.string.profile_name),
            value = state.name,
            onValueChange = { edit { form -> form.copy(name = it) } },
            error = errors[ProfileField.NAME],
            keyboard = KeyboardOptions(capitalization = KeyboardCapitalization.Words, imeAction = ImeAction.Next),
            modifier = Modifier.testTag(TestTags.PROFILE_NAME)
        )
        FormField(
            label = stringResource(R.string.profile_birth_year),
            value = state.birthYear,
            onValueChange = { edit { form -> form.copy(birthYear = ProfileField.BIRTH_YEAR.digits(it)) } },
            error = errors[ProfileField.BIRTH_YEAR],
            keyboard = NUMBER,
            modifier = Modifier.testTag(TestTags.PROFILE_BIRTH_YEAR)
        )

        SectionHeader(stringResource(R.string.profile_sex))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SEX_OPTIONS.forEach { (sex, label) ->
                FilterChip(selected = state.sex == sex, onClick = {
                    edit { form -> form.copy(sex = sex) }
                }, label = { Text(stringResource(label)) })
            }
        }
    }
}

@Composable
private fun UnitsField(state: ProfileFormState, edit: ((ProfileFormState) -> ProfileFormState) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        SectionHeader(stringResource(R.string.profile_units))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            UnitSystem.entries.forEach { units ->
                FilterChip(
                    selected = state.units == units,
                    onClick = { edit { form -> form.copy(units = units) } },
                    label = { Text(stringResource(if (units == UnitSystem.METRIC) R.string.units_kilometres else R.string.units_miles)) }
                )
            }
        }
    }
}

@Composable
private fun HeartRateFields(
    state: ProfileFormState,
    edit: ((ProfileFormState) -> ProfileFormState) -> Unit,
    errors: Map<ProfileField, UiText>
) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        SectionHeader(stringResource(R.string.profile_heart_rate))
        Text(
            stringResource(R.string.profile_heart_rate_hint),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        FormField(stringResource(R.string.profile_max_hr), state.maxHr, {
            edit { form -> form.copy(maxHr = ProfileField.MAX_HR.digits(it)) }
        }, errors[ProfileField.MAX_HR], NUMBER)
        FormField(
            stringResource(R.string.profile_resting_hr),
            state.restingHr,
            { edit { form -> form.copy(restingHr = ProfileField.RESTING_HR.digits(it)) } },
            errors[ProfileField.RESTING_HR],
            NUMBER
        )
        FormField(
            stringResource(R.string.profile_threshold_hr),
            state.thresholdHr,
            { edit { form -> form.copy(thresholdHr = ProfileField.THRESHOLD_HR.digits(it)) } },
            errors[ProfileField.THRESHOLD_HR],
            NUMBER
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun GoalFields(
    state: ProfileFormState,
    edit: ((ProfileFormState) -> ProfileFormState) -> Unit,
    errors: Map<ProfileField, UiText>,
    titled: Boolean
) {
    var pickingDate by rememberSaveable { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (titled) SectionHeader(stringResource(R.string.profile_race_goal))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(
                selected = state.raceDistance == null,
                onClick = { edit { form -> form.copy(raceDistance = null, raceDate = null) } },
                label = { Text(stringResource(R.string.profile_race_none)) }
            )
            RaceDistance.entries.forEach { distance ->
                FilterChip(
                    selected = state.raceDistance == distance,
                    onClick = { edit { form -> form.copy(raceDistance = distance) } },
                    label = { Text(stringResource(distance.labelRes)) },
                    modifier = Modifier.testTag(TestTags.profileRace(distance.name))
                )
            }
        }
        if (state.raceDistance != null) {
            StrideOutlinedButton(
                text = state.raceDate?.let { stringResource(R.string.profile_race_day, Format.dayWithYear(it)) }
                    ?: stringResource(R.string.profile_pick_race_date),
                onClick = { pickingDate = true },
                leadingIcon = StrideIcon.Calendar.vector,
                modifier = Modifier.testTag(TestTags.PROFILE_RACE_DATE)
            )
            errors[ProfileField.RACE_DATE]?.let { ErrorText(it.resolve()) }
        }
        if (pickingDate) {
            RaceDatePicker(
                initial = state.raceDate,
                onPicked = {
                    edit { form -> form.copy(raceDate = it) }
                    pickingDate = false
                },
                onDismiss = { pickingDate = false }
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RaceDatePicker(initial: LocalDate?, onPicked: (LocalDate) -> Unit, onDismiss: () -> Unit) {
    val pickerState = rememberDatePickerState(initialSelectedDateMillis = initial?.toUtcMillis())
    DatePickerDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(
                onClick = { pickerState.selectedDateMillis?.let { onPicked(it.toUtcDate()) } ?: onDismiss() }
            ) { Text(stringResource(R.string.common_ok)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_cancel)) } }
    ) {
        DatePicker(state = pickerState)
    }
}

/** The form [ProfileForm] last sent since the parent's state last changed. */
internal class SentForm(var form: ProfileFormState) {
    fun next(change: (ProfileFormState) -> ProfileFormState): ProfileFormState = change(form).also { form = it }
}

@Composable
private fun FormField(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    error: UiText?,
    keyboard: KeyboardOptions,
    modifier: Modifier = Modifier
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label) },
        singleLine = true,
        isError = error != null,
        supportingText = error?.let { { Text(it.resolve()) } },
        keyboardOptions = keyboard,
        modifier = modifier.fillMaxWidth()
    )
}

@Composable
private fun ErrorText(text: String) {
    Text(
        text,
        color = MaterialTheme.colorScheme.error,
        style = MaterialTheme.typography.bodySmall,
        modifier = Modifier.padding(start = 4.dp)
    )
}

private val NUMBER = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Next)

private val SEX_OPTIONS = listOf(
    Sex.FEMALE to R.string.profile_sex_female,
    Sex.MALE to R.string.profile_sex_male,
    Sex.UNSPECIFIED to R.string.profile_sex_unspecified
)

/** Material3 date pickers work in UTC millis at midnight. */
fun LocalDate.toUtcMillis(): Long = atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()

fun Long.toUtcDate(): LocalDate = Instant.ofEpochMilli(this).atZone(ZoneOffset.UTC).toLocalDate()
