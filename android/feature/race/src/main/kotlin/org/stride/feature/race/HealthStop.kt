package org.stride.feature.race

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import org.stride.core.designsystem.theme.HeroTone
import org.stride.core.designsystem.component.StrideHero

/**
 * The check-in named a heart warning sign (or cannot be read): this takes the place of every target, split and serving.
 * There is no way past it here; it ends where the check-in does.
 */
@Composable
internal fun HealthStop(modifier: Modifier = Modifier) {
    StrideHero(
        modifier = modifier.testTag(RaceTags.STOP).semantics { liveRegion = LiveRegionMode.Assertive },
        tone = HeroTone.Stop,
        title = stringResource(R.string.race_stop_title),
        supporting = stringResource(R.string.race_stop_message)
    )
    Footnote(stringResource(R.string.race_stop_kept))
}

/** The same on the black race-day screen, as large as its numbers would be. */
@Composable
internal fun LiveHealthStop() {
    Text(
        text = stringResource(R.string.race_stop_title),
        style = MaterialTheme.typography.displayMedium,
        modifier = Modifier.testTag(RaceTags.STOP).semantics {
            heading()
            liveRegion = LiveRegionMode.Assertive
        }
    )
    Text(text = stringResource(R.string.race_stop_message), style = MaterialTheme.typography.headlineSmall)
}
