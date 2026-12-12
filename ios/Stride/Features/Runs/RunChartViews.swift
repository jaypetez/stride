import Accessibility
import Charts
import StrideEngine
import SwiftUI

/// A line chart of HR or pace over time (Swift Charts), drawn from the engine's downsampled points. VoiceOver reads
/// its summary and offers an audio graph through the chart descriptor; the axis labels are engine text.
struct RunChartCard: View {
    let series: RunChartSeries
    private let engine = StrideEngine.shared

    var body: some View {
        StrideCard(title: series.title, subtitle: series.subtitle) {
            Chart(series.points) { point in
                LineMark(x: .value("Time", point.index), y: .value(series.title, point.value))
                    .foregroundStyle(color.color)
                    .lineStyle(StrokeStyle(lineWidth: 2, lineCap: .round, lineJoin: .round))
            }
            .chartXScale(domain: 0...max(series.timeSec.count - 1, 1))
            .chartYScale(domain: .automatic(includesZero: false, reversed: series.kind == .pace))
            .chartXAxis {
                AxisMarks(values: series.ticks.map(\.index)) { value in
                    AxisGridLine().foregroundStyle(ChartColors.grid.color)
                    AxisValueLabel {
                        if let index = value.as(Int.self), let tick = series.ticks.first(where: { $0.index == index }) {
                            Text(tick.label)
                                .font(StrideFont.body(TypeScale.xSmall))
                                .foregroundStyle(ChartColors.axis.color)
                        }
                    }
                }
            }
            .chartYAxis {
                AxisMarks(values: .automatic(desiredCount: 4)) { value in
                    AxisGridLine().foregroundStyle(ChartColors.grid.color)
                    AxisValueLabel {
                        if let number = value.as(Double.self) {
                            Text(label(for: number))
                                .font(StrideFont.body(TypeScale.xSmall))
                                .foregroundStyle(ChartColors.axis.color)
                        }
                    }
                }
            }
            .frame(minHeight: 160)
            // One element for VoiceOver: the summary, with every point in the audio graph, instead of Swift Charts'
            // own small per-segment elements.
            .accessibilityHidden(true)
            .overlay {
                Color.clear
                    .accessibilityElement()
                    .accessibilityLabel(series.summary)
                    .accessibilityAddTraits(.isImage)
                    .accessibilityChartDescriptor(RunChartDescriptor(series: series))
            }
        }
    }

    private var color: ColorToken {
        series.kind == .pace ? ChartColors.fitness : ChartColors.zone5
    }

    private func label(for value: Double) -> String {
        RunChartText.label(for: value, series: series, engine: engine)
    }
}

/// A chart value as text: heart rate in bpm or a pace per km or mile, formatted by the engine.
enum RunChartText {
    static func label(for value: Double, series: RunChartSeries, engine: StrideEngine) -> String {
        switch series.kind {
        case .heartRate: "\(engine.number(value, decimals: 0)) \(RunsText.bpm)"
        case .pace: "\(engine.pace(secPerKm: value, units: series.units)) \(engine.paceUnit(series.units))"
        }
    }
}

/// The chart for VoiceOver's audio graph: elapsed time across, HR or pace up, every value as engine text.
struct RunChartDescriptor: AXChartDescriptorRepresentable {
    let series: RunChartSeries

    func makeChartDescriptor() -> AXChartDescriptor {
        let engine = StrideEngine.shared
        let series = series
        let times = series.timeSec
        let last = Double(max(times.count - 1, 1))
        let xAxis = AXNumericDataAxisDescriptor(
            title: "Elapsed time", range: 0...last, gridlinePositions: []
        ) { value in
            let index = Int(value.rounded())
            return times.indices.contains(index) ? engine.duration(times[index]) : ""
        }
        let yAxis = AXNumericDataAxisDescriptor(
            title: series.title, range: series.range.min...series.range.max, gridlinePositions: []
        ) { value in
            RunChartText.label(for: value, series: series, engine: engine)
        }
        let points = series.points.map { AXDataPoint(x: Double($0.index), y: $0.value) }
        return AXChartDescriptor(
            title: series.title, summary: series.summary, xAxis: xAxis, yAxis: yAxis, additionalAxes: [],
            series: [AXDataSeriesDescriptor(name: series.title, isContinuous: true, dataPoints: points)])
    }
}

/// Time in heart-rate zones: one bar a zone, its length against the widest bar, with share and time.
struct ZonesCard: View {
    let zones: RunZonesModel

    var body: some View {
        StrideCard(title: "Time in heart-rate zones") {
            VStack(alignment: .leading, spacing: Spacing.step3) {
                ForEach(zones.rows) { row in
                    VStack(alignment: .leading, spacing: Spacing.step1) {
                        HStack(alignment: .firstTextBaseline) {
                            Text(row.label)
                                .font(StrideFont.body(TypeScale.small, weight: .semiBold))
                                .frame(maxWidth: .infinity, alignment: .leading)
                            Text(row.valueText)
                                .font(StrideFont.body(TypeScale.small))
                        }
                        .foregroundStyle(BrandColors.text.color)
                        ZoneBarShape(fraction: row.fraction)
                            .fill(color(zone: row.zone).color)
                            .frame(height: Spacing.step3)
                    }
                }
            }
            .accessibilityElement(children: .ignore)
            .accessibilityLabel(zones.summary)
        }
    }

    private func color(zone: Int) -> ColorToken {
        let index = zone - 1
        return ChartColors.zones.indices.contains(index) ? ChartColors.zones[index] : ChartColors.axis
    }
}

/// A bar filling `fraction` of the width from the leading edge (chart geometry).
struct ZoneBarShape: Shape {
    let fraction: Double

    func path(in rect: CGRect) -> Path {
        let width = rect.width * min(max(fraction, 0), 1)
        return Path(roundedRect: CGRect(x: rect.minX, y: rect.minY, width: width, height: rect.height), cornerRadius: 4)
    }
}
