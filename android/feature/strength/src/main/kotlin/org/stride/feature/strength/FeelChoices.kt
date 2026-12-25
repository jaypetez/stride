package org.stride.feature.strength

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import org.stride.core.data.strength.StrengthFeel
import org.stride.core.designsystem.theme.StrideTheme

/** How a session felt, as one choice of four. */
@Composable
internal fun FeelChoices(selected: StrengthFeel?, onSelect: (StrengthFeel) -> Unit, modifier: Modifier = Modifier) {
    Column(modifier = modifier.selectableGroup()) {
        StrengthFeel.entries.forEach { feel -> FeelRow(feel, selected = selected == feel, onSelect = { onSelect(feel) }) }
    }
}

@Composable
private fun FeelRow(feel: StrengthFeel, selected: Boolean, onSelect: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .selectable(selected = selected, role = Role.RadioButton, onClick = onSelect)
            .heightIn(min = 56.dp)
            .testTag("strength.feel.${feel.wire}"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(StrideTheme.spacing.md)
    ) {
        RadioButton(selected = selected, onClick = null)
        Text(text = stringResource(feel.labelRes), style = MaterialTheme.typography.titleMedium)
    }
}

internal val StrengthFeel.labelRes: Int
    get() = when (this) {
        StrengthFeel.EASY -> R.string.strength_feel_easy
        StrengthFeel.RIGHT -> R.string.strength_feel_right
        StrengthFeel.HARD -> R.string.strength_feel_hard
        StrengthFeel.HURT -> R.string.strength_feel_hurt
    }
