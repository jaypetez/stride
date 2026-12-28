import StrideEngine
import SwiftUI

// Chart geometry for the metric pages (ADR 0012): the engine gives the series, its trend, the lanes, the dashed values
// and the axis labels; this names and colours them. Nothing here computes a training number.

/// A metric's chart over the page's range: weekly amounts as bars, a noisy daily metric as its 7-day average over the
/// days themselves, the others as their line; over what is normal or aimed for. The headline shows the picked day.
struct MetricDetailChart: View {
    let detail: MetricDetail
    let chart: MetricChart
    let formatter: MetricFormatter
    let name: String
    let rangeSpoken: String
    let scrubber: ChartScrubber

    private static let height: CGFloat = 200

    var body: some View {
        let dates = detail.series.map(\.date)
        LineChart(
            series: series,
            summary: ProgressText.chartSummary(name: name, range: rangeSpoken, points: detail.series.count),
            valueLabels: chart.ticks.map { ValueLabel(value: $0.value, text: $0.label) },
            sampleLabels: Self.labelled(dates.count)
                .map { SampleLabel(index: $0, text: FitnessDates.shortDate(dates[$0])) },
            bands: chart.bands.map(band), limits: chart.limits.map(limit),
            marks: chart.trend == nil
                ? []
                : [SampleMark(index: chart.latest, name: ProgressText.latestDay, color: FloodlitColors.text)],
            hasZeroLine: chart.zeroLine, isInverted: chart.inverted, hasBars: chart.bars, showsPickedWords: false,
            height: Self.height, scrubber: scrubber
        ) { FitnessDates.shortDate(dates[$0]) }
        .accessibilityIdentifier(ProgressID.chart(detail.id))
    }

    /// The samples with a date under them: the first, the last and two between.
    static func labelled(_ count: Int) -> [Int] {
        guard count > 1 else { return count == 1 ? [0] : [] }
        let last = count - 1
        return Array(Set([0, last / 3, last * 2 / 3, last])).sorted()
    }

    /// The metric's own line; under its trend the days are a faint one, first, so that the latest day is marked on it.
    private var series: [LineSeries] {
        let days = line(name: name, values: detail.series.map(\.value))
        guard let trend = chart.trend else { return [days] }
        var faint = line(name: ProgressText.eachDay, values: detail.series.map(\.value))
        faint.isFaint = true
        faint.isFaintRead = true
        return [faint, line(name: ProgressText.trend, values: trend)]
    }

    private func line(name: String, values: [Double?]) -> LineSeries {
        let formatter = formatter
        let id = detail.id
        return LineSeries(name: name, values: values, color: Self.color(id)) { index in
            values[index].map { formatter.value(id, $0).spoken } ?? FloodlitText.noValue
        }
    }

    static func color(_ id: MetricId) -> ColorToken {
        switch id {
        case .form, .streak: ChartColors.form
        case .fatigue, .restingHr: ChartColors.fatigue
        case .intensity: ChartColors.zone2
        default: ChartColors.fitness
        }
    }

    /// One of form's lanes under its status word, or the normal range as the runner knows it.
    private func band(_ band: MetricChartBand) -> ValueBand {
        let word = detail.id == .form ? formatter.engine.statusWord(.form, key: band.key) : nil
        let range = band.lowText.flatMap { low in band.highText.map { ProgressText.span(low, $0) } }
        return ValueBand(
            name: word ?? ProgressText.normalBand(detail.id), low: band.low, high: band.high,
            color: Self.bandColor(band.key), rangeText: range)
    }

    private static func bandColor(_ key: String) -> ColorToken {
        switch key {
        case "fresh": ChartColors.formBandFresh
        case "optimal": ChartColors.formBandOptimal
        case "overreaching": ChartColors.formBandOverreaching
        default: ChartColors.formBandNeutral
        }
    }

    private func limit(_ limit: MetricChartLimit) -> ValueLine {
        let color =
            switch limit.key {
            case "spike": ChartColors.formBandOverreaching
            case "baseline": ChartColors.formBandNeutral
            default: ChartColors.formBandOptimal
            }
        return ValueLine(name: ProgressText.limit(limit.key), value: limit.value, color: color, valueText: limit.text)
    }
}
