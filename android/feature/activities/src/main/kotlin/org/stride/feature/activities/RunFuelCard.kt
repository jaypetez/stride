package org.stride.feature.activities

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import org.stride.core.designsystem.component.StrideButton
import org.stride.core.designsystem.component.StrideCard
import org.stride.core.designsystem.component.StrideOutlinedButton
import org.stride.core.designsystem.component.StrideTextButton
import org.stride.core.designsystem.theme.rememberStrideHaptics
import org.stride.core.science.fuel.StomachComfort
import org.stride.core.shared.fuel.FuelLogDraft
import org.stride.core.shared.fuel.FuelLogEntry
import org.stride.core.shared.fuel.RunFuel
import org.stride.core.ui.Format

const val RUN_FUEL_TAG = "run.fuel"
const val RUN_FUEL_LOG_TAG = "run.fuel.log"
const val RUN_FUEL_AMOUNT_TAG = "run.fuel.amount"
const val RUN_FUEL_OPEN_TAG = "run.fuel.open"

/** The tag of one stomach answer: `run.fuel.comfort.good`. */
fun runFuelComfortTag(comfort: StomachComfort): String = "run.fuel.comfort.${comfort.wire}"

/** Whole grams, up to 999. */
private const val AMOUNT_DIGITS = 3

/** Fuel on a long run (#1104): what was logged, or a log that takes two taps when the planned amount was taken. */
@Composable
internal fun RunFuelCard(
    fuel: RunFuel,
    onLog: (StomachComfort, Double) -> Unit,
    onOpenFuel: () -> Unit,
    modifier: Modifier = Modifier,
    /** Starts after the first tap; for screenshots. */
    asked: Boolean = false
) {
    val logged = fuel.logged
    val draft = fuel.draft
    when {
        logged != null -> LoggedFuel(logged, onOpenFuel, modifier)
        draft != null -> FuelToLog(draft, onLog, asked, modifier)
    }
}

@Composable
private fun LoggedFuel(entry: FuelLogEntry, onOpenFuel: () -> Unit, modifier: Modifier) {
    StrideCard(modifier = modifier.testTag(RUN_FUEL_TAG), title = stringResource(R.string.run_fuel_title)) {
        Text(
            text = stringResource(R.string.run_fuel_logged, Format.number(entry.takenG, 0), comfortText(entry.comfort)),
            style = MaterialTheme.typography.bodyLarge,
            // The answer replaces the question, so say that it was kept.
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
        )
        StrideTextButton(
            text = stringResource(R.string.run_fuel_open),
            onClick = onOpenFuel,
            modifier = Modifier.testTag(RUN_FUEL_OPEN_TAG)
        )
    }
}

@Composable
private fun FuelToLog(draft: FuelLogDraft, onLog: (StomachComfort, Double) -> Unit, asked: Boolean, modifier: Modifier) {
    val planned = draft.plannedG > 0 && !draft.plannedHidden
    val plannedText = Format.number(draft.plannedG, 0)
    var asking by rememberSaveable(draft.run.activityId) { mutableStateOf(asked) }
    // Null until the runner types: then the planned amount counts, to the gram.
    var typed by rememberSaveable(draft.run.activityId) { mutableStateOf<String?>(null) }
    val taken = typed.let { if (it == null) draft.plannedG.takeIf { planned } else it.toIntOrNull()?.toDouble() }
    val haptics = rememberStrideHaptics()
    StrideCard(
        modifier = modifier.testTag(RUN_FUEL_TAG),
        title = stringResource(R.string.run_fuel_title),
        subtitle = if (planned) stringResource(R.string.run_fuel_planned, plannedText) else null
    ) {
        if (!asking) {
            Text(text = stringResource(R.string.run_fuel_help), style = MaterialTheme.typography.bodyMedium)
            StrideButton(
                text = stringResource(R.string.run_fuel_log),
                onClick = { asking = true },
                modifier = Modifier.testTag(RUN_FUEL_LOG_TAG)
            )
            return@StrideCard
        }
        OutlinedTextField(
            value = typed ?: if (planned) plannedText else "",
            onValueChange = { text -> typed = text.filter(Char::isDigit).take(AMOUNT_DIGITS) },
            label = { Text(stringResource(R.string.run_fuel_amount)) },
            supportingText = { Text(stringResource(R.string.run_fuel_amount_hint)) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            modifier = Modifier.fillMaxWidth().testTag(RUN_FUEL_AMOUNT_TAG)
        )
        Text(text = stringResource(R.string.run_fuel_question), style = MaterialTheme.typography.bodyLarge)
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            StomachComfort.entries.forEach { comfort ->
                StrideOutlinedButton(
                    text = comfortText(comfort),
                    onClick = {
                        if (taken != null) {
                            haptics.confirm()
                            onLog(comfort, taken)
                        }
                    },
                    enabled = taken != null,
                    modifier = Modifier.fillMaxWidth().testTag(runFuelComfortTag(comfort))
                )
            }
        }
    }
}

@Composable
private fun comfortText(comfort: StomachComfort): String = stringResource(
    when (comfort) {
        StomachComfort.GOOD -> R.string.run_fuel_good
        StomachComfort.MILD -> R.string.run_fuel_mild
        StomachComfort.BAD -> R.string.run_fuel_bad
    }
)
