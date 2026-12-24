package org.stride.app.ui

import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.navigation3.runtime.NavEntryDecorator
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.scene.Scene
import androidx.navigation3.ui.LocalNavAnimatedContentScope
import androidx.navigationevent.NavigationEvent
import org.stride.core.designsystem.theme.LocalSharedTransitionScope
import org.stride.core.designsystem.theme.ProvideSharedElements
import org.stride.core.designsystem.theme.StrideMotion
import org.stride.core.designsystem.theme.StrideTheme

/**
 * How the shell moves between screens (docs/design/revamp):
 *
 * - **Tabs** are siblings, so nothing slides: the old one fades out, then the new one fades in, growing a little.
 * - **A page** comes in from the end side over a short distance, and leaves the same way.
 * - **The back gesture** shrinks the page under the finger and moves it away from the edge, with the previous screen
 *   already in place behind it, so letting go early shows where back leads.
 *
 * With "Remove animations" on, screens change at once.
 */
@Stable
internal class ShellMotion(val isReduced: Boolean, rtl: Boolean) {
    /** The side pages come from: 1 is the right. */
    private val end = if (rtl) -1 else 1

    fun forward(scope: AnimatedContentTransitionScope<Scene<NavKey>>): ContentTransform =
        if (scope.initialState.root() == scope.targetState.root()) push() else switchTab()

    fun switchTab(): ContentTransform = orNone {
        fadeIn(tween(TAB_IN_MILLIS, delayMillis = TAB_OUT_MILLIS)) +
            scaleIn(tween(TAB_IN_MILLIS, delayMillis = TAB_OUT_MILLIS), initialScale = TAB_SCALE) togetherWith
            fadeOut(tween(TAB_OUT_MILLIS))
    }

    fun push(): ContentTransform = orNone {
        slideInHorizontally(tween(StrideMotion.STANDARD_MILLIS)) {
            end * it / SLIDE_FRACTION
        } + fadeIn(tween(StrideMotion.STANDARD_MILLIS)) togetherWith
            slideOutHorizontally(tween(StrideMotion.STANDARD_MILLIS)) { -end * it / SLIDE_FRACTION } +
            fadeOut(tween(StrideMotion.QUICK_MILLIS))
    }

    fun back(): ContentTransform = orNone {
        slideInHorizontally(tween(StrideMotion.STANDARD_MILLIS)) { -end * it / SLIDE_FRACTION } +
            fadeIn(tween(StrideMotion.STANDARD_MILLIS)) togetherWith
            slideOutHorizontally(tween(StrideMotion.STANDARD_MILLIS)) { end * it / SLIDE_FRACTION } +
            fadeOut(tween(StrideMotion.QUICK_MILLIS))
    }

    /** Follows the finger: [edge] is where the swipe began, and the page moves away from it. */
    fun predictiveBack(@NavigationEvent.SwipeEdge edge: Int): ContentTransform = orNone {
        val away = when (edge) {
            NavigationEvent.EDGE_LEFT -> 1
            NavigationEvent.EDGE_RIGHT -> -1
            else -> end
        }
        // The page stays solid for the first half, so the gesture shows it moving rather than fading.
        EnterTransition.None togetherWith
            scaleOut(tween(StrideMotion.STANDARD_MILLIS), targetScale = BACK_SCALE) +
            slideOutHorizontally(tween(StrideMotion.STANDARD_MILLIS)) { away * it / SLIDE_FRACTION } +
            fadeOut(tween(StrideMotion.QUICK_MILLIS, delayMillis = StrideMotion.STANDARD_MILLIS - StrideMotion.QUICK_MILLIS))
    }

    private inline fun orNone(transform: () -> ContentTransform): ContentTransform =
        if (isReduced) EnterTransition.None togetherWith ExitTransition.None else transform()

    /** The bottom of the stack a scene belongs to: another one means another tab (or another Progress view). */
    private fun Scene<NavKey>.root(): Any? = (previousEntries + entries).firstOrNull()?.contentKey

    private companion object {
        const val TAB_OUT_MILLIS = 90
        const val TAB_IN_MILLIS = 210
        const val TAB_SCALE = 0.97f
        const val SLIDE_FRACTION = 10
        const val BACK_SCALE = 0.9f
    }
}

@Composable
internal fun rememberShellMotion(): ShellMotion {
    val reduced = StrideTheme.motion.isReduced
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    return remember(reduced, rtl) { ShellMotion(reduced, rtl) }
}

/** Gives every screen the scopes `strideSharedElement` and `strideSharedBounds` need. */
internal fun sharedElementsDecorator() = NavEntryDecorator<NavKey>(
    decorate = { entry ->
        ProvideSharedElements(LocalSharedTransitionScope.current, LocalNavAnimatedContentScope.current) { entry.Content() }
    }
)
