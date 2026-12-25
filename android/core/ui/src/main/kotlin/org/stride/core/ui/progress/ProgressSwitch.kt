package org.stride.core.ui.progress

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.unit.dp
import org.stride.core.designsystem.component.SegmentedSwitch
import org.stride.core.designsystem.component.StrideTopAppBar
import org.stride.core.navigation.ProgressView
import org.stride.core.ui.R

/** Test tag (and Maestro id) of a Progress view segment: `progress.segment.overview|runs|records`. */
fun progressSegmentTag(view: ProgressView): String = "progress.segment.${view.wire}"

/** The label of a Progress view. */
fun progressViewLabelRes(view: ProgressView): Int = when (view) {
    ProgressView.Overview -> R.string.progress_view_overview
    ProgressView.Runs -> R.string.progress_view_runs
    ProgressView.Records -> R.string.progress_view_records
}

/**
 * The Progress tab's view switch (NAV-021, docs/design/progress.md §4): Overview, Runs and Records in three equal
 * segments, the selected one filled, bold and announced as the selected tab, never colour alone.
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun ProgressSwitch(selected: ProgressView, onSelect: (ProgressView) -> Unit, modifier: Modifier = Modifier) {
    SegmentedSwitch(
        options = ProgressView.entries,
        selected = selected,
        onSelect = onSelect,
        label = { stringResource(progressViewLabelRes(it)) },
        // Maestro journeys target the segments by test tag (android/maestro/*.yaml).
        modifier = modifier.semantics { testTagsAsResourceId = true },
        optionTag = ::progressSegmentTag
    )
}

/**
 * The top of every Progress view: the tab's title and, under it, the view switch. Pushed pages (a run, a metric) use
 * their own top bar and don't show the switch.
 */
@Composable
fun ProgressTopBar(selected: ProgressView, onSelect: (ProgressView) -> Unit, modifier: Modifier = Modifier) {
    Column(modifier = modifier.background(MaterialTheme.colorScheme.surface)) {
        StrideTopAppBar(title = stringResource(R.string.progress_title))
        ProgressSwitch(
            selected = selected,
            onSelect = onSelect,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
        )
    }
}
