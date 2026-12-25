package org.stride.core.designsystem.theme

import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Modifier

/** The app's shared-transition layout, or null (tests, previews, a screen outside the navigation host). */
val LocalSharedTransitionScope = compositionLocalOf<SharedTransitionScope?> { null }

/** The entry being animated in or out by the navigation host, or null. An `AnimatedContentScope` is one of these. */
val LocalStrideAnimatedScope = compositionLocalOf<AnimatedVisibilityScope?> { null }

/** Gives [content] both scopes. The navigation host wraps each entry in this, inside one `SharedTransitionLayout`. */
@Composable
fun ProvideSharedElements(shared: SharedTransitionScope?, animated: AnimatedVisibilityScope?, content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalSharedTransitionScope provides shared, LocalStrideAnimatedScope provides animated, content = content)
}

/**
 * The same thing on both pages, moved and resized as is: a run's route thumbnail, a metric's sparkline. Give both sides
 * the same [key], e.g. `"run/$id/route"`. Does nothing without the scopes or with reduced motion.
 */
@Composable
fun Modifier.strideSharedElement(key: Any): Modifier {
    val shared = LocalSharedTransitionScope.current
    val animated = LocalStrideAnimatedScope.current
    val motion = StrideTheme.motion
    if (shared == null || animated == null || motion.isReduced) return this
    return with(shared) {
        this@strideSharedElement.sharedElement(
            sharedContentState = rememberSharedContentState(key),
            animatedVisibilityScope = animated,
            boundsTransform = { _, _ -> motion.spatial() }
        )
    }
}

/** A container that grows into the next page while its content cross-fades: a list row into a detail header. */
@Composable
fun Modifier.strideSharedBounds(key: Any): Modifier {
    val shared = LocalSharedTransitionScope.current
    val animated = LocalStrideAnimatedScope.current
    val motion = StrideTheme.motion
    if (shared == null || animated == null || motion.isReduced) return this
    return with(shared) {
        this@strideSharedBounds.sharedBounds(
            sharedContentState = rememberSharedContentState(key),
            animatedVisibilityScope = animated,
            boundsTransform = { _, _ -> motion.spatial() }
        )
    }
}
