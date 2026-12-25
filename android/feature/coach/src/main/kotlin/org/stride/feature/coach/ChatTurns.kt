package org.stride.feature.coach

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import org.stride.core.designsystem.component.StatusPill
import org.stride.core.designsystem.component.StrideCard
import org.stride.core.designsystem.component.StrideOutlinedButton
import org.stride.core.designsystem.component.StrideTextButton
import org.stride.core.shared.coach.PlanProposal
import org.stride.core.ui.Format

/** One question with its answer, who wrote it, what it was based on, and a suggested change if there is one. */
@Composable
internal fun Turn(turn: ChatTurn, onEvent: (ChatEvent) -> Unit, modifier: Modifier = Modifier, outdated: Boolean = false) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        QuestionBubble(turn.question)
        StrideCard(modifier = Modifier.testTag("coach.answer.${turn.kind.name.lowercase()}")) {
            Source(turn.kind)
            Text(
                Format.day(turn.day),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.testTag("coach.answer.day")
            )
            if (outdated) {
                Text(
                    stringResource(R.string.chat_outdated),
                    style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier.testTag("coach.answer.outdated")
                )
            }
            holdLine(turn.hold)?.let { Text(stringResource(it), style = MaterialTheme.typography.titleSmall) }
            SelectionContainer {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    turn.answer.lines().filter { it.isNotBlank() }.forEach { Text(it, style = MaterialTheme.typography.bodyLarge) }
                }
            }
            if (turn.removed > 0) {
                Text(
                    pluralStringResource(R.plurals.coach_removed, turn.removed, turn.removed),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (turn.facts.isNotEmpty()) Facts(turn)
        }
        turn.proposal?.let { ProposalCard(it, onOpen = { onEvent(ChatEvent.OpenProposal(it)) }) }
    }
}

/** Stride's own words, first in every answer given under a hold. */
@StringRes
private fun holdLine(hold: ChatHold): Int? = when (hold) {
    ChatHold.EASY -> R.string.chat_hold_easy
    ChatHold.REST -> R.string.chat_hold_rest
    ChatHold.NONE, ChatHold.STOPPED, ChatHold.UNREADABLE -> null
}

@Composable
internal fun QuestionBubble(text: String, modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
        Surface(
            color = MaterialTheme.colorScheme.secondaryContainer,
            contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
            shape = MaterialTheme.shapes.large,
            modifier = Modifier.padding(start = 40.dp).widthIn(max = 480.dp)
        ) {
            Text(text, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp))
        }
    }
}

@Composable
private fun Source(kind: ReplyKind) {
    val label = when (kind) {
        ReplyKind.COACH -> R.string.chat_source_coach
        ReplyKind.FACTS -> R.string.chat_source_facts
        ReplyKind.DEMO -> R.string.chat_source_demo
        ReplyKind.SAFETY -> R.string.chat_source_safety
        ReplyKind.REFERRAL -> R.string.chat_source_referral
    }
    val color = when (kind) {
        ReplyKind.COACH -> MaterialTheme.colorScheme.primary
        ReplyKind.FACTS, ReplyKind.REFERRAL -> MaterialTheme.colorScheme.secondary
        ReplyKind.DEMO -> MaterialTheme.colorScheme.tertiary
        ReplyKind.SAFETY -> MaterialTheme.colorScheme.error
    }
    StatusPill(text = stringResource(label), color = color)
}

/** The exact facts behind an answer: for Claude's, what was sent; in demo mode, what the script read on the phone. */
@Composable
private fun Facts(turn: ChatTurn) {
    var open by rememberSaveable(turn.id) { mutableStateOf(false) }
    val sent = turn.kind == ReplyKind.COACH || turn.kind == ReplyKind.FACTS
    StrideTextButton(
        text = stringResource(
            when {
                open -> R.string.chat_facts_hide
                sent -> R.string.chat_facts_sent
                else -> R.string.chat_facts_used
            }
        ),
        onClick = { open = !open },
        modifier = Modifier.testTag("coach.facts")
    )
    if (open) {
        if (sent) Text(stringResource(R.string.chat_facts_sent_note), style = MaterialTheme.typography.bodySmall)
        FactsText(turn.facts.joinToString("\n\n") { prettyFacts(it) })
    }
}

@Composable
internal fun FactsText(json: String, modifier: Modifier = Modifier) {
    SelectionContainer(modifier) {
        Text(json, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
    }
}

/** A change the coach suggests. The words come from the checked proposal, and the only action is to look at it. */
@Composable
private fun ProposalCard(proposal: PlanProposal, onOpen: () -> Unit) {
    StrideCard(modifier = Modifier.testTag("coach.proposal"), title = stringResource(R.string.chat_card_title)) {
        val from = Format.day(proposal.date)
        val to = proposal.toDate?.let { Format.day(it) }
        Text(
            if (to == null) stringResource(proposalRes(proposal), from) else stringResource(proposalRes(proposal), from, to),
            style = MaterialTheme.typography.bodyLarge
        )
        Text(
            stringResource(R.string.chat_card_note),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        StrideOutlinedButton(
            text = stringResource(R.string.chat_card_open),
            onClick = onOpen,
            modifier = Modifier.testTag("coach.proposal.open")
        )
    }
}
