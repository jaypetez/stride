package org.stride.feature.activities

import androidx.annotation.StringRes
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.ArrowDownward
import androidx.compose.material.icons.outlined.ArrowUpward
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.ContentCut
import androidx.compose.material.icons.outlined.QuestionMark
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.stride.core.data.sync.DetailsRetry
import org.stride.core.designsystem.chart.ZoneBarRow
import org.stride.core.designsystem.chart.ZoneBars
import org.stride.core.designsystem.component.LeanShape
import org.stride.core.designsystem.component.StrideCard
import org.stride.core.designsystem.component.StrideOutlinedButton
import org.stride.core.designsystem.component.StrideTextButton
import org.stride.core.designsystem.component.TabularNumber
import org.stride.core.designsystem.component.isolated
import org.stride.core.designsystem.icon.StrideIcon
import org.stride.core.designsystem.icon.vector
import org.stride.core.designsystem.theme.StrideMotion
import org.stride.core.designsystem.theme.StrideTheme
import org.stride.core.designsystem.theme.StrideTone
import org.stride.core.designsystem.theme.markColor
import org.stride.core.designsystem.theme.textColor
import org.stride.core.model.ActivityMetrics
import org.stride.core.model.DataSource
import org.stride.core.model.Lap
import org.stride.core.model.LoadMethod
import org.stride.core.science.plan.StepStatus
import org.stride.core.science.route.RoutePaceBand
import org.stride.core.science.run.DurabilityWord
import org.stride.core.shared.runs.PlannedSessionLink
import org.stride.core.shared.runs.RunExecutionView
import org.stride.core.shared.runs.RunFadeView
import org.stride.core.shared.runs.RunSplitRow
import org.stride.core.shared.runs.RunStepRow
import org.stride.core.ui.Format
import org.stride.core.ui.LocalUnitSystem
import org.stride.core.ui.TestTags
import org.stride.core.ui.labelRes

const val RUN_EXECUTION_TAG = "run.execution"
const val RUN_SESSION_TAG = "run.session"
const val RUN_SPLITS_TABLE_TAG = "run.splits.table"

const val RUN_MISSING_TAG = "run.missing"
const val RUN_MISSING_RETRY_TAG = "run.missing.retry"

/** The run came without its splits, charts and route: say so, and offer to fetch them again. */
@Composable
internal fun MissingDetailsCard(missing: MissingDetails, onRetry: () -> Unit, modifier: Modifier = Modifier) {
    StrideCard(modifier = modifier.testTag(RUN_MISSING_TAG), title = stringResource(R.string.run_missing_title)) {
        Text(text = stringResource(R.string.run_missing_text), style = MaterialTheme.typography.bodyMedium)
        val failed = when (missing.failed) {
            DetailsRetry.OFFLINE -> R.string.run_missing_offline
            DetailsRetry.BUSY -> R.string.run_missing_busy
            DetailsRetry.KEY -> R.string.run_missing_key
            DetailsRetry.UNAVAILABLE -> R.string.run_missing_unavailable
            DetailsRetry.LOADED, null -> null
        }
        if (failed != null) {
            Text(
                text = stringResource(failed),
                style = MaterialTheme.typography.bodyMedium,
                color = StrideTheme.colors.warning,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
            )
        }
        StrideOutlinedButton(
            text = stringResource(if (missing.loading) R.string.run_missing_loading else R.string.run_missing_retry),
            onClick = onRetry,
            enabled = !missing.loading,
            modifier = Modifier.fillMaxWidth().testTag(RUN_MISSING_RETRY_TAG)
        )
    }
}

/** The pace the engine asked for and got, in words: every status has its own mark, so colour is never the only cue. */
private val StepStatus.tone: StrideTone
    get() = when (this) {
        StepStatus.ON_TARGET -> StrideTone.Positive
        StepStatus.A_LITTLE_FAST, StepStatus.A_LITTLE_SLOW, StepStatus.CUT_SHORT -> StrideTone.Caution
        StepStatus.NOT_FOUND, StepStatus.COULD_NOT_COMPARE -> StrideTone.Neutral
    }

private val StepStatus.icon: ImageVector
    get() = when (this) {
        StepStatus.ON_TARGET -> Icons.Outlined.Check
        StepStatus.A_LITTLE_FAST -> Icons.Outlined.ArrowUpward
        StepStatus.A_LITTLE_SLOW -> Icons.Outlined.ArrowDownward
        StepStatus.CUT_SHORT -> Icons.Outlined.ContentCut
        StepStatus.NOT_FOUND -> Icons.Outlined.QuestionMark
        StepStatus.COULD_NOT_COMPARE -> Icons.Outlined.VisibilityOff
    }

@Composable
private fun StatusMark(status: StepStatus, size: Dp, modifier: Modifier = Modifier) {
    val color = status.tone.markColor()
    Box(
        modifier = modifier.size(size).background(color.copy(alpha = 0.18f), CircleShape),
        contentAlignment = Alignment.Center
    ) {
        Icon(imageVector = status.icon, contentDescription = null, tint = status.tone.textColor(), modifier = Modifier.size(size * 0.6f))
    }
}

/**
 * "Did you hit it?" (RVP-041): the engine's word and sentence, then each step against its target. The faster steps are
 * what the session was about, so the easy ones wait behind a button when there are both.
 */
@Composable
internal fun ExecutionCard(execution: RunExecutionView, modifier: Modifier = Modifier) {
    var all by rememberSaveable { mutableStateOf(false) }
    val key = execution.steps.filter { it.key }
    val folds = key.isNotEmpty() && key.size < execution.steps.size
    StrideCard(modifier = modifier.testTag(RUN_EXECUTION_TAG), title = stringResource(R.string.run_execution_title)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            StatusMark(execution.status, 44.dp)
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = execution.statusText,
                    style = MaterialTheme.typography.titleLarge,
                    color = execution.status.tone.textColor()
                )
                Text(text = execution.summary, style = MaterialTheme.typography.bodyMedium)
            }
        }
        (if (all || !folds) execution.steps else key).forEach { StepRow(it) }
        if (folds) {
            StrideTextButton(
                text = if (all) {
                    stringResource(R.string.run_execution_less)
                } else {
                    pluralStringResource(R.plurals.run_execution_all, execution.steps.size, execution.steps.size)
                },
                onClick = { all = !all }
            )
        }
        execution.notes.forEach { note ->
            Text(text = note, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun StepRow(step: RunStepRow, modifier: Modifier = Modifier) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    // Large text needs the whole width, so the result goes under the step's name.
    val large = LocalDensity.current.fontScale >= LARGE_TEXT
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.medium)
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .semantics(mergeDescendants = true) {}
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        StatusMark(step.status, 28.dp)
        Column(modifier = Modifier.weight(1f)) {
            Text(text = step.label, style = if (step.key) MaterialTheme.typography.titleSmall else MaterialTheme.typography.bodyMedium)
            if (large) StepResult(step, Alignment.Start)
            val target = step.targetPaceText
            Text(
                text = isolated(
                    if (target == null) {
                        stringResource(R.string.run_step_asked, step.plannedText)
                    } else {
                        stringResource(R.string.run_step_asked_pace, step.plannedText, target)
                    }
                ),
                style = MaterialTheme.typography.bodySmall,
                color = muted
            )
            val extra = listOfNotNull(
                step.gradeAdjustedPaceText?.let { stringResource(R.string.run_step_flat, it) },
                step.heartRateText
            )
            if (extra.isNotEmpty()) {
                Text(text = isolated(extra.joinToString(" · ")), style = MaterialTheme.typography.bodySmall, color = muted)
            }
        }
        if (!large) StepResult(step, Alignment.End)
    }
}

@Composable
private fun StepResult(step: RunStepRow, alignment: Alignment.Horizontal, modifier: Modifier = Modifier) {
    Column(modifier = modifier, horizontalAlignment = alignment) {
        (step.actualPaceText ?: step.actualText)?.let { Text(text = it, style = StrideTheme.numerals.row) }
        Text(text = step.statusText, style = MaterialTheme.typography.labelMedium, color = step.status.tone.textColor())
    }
}

/** The planned session this run was: opens its page. */
@Composable
internal fun SessionLinkCard(session: PlannedSessionLink, onOpen: () -> Unit, modifier: Modifier = Modifier) {
    Surface(
        onClick = onOpen,
        modifier = modifier.fillMaxWidth().testTag(RUN_SESSION_TAG),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerLow
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Icon(imageVector = StrideIcon.Calendar.vector, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.run_session_label),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(text = session.title, style = MaterialTheme.typography.titleMedium)
                Text(
                    text = "${Format.day(session.date)} · ${session.statusText}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Icon(
                imageVector = Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

/** One split as the page draws it: the engine's row and the pace band it falls in, when the paces are known. */
@Immutable
data class SplitView(val row: RunSplitRow, val band: RoutePaceBand? = null)

/**
 * Each km or mile as a bar, longer is faster (the engine sets the lengths), with its pace-band letter, pace and heart
 * rate. The watch's own laps are the table behind the button.
 */
@Composable
internal fun SplitsCard(splits: List<SplitView>, unit: String, laps: List<Lap>, modifier: Modifier = Modifier) {
    var table by rememberSaveable { mutableStateOf(false) }
    StrideCard(
        modifier = modifier,
        title = stringResource(R.string.run_splits),
        subtitle = stringResource(if (splits.isEmpty()) R.string.run_splits_subtitle else R.string.run_splits_bars_subtitle)
    ) {
        if (splits.isNotEmpty()) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) { splits.forEach { SplitRow(it, unit) } }
            BandKey(splits.mapNotNull { it.band }.distinct().sorted())
        }
        if (laps.isNotEmpty()) {
            if (splits.isNotEmpty()) {
                StrideTextButton(
                    text = stringResource(if (table) R.string.run_laps_hide else R.string.run_laps_show),
                    onClick = { table = !table },
                    modifier = Modifier.testTag(RUN_SPLITS_TABLE_TAG)
                )
            }
            if (table || splits.isEmpty()) LapTable(laps)
        }
    }
}

@Composable
private fun SplitRow(split: SplitView, unit: String, modifier: Modifier = Modifier) {
    val row = split.row
    val color = split.band?.let { StrideTheme.colors.routeBand(it.id) } ?: StrideTheme.colors.fitness
    val band = split.band?.let { stringResource(it.labelRes()) }
    val motion = StrideTheme.motion
    var grown by remember { mutableStateOf(motion.isReduced) }
    LaunchedEffect(Unit) { grown = true }
    val length by animateFloatAsState(if (grown) row.fraction.toFloat() else 0f, motion.timed(StrideMotion.CHART_MILLIS))
    val spoken = listOfNotNull("${row.label} $unit", "${row.paceText} /$unit", band, row.heartRateText).joinToString(", ")
    Row(
        modifier = modifier.fillMaxWidth().clearAndSetSemantics { contentDescription = spoken },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(
            text = row.label,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.End,
            modifier = Modifier.widthIn(min = 28.dp)
        )
        Box(modifier = Modifier.weight(1f).height(18.dp)) {
            Box(
                Modifier
                    .fillMaxHeight()
                    .fillMaxWidth(length.coerceIn(0f, 1f))
                    .background(color.copy(alpha = if (row.partial) 0.55f else 1f), LeanShape)
            )
        }
        if (split.band != null) {
            Text(
                text = if (split.band == RoutePaceBand.SLOW) "–" else split.band.id,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center,
                modifier = Modifier.widthIn(min = 14.dp)
            )
        }
        TabularNumber(row.paceText, StrideTheme.numerals.row, Modifier.widthIn(min = 44.dp).wrapContentWidth(Alignment.End))
        row.heartRateText?.let {
            Text(
                text = it,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.End,
                modifier = Modifier.widthIn(min = 52.dp)
            )
        }
    }
}

/** What the band letters and colours mean, for the bands in use. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun BandKey(bands: List<RoutePaceBand>, modifier: Modifier = Modifier) {
    if (bands.isEmpty()) return
    FlowRow(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        bands.forEach { band ->
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(width = 16.dp, height = 8.dp).background(StrideTheme.colors.routeBand(band.id), LeanShape))
                Text(text = stringResource(band.labelRes()), style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

@Composable
private fun LapTable(laps: List<Lap>, modifier: Modifier = Modifier) {
    val units = LocalUnitSystem.current
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        LapRow(
            listOf(
                "#",
                Format.distanceUnit(units),
                stringResource(R.string.run_pace),
                stringResource(R.string.run_hr),
                stringResource(R.string.run_elev)
            ),
            header = true
        )
        laps.forEach { lap ->
            LapRow(
                listOf(
                    (lap.index + 1).toString(),
                    Format.distance(lap.distanceM, units),
                    Format.pace(lap.avgSpeedMps, units),
                    lap.avgHr?.let { Format.number(it, 0) } ?: "–",
                    lap.elevationGainM?.let { "+${Format.elevation(it, units)}" } ?: "–"
                )
            )
        }
    }
}

private val LapWeights = listOf(0.5f, 1f, 1f, 0.8f, 1f)

@Composable
private fun LapRow(cells: List<String>, modifier: Modifier = Modifier, header: Boolean = false) {
    val style = if (header) MaterialTheme.typography.labelSmall else MaterialTheme.typography.bodyMedium
    val color = if (header) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface
    Row(modifier = modifier.fillMaxWidth().semantics(mergeDescendants = true) { if (header) heading() }) {
        cells.forEachIndexed { i, cell -> Text(cell, style = style, color = color, modifier = Modifier.weight(LapWeights[i])) }
    }
}

@Composable
internal fun HrZonesCard(shares: List<Double>, seconds: List<Double>, modifier: Modifier = Modifier) {
    val colors = StrideTheme.colors.zones
    val widest = shares.maxOrNull()?.takeIf { it > 0 } ?: 1.0
    val title = stringResource(R.string.run_hr_zones)
    val res = LocalResources.current
    StrideCard(modifier = modifier, title = title) {
        ZoneBars(
            rows = shares.mapIndexed { i, share ->
                ZoneBarRow(
                    label = res.getString(R.string.run_zone_short, i + 1),
                    fraction = (share / widest).toFloat(),
                    valueText = "${Format.percent(share)} · ${Format.durationShort(seconds.getOrElse(i) { 0.0 })}",
                    color = colors[i % colors.size]
                )
            },
            contentDescription = shares.mapIndexed { i, s -> res.getString(R.string.run_zone_description, i + 1, Format.percent(s)) }
                .joinToString(prefix = "$title: "),
            valueWidth = with(LocalDensity.current) { ZONE_VALUE.toDp() }
        )
    }
}

/** Early against late in a long run (RVP-042): the engine's word and sentence, and that it is only a hint. */
@Composable
internal fun FadeCard(fade: RunFadeView, modifier: Modifier = Modifier) {
    val tone = when (fade.word) {
        DurabilityWord.HELD -> StrideTone.Positive
        DurabilityWord.SOME_FADE, DurabilityWord.FADED -> StrideTone.Caution
        null -> StrideTone.Neutral
    }
    StrideCard(modifier = modifier, title = stringResource(R.string.run_fade_title)) {
        if (fade.comparable) Text(text = fade.title, style = MaterialTheme.typography.titleLarge, color = tone.textColor())
        Text(text = fade.text, style = MaterialTheme.typography.bodyMedium)
        fade.caveat?.let {
            Text(text = it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** How the run's load was worked out, and the efficiency numbers, for whoever wants them. */
@Composable
internal fun LoadDetailsCard(metrics: ActivityMetrics, modifier: Modifier = Modifier) {
    StrideCard(
        modifier = modifier,
        title = stringResource(R.string.run_load_details),
        subtitle = stringResource(metrics.loadMethod.labelRes)
    ) {
        Explained(
            label = stringResource(R.string.run_training_load),
            value = Format.number(metrics.load, 0),
            text = stringResource(metrics.loadMethod.explanationRes()),
            modifier = Modifier.testTag(TestTags.RUN_LOAD)
        )
        metrics.intensityFactor?.let {
            Explained(
                label = stringResource(R.string.run_intensity),
                value = Format.number(it, 2),
                text = stringResource(R.string.run_intensity_text)
            )
        }
        metrics.efficiencyFactor?.let { ef ->
            Explained(
                label = stringResource(R.string.run_efficiency_factor),
                value = Format.number(ef, 2),
                text = stringResource(R.string.run_efficiency_factor_text)
            )
        }
        metrics.decouplingPct?.let { pct ->
            Explained(
                label = stringResource(R.string.run_decoupling),
                value = stringResource(R.string.run_percent, Format.number(pct, 1)),
                text = stringResource(R.string.run_decoupling_text)
            )
        }
    }
}

@Composable
private fun Explained(label: String, value: String, text: String, modifier: Modifier = Modifier) {
    Column(modifier = modifier.semantics(mergeDescendants = true) {}, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(text = label, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
            Text(text = value, style = StrideTheme.numerals.row)
        }
        Text(text = text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** Garmin brand guidelines: attribute data that came from Garmin; demo data says it is synthetic. */
@Composable
internal fun Attribution(source: DataSource, modifier: Modifier = Modifier) {
    Text(
        text = stringResource(
            when (source) {
                DataSource.GARMIN -> R.string.run_attribution_garmin
                DataSource.HEALTH_CONNECT -> R.string.run_attribution_health_connect
                else -> R.string.run_attribution_demo
            }
        ),
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier.fillMaxWidth().padding(vertical = 8.dp)
    )
}

@StringRes
private fun LoadMethod.explanationRes(): Int = when (this) {
    LoadMethod.RTSS -> R.string.run_load_rtss_explanation
    LoadMethod.TRIMP -> R.string.run_load_trimp_explanation
    LoadMethod.DURATION -> R.string.run_load_duration_explanation
}

/** Room for "100% · 1h 59m", growing with the text size. */
private val ZONE_VALUE = 92.sp
