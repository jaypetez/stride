package org.stride.core.ui.watch

import android.content.ActivityNotFoundException
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.stride.core.designsystem.component.StrideButton
import org.stride.core.designsystem.component.StrideOutlinedButton
import org.stride.core.designsystem.component.StrideTextButton
import org.stride.core.science.model.WorkoutSuggestion
import org.stride.core.shared.plan.FitWorkout
import org.stride.core.ui.R

/** Test tag of the "Send to watch" button. */
const val SEND_TO_WATCH_TAG = "watch.send"

/** Test tag of the sheet's "Share file" button. */
const val SEND_TO_WATCH_SHARE_TAG = "watch.share"

/**
 * PLAN-069: "Send to watch" for a session with a structured workout (steps, or the race): opens [SendToWatchSheet].
 * Draws nothing for a session without one, so rest days and sessions without steps never offer it.
 */
@Composable
fun SendToWatchButton(session: WorkoutSuggestion, date: String, modifier: Modifier = Modifier) {
    if (!FitWorkout.hasWorkout(session)) return
    var open by rememberSaveable { mutableStateOf(false) }
    StrideOutlinedButton(
        text = stringResource(R.string.watch_send),
        onClick = { open = true },
        modifier = modifier.testTag(SEND_TO_WATCH_TAG)
    )
    if (open) SendToWatchSheet(session, date, onDismiss = { open = false })
}

/**
 * The sheet before the share: what the file is and how it reaches the watch (Garmin has no workout push for Stride, so
 * the file goes over USB into `GARMIN/NewFiles`), then "Share file", which writes the `.fit` to the cache dir and opens
 * the share sheet with a read-only [WorkoutFileProvider] URI.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SendToWatchSheet(session: WorkoutSuggestion, date: String, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val chooserTitle = stringResource(R.string.watch_share_title)
    var failed by rememberSaveable { mutableStateOf(false) }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = stringResource(R.string.watch_title, session.title),
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.semantics { heading() }
            )
            Text(text = stringResource(R.string.watch_intro), style = MaterialTheme.typography.bodyMedium)
            listOf(R.string.watch_step_connect, R.string.watch_step_copy, R.string.watch_step_unplug).forEach { step ->
                Text(text = stringResource(step), style = MaterialTheme.typography.bodyMedium)
            }
            if (failed) {
                Text(
                    text = stringResource(R.string.watch_failed),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error
                )
            }
            StrideButton(
                text = stringResource(R.string.watch_share),
                onClick = {
                    scope.launch {
                        val intent = withContext(Dispatchers.IO) {
                            runCatching { workoutShare(context, session, date, chooserTitle) }.getOrNull()
                        }
                        failed = intent == null || runCatching { context.startActivity(intent) }
                            .onFailure { if (it !is ActivityNotFoundException) throw it }
                            .isFailure
                        if (!failed) onDismiss()
                    }
                },
                modifier = Modifier.fillMaxWidth().testTag(SEND_TO_WATCH_SHARE_TAG)
            )
            StrideTextButton(text = stringResource(R.string.watch_close), onClick = onDismiss, modifier = Modifier.align(Alignment.End))
        }
    }
}
