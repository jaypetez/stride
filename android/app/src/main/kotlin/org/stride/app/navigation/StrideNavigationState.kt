package org.stride.app.navigation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.navigation3.runtime.NavBackStack
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.rememberNavBackStack
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import org.stride.core.navigation.ProgressView
import org.stride.core.navigation.StrideNavigator

/**
 * One back stack per top-level destination (ANDF-009). Each stack is a saveable
 * [NavBackStack], so stacks survive configuration change and process death, and
 * switching tabs never discards another tab's stack. The Progress tab's view
 * (Overview, Runs, Records; NAV-021) is the root of its stack.
 */
@Stable
class StrideNavigationState internal constructor(
    val stacks: Map<TopLevelDestination, NavBackStack<NavKey>>,
    private val selection: () -> TopLevelDestination,
    private val onSelect: (TopLevelDestination) -> Unit
) : StrideNavigator {
    val selected: TopLevelDestination get() = selection()

    val currentStack: NavBackStack<NavKey> get() = stacks.getValue(selected)

    private val reselectedAtRoot = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    /** Taps on the shown tab while it is at its root: its screen scrolls to the top (`ScrollToTopOnReselect`). */
    val reselected: Flow<Unit> = reselectedAtRoot.asSharedFlow()

    /** The Progress view on show: the root of the Progress tab's stack. */
    val progressView: ProgressView
        get() = stacks.getValue(TopLevelDestination.Progress).firstOrNull()?.let(ProgressView::of) ?: ProgressView.Overview

    fun select(destination: TopLevelDestination) = onSelect(destination)

    /**
     * A tab in the bar was tapped: switch to it or, when it is already shown, pop it back to its root (for Progress,
     * the current view's root); at the root already, its screen scrolls to the top ([reselected]). A page with something
     * to lose decides for itself ([guardReselect]).
     */
    fun reselect(destination: TopLevelDestination) {
        if (destination != selected) {
            select(destination)
            return
        }
        guard?.let { ask ->
            ask()
            return
        }
        if (currentStack.size <= 1) reselectedAtRoot.tryEmit(Unit)
        popToRoot()
    }

    private var guard: (() -> Unit)? = null

    override fun guardReselect(onReselect: () -> Unit): () -> Unit {
        guard = onReselect
        // Only its own: the next page may have set one before this page is gone.
        return { if (guard === onReselect) guard = null }
    }

    private fun popToRoot() {
        val stack = currentStack
        while (stack.size > 1) stack.removeAt(stack.lastIndex)
    }

    /**
     * Pushes [key] on the current tab. A tab's root key switches to that tab instead, or closes the pages above its root
     * when it is already shown; a Progress view's root ([ProgressView.route], e.g. the old Runs and Fitness keys) opens
     * Progress on that view.
     */
    override fun navigate(key: NavKey) {
        val view = ProgressView.of(key)
        val topLevel = TopLevelDestination.of(key)
        when {
            view != null -> open(NavigationTarget(TopLevelDestination.Progress, progressView = view))
            topLevel == selected -> popToRoot()
            topLevel != null -> select(topLevel)
            currentStack.lastOrNull() != key -> currentStack.add(key)
        }
    }

    /**
     * Opens [target]: its tab's stack becomes the target's root and path, and the tab is selected. A
     * [NavigationTarget.fresh] one takes every tab back to its root first.
     */
    fun open(target: NavigationTarget) {
        if (target.fresh) resetTo(target.destination.key)
        val stack = stacks.getValue(target.destination)
        val wanted = listOf(target.root) + target.path
        if (stack.toList() != wanted) {
            stack.clear()
            stack.addAll(wanted)
        }
        select(target.destination)
    }

    override fun goBack(): Boolean {
        val stack = currentStack
        return when {
            stack.size > 1 -> {
                stack.removeAt(stack.lastIndex)
                true
            }

            selected != TopLevelDestination.Today -> {
                select(TopLevelDestination.Today)
                true
            }

            else -> false
        }
    }

    override fun resetTo(key: NavKey) {
        stacks.forEach { (destination, stack) ->
            while (stack.size > 1) stack.removeAt(stack.lastIndex)
            if (stack.firstOrNull() != destination.key) {
                stack.clear()
                stack.add(destination.key)
            }
        }
        navigate(key)
    }
}

/** Saves the selected tab by name and reads names and the indices saved before NAV-021 ([restoreTab]). */
private val TabSaver = Saver<NavigationTarget, Any>(save = { saveTab(it) }, restore = { restoreTab(it) })

@Composable
fun rememberStrideNavigationState(): StrideNavigationState = rememberStrideNavigationState(NavigationTarget.Home)

/**
 * The navigation state, starting at [initial] when nothing is saved. A restored tab that names a Progress view (an old
 * Runs or Fitness tab) or a path opens there once, then the tab is saved by name.
 */
@Composable
internal fun rememberStrideNavigationState(initial: NavigationTarget): StrideNavigationState {
    // Keyed by destination, so each stack is saved under its tab's name rather than its position in the bar.
    val stacks = TopLevelDestination.entries.associateWith { destination ->
        key(destination.name) { rememberNavBackStack(destination.key) }
    }
    var selection by rememberSaveable(stateSaver = TabSaver) { mutableStateOf(initial) }
    return remember(stacks) {
        val restored = selection
        if (restored.progressView != null || restored.path.isNotEmpty()) {
            val stack = stacks.getValue(restored.destination)
            stack.clear()
            stack.add(restored.root)
            stack.addAll(restored.path)
        }
        StrideNavigationState(
            stacks = stacks,
            selection = { selection.destination },
            onSelect = { selection = NavigationTarget(it) }
        )
    }
}
