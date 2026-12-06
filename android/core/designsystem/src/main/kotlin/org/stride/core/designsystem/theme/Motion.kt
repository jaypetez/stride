package org.stride.core.designsystem.theme

import android.provider.Settings
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalContext

/**
 * `true` when the user has asked for less motion. Decorative animations (chart entry,
 * bar growth) then jump straight to their end state. [StrideTheme] provides it from the
 * system setting ([systemReduceMotion]); tests and previews can override it.
 */
val LocalReduceMotion = staticCompositionLocalOf { false }

/**
 * Reads Android's "Remove animations" accessibility setting (Settings → Accessibility →
 * Color and motion), which sets the animator duration scale to 0. The app has no motion
 * setting of its own, so the system one is the source of truth. Read once per composition
 * of the theme; the activity is recreated when the user changes it from the system UI.
 */
@Composable
fun systemReduceMotion(): Boolean {
    val context = LocalContext.current
    return remember(context) {
        Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
    }
}

/** Accessor mirroring [StrideTheme.colors]. */
val StrideTheme.reduceMotion: Boolean
    @Composable get() = LocalReduceMotion.current
