package org.stride.core.ui.checkin

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import org.stride.core.designsystem.component.StrideButton
import org.stride.core.designsystem.component.StrideCard
import org.stride.core.designsystem.component.StrideTextButton
import org.stride.core.shared.today.SignQuestionWords
import org.stride.core.ui.R
import org.stride.core.ui.TestTags

/**
 * Asks about a warning sign the runner wrote ([words], from core:shared). Training is already stopped: "yes" keeps that and
 * is the prominent answer, and only "no" ends it. The text is one item for TalkBack, read before the buttons.
 */
@Composable
fun SignQuestionCard(words: SignQuestionWords, onAnswer: (had: Boolean) -> Unit, modifier: Modifier = Modifier, busy: Boolean = false) {
    StrideCard(title = stringResource(R.string.checkin_sign_title), modifier = modifier.testTag(TestTags.CHECK_IN_SIGN)) {
        Column(
            modifier = Modifier.semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Assertive },
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(text = words.question, style = MaterialTheme.typography.bodyLarge)
            Emergency()
            Text(text = words.unanswered, style = MaterialTheme.typography.bodyMedium)
        }
        StrideButton(
            text = words.yes,
            onClick = { onAnswer(true) },
            enabled = !busy,
            modifier = Modifier.fillMaxWidth().testTag(TestTags.CHECK_IN_SIGN_YES)
        )
        StrideTextButton(
            text = words.no,
            onClick = { onAnswer(false) },
            enabled = !busy,
            modifier = Modifier.fillMaxWidth().testTag(TestTags.CHECK_IN_SIGN_NO)
        )
    }
}
