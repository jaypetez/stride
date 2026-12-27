package org.stride.feature.race

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.dp
import org.stride.core.data.race.RaceHub
import org.stride.core.designsystem.component.HeroButton
import org.stride.core.designsystem.component.HeroNumber
import org.stride.core.designsystem.component.StrideButton
import org.stride.core.designsystem.component.StrideCard
import org.stride.core.designsystem.component.StrideHero
import org.stride.core.designsystem.component.StrideOutlinedButton
import org.stride.core.designsystem.theme.HeroTone
import org.stride.core.designsystem.theme.StrideTheme
import org.stride.core.science.model.WorkoutType
import org.stride.core.science.plan.RecoveryDay
import org.stride.core.science.plan.RecoveryStatus
import org.stride.core.shared.fuel.RecoveryModel
import org.stride.core.shared.race.RaceOutcome
import org.stride.core.shared.today.PAUSED_FOR_NOW
import org.stride.core.ui.Format

/** After the race: the result, the gentle days, and the next goal. */
@Composable
internal fun PassedRace(hub: RaceHub.Passed, actions: RaceActions, modifier: Modifier = Modifier) {
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(StrideTheme.spacing.lg)) {
        when (hub.outcome) {
            null -> AskHero(hub, actions.onOutcome)

            RaceOutcome.FINISHED -> FinishedHero(hub)

            RaceOutcome.NOT_FINISHED -> StrideHero(
                tone = HeroTone.Calm,
                tag = stringResource(R.string.race_tag),
                title = stringResource(R.string.race_dnf_title),
                supporting = stringResource(R.string.race_dnf_message),
                modifier = Modifier.testTag(RaceTags.HERO)
            )

            RaceOutcome.NOT_STARTED -> StrideHero(
                tone = HeroTone.Calm,
                tag = stringResource(R.string.race_tag),
                title = stringResource(R.string.race_dns_title),
                supporting = stringResource(R.string.race_dns_message),
                modifier = Modifier.testTag(RaceTags.HERO)
            )
        }
        val recovery = hub.recovery
        val wanted = hub.inputs.recoveryWanted ?: (hub.outcome == RaceOutcome.FINISHED)
        when {
            hub.outcome == null || hub.outcome == RaceOutcome.NOT_STARTED -> Unit

            // No day is one to run on, so no days are drawn, offered or announced.
            hub.halted -> StrideCard(
                modifier = Modifier.testTag(RaceTags.RECOVERY),
                title = stringResource(R.string.race_recovery_title)
            ) {
                BodyText(PAUSED_FOR_NOW, muted = false)
                BodyText(stringResource(R.string.race_recovery_professional), muted = false)
            }

            recovery != null -> RecoveryCard(recovery, onStop = { actions.onRecovery(false) })

            // A check-in rests today, and may rest tomorrow too: no easy day is offered or promised yet.
            hub.rests -> StrideCard(title = stringResource(R.string.race_recovery_title)) {
                BodyText(stringResource(R.string.race_recovery_rest))
            }

            !wanted -> OfferRecovery(hub.outcome, onStart = { actions.onRecovery(true) })

            else -> StrideCard(title = stringResource(R.string.race_recovery_title)) {
                BodyText(stringResource(R.string.race_recovery_tomorrow))
            }
        }
        if (hub.outcome != null && !hub.halted) NextGoal(recovery, actions.onPlan)
        // A wrong tap, or a run that was not the race, can always be put right.
        if (hub.inputs.outcome != null) {
            LinkButton(text = stringResource(R.string.race_outcome_change), onClick = { actions.onOutcome(null) })
        } else if (hub.outcome != null) {
            LinkButton(
                text = stringResource(R.string.race_outcome_not_finished),
                onClick = { actions.onOutcome(RaceOutcome.NOT_FINISHED) }
            )
        }
    }
}

@Composable
private fun AskHero(hub: RaceHub.Passed, onOutcome: (RaceOutcome) -> Unit) {
    StrideHero(
        tone = HeroTone.Calm,
        tag = stringResource(R.string.race_tag),
        title = hub.raceName?.let { stringResource(R.string.race_ask_title, it) } ?: stringResource(R.string.race_ask_title_unnamed),
        supporting = stringResource(R.string.race_ask_message),
        modifier = Modifier.testTag(RaceTags.HERO),
        actions = {
            HeroButton(
                text = stringResource(R.string.race_ask_finished),
                onClick = { onOutcome(RaceOutcome.FINISHED) },
                modifier = Modifier.testTag(RaceTags.outcome(RaceOutcome.FINISHED.wire))
            )
            HeroButton(
                text = stringResource(R.string.race_ask_dnf),
                onClick = { onOutcome(RaceOutcome.NOT_FINISHED) },
                quiet = true,
                modifier = Modifier.testTag(RaceTags.outcome(RaceOutcome.NOT_FINISHED.wire))
            )
            HeroButton(
                text = stringResource(R.string.race_ask_dns),
                onClick = { onOutcome(RaceOutcome.NOT_STARTED) },
                quiet = true,
                modifier = Modifier.testTag(RaceTags.outcome(RaceOutcome.NOT_STARTED.wire))
            )
        }
    )
}

@Composable
private fun FinishedHero(hub: RaceHub.Passed) {
    val finish = hub.finish
    StrideHero(
        modifier = Modifier.testTag(RaceTags.HERO),
        tag = stringResource(R.string.race_tag_finished),
        title = hub.raceName?.let { stringResource(R.string.race_congrats, it) } ?: stringResource(R.string.race_congrats_unnamed),
        supporting = if (finish == null) {
            stringResource(R.string.race_finish_waiting)
        } else {
            listOfNotNull(finish.goalText, finish.distanceText, finish.paceText).joinToString(" · ")
        },
        number = finish?.let { { HeroNumber(value = it.timeText) } }
    ) {
        if (finish != null) {
            Text(
                text = stringResource(R.string.race_finish_own_time),
                style = MaterialTheme.typography.bodySmall,
                color = StrideTheme.colors.onHeroMuted
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RecoveryCard(recovery: RecoveryModel, onStop: () -> Unit) {
    val block = recovery.block
    val over = block.status == RecoveryStatus.DONE
    StrideCard(
        modifier = Modifier.testTag(RaceTags.RECOVERY),
        title = stringResource(if (over) R.string.race_recovery_done else R.string.race_recovery_title),
        subtitle = if (over) null else stringResource(R.string.race_recovery_day, recovery.dayNumber, recovery.totalDays)
    ) {
        if (block.seeProfessional ||
            block.status == RecoveryStatus.HALTED
        ) {
            BodyText(stringResource(R.string.race_recovery_professional), muted = false)
        }
        val today = recovery.today
        if (today != null && block.status == RecoveryStatus.ACTIVE) {
            Text(text = advice(today), style = MaterialTheme.typography.titleLarge)
        }
        if (!over) {
            val rest = block.days.count { it.type == WorkoutType.REST }
            val spoken = pluralStringResource(R.plurals.race_recovery_spoken, rest, recovery.dayNumber, recovery.totalDays, rest)
            FlowRow(
                modifier = Modifier.clearAndSetSemantics { contentDescription = spoken },
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
                maxItemsInEachRow = DAYS_PER_WEEK
            ) { block.days.forEachIndexed { i, day -> DayDot(day, number = i + 1, today = recovery.dayNumber) } }
            Footnote(stringResource(R.string.race_recovery_legend))
        }
        if (block.extendedByDays > 0) {
            BodyText(pluralStringResource(R.plurals.race_recovery_extended, block.extendedByDays, block.extendedByDays))
        }
        Footnote(stringResource(R.string.race_recovery_basis))
        if (!over) {
            LinkButton(
                text = stringResource(R.string.race_recovery_off),
                onClick = onStop,
                modifier = Modifier.testTag(RaceTags.RECOVERY_OFF)
            )
        }
    }
}

private const val DAYS_PER_WEEK = 7

@Composable
private fun advice(day: RecoveryDay): String = when {
    day.held -> stringResource(R.string.race_recovery_held)
    day.type == WorkoutType.REST -> stringResource(R.string.race_recovery_rest)
    else -> pluralStringResource(R.plurals.race_recovery_easy, day.maxMinutes, day.maxMinutes)
}

/** A day of the block: filled when done, lime today; "R" is rest, a number the longest easy run in minutes. */
@Composable
private fun DayDot(day: RecoveryDay, number: Int, today: Int) {
    val scheme = MaterialTheme.colorScheme
    val colors = StrideTheme.colors
    val (fill, ink) = when {
        number == today -> colors.achievement to colors.onAchievement
        number < today -> scheme.secondaryContainer to scheme.onSecondaryContainer
        else -> scheme.surfaceContainerHighest to scheme.onSurface
    }
    Box(modifier = Modifier.size(40.dp).background(fill, CircleShape), contentAlignment = Alignment.Center) {
        val text = if (day.type == WorkoutType.REST) stringResource(R.string.race_recovery_rest_letter) else day.maxMinutes.toString()
        // The dot is fixed, its words are in the row's description: the size stays put at a large font.
        FixedText(text = text, color = ink, sizeDp = 18)
    }
}

@Composable
private fun OfferRecovery(outcome: RaceOutcome?, onStart: () -> Unit) {
    val message = if (outcome == RaceOutcome.NOT_FINISHED) R.string.race_recovery_offer_dnf else R.string.race_recovery_offer
    StrideCard(title = stringResource(R.string.race_recovery_offer_title)) {
        BodyText(stringResource(message))
        StrideOutlinedButton(
            text = stringResource(R.string.race_recovery_on),
            onClick = onStart,
            modifier = Modifier.testTag(RaceTags.RECOVERY_ON)
        )
    }
}

@Composable
private fun NextGoal(recovery: RecoveryModel?, onPlan: () -> Unit) {
    val ready = recovery == null || recovery.offerNextGoal
    StrideCard(title = stringResource(R.string.race_next_title)) {
        val message = if (ready) {
            stringResource(R.string.race_next_ready)
        } else {
            stringResource(R.string.race_next_wait, Format.day(recovery.nextPlanFrom))
        }
        BodyText(message)
        val label = stringResource(R.string.race_next_action)
        val tagged = Modifier.testTag(RaceTags.NEXT_GOAL)
        if (ready) StrideButton(label, onPlan, tagged) else StrideOutlinedButton(label, onPlan, tagged)
    }
}
