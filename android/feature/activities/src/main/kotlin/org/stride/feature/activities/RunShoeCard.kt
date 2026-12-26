package org.stride.feature.activities

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import org.stride.core.data.repository.OwnedShoe
import org.stride.core.data.repository.RunShoe
import org.stride.core.designsystem.component.StrideSheet
import org.stride.core.designsystem.component.StrideTextButton
import org.stride.core.designsystem.component.isolated
import org.stride.core.designsystem.icon.StrideIcon
import org.stride.core.designsystem.icon.vector
import org.stride.core.ui.Format
import org.stride.core.ui.LocalUnitSystem

const val RUN_SHOE_TAG = "run.shoe"
const val RUN_SHOE_SHEET_TAG = "run.shoe.sheet"

/** One pair in the sheet; the last one is `run.shoe.none`. */
const val RUN_SHOE_OPTION_TAG = "run.shoe.option"
const val RUN_SHOE_NONE_TAG = "run.shoe.none"
const val RUN_SHOE_DEFAULT_TAG = "run.shoe.default"

/** What the runner says about a run's shoes. */
sealed interface ShoeChoice {
    /** Null [id]: none of them. */
    data class Pick(val id: String?) : ShoeChoice

    /** The pair that was the default when the run started. */
    data object Default : ShoeChoice
}

/** The shoes of the run (RVP-082), and the way to change them. Only a run ([isRun]) has a default, a walk is always picked. */
@Composable
internal fun RunShoeCard(shoe: RunShoe, isRun: Boolean, onChoose: (ShoeChoice) -> Unit, modifier: Modifier = Modifier) {
    var open by rememberSaveable { mutableStateOf(false) }
    Surface(
        onClick = { open = true },
        modifier = modifier.fillMaxWidth().testTag(RUN_SHOE_TAG),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerLow
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Icon(imageVector = StrideIcon.Sneaker.vector, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
            Column(modifier = Modifier.weight(1f)) {
                Text(text = isolated(stringResource(R.string.run_shoe_title)), style = MaterialTheme.typography.titleMedium)
                Text(
                    text = shoe.shoe?.let { shoeText(it) } ?: stringResource(R.string.run_shoe_empty),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
    if (open) {
        StrideSheet(
            onDismiss = { open = false },
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            modifier = Modifier.testTag(RUN_SHOE_SHEET_TAG)
        ) {
            RunShoeChoices(shoe, isRun, onChoose = {
                open = false
                onChoose(it)
            })
        }
    }
}

/** What the sheet holds: every pair in use, none, and for a run the way back to the default. One tap chooses. */
@Composable
internal fun RunShoeChoices(shoe: RunShoe, isRun: Boolean, onChoose: (ShoeChoice) -> Unit, modifier: Modifier = Modifier) {
    val worn = shoe.shoe?.mileage?.id
    Column(modifier = modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
        Text(
            text = isolated(stringResource(R.string.run_shoe_choose)),
            style = MaterialTheme.typography.headlineSmall,
            modifier = Modifier.padding(start = 24.dp, end = 24.dp, bottom = 8.dp).semantics { heading() }
        )
        Column(modifier = Modifier.selectableGroup()) {
            shoe.options.forEach { option ->
                val id = option.mileage.id
                Choice(
                    text = isolated(option.mileage.name),
                    detail = distance(option),
                    selected = id == worn,
                    onClick = { onChoose(ShoeChoice.Pick(id)) },
                    modifier = Modifier.testTag(RUN_SHOE_OPTION_TAG)
                )
            }
            Choice(
                text = stringResource(R.string.run_shoe_none),
                detail = null,
                selected = worn == null,
                onClick = { onChoose(ShoeChoice.Pick(null)) },
                modifier = Modifier.testTag(RUN_SHOE_NONE_TAG)
            )
        }
        if (shoe.picked && isRun) {
            StrideTextButton(
                text = stringResource(R.string.run_shoe_default),
                onClick = { onChoose(ShoeChoice.Default) },
                modifier = Modifier.padding(horizontal = 12.dp).testTag(RUN_SHOE_DEFAULT_TAG)
            )
        }
    }
}

@Composable
private fun Choice(text: String, detail: String?, selected: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
            .heightIn(min = 56.dp)
            .padding(horizontal = 24.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        RadioButton(selected = selected, onClick = null)
        Column {
            Text(text = text, style = MaterialTheme.typography.bodyLarge)
            if (detail != null) {
                Text(text = detail, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun shoeText(shoe: OwnedShoe): String = "${isolated(shoe.mileage.name)} · ${distance(shoe)}"

@Composable
private fun distance(shoe: OwnedShoe): String =
    isolated(Format.distanceWithUnit(shoe.mileage.distanceKm * M_PER_KM, LocalUnitSystem.current, 0))

private const val M_PER_KM = 1000.0
