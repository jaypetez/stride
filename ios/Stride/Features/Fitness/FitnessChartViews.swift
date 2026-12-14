import Accessibility
import Charts
import StrideEngine
import SwiftUI

// Chart geometry for the Fitness cards (ADR 0012): Swift Charts maps the engine's values to points. The values,
// axis ticks and every label come from the engine; nothing here computes a training number.

/// One day's value of a series (nil where there is none), with its engine-formatted text.
struct ChartValue: Sendable {
    let date: String
    let value: Double?
    let text: String?
    /// Marked on the chart (an ACWR spike).
    var flagged = false
}

/// A named line: its colour, dash pattern (so lines differ without colour) and latest value as text.
struct ChartSeries: Identifiable, Sendable {
    let name: String
    let color: ColorToken
    let dash: [CGFloat]
    let latest: String?
    let values: [ChartValue]

    var id: String { name }
}

/// A shaded horizontal band (the ACWR sweet spot, the resting-HR normal range).
struct ChartBand: Sendable {
    let low: Double
    let high: Double
    let color: ColorToken
}

/// A dashed horizontal line (the ACWR spike, the resting-HR baseline).
struct ChartThreshold: Sendable {
    let value: Double
    let color: ColorToken
}

/// The words a chart's axes show (its date labels and tick labels), for its accessibility label: VoiceOver reads
/// the chart as one element, so the visible axis text is folded into it. Each card makes the chart that one element
/// with `.accessibilityElement(children: .combine)` before labelling it: on its own, a Swift Charts chart exposes its
/// marks as children whose frames leave the axis labels outside any element, which the audit flags as text without
/// one ("Potentially inaccessible text").
enum ChartAxisWords {
    static func describe(dates: [String], ticks: [ChartTick]) -> String {
        let shown = dates.map(FitnessDates.shortDate).joined(separator: ", ")
        let values = ticks.map(\.label).joined(separator: ", ")
        return "Axis dates: \(shown). Axis values: \(values)."
    }
}

/// Chart styling tokens (opacity and stroke, not training numbers).
enum FitnessChartStyle {
    static let bandOpacity = 0.18
    static let ruleDash: [CGFloat] = [4, 4]
    static let pointSize: CGFloat = 18
    static let spikeSize: CGFloat = 60
}

/// A line chart over day indices, with the engine's axis ticks and date labels.
struct FitnessLineChart: View {
    let series: [ChartSeries]
    let xLabels: [String]
    let yTicks: [ChartTick]
    let height: CGFloat
    var band: ChartBand?
    var threshold: ChartThreshold?
    var zeroLine = false
    var showsPoints = false

    private var dates: [String] { series.first?.values.map(\.date) ?? [] }

    /// The day index of each x label.
    private var xIndices: [Int] {
        xLabels.compactMap { label in dates.firstIndex(of: label) }
    }

    var body: some View {
        Chart { marks }
            .chartXScale(domain: 0...max(dates.count - 1, 1))
            .chartYScale(domain: yDomain)
            .chartXAxis { xAxis }
            .chartYAxis { yAxis }
            .chartLegend(.hidden)
            .frame(minHeight: height)
    }

    @ChartContentBuilder private var marks: some ChartContent {
        guides
        ForEach(series) { line in
            ForEach(Array(line.values.enumerated()), id: \.offset) { index, point in
                if let value = point.value {
                    LineMark(
                        x: .value("Day", index), y: .value(line.name, value), series: .value("Series", line.name)
                    )
                    .foregroundStyle(line.color.color)
                    .lineStyle(StrokeStyle(lineWidth: FitnessLayout.lineWidth, dash: line.dash))
                    if showsPoints {
                        PointMark(x: .value("Day", index), y: .value(line.name, value))
                            .foregroundStyle(line.color.color)
                            .symbolSize(FitnessChartStyle.pointSize)
                    }
                    if point.flagged {
                        PointMark(x: .value("Day", index), y: .value(line.name, value))
                            .foregroundStyle(ChartColors.formBandOverreaching.color)
                            .symbol(.triangle)
                            .symbolSize(FitnessChartStyle.spikeSize)
                    }
                }
            }
        }
    }

    /// The band, the zero line and the threshold, under the lines.
    @ChartContentBuilder private var guides: some ChartContent {
        if let band {
            RectangleMark(yStart: .value("Low", band.low), yEnd: .value("High", band.high))
                .foregroundStyle(band.color.color.opacity(FitnessChartStyle.bandOpacity))
        }
        if zeroLine {
            RuleMark(y: .value("Zero", 0.0))
                .foregroundStyle(ChartColors.axis.color)
                .lineStyle(StrokeStyle(lineWidth: 1))
        }
        if let threshold {
            RuleMark(y: .value("Line", threshold.value))
                .foregroundStyle(threshold.color.color)
                .lineStyle(StrokeStyle(lineWidth: 1, dash: FitnessChartStyle.ruleDash))
        }
    }

    @AxisContentBuilder private var xAxis: some AxisContent {
        AxisMarks(values: xIndices) { mark in
            AxisGridLine().foregroundStyle(ChartColors.grid.color)
            AxisValueLabel {
                Text(xLabel(mark.as(Int.self)))
                    .font(StrideFont.body(TypeScale.xSmall))
                    .foregroundStyle(ChartColors.axis.color)
            }
        }
    }

    @AxisContentBuilder private var yAxis: some AxisContent {
        AxisMarks(position: .leading, values: yTicks.map(\.value)) { mark in
            AxisGridLine().foregroundStyle(ChartColors.grid.color)
            AxisValueLabel {
                Text(yLabel(mark.as(Double.self)))
                    .font(StrideFont.body(TypeScale.xSmall))
                    .foregroundStyle(ChartColors.axis.color)
            }
        }
    }

    /// The ticks' span, so the axis shows exactly the engine's ticks.
    private var yDomain: ClosedRange<Double> {
        guard let first = yTicks.first, let last = yTicks.last, first.value < last.value else { return 0...1 }
        return first.value...last.value
    }

    private func xLabel(_ index: Int?) -> String {
        guard let index, dates.indices.contains(index) else { return "" }
        return FitnessDates.shortDate(dates[index])
    }

    private func yLabel(_ value: Double?) -> String {
        yTicks.first { $0.value == value }?.label ?? ""
    }
}

/// The audio graph of a line chart: one data series per line, the dates as categories, the engine's text as
/// each point's label.
struct LineAudioGraph: AXChartDescriptorRepresentable {
    let title: String
    let summary: String
    let series: [ChartSeries]
    let ticks: [ChartTick]

    func makeChartDescriptor() -> AXChartDescriptor {
        let dates = series.first?.values.map { FitnessDates.shortDate($0.date) } ?? []
        let data = series.map { line in
            AXDataSeriesDescriptor(
                name: line.name, isContinuous: true,
                dataPoints: line.values.compactMap { point in
                    point.value.map { value in
                        AXDataPoint(x: FitnessDates.shortDate(point.date), y: value, label: point.text)
                    }
                })
        }
        return AXChartDescriptor(
            title: title, summary: summary,
            xAxis: AXCategoricalDataAxisDescriptor(title: "Date", categoryOrder: dates),
            yAxis: AudioGraphAxis.numeric(title: title, ticks: ticks), additionalAxes: [], series: data)
    }
}

/// The numeric axis of an audio graph over the engine's ticks.
enum AudioGraphAxis {
    static func numeric(title: String, ticks: [ChartTick]) -> AXNumericDataAxisDescriptor {
        let low = ticks.first?.value ?? 0
        let high = ticks.last?.value ?? 1
        return AXNumericDataAxisDescriptor(
            title: title, range: low...max(low, high), gridlinePositions: ticks.map(\.value)
        ) { value in
            ticks.first { $0.value == value }?.label
                ?? (try? StrideEngine.shared.formatNumber(value, decimals: 1)) ?? ""
        }
    }
}
