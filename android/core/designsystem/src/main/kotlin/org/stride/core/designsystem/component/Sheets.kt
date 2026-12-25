package org.stride.core.designsystem.component

import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.takeOrElse
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId

/*
 * The Material components that are still experimental, wrapped here so a screen never has to opt in: when Material changes
 * one, only the design system changes (RVP-011). See also Pickers.kt and Chrome.kt.
 */

/** A modal bottom sheet that opens at its full height. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StrideSheet(
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    containerColor: Color = Color.Unspecified,
    content: @Composable ColumnScope.() -> Unit
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        // A window of its own: its tags are resource ids only when it says so too (docs/design/revamp/TESTTAGS.md).
        modifier = modifier.semantics { testTagsAsResourceId = true },
        containerColor = containerColor.takeOrElse { BottomSheetDefaults.ContainerColor },
        content = content
    )
}

/** Pull down to refresh, over a scrolling [content]. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StridePullToRefresh(
    refreshing: Boolean,
    onRefresh: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit
) {
    PullToRefreshBox(isRefreshing = refreshing, onRefresh = onRefresh, modifier = modifier, content = content)
}
