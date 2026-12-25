package org.stride.core.designsystem.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import org.stride.core.designsystem.theme.StrideTheme

private val ButtonPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp)

/** Primary call to action. Shows a spinner and ignores taps while [loading]. */
@Composable
fun StrideButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    loading: Boolean = false,
    leadingIcon: ImageVector? = null
) {
    Button(
        onClick = onClick,
        modifier = modifier.heightIn(min = 48.dp),
        enabled = enabled && !loading,
        contentPadding = ButtonPadding
    ) {
        ButtonContent(text = text, loading = loading, leadingIcon = leadingIcon)
    }
}

/** Secondary action: a tonal button. (The name predates Floodlit; outlines are now only for fields and chips.) */
@Composable
fun StrideOutlinedButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    leadingIcon: ImageVector? = null
) {
    Button(
        onClick = onClick,
        modifier = modifier.heightIn(min = 48.dp),
        enabled = enabled,
        colors = ButtonDefaults.buttonColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
            contentColor = MaterialTheme.colorScheme.onSurface
        ),
        contentPadding = ButtonPadding
    ) {
        ButtonContent(text = text, loading = false, leadingIcon = leadingIcon)
    }
}

/**
 * A button on a [StrideHero]'s gradient: the tone's accent (lime on a go hero) with navy text for the one main action,
 * or a translucent [quiet] one beside it.
 */
@Composable
fun HeroButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    quiet: Boolean = false,
    enabled: Boolean = true,
    leadingIcon: ImageVector? = null
) {
    val colors = StrideTheme.colors
    Button(
        onClick = onClick,
        modifier = modifier.heightIn(min = 48.dp),
        enabled = enabled,
        colors = ButtonDefaults.buttonColors(
            containerColor = if (quiet) Color.Black.copy(alpha = 0.28f) else LocalHeroTone.current.accent,
            contentColor = if (quiet) colors.onHero else colors.onAchievement
        ),
        contentPadding = ButtonPadding
    ) {
        ButtonContent(text = text, loading = false, leadingIcon = leadingIcon)
    }
}

/** Low-emphasis inline action. */
@Composable
fun StrideTextButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    TextButton(onClick = onClick, modifier = modifier.heightIn(min = 48.dp), enabled = enabled) {
        Text(text = isolated(text), style = MaterialTheme.typography.labelLarge)
    }
}

@Composable
private fun ButtonContent(text: String, loading: Boolean, leadingIcon: ImageVector?) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        when {
            loading -> CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
            leadingIcon != null -> Icon(imageVector = leadingIcon, contentDescription = null, modifier = Modifier.size(18.dp))
        }
        Text(text = isolated(text), style = MaterialTheme.typography.labelLarge)
    }
}
