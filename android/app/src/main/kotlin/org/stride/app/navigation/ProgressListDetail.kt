package org.stride.app.navigation

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.navigation3.runtime.NavEntry
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.scene.Scene
import androidx.navigation3.scene.SceneStrategy
import androidx.navigation3.scene.SceneStrategyScope
import org.stride.core.navigation.ProgressPane
import org.stride.core.ui.WidthClass
import org.stride.core.ui.currentWidthClass

/*
 * NAV-023 (docs/design/progress.md): on an expanded window the Progress hub and the open metric page sit side by
 * side. Both are ordinary back-stack entries tagged with [ProgressPane] metadata, so back, rotation and process death
 * behave as on a phone: the selection *is* the back stack (saved with it), and back pops the metric page, leaving the
 * hub alone at full width. Compact and medium windows keep one screen at a time.
 */

/** Share of the width the hub takes beside a metric page; the page gets the rest. */
private const val LIST_WEIGHT = 0.4f
private const val DETAIL_WEIGHT = 1f - LIST_WEIGHT

/** Test tags of the two panes. */
const val PROGRESS_LIST_PANE_TAG = "progress.pane.list"
const val PROGRESS_DETAIL_PANE_TAG = "progress.pane.detail"

/** The panes to show together: the hub and the metric page on top of the stack. */
data class ProgressPanes<T : Any>(val list: NavEntry<T>, val detail: NavEntry<T>)

/**
 * The hub and the metric page for [entries], or null when the stack does not end in a metric page opened from the
 * hub. A metric page opened from another metric page (a related tile) replaces it beside the hub; back returns to the
 * one before.
 */
fun <T : Any> progressPanes(entries: List<NavEntry<T>>): ProgressPanes<T>? {
    val detail = entries.lastOrNull()?.takeIf { ProgressPane.isDetail(it.metadata) } ?: return null
    val list = entries.dropLast(1).lastOrNull { !ProgressPane.isDetail(it.metadata) } ?: return null
    return if (ProgressPane.isList(list.metadata)) ProgressPanes(list, detail) else null
}

/**
 * The side-by-side scene; [previousEntries] drop the metric page, so back shows the hub (or the page before). A data
 * class, so NavDisplay can tell an unchanged scene from a new one (lint SceneEqualsHashCode).
 */
private data class ProgressListDetailScene<T : Any>(
    val panes: ProgressPanes<T>,
    override val previousEntries: List<NavEntry<T>>
) : Scene<T> {
    override val key: Any = "progress-list-detail:${panes.list.contentKey}"
    override val entries: List<NavEntry<T>> = listOf(panes.list, panes.detail)
    override val content: @Composable () -> Unit = {
        Row(Modifier.fillMaxSize()) {
            Box(Modifier.weight(LIST_WEIGHT).fillMaxHeight().testTag(PROGRESS_LIST_PANE_TAG)) { panes.list.Content() }
            VerticalDivider()
            Box(Modifier.weight(DETAIL_WEIGHT).fillMaxHeight().testTag(PROGRESS_DETAIL_PANE_TAG)) { panes.detail.Content() }
        }
    }
}

/** Shows [progressPanes] side by side when [expanded]; otherwise leaves the stack to the single-pane default. */
class ProgressListDetailSceneStrategy<T : Any>(private val expanded: Boolean) : SceneStrategy<T> {
    override fun SceneStrategyScope<T>.calculateScene(entries: List<NavEntry<T>>): Scene<T>? {
        if (!expanded) return null
        val panes = progressPanes(entries) ?: return null
        return ProgressListDetailScene(panes, previousEntries = entries.dropLast(1))
    }
}

/** The strategy for the current window: list-detail at the expanded width class only. */
@Composable
fun rememberProgressListDetailSceneStrategy(): ProgressListDetailSceneStrategy<NavKey> {
    val expanded = currentWidthClass() == WidthClass.Expanded
    return remember(expanded) { ProgressListDetailSceneStrategy(expanded) }
}
