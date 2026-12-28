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
import org.stride.core.designsystem.component.StrideCard
import org.stride.core.designsystem.component.StrideHero
import org.stride.core.designsystem.theme.HeroTone
import org.stride.core.shared.race.RaceHold
import org.stride.core.shared.today.CheckInPhase
import org.stride.core.ui.Format
import org.stride.core.ui.R as CoreUiR
import org.stride.core.ui.checkin.holdWords

/**
 * The check-in named a heart warning sign (or cannot be read): this takes the place of every target, split and serving.
 * There is no way past it here; it ends where the check-in does.
 */
@Composable
internal fun HealthStop(modifier: Modifier = Modifier, hasRace: Boolean = true) {
    StrideHero(
        modifier = modifier.testTag(RaceTags.STOP).semantics { liveRegion = LiveRegionMode.Assertive },
        tone = HeroTone.Stop,
        title = stringResource(R.string.race_stop_title),
        supporting = stringResource(R.string.race_stop_message)
    )
    if (hasRace) Footnote(stringResource(R.string.race_stop_kept))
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

/**
 * Race day is one of the days a check-in holds: this takes the place of every target, and says until when. It does not say
 * what was reported: the days outlive the answer when it is deleted.
 */
@Composable
internal fun HoldStop(hold: RaceHold, modifier: Modifier = Modifier) {
    StrideHero(
        modifier = modifier.testTag(RaceTags.HOLD_STOP).semantics { liveRegion = LiveRegionMode.Assertive },
        tone = HeroTone.Stop,
        title = stringResource(R.string.race_hold_stop_title),
        supporting = holdStopText(hold)
    )
    Footnote(stringResource(R.string.race_stop_kept))
}

/** The same on the black race-day screen. */
@Composable
internal fun LiveHoldStop(hold: RaceHold) {
    Text(
        text = stringResource(R.string.race_hold_stop_title),
        style = MaterialTheme.typography.displayMedium,
        modifier = Modifier.testTag(RaceTags.HOLD_STOP).semantics {
            heading()
            liveRegion = LiveRegionMode.Assertive
        }
    )
    Text(text = holdStopText(hold), style = MaterialTheme.typography.headlineSmall)
}

@Composable
private fun holdStopText(hold: RaceHold): String = stringResource(R.string.race_hold_stop_message, Format.day(hold.until))

/** On top of the page while a fever hold runs out before race day; the words of the check-in card. */
@Composable
internal fun HoldNotice(hold: RaceHold, modifier: Modifier = Modifier) {
    val kept = hold.hold ?: return
    StrideCard(
        modifier = modifier.testTag(RaceTags.HOLD_NOTICE),
        title = stringResource(if (kept.phase == CheckInPhase.EASY) CoreUiR.string.checkin_hold_easy else CoreUiR.string.checkin_hold_rest)
    ) {
        BodyText(holdWords(kept, hold.painToo), muted = false)
        BodyText(stringResource(CoreUiR.string.checkin_hold_ends_date, Format.day(hold.until)), muted = false)
        BodyText(stringResource(R.string.race_hold_notice))
    }
}
