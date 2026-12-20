import Charts
import StrideEngine
import SwiftUI

// Chart geometry for the metric pages (ADR 0012): Swift Charts maps the engine's series to points and picks where
// the axis marks go; every value, and every guide line (normal range, baseline, target), comes from the engine's
// detail, and every label from the engine's formatters. Nothing here computes a training number.

/// The range's chart, or the engine's empty reason instead of an empty frame; with too little data the chart shows
/// what exists and the reason under it.
struct MetricChartSection: View {
    let detail: MetricDetail
    let formatter: MetricFormatter
    let name: String
    let rangeSpoken: String
    /// 3:1 from 600 pt up, 2:1 on a phone.
    let wide: Bool

    var body: some View {
        let empty = formatter.engine.emptyText(of: detail.headline)
        if detail.series.contains(where: { $0.value != nil }) {
            MetricDetailChart(detail: detail, formatter: formatter)
                .aspectRatio(wide ? MetricChartStyle.wideRatio : MetricChartStyle.phoneRatio, contentMode: .fit)
                .accessibilityElement(children: .ignore)
                .accessibilityLabel(
                    ProgressText.chartSummary(name: name, range: rangeSpoken, points: detail.series.count)
                )
                .accessibilityIdentifier(ProgressID.chart(detail.id))
            if let empty {
                MetricBodyText(text: empty, muted: true)
            }
        } else if let empty {
            MetricBodyText(text: empty, muted: true)
                .accessibilityIdentifier(ProgressID.chart(detail.id))
        }
    }
}

/// Chart proportions and styling (ratios, opacity and sizes, not training numbers).
enum MetricChartStyle {
    static let phoneRatio: CGFloat = 2
    static let wideRatio: CGFloat = 3
    static let bandOpacity = 0.18
    static let pointSize: CGFloat = 24
    static let axisMarks = 4
}

/// One point of the series with the run of consecutive values it belongs to, so a day without data breaks the line.
private struct ChartPoint: Identifiable {
    let index: Int
    let value: Double
    let run: Int

    var id: Int { index }
}

/// The engine's series for the range as a line (points too on a weekly series), with the guides the old Fitness
/// cards drew, from the engine's explanation values: form's zero line, the resting-HR and HRV normal range and the
/// resting-HR baseline, the sleep and easy-share targets. Times and paces read with the better (lower) value on top.
struct MetricDetailChart: View {
    let detail: MetricDetail
    let formatter: MetricFormatter

    private var points: [ChartPoint] {
        var run = 0
        var result: [ChartPoint] = []
        for (index, point) in detail.series.enumerated() {
            guard let value = point.value else {
                run += 1
                continue
            }
            result.append(ChartPoint(index: index, value: value, run: run))
        }
        return result
    }

    private var values: [String: Double] { detail.explanationValues }

    private var color: ColorToken {
        switch detail.id {
        case .form, .streak: ChartColors.form
        case .fatigue, .restingHr: ChartColors.fatigue
        case .sleep: ChartColors.formBandNeutral
        case .intensity: ChartColors.zone2
        default: ChartColors.fitness
        }
    }

    /// Lower is better for a time or a pace: draw it on top.
    private var reversed: Bool {
        let unit = formatter.catalogue[detail.id]?.unit
        return unit == .seconds || unit == .secPerKm
    }

    /// The normal range the engine gives resting HR and HRV.
    private var band: (low: Double, high: Double)? {
        guard detail.id == .restingHr || detail.id == .hrv else { return nil }
        guard let low = values["bandLow"], let high = values["bandHigh"] else { return nil }
        return (low, high)
    }

    /// A dashed guide: the resting-HR baseline, the sleep target, the easy-share target.
    private var guide: Double? {
        switch detail.id {
        case .restingHr: values["baseline"]
        case .sleep: values["target"]
        case .intensity: values["targetPct"]
        default: nil
        }
    }

    var body: some View {
        Chart {
            guides
            line
        }
        .chartXScale(domain: 0...max(detail.series.count - 1, 1))
        .chartYScale(domain: .automatic(includesZero: false, reversed: reversed))
        .chartXAxis {
            AxisMarks(values: .automatic(desiredCount: MetricChartStyle.axisMarks)) { mark in
                AxisGridLine().foregroundStyle(ChartColors.grid.color)
                AxisValueLabel {
                    Text(dateLabel(mark.as(Int.self)))
                        .font(StrideFont.body(TypeScale.xSmall))
                        .foregroundStyle(ChartColors.axis.color)
                }
            }
        }
        .chartYAxis {
            AxisMarks(position: .leading, values: .automatic(desiredCount: MetricChartStyle.axisMarks)) { mark in
                AxisGridLine().foregroundStyle(ChartColors.grid.color)
                AxisValueLabel {
                    Text(mark.as(Double.self).map { formatter.axisLabel(detail.id, $0) } ?? "")
                        .font(StrideFont.body(TypeScale.xSmall))
                        .foregroundStyle(ChartColors.axis.color)
                }
            }
        }
        .chartLegend(.hidden)
    }

    /// The normal range, form's zero line and the dashed guide, under the line.
    @ChartContentBuilder private var guides: some ChartContent {
        if let band {
            RectangleMark(yStart: .value("Low", band.low), yEnd: .value("High", band.high))
                .foregroundStyle(ChartColors.formBandFresh.color.opacity(MetricChartStyle.bandOpacity))
        }
        if detail.id == .form {
            RuleMark(y: .value("Zero", 0.0))
                .foregroundStyle(ChartColors.axis.color)
                .lineStyle(StrokeStyle(lineWidth: 1))
        }
        if let guide {
            RuleMark(y: .value("Guide", guide))
                .foregroundStyle(ChartColors.formBandNeutral.color)
                .lineStyle(StrokeStyle(lineWidth: 1, dash: FitnessChartStyle.ruleDash))
        }
    }

    /// The series, one line per run of days with data; points too on a weekly series.
    @ChartContentBuilder private var line: some ChartContent {
        ForEach(points) { point in
            LineMark(
                x: .value("Day", point.index), y: .value("Value", point.value), series: .value("Run", point.run)
            )
            .foregroundStyle(color.color)
            .lineStyle(StrokeStyle(lineWidth: FitnessLayout.lineWidth))
            if detail.cadence == .weekly {
                PointMark(x: .value("Day", point.index), y: .value("Value", point.value))
                    .foregroundStyle(color.color)
                    .symbolSize(MetricChartStyle.pointSize)
            }
        }
    }

    /// The reader's calendar text for the series' day at an axis mark.
    private func dateLabel(_ index: Int?) -> String {
        guard let index, detail.series.indices.contains(index) else { return "" }
        return FitnessDates.shortDate(detail.series[index].date)
    }
}
