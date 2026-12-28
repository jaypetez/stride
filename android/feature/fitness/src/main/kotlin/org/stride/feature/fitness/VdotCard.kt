package org.stride.feature.fitness

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import java.time.LocalDate
import org.stride.core.data.insights.RacePrediction
import org.stride.core.designsystem.chart.EvidenceMark
import org.stride.core.designsystem.chart.ProgressionBandPoint
import org.stride.core.designsystem.chart.ProgressionChart
import org.stride.core.designsystem.chart.ProgressionChartData
import org.stride.core.designsystem.chart.ProgressionDateTick
import org.stride.core.designsystem.chart.ProgressionLegend
import org.stride.core.designsystem.chart.ProgressionMark
import org.stride.core.designsystem.chart.ProgressionStep
import org.stride.core.designsystem.chart.ProgressionTick
import org.stride.core.designsystem.component.StrideCard
import org.stride.core.designsystem.theme.StatValueTextStyle
import org.stride.core.model.UnitSystem
import org.stride.core.science.vdot.VdotEvidence
import org.stride.core.science.vdot.VdotEvidenceKind
import org.stride.core.science.vdot.VdotHistory
import org.stride.core.shared.today.PAUSED_FOR_NOW
import org.stride.core.ui.Format
import org.stride.core.ui.LocalUnitSystem
import org.stride.core.ui.R as CoreUiR

/** Split marks every four weeks from the window start, as on the web chart (PLAN-045). */
private const val SPLIT_DAYS = 28L

/**
 * The chart data for a [VdotHistory] (PLAN-065): every number is core:science's (steps, evidence, band, axis); this
 * only maps dates to epoch days and formats the axis labels (VDOT on the start side, goal-distance time on the end
 * side). Null when there is nothing to draw.
 */
internal fun progressionChartData(history: VdotHistory): ProgressionChartData? {
    val axis = history.axis ?: return null
    if (history.steps.isEmpty()) return null
    fun day(iso: String) = LocalDate.parse(iso).toEpochDay()
    val fromDay = day(history.from)
    val todayDay = day(history.asOf)
    val band = history.band
    val endDay = band?.let { day(it.raceDate) } ?: todayDay
    val splits = generateSequence(fromDay) { it + SPLIT_DAYS }.takeWhile { it < endDay }.toMutableList()
    if (todayDay !in splits) splits += todayDay
    return ProgressionChartData(
        steps = history.steps.map { ProgressionStep(day(it.date), it.vdot) },
        marks = history.steps.flatMap { s ->
            s.evidence.filter { it.kind != VdotEvidenceKind.START }.map { e ->
                val mark = when {
                    e.kind == VdotEvidenceKind.BREAK -> EvidenceMark.Break
                    e.used -> EvidenceMark.Used
                    else -> EvidenceMark.Unused
                }
                ProgressionMark(day(s.date), e.vdot ?: s.vdot, mark)
            }
        },
        band = band?.points.orEmpty().map { ProgressionBandPoint(day(it.date), it.lowVdot, it.medianVdot, it.highVdot) },
        goal = history.goal?.vdot,
        yMin = axis.min,
        yMax = axis.max,
        yTicks = axis.ticks.map { t -> ProgressionTick(t.vdot, Format.number(t.vdot, 0), t.goalTimeSec?.let(Format::duration)) },
        xTicks = splits.sorted().map { ProgressionDateTick(it, Format.shortDate(LocalDate.ofEpochDay(it))) },
        fromDay = fromDay,
        todayDay = todayDay,
        endDay = endDay
    )
}

/** Race names by distance (5K, 10K, half, marathon); null for any other. */
@StringRes
internal fun raceLabelRes(metres: Double): Int? = when {
    metres in 4_900.0..5_100.0 -> CoreUiR.string.race_5k
    metres in 9_900.0..10_100.0 -> CoreUiR.string.race_10k
    metres in 21_000.0..21_200.0 -> CoreUiR.string.race_half
    metres in 42_000.0..42_400.0 -> CoreUiR.string.race_marathon
    else -> null
}

/** A race's name, else its length in the runner's units: "Half marathon", "12.0 km", "7.5 mi". */
@Composable
internal fun raceLabel(metres: Double, units: UnitSystem = LocalUnitSystem.current): String =
    raceLabelRes(metres)?.let { stringResource(it) } ?: Format.distanceWithUnit(metres, units, 1)

@Composable
private fun evidenceText(e: VdotEvidence): String {
    val vdot = e.vdot?.let { Format.number(it, 1) } ?: "–"
    val units = LocalUnitSystem.current
    val effort = e.distanceM?.let { d -> e.timeSec?.let { t -> Format.distanceWithUnit(d, units, 1) to Format.duration(t) } }
    val text = when (e.kind) {
        VdotEvidenceKind.START -> stringResource(R.string.fitness_vdot_ev_start, vdot)

        VdotEvidenceKind.BREAK -> stringResource(R.string.fitness_vdot_ev_break, e.gapDays ?: 0, Format.number(e.factor ?: 1.0, 3))

        VdotEvidenceKind.CHECKPOINT -> stringResource(R.string.fitness_vdot_ev_checkpoint, vdot)

        VdotEvidenceKind.RACE -> effort?.let { stringResource(R.string.fitness_vdot_ev_race, it.first, it.second, vdot) }
            ?: stringResource(R.string.fitness_vdot_ev_race_short, vdot)

        VdotEvidenceKind.TIME_TRIAL -> effort?.let { stringResource(R.string.fitness_vdot_ev_time_trial, it.first, it.second, vdot) }
            ?: stringResource(R.string.fitness_vdot_ev_time_trial_short, vdot)
    }
    return if (e.used || e.kind == VdotEvidenceKind.START) text else stringResource(R.string.fitness_vdot_ev_not_used, text)
}

/**
 * VDOT progression and race estimates (PLAN-065, the Android twin of the web's PLAN-045 card): the predicted goal time
 * as a Barlow Condensed hero numeral with its 80% range, the resolver's current VDOT, the step chart with its evidence,
 * estimate band and goal line, the fused predictions (median and 80% range) per distance, and a table alternative.
 * While training is [stopped] it says so in place of every time to run for; the VDOT and its steps stay.
 */
@Composable
internal fun VdotCard(
    history: VdotHistory?,
    currentVdot: Double?,
    predictions: List<RacePrediction>,
    modifier: Modifier = Modifier,
    tableOpen: Boolean = false,
    stopped: Boolean = false
) {
    StrideCard(
        modifier = modifier,
        title = stringResource(if (stopped) R.string.fitness_vdot_title_stopped else R.string.fitness_vdot_title),
        subtitle = currentVdot?.let { stringResource(R.string.fitness_vdot_current, Format.number(it, 1)) }
    ) {
        if (stopped) Text(text = PAUSED_FOR_NOW, style = MaterialTheme.typography.bodyMedium)
        if (history != null) VdotProgression(history, tableOpen, stopped)
        if (predictions.isNotEmpty()) Predictions(predictions)
    }
}

@Composable
private fun VdotHero(history: VdotHistory) {
    val p = history.prediction ?: return
    val goal = history.goal
    val goalName = goal?.name ?: goal?.let { raceLabel(it.distanceM) }.orEmpty()
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            text = stringResource(R.string.fitness_vdot_predicted, goalName),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(text = Format.duration(p.medianSec), style = StatValueTextStyle, color = MaterialTheme.colorScheme.onSurface)
        Text(
            text = stringResource(R.string.fitness_vdot_predicted_range, Format.duration(p.lowSec), Format.duration(p.highSec)),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        val goalTime = goal?.goalTimeSec
        val goalVdot = goal?.vdot
        if (goalTime != null && goalVdot != null) {
            Text(
                text = stringResource(R.string.fitness_vdot_goal_needs, Format.duration(goalTime), Format.number(goalVdot, 1)),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun VdotProgression(history: VdotHistory, tableOpen: Boolean, stopped: Boolean) {
    VdotHero(history)
    val data = remember(history) { progressionChartData(history) }
    if (data == null) {
        history.reason?.let { Text(text = it, style = MaterialTheme.typography.bodyMedium) }
        return
    }
    val goal = history.goal
    val goalName = goal?.name ?: goal?.let { raceLabel(it.distanceM) }.orEmpty()
    ProgressionChart(
        data = data,
        legend = ProgressionLegend(
            series = stringResource(R.string.fitness_vdot_series),
            band = stringResource(R.string.fitness_vdot_band),
            goal = stringResource(R.string.fitness_vdot_goal_line),
            today = stringResource(R.string.fitness_vdot_today)
        ),
        contentDescription = vdotSummary(history, goalName),
        entries = history.steps.map { s ->
            Format.shortDate(s.date) to stringResource(
                R.string.fitness_vdot_step_entry,
                Format.number(s.vdot, 1),
                s.evidence.map { evidenceText(it) }.joinToString(", ")
            )
        }
    )
    Text(
        text = listOfNotNull(
            stringResource(R.string.fitness_vdot_key),
            stringResource(R.string.fitness_vdot_key_times).takeUnless { stopped }
        ).joinToString(" "),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
    history.bandReason?.let {
        Text(text = it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    VdotTable(history, tableOpen)
}

/** The chart's TalkBack summary: the window, the step count, now; the prediction, the goal and the band's last width. */
@Composable
private fun vdotSummary(history: VdotHistory, goalName: String): String {
    val steps = history.steps
    val parts = mutableListOf(
        pluralStringResource(
            R.plurals.fitness_vdot_chart_description,
            steps.size,
            Format.shortDate(history.from),
            Format.shortDate(history.asOf),
            steps.size,
            Format.number(steps.last().vdot, 1)
        )
    )
    history.prediction?.let { p ->
        parts += stringResource(
            R.string.fitness_vdot_chart_prediction,
            goalName,
            Format.duration(p.medianSec),
            Format.duration(p.lowSec),
            Format.duration(p.highSec)
        )
    }
    val goal = history.goal
    val goalTime = goal?.goalTimeSec
    val goalVdot = goal?.vdot
    if (goalTime != null && goalVdot != null) {
        parts += stringResource(R.string.fitness_vdot_goal_needs, Format.duration(goalTime), Format.number(goalVdot, 1))
    }
    val band = history.band
    val last = band?.points?.lastOrNull()
    if (band != null && last != null) {
        parts += stringResource(
            R.string.fitness_vdot_chart_band,
            Format.shortDate(band.raceDate),
            Format.duration(last.lowSec),
            Format.duration(last.highSec)
        )
    }
    return parts.joinToString(" ")
}

/** The text alternative: every step with its evidence, then the band by week (collapsed by default). */
@Composable
private fun VdotTable(history: VdotHistory, initiallyOpen: Boolean) {
    var open by rememberSaveable { mutableStateOf(initiallyOpen) }
    TextButton(onClick = { open = !open }) {
        Text(stringResource(if (open) R.string.fitness_vdot_table_hide else R.string.fitness_vdot_table_show))
    }
    if (!open) return
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        TableRow(
            stringResource(R.string.fitness_vdot_table_date),
            stringResource(R.string.fitness_vdot_table_vdot),
            stringResource(R.string.fitness_vdot_table_evidence),
            header = true
        )
        history.steps.forEach { s ->
            TableRow(Format.shortDate(s.date), Format.number(s.vdot, 1), s.evidence.map { evidenceText(it) }.joinToString("; "))
        }
        val band = history.band ?: return@Column
        HorizontalDivider()
        TableRow(
            stringResource(R.string.fitness_vdot_table_date),
            stringResource(R.string.fitness_vdot_table_vdot),
            stringResource(R.string.fitness_vdot_table_band),
            header = true
        )
        band.points.forEach { p ->
            TableRow(
                Format.shortDate(p.date),
                stringResource(R.string.fitness_vdot_range, Format.number(p.lowVdot, 1), Format.number(p.highVdot, 1)),
                stringResource(R.string.fitness_vdot_range, Format.duration(p.lowSec), Format.duration(p.highSec))
            )
        }
    }
}

@Composable
private fun TableRow(date: String, vdot: String, detail: String, header: Boolean = false) {
    val style = if (header) MaterialTheme.typography.labelMedium else MaterialTheme.typography.bodySmall
    Row(
        modifier = Modifier.fillMaxWidth().semantics(mergeDescendants = true) { if (header) heading() },
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(text = date, style = style, modifier = Modifier.weight(0.8f))
        Text(text = vdot, style = style, modifier = Modifier.weight(0.8f), textAlign = TextAlign.End)
        Text(text = detail, style = style, modifier = Modifier.weight(2.4f))
    }
}

@Composable
private fun Predictions(predictions: List<RacePrediction>) {
    Text(text = stringResource(R.string.fitness_predictions), style = MaterialTheme.typography.titleSmall)
    predictions.forEach { p ->
        Row(modifier = Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}) {
            Text(text = raceLabel(p.distanceM), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
            Column {
                Text(
                    text = Format.duration(p.timeSec),
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.align(Alignment.End)
                )
                val low = p.lowSec
                val high = p.highSec
                if (low != null && high != null) {
                    Text(
                        text = stringResource(R.string.fitness_prediction_range, Format.duration(low), Format.duration(high)),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.align(Alignment.End)
                    )
                }
            }
        }
    }
    Text(
        text = stringResource(R.string.fitness_predictions_note),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
}
