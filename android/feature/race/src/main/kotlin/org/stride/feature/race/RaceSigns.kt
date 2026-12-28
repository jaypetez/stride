package org.stride.feature.race

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import org.stride.core.designsystem.component.StrideCard
import org.stride.core.designsystem.component.StrideHero
import org.stride.core.designsystem.component.StrideOutlinedButton
import org.stride.core.designsystem.component.StrideSheet
import org.stride.core.designsystem.theme.HeroTone
import org.stride.core.designsystem.theme.StrideTheme
import org.stride.core.ui.R as CoreUiR

/** What to stop the race for, over race day's clock. It only shows words: nothing is asked, saved or sent. */
@Composable
internal fun RaceSignsSheet(signs: List<String>, onDismiss: () -> Unit) {
    StrideSheet(onDismiss = onDismiss) { RaceSigns(signs, onClose = onDismiss) }
}

/** The body of [RaceSignsSheet]: what to do comes before the list. */
@Composable
internal fun RaceSigns(signs: List<String>, onClose: () -> Unit, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = StrideTheme.spacing.screen)
            .padding(bottom = StrideTheme.spacing.section),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Text(
            text = stringResource(R.string.raceday_signs),
            style = MaterialTheme.typography.headlineSmall,
            modifier = Modifier.semantics { heading() }
        )
        StrideHero(tone = HeroTone.Stop, title = stringResource(R.string.raceday_signs_lead)) {
            Text(
                text = stringResource(CoreUiR.string.checkin_emergency),
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Bold
            )
        }
        StrideCard(modifier = Modifier.testTag(RaceTags.DAY_SIGN_LIST)) {
            signs.forEach { Text(text = it, style = MaterialTheme.typography.titleMedium) }
        }
        Text(text = stringResource(R.string.raceday_signs_more), style = MaterialTheme.typography.titleMedium)
        StrideOutlinedButton(
            text = stringResource(CoreUiR.string.checkin_close),
            onClick = onClose,
            modifier = Modifier.fillMaxWidth()
        )
    }
}
