package org.stride.feature.today

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import org.stride.core.designsystem.component.HeroButton
import org.stride.core.designsystem.component.HeroNumber
import org.stride.core.designsystem.component.StrideHero
import org.stride.core.designsystem.theme.HeroTone
import org.stride.core.designsystem.theme.StrideTheme
import org.stride.core.designsystem.theme.strideSharedBounds
import org.stride.core.shared.today.TodayAnswer
import org.stride.core.shared.today.TodayAnswerKind
import org.stride.core.shared.today.TodaySessionView
import org.stride.core.ui.R as CoreUiR
import org.stride.core.ui.TestTags
import org.stride.core.ui.session.SessionBars
import org.stride.core.ui.session.SessionKeys

/** What the hero's buttons do. */
internal class TodayHeroActions(
    val onOpenSession: (date: String, index: Int) -> Unit = { _, _ -> },
    val onOpenRun: (Long) -> Unit = {},
    val onOpenPlan: () -> Unit = {},
    val onAdjust: () -> Unit = {},
    /** Answers again, only when the saved check-in could not be read or the stop is for pain. */
    val onCheckInAgain: () -> Unit = {},
    val unreadable: Boolean = false,
    /** The saved pain answer could not be read; the words of the stop say so. */
    val painUnreadable: Boolean = false,
    /** The stop is for pain: a new answer ends it. */
    val painStop: Boolean = false,
    /** The runner has run today: a suggestion is for the next run. */
    val ranToday: Boolean = false
)

/** Today's one answer, as the screen's one hero. */
@Composable
internal fun TodayHero(answer: TodayAnswer, hasPlan: Boolean, actions: TodayHeroActions, modifier: Modifier = Modifier) {
    val tagged = modifier.testTag(TestTags.TODAY_SESSION)
    val session = answer.session
    when {
        answer.kind == TodayAnswerKind.HALTED -> StopHero(answer.messages, actions, tagged)

        answer.kind == TodayAnswerKind.WAITING -> StrideHero(
            modifier = tagged,
            tone = HeroTone.Calm,
            tag = stringResource(R.string.today_tag),
            title = stringResource(R.string.today_waiting_title),
            supporting = stringResource(R.string.today_waiting_message),
            actions = { HeroButton(stringResource(R.string.today_open_plan), onClick = actions.onOpenPlan, quiet = true) }
        )

        session == null -> RestHero(answer, hasPlan, actions, tagged)

        answer.kind == TodayAnswerKind.SKIPPED -> StrideHero(
            modifier = tagged,
            tone = HeroTone.Calm,
            tag = stringResource(R.string.today_tag_skipped),
            title = session.title,
            supporting = stringResource(R.string.today_skipped_message),
            onClick = { actions.onOpenSession(answer.date, session.index) },
            actions = {
                HeroButton(
                    stringResource(R.string.today_open_session),
                    onClick = { actions.onOpenSession(answer.date, session.index) },
                    quiet = true,
                    modifier = Modifier.testTag(OPEN_SESSION_TAG)
                )
            }
        )

        else -> SessionHero(answer, session, hasPlan, actions, tagged)
    }
}

@Composable
private fun SessionHero(
    answer: TodayAnswer,
    session: TodaySessionView,
    hasPlan: Boolean,
    actions: TodayHeroActions,
    modifier: Modifier = Modifier
) {
    val change = answer.change
    val tag = when {
        answer.kind == TodayAnswerKind.DONE -> R.string.today_tag_done
        change != null -> R.string.today_tag_changed
        answer.kind == TodayAnswerKind.RACE -> R.string.today_tag_race
        answer.kind == TodayAnswerKind.SUGGESTED && actions.ranToday -> R.string.today_tag_next
        answer.kind == TodayAnswerKind.SUGGESTED -> R.string.today_tag_suggested
        else -> R.string.today_tag
    }
    val open = { actions.onOpenSession(answer.date, session.index) }
    val run = session.runId
    StrideHero(
        modifier = modifier.strideSharedBounds(SessionKeys.hero(answer.date, session.index)),
        tone = if (change != null) HeroTone.Caution else HeroTone.Go,
        tag = stringResource(tag),
        title = if (session.done) stringResource(R.string.today_done_title, session.title) else session.title,
        supporting = supporting(session),
        onClick = open,
        number = session.number?.let { n -> { HeroNumber(value = n, unit = session.unit) } },
        visual = session.steps.takeIf { it.isNotEmpty() }?.let { steps -> { SessionBars(steps, spoken = session.description) } },
        actions = {
            if (session.done && run != null) {
                HeroButton(stringResource(R.string.today_see_run), onClick = {
                    actions.onOpenRun(run)
                }, modifier = Modifier.testTag(OPEN_RUN_TAG))
            } else {
                HeroButton(stringResource(R.string.today_open_session), onClick = open, modifier = Modifier.testTag(OPEN_SESSION_TAG))
                if (hasPlan) {
                    HeroButton(
                        stringResource(R.string.today_adjust),
                        onClick = actions.onAdjust,
                        quiet = true,
                        modifier = Modifier.testTag(ADJUST_TAG)
                    )
                }
            }
        },
        content = {
            if (change != null) ChangeLine(planned = change.planned, sentence = change.sentence)
            answer.others.forEach { other ->
                Text(
                    text = stringResource(
                        R.string.today_also,
                        listOfNotNull(
                            other.title,
                            other.number?.let {
                                "$it ${other.unit}"
                            }
                        ).joinToString(", ")
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                    color = StrideTheme.colors.onHeroMuted
                )
            }
        }
    )
}

/** "About 58m, with 20 min at 4:20–4:12 /km": the time, and the pace of the part it is for. */
@Composable
private fun supporting(session: TodaySessionView): String? {
    val time = session.durationText
    val pace = session.paceText
    val work = session.workText
    return when {
        session.done -> listOfNotNull(time, pace).joinToString(", ").ifEmpty { null }
        time != null && pace != null && work != null -> stringResource(R.string.today_supporting_work, time, work, pace)
        time != null && pace != null -> stringResource(R.string.today_supporting, time, pace)
        time != null -> stringResource(R.string.today_supporting_time, time)
        pace != null -> stringResource(R.string.today_supporting_pace, pace)
        else -> null
    }
}

/** What was planned, struck through unless the sentence names it, and what happened to it, in words. */
@Composable
private fun ChangeLine(planned: String?, sentence: String) {
    Column(modifier = Modifier.testTag(CHANGE_TAG), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        if (planned != null && planned !in sentence) {
            Text(
                text = planned,
                style = MaterialTheme.typography.bodyMedium.copy(textDecoration = TextDecoration.LineThrough),
                color = StrideTheme.colors.onHeroMuted
            )
        }
        Text(text = sentence, style = MaterialTheme.typography.bodyMedium)
    }
}

/** The runner has run today, but not the planned session as far as the plan can tell: ask before offering a second run. */
@Composable
internal fun RanTodayHero(session: TodaySessionView, runDistance: String?, onAnswer: (Boolean) -> Unit, modifier: Modifier = Modifier) {
    val planned = listOfNotNull(session.title, session.number?.let { "$it ${session.unit}" }).joinToString(", ")
    StrideHero(
        modifier = modifier.testTag(ASK_DONE_TAG),
        tone = HeroTone.Calm,
        tag = stringResource(R.string.today_tag),
        title = stringResource(R.string.today_replaced_title),
        supporting = if (runDistance != null) {
            stringResource(R.string.today_replaced_message, runDistance, planned)
        } else {
            stringResource(R.string.today_replaced_planned, planned)
        },
        actions = {
            HeroButton(
                stringResource(R.string.today_replaced_yes),
                onClick = { onAnswer(true) },
                modifier = Modifier.testTag("$ASK_DONE_TAG.yes")
            )
            HeroButton(
                stringResource(R.string.today_replaced_no),
                onClick = { onAnswer(false) },
                quiet = true,
                modifier = Modifier.testTag("$ASK_DONE_TAG.no")
            )
        }
    )
}

/** A rest day, or nothing to suggest: calm, with no number to chase. */
@Composable
private fun RestHero(answer: TodayAnswer, hasPlan: Boolean, actions: TodayHeroActions, modifier: Modifier = Modifier) {
    val change = answer.change
    val rest = answer.kind == TodayAnswerKind.REST
    StrideHero(
        modifier = modifier,
        tone = HeroTone.Calm,
        tag = stringResource(if (change != null) R.string.today_tag_changed else R.string.today_tag),
        number = if (rest) {
            { HeroNumber(value = stringResource(R.string.today_rest_word)) }
        } else {
            null
        },
        title = change?.word?.takeIf { rest } ?: stringResource(if (rest) R.string.today_rest_title else R.string.today_none_title),
        // A changed day gives its own reason below.
        supporting = answer.why
            ?: stringResource(if (rest) R.string.today_rest_message else R.string.today_none_message).takeIf { change == null },
        actions = if (hasPlan) {
            {
                HeroButton(
                    stringResource(R.string.today_open_plan),
                    onClick = actions.onOpenPlan,
                    quiet = true,
                    modifier = Modifier.testTag(OPEN_PLAN_TAG)
                )
            }
        } else {
            null
        },
        content = change?.let { { ChangeLine(planned = it.planned, sentence = it.sentence) } }
    )
}

/** The safety stop: the message and nothing to run. A kept check-in is ended on its own card, never by a new answer. */
@Composable
private fun StopHero(messages: List<String>, actions: TodayHeroActions, modifier: Modifier = Modifier) {
    StrideHero(
        modifier = modifier.semantics { liveRegion = LiveRegionMode.Assertive },
        tone = HeroTone.Stop,
        tag = stringResource(R.string.today_tag_stop),
        title = stringResource(
            if (actions.unreadable || actions.painUnreadable) {
                CoreUiR.string.checkin_hold_unreadable_title
            } else {
                CoreUiR.string.checkin_stop_title
            }
        ),
        actions = if (!actions.unreadable && !actions.painStop) {
            null
        } else {
            {
                HeroButton(
                    stringResource(CoreUiR.string.checkin_submit),
                    onClick = actions.onCheckInAgain,
                    quiet = true,
                    modifier = Modifier.testTag(TestTags.CHECK_IN_AGAIN)
                )
            }
        },
        content = {
            if (actions.unreadable) {
                Text(text = stringResource(CoreUiR.string.checkin_unreadable_emergency), style = MaterialTheme.typography.titleMedium)
                // Also says which answer to give again.
                Text(text = stringResource(CoreUiR.string.checkin_hold_unreadable), style = MaterialTheme.typography.bodyLarge)
            } else {
                // The answer that is lost may have been a warning sign.
                val call = if (actions.painUnreadable) CoreUiR.string.checkin_unreadable_emergency else CoreUiR.string.checkin_emergency
                Text(text = stringResource(call), style = MaterialTheme.typography.titleMedium)
                messages.forEach { Text(text = it, style = MaterialTheme.typography.bodyLarge) }
            }
        }
    )
}

internal const val ASK_DONE_TAG = "today.replaced"
internal const val OPEN_SESSION_TAG = "today.session.open"
internal const val OPEN_RUN_TAG = "today.session.run"
internal const val OPEN_PLAN_TAG = "today.plan"
internal const val ADJUST_TAG = "today.adjust"
internal const val CHANGE_TAG = "today.session.change"
