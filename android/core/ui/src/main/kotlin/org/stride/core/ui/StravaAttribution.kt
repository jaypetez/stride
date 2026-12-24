package org.stride.core.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp

/** Test tag of the "View on Strava" link. */
const val VIEW_ON_STRAVA_TAG = "view-on-strava"

/** Test tag of the "Powered by Strava" mark. */
const val POWERED_BY_STRAVA_TAG = "powered-by-strava"

/**
 * Strava's required attribution (INTEG-016, GOAL.md §4) on every screen that shows Strava data: a "View on Strava" link
 * to the activity when there is one ([viewUrl]), and "Powered by Strava". The link is bold and underlined in the text
 * colour, which Strava's guidelines allow and which keeps its contrast in both themes; Strava orange (#FC5200) is left
 * to Strava's own badge.
 */
@Composable
fun StravaAttribution(viewUrl: String?, modifier: Modifier = Modifier) {
    val uri = LocalUriHandler.current
    Column(modifier = modifier.fillMaxWidth().padding(vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (viewUrl != null) {
            Text(
                text = stringResource(R.string.strava_view_on),
                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold, textDecoration = TextDecoration.Underline),
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier
                    .clickable { uri.openUri(viewUrl) }
                    .semantics { role = Role.Button }
                    .padding(vertical = 8.dp)
                    .testTag(VIEW_ON_STRAVA_TAG)
            )
        }
        Text(
            text = stringResource(R.string.strava_powered_by),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.testTag(POWERED_BY_STRAVA_TAG)
        )
    }
}
