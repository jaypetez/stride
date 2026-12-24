package org.stride.core.designsystem.theme

import android.provider.Settings
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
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

/**
 * Motion tokens (Floodlit). Springs for things that move, tweens for things that fade. Read them from
 * [StrideTheme.motion]: with "Remove animations" on, every spec snaps to its end, so callers need no check of their own.
 */
@Immutable
class StrideMotion private constructor(val isReduced: Boolean) {
    /** Position and size: a small overshoot. */
    fun <T> spatial(): FiniteAnimationSpec<T> = orSnap { spring(dampingRatio = 0.8f, stiffness = 380f) }

    /** Small, quick moves: a chip, a digit, a check mark. */
    fun <T> spatialFast(): FiniteAnimationSpec<T> = orSnap { spring(dampingRatio = 0.7f, stiffness = 800f) }

    /** Colour and opacity: never overshoots. */
    fun <T> effects(): FiniteAnimationSpec<T> = orSnap { spring(Spring.DampingRatioNoBouncy, stiffness = 1600f) }

    /** A timed move, e.g. a route drawing itself in [ROUTE_DRAW_MILLIS]. */
    fun <T> timed(millis: Int = STANDARD_MILLIS): FiniteAnimationSpec<T> = orSnap { tween(millis, easing = FastOutSlowInEasing) }

    private inline fun <T> orSnap(spec: () -> FiniteAnimationSpec<T>): FiniteAnimationSpec<T> = if (isReduced) snap() else spec()

    companion object {
        const val QUICK_MILLIS = 150
        const val STANDARD_MILLIS = 300
        const val CHART_MILLIS = 600
        const val ROUTE_DRAW_MILLIS = 1200

        internal val Full = StrideMotion(isReduced = false)
        internal val Reduced = StrideMotion(isReduced = true)
    }
}
