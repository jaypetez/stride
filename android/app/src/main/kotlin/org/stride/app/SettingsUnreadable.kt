package org.stride.app

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import org.stride.core.designsystem.component.ErrorState

/** The whole app while its settings cannot be read: nothing else opens, so nothing can act on or overwrite them. */
@Composable
internal fun SettingsUnreadable(again: Boolean, onRetry: () -> Unit) {
    Surface(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize().safeDrawingPadding(), contentAlignment = Alignment.Center) {
            ErrorState(
                message = stringResource(if (again) R.string.settings_unread_again else R.string.settings_unread_text),
                title = stringResource(R.string.settings_unread_title),
                modifier = Modifier.verticalScroll(rememberScrollState()).semantics { liveRegion = LiveRegionMode.Polite },
                onRetry = onRetry
            )
        }
    }
}
