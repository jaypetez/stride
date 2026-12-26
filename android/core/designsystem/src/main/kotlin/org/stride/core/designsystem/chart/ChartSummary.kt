package org.stride.core.designsystem.chart

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalResources
import org.stride.core.designsystem.R

/**
 * Localised sentence templates for [ChartSummary]. Positional `%n$s` / `%n$d`
 * placeholders, as in strings.xml.
 */
internal data class ChartSummaryPhrases(
    /** name, latest, low, high. */
    val series: String,
    /** latest, low, high (an unnamed series, e.g. a sparkline). */
    val unnamedSeries: String,
    /** The number of samples on the x axis. */
    val points: (Int) -> String,
    /** label, from, to. */
    val band: String,
    /** label, value. */
    val threshold: String,
    /** label, values (one bar or zone row). */
    val row: String,
    /** segment name, value. */
    val segment: String,
    /** band label, from, to (a phase band on the season strip, PLAN-050). */
    val phaseBand: String,
    /** label, value, cap text (a caps bar, PLAN-050). */
    val cap: String,
    /** A day without a reading. */
    val noValue: String
)

/**
 * Builds the TalkBack description of a chart: the caller's own summary first,
 * then the data itself (latest value, low and high per series, sample count,
 * reference bands and lines, or one entry per bar / zone row). Pure, so it is
 * unit-tested without Compose.
 */
internal object ChartSummary {
    fun lines(
        base: String,
        series: List<LineSeries>,
        phrases: ChartSummaryPhrases,
        format: (Double) -> String,
        band: HorizontalBand? = null,
        thresholds: List<ThresholdLine> = emptyList(),
        bands: List<HorizontalBand> = listOfNotNull(band)
    ): String {
        val parts = buildList {
            series.filter { !it.faint }.forEach { s ->
                val finite = s.values.filter { it.isFinite() }
                if (finite.isEmpty()) return@forEach
                val latest = format(finite.last())
                val low = format(finite.min())
                val high = format(finite.max())
                add(
                    if (s.name.isBlank()) {
                        phrases.unnamedSeries.format(latest, low, high)
                    } else {
                        phrases.series.format(s.name, latest, low, high)
                    }
                )
            }
            val count = series.maxOfOrNull { it.values.size } ?: 0
            if (count > 0) add(phrases.points(count))
            bands.forEach { b -> b.label?.let { add(phrases.band.format(it, format(b.from), format(b.to))) } }
            thresholds.forEach { t -> t.label?.let { add(phrases.threshold.format(it, format(t.value))) } }
        }
        return combine(base, parts)
    }

    fun bars(
        base: String,
        bars: List<StackedBar>,
        segmentNames: List<String>,
        phrases: ChartSummaryPhrases,
        format: (Double) -> String,
        target: ThresholdLine? = null
    ): String {
        val parts = buildList {
            bars.forEach { add(bar(it, segmentNames, phrases, format)) }
            target?.label?.let { add(phrases.threshold.format(it, format(target.value))) }
        }
        return combine(base, parts)
    }

    /** One bar: its label, then each segment's name and value. */
    fun bar(bar: StackedBar, segmentNames: List<String>, phrases: ChartSummaryPhrases, format: (Double) -> String): String {
        val values = bar.values.mapIndexed { i, v -> phrases.segment.format(segmentNames.getOrElse(i) { "${i + 1}" }, format(v)) }
        return phrases.row.format(bar.label, values.joinToString(", "))
    }

    /** The lines' values at [index], under [label] (the date) when there is one. */
    fun point(label: String?, index: Int, series: List<LineSeries>, phrases: ChartSummaryPhrases, format: (Double) -> String): String {
        val values = series.mapNotNull { s ->
            val value = s.values.getOrNull(index)?.takeIf { it.isFinite() }?.let(format) ?: return@mapNotNull null
            if (s.name.isBlank()) value else phrases.segment.format(s.name, value)
        }
        val text = values.joinToString(", ").ifEmpty { phrases.noValue }
        return if (label.isNullOrBlank()) text else phrases.row.format(label, text)
    }

    fun zones(base: String, rows: List<ZoneBarRow>, phrases: ChartSummaryPhrases): String = combine(
        base,
        rows.map { row ->
            row.capText?.let { phrases.cap.format(row.label, row.valueText, it) } ?: phrases.row.format(row.label, row.valueText)
        }
    )

    /** The season strip: the caller's summary, then each phase band with its first and last column (PLAN-050). */
    fun strip(base: String, columns: List<StripColumn>, bands: List<StripBand>, phrases: ChartSummaryPhrases): String = combine(
        base,
        bands.mapNotNull { b ->
            val from = columns.getOrNull(b.from) ?: return@mapNotNull null
            val to = columns.getOrNull(b.to) ?: return@mapNotNull null
            phrases.phaseBand.format(b.label, from.label, to.label)
        }
    )

    /** The pace ladder: one entry per lane, letter and pace (PLAN-050). */
    fun ladder(base: String, lanes: List<LadderLane>, phrases: ChartSummaryPhrases): String =
        combine(base, lanes.map { phrases.row.format(it.label, it.valueText) })

    /** The VDOT progression (PLAN-065): the caller's summary, then one entry per step or band point (label, value text). */
    fun progression(base: String, entries: List<Pair<String, String>>, phrases: ChartSummaryPhrases): String =
        combine(base, entries.map { (label, value) -> phrases.row.format(label, value) })

    /** "[base]. part; part; part." without doubling the caller's full stop. */
    fun combine(base: String, parts: List<String>): String {
        val head = base.trim()
        if (parts.isEmpty()) return head
        val separator = when {
            head.isEmpty() -> ""
            head.endsWith('.') || head.endsWith('!') || head.endsWith('?') -> " "
            else -> ". "
        }
        return head + separator + parts.joinToString("; ") + "."
    }
}

/** [ChartSummaryPhrases] from the design-system strings. */
@Composable
internal fun rememberChartSummaryPhrases(): ChartSummaryPhrases {
    val res = LocalResources.current
    return remember(res) {
        ChartSummaryPhrases(
            series = res.getString(R.string.ds_chart_series),
            unnamedSeries = res.getString(R.string.ds_chart_series_unnamed),
            points = { n -> res.getQuantityString(R.plurals.ds_chart_points, n, n) },
            band = res.getString(R.string.ds_chart_band),
            threshold = res.getString(R.string.ds_chart_threshold),
            row = res.getString(R.string.ds_chart_row),
            segment = res.getString(R.string.ds_chart_segment),
            phaseBand = res.getString(R.string.ds_chart_phase_band),
            cap = res.getString(R.string.ds_chart_cap),
            noValue = res.getString(R.string.ds_chart_no_value)
        )
    }
}
