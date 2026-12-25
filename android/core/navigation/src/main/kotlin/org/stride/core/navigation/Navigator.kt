package org.stride.core.navigation

import androidx.compose.runtime.staticCompositionLocalOf
import androidx.navigation3.runtime.EntryProviderScope
import androidx.navigation3.runtime.NavKey
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow

/** A feature's contribution to the app's entry provider (bound `@IntoSet` with Hilt). */
typealias EntryProviderInstaller = EntryProviderScope<NavKey>.() -> Unit

/** Navigation actions available to screens. Implemented by the app shell. */
interface StrideNavigator {
    /** Pushes [key] onto the current tab's back stack (or switches tab for top-level keys). */
    fun navigate(key: NavKey)

    /** Pops the current back stack; returns false if already at its root. */
    fun goBack(): Boolean

    /** Clears every back stack and starts again at [key] (used after onboarding / wipe). */
    fun resetTo(key: NavKey)
}

/** No-op navigator for previews and screenshot tests. */
object NoOpNavigator : StrideNavigator {
    override fun navigate(key: NavKey) = Unit

    override fun goBack(): Boolean = false

    override fun resetTo(key: NavKey) = Unit
}

val LocalNavigator = staticCompositionLocalOf<StrideNavigator> { NoOpNavigator }

/**
 * Second taps on the tab already shown, at its root (RVP): the shown screen scrolls to the top. The shell provides it;
 * screens opt in with `ScrollToTopOnReselect(listState)` (core:ui) rather than collecting it themselves.
 */
val LocalTabReselected = staticCompositionLocalOf<Flow<Unit>> { emptyFlow() }

/**
 * An extra row at the top of the You tab, contributed with Hilt `@IntoSet`: opens [route]. Only the debug build adds
 * one today ("Demo and debug"). [title] and [subtitle] are string resources.
 */
data class YouEntry(val title: Int, val subtitle: Int, val route: NavKey, val testTag: String)

/**
 * Sees a `stride://` link before the shell routes it; true when it handled the link, and the shell then opens Today.
 * Contributed with Hilt `@IntoSet`. Release builds have none.
 */
fun interface LinkInterceptor {
    fun intercept(link: String): Boolean
}
