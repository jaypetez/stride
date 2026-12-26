package org.stride.app.ui

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import kotlinx.coroutines.flow.Flow
import org.stride.app.R
import org.stride.core.ui.R as CoreUiR
import org.stride.core.ui.TestTags

/** Says why nothing was deleted when a screen tried to delete the runner's own data or keys in a demo. */
@Composable
fun DemoLockedDialog(refusals: Flow<Unit>, onExitDemo: () -> Unit) {
    var shown by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(refusals) { refusals.collect { shown = true } }
    if (!shown) return
    AlertDialog(
        onDismissRequest = { shown = false },
        // A window of its own: its tags are resource ids only when it says so too.
        modifier = Modifier.testTag(TestTags.DEMO_LOCKED).semantics { testTagsAsResourceId = true },
        title = { Text(stringResource(R.string.demo_locked_title)) },
        text = { Text(stringResource(R.string.demo_locked_text)) },
        confirmButton = {
            TextButton(
                onClick = {
                    shown = false
                    onExitDemo()
                },
                modifier = Modifier.testTag(TestTags.DEMO_LOCKED_EXIT)
            ) { Text(stringResource(R.string.demo_locked_exit)) }
        },
        dismissButton = { TextButton(onClick = { shown = false }) { Text(stringResource(CoreUiR.string.common_cancel)) } }
    )
}
