package org.stride.feature.fitness

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.IntrinsicMeasurable
import androidx.compose.ui.layout.IntrinsicMeasureScope
import androidx.compose.ui.layout.LayoutModifier
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.MeasureResult
import androidx.compose.ui.layout.MeasureScope
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import kotlin.math.ceil
import org.stride.core.designsystem.component.ErrorState
import org.stride.core.designsystem.component.HeroNumber
import org.stride.core.designsystem.component.HeroNumberSize
import org.stride.core.designsystem.component.SegmentedSwitch
import org.stride.core.designsystem.component.StrideOutlinedButton
import org.stride.core.designsystem.component.StrideTextButton
import org.stride.core.shared.metrics.MetricRange
import org.stride.core.ui.R as CoreUiR

/* The parts every Progress page is made of: the scrolling column, headline, range switch and closing sections. */

internal val CHART_HEIGHT = 240.dp

/** A page's scrolling content with the tab's side padding. */
@Composable
internal fun PageColumn(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val side = if (maxWidth >= WIDE_WIDTH) WIDE_PADDING else PHONE_PADDING
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(start = side, end = side, top = 8.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            content = content
        )
    }
}

@Composable
internal fun PageError(onRetry: () -> Unit, modifier: Modifier = Modifier) = ErrorState(
    title = stringResource(CoreUiR.string.load_error_title),
    message = stringResource(CoreUiR.string.load_error_message),
    onRetry = onRetry,
    modifier = modifier
)

/** The page's number with its word and one line of detail; TalkBack reads [spoken]. */
@Composable
internal fun PageHeadline(value: String, unit: String?, status: String?, statusColor: Color, detail: String?, spoken: String) {
    Column(modifier = Modifier.fillMaxWidth().clearAndSetSemantics { contentDescription = spoken }) {
        HeroNumber(
            value = value,
            unit = unit,
            size = HeroNumberSize.Display,
            color = MaterialTheme.colorScheme.onSurface,
            animateChanges = false
        )
        status?.let { Text(text = it, style = MaterialTheme.typography.titleMedium, color = statusColor) }
        detail?.let {
            Text(text = it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
internal fun EmptyReason(text: String) {
    Text(text = text, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

/**
 * Lets a [HeroNumber] sit in a row as tall as its tallest child: asked for its height at a given width, its shrinking
 * layout answers next to nothing, so this answers with the numerals' share of the full-size line instead.
 */
internal fun Modifier.fullIntrinsicHeight(): Modifier = this then FullIntrinsicHeight

/** What [HeroNumber] keeps of its text line (1.2 em) once laid out: digits with a little room, rounded up. */
private const val NUMERAL_SHARE = 0.8f

private object FullIntrinsicHeight : LayoutModifier {
    override fun MeasureScope.measure(measurable: Measurable, constraints: Constraints): MeasureResult {
        val placeable = measurable.measure(constraints)
        return layout(placeable.width, placeable.height) { placeable.placeRelative(0, 0) }
    }

    override fun IntrinsicMeasureScope.minIntrinsicHeight(measurable: IntrinsicMeasurable, width: Int): Int =
        numerals(measurable.minIntrinsicHeight(Constraints.Infinity))

    override fun IntrinsicMeasureScope.maxIntrinsicHeight(measurable: IntrinsicMeasurable, width: Int): Int =
        numerals(measurable.maxIntrinsicHeight(Constraints.Infinity))

    private fun numerals(line: Int): Int = ceil(line * NUMERAL_SHARE).toInt()
}

/** A big number with a note on its baseline, or under it when both do not fit on one line. */
@Composable
internal fun NumberWithNote(value: String, note: String) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        HeroNumber(
            value = value,
            size = HeroNumberSize.Metric,
            color = MaterialTheme.colorScheme.onSurface,
            animateChanges = false,
            modifier = Modifier.alignByBaseline()
        )
        Text(
            text = note,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.alignByBaseline()
        )
    }
}

/** A text button whose words, not its padding, line up with the text above. */
@Composable
internal fun InlineLink(text: String, onClick: () -> Unit) =
    StrideTextButton(text = text, onClick = onClick, modifier = Modifier.offset(x = (-12).dp))

/** A section heading, a heading for assistive tech. */
@Composable
internal fun SectionTitle(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleLarge,
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 12.dp)
            .semantics { heading() }
    )
}

/** Test tag (and Maestro id) of a range segment on the page [pageId]. */
internal fun rangeTag(pageId: String, range: MetricRange): String = "metric.$pageId.range.${range.wire}"

@Composable
internal fun RangeSwitch(pageId: String, selected: MetricRange, onSelect: (MetricRange) -> Unit) = SegmentedSwitch(
    options = MetricRange.entries,
    selected = selected,
    onSelect = onSelect,
    label = { stringResource(rangeLabelRes(it).first) },
    optionTag = { rangeTag(pageId, it) }
)

/** How many bars share one label, for about four labels. */
internal fun labelEvery(bars: Int): Int = ((bars + 3) / 4).coerceAtLeast(1)

/** "How Stride works it out", with the way to the Methods page. */
@Composable
internal fun MethodSection(text: String, anchor: String?, onOpenMethods: (String) -> Unit) {
    SectionTitle(stringResource(R.string.metric_section_method))
    Text(text = text, style = MaterialTheme.typography.bodyLarge)
    if (anchor != null) InlineLink(text = stringResource(R.string.metric_read_method), onClick = { onOpenMethods(anchor) })
}

/** "Ask the coach about this", full width. */
@Composable
internal fun AskCoachButton(onClick: () -> Unit, modifier: Modifier = Modifier) = StrideOutlinedButton(
    text = stringResource(R.string.metric_ask_coach),
    onClick = onClick,
    modifier = modifier.fillMaxWidth().padding(top = 12.dp).testTag("metric.coach")
)
