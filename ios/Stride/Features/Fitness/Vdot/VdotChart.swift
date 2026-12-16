import Accessibility
import Charts
import StrideEngine
import SwiftUI

// The VDOT progression chart (IOS-045, Android `ProgressionChart`): Swift Charts maps the engine's values to points.
// The step line's corners, the evidence marks, the band, the goal line, both axes' ticks and every label come from
// the engine (`VdotChartModel`); nothing here computes a training number.

/// Chart styling (points and dash patterns, not training numbers).
enum VdotChartStyle {
    static let height: CGFloat = 200
    static let stepWidth: CGFloat = 2.5
    static let markSize: CGFloat = 10
    static let markStroke: CGFloat = 2
    static let goalWidth: CGFloat = 2
    static let goalDash: [CGFloat] = [6, 4]
    static let medianWidth: CGFloat = 1.5
    static let medianDash: [CGFloat] = [2, 3]
    static let todayWidth: CGFloat = 1.5
}

/// The step line (cyan) held to today, filled / hollow / square evidence marks, the estimate band with its dashed
/// median to race day, the dashed goal line, the VDOT lanes on the leading side with the goal-race time on the
/// trailing side, and the split dates underneath.
struct VdotProgressionChart: View {
    let chart: VdotChartModel

    var body: some View {
        Chart {
            bandMarks
            goalMark
            stepMarks
            if !probeOn("noSymbols") { evidenceMarks }
            if !probeOn("noRule") { todayMark }
        }
        .chartXScale(domain: xDomain)
        .chartYScale(domain: yDomain)
        .chartXAxis { xAxis }
        .chartYAxis { yAxis }
        .chartLegend(.hidden)
        .frame(minHeight: VdotChartStyle.height)
    }

    @ChartContentBuilder private var bandMarks: some ChartContent {
        ForEach(Array(chart.band.enumerated()), id: \.offset) { _, point in
            AreaMark(
                x: .value("Day", Double(point.day)), yStart: .value("Low", point.low),
                yEnd: .value("High", point.high)
            )
            .foregroundStyle(ChartColors.fitness.color.opacity(FitnessChartStyle.bandOpacity))
        }
        ForEach(Array(chart.band.enumerated()), id: \.offset) { _, point in
            LineMark(
                x: .value("Day", Double(point.day)), y: .value("Median", point.median),
                series: .value("Series", "median")
            )
            .foregroundStyle(ChartColors.fitness.color)
            .lineStyle(StrokeStyle(lineWidth: VdotChartStyle.medianWidth, dash: VdotChartStyle.medianDash))
        }
    }

    @ChartContentBuilder private var goalMark: some ChartContent {
        if let goal = chart.goalVdot {
            RuleMark(y: .value("Goal", goal))
                .foregroundStyle(ChartColors.form.color)
                .lineStyle(StrokeStyle(lineWidth: VdotChartStyle.goalWidth, dash: VdotChartStyle.goalDash))
        }
    }

    @ChartContentBuilder private var stepMarks: some ChartContent {
        // The engine gives the corners in drawing order: the line moves only where a step starts.
        ForEach(Array(chart.stepLine.enumerated()), id: \.offset) { _, point in
            LineMark(
                x: .value("Day", Double(point.day)), y: .value("VDOT", point.vdot), series: .value("Series", "vdot")
            )
            .foregroundStyle(ChartColors.fitness.color)
            .lineStyle(StrokeStyle(lineWidth: VdotChartStyle.stepWidth))
        }
    }

    @ChartContentBuilder private var evidenceMarks: some ChartContent {
        ForEach(Array(chart.marks.enumerated()), id: \.offset) { _, mark in
            PointMark(x: .value("Day", Double(mark.day)), y: .value("Evidence", mark.vdot))
                .symbol { VdotMarkSymbol(mark: mark.mark) }
        }
    }

    @ChartContentBuilder private var todayMark: some ChartContent {
        RuleMark(x: .value("Today", Double(chart.todayDay)))
            .foregroundStyle(BrandColors.text.color)
            .lineStyle(StrokeStyle(lineWidth: VdotChartStyle.todayWidth))
            .annotation(
                position: .overlay, alignment: .top,
                // Without a goal race today is the chart's last day: keep the word inside the chart.
                overflowResolution: .init(x: .fit(to: .chart), y: .disabled)
            ) {
                Text(probeOn("noTodayLabel") ? "" : VdotText.today)
                    .fixedSize()
                    .font(StrideFont.body(TypeScale.xSmall))
                    .foregroundStyle(BrandColors.text.color)
                    .padding(.horizontal, Spacing.step1)
                    .background(BrandColors.surface.color)
            }
    }

    @AxisContentBuilder private var xAxis: some AxisContent {
        AxisMarks(values: chart.xTicks.map { Double($0.day) }) { mark in
            if !probeOn("noTick") { AxisTick().foregroundStyle(ChartColors.axis.color) }
            AxisValueLabel {
                Text(probeOn("noVX") ? "" : xLabel(mark.as(Double.self)))
                    .font(StrideFont.body(TypeScale.xSmall))
                    .foregroundStyle(ChartColors.axis.color)
            }
        }
    }

    @AxisContentBuilder private var yAxis: some AxisContent {
        AxisMarks(position: .leading, values: chart.yTicks.map(\.vdot)) { mark in
            AxisGridLine().foregroundStyle(ChartColors.grid.color)
            AxisValueLabel {
                Text(probeOn("noVY") ? "" : tick(mark.as(Double.self))?.label ?? "")
                    .font(StrideFont.body(TypeScale.xSmall))
                    .foregroundStyle(ChartColors.axis.color)
            }
        }
        AxisMarks(position: .trailing, values: chart.yTicks.filter { $0.endLabel != nil }.map(\.vdot)) { mark in
            AxisValueLabel {
                Text(tick(mark.as(Double.self))?.endLabel ?? "")
                    .font(StrideFont.body(TypeScale.xSmall))
                    .foregroundStyle(ChartColors.axis.color)
            }
        }
    }

    /// The window from its first day to race day (or today), never empty.
    private var xDomain: ClosedRange<Double> {
        let from = Double(chart.fromDay)
        let end = Double(chart.endDay)
        return end > from ? from...end : from...(from + 1)
    }

    /// The engine's axis span, so the lanes are exactly its ticks.
    private var yDomain: ClosedRange<Double> {
        chart.yMax > chart.yMin ? chart.yMin...chart.yMax : chart.yMin...(chart.yMin + 1)
    }

    private func tick(_ value: Double?) -> VdotChartTick? {
        chart.yTicks.first { $0.vdot == value }
    }

    private func xLabel(_ value: Double?) -> String {
        guard let tick = chart.xTicks.first(where: { Double($0.day) == value }) else { return "" }
        return FitnessDates.shortDate(tick.date)
    }
}

/// An evidence mark: a filled dot (it set the VDOT), a hollow dot (it did not change it) or a hollow square (a
/// training break). Shape, not colour, carries the meaning.
struct VdotMarkSymbol: View {
    let mark: String

    var body: some View {
        shape.frame(width: VdotChartStyle.markSize, height: VdotChartStyle.markSize)
    }

    @ViewBuilder private var shape: some View {
        switch mark {
        case "used":
            Circle()
                .fill(ChartColors.fitness.color)
                .overlay { Circle().strokeBorder(BrandColors.surface.color, lineWidth: 1) }
        case "break":
            Rectangle()
                .fill(BrandColors.surface.color)
                .overlay { Rectangle().strokeBorder(ChartColors.fatigue.color, lineWidth: VdotChartStyle.markStroke) }
        default:
            Circle()
                .fill(BrandColors.surface.color)
                .overlay { Circle().strokeBorder(ChartColors.fitness.color, lineWidth: VdotChartStyle.markStroke) }
        }
    }
}

/// The chart's names (Android `ProgressionLegend`): the step line, the band and the goal line, each with its own
/// swatch so they are told apart without colour.
struct VdotLegend: View {
    let chart: VdotChartModel

    var body: some View {
        VStack(alignment: .leading, spacing: Spacing.step2) {
            item(VdotText.series) { LegendSwatch(color: ChartColors.fitness, dash: []) }
            if !chart.band.isEmpty {
                item(VdotText.band) {
                    RoundedRectangle(cornerRadius: Radius.small)
                        .fill(ChartColors.fitness.color.opacity(FitnessChartStyle.bandOpacity))
                        .frame(width: Spacing.step7, height: Spacing.step3)
                        .accessibilityHidden(true)
                }
            }
            if chart.goalVdot != nil {
                item(VdotText.goalLine) { LegendSwatch(color: ChartColors.form, dash: VdotChartStyle.goalDash) }
            }
        }
        .accessibilityElement(children: .combine)
    }

    private func item<Swatch: View>(_ name: String, @ViewBuilder swatch: () -> Swatch) -> some View {
        HStack(spacing: Spacing.step2) {
            swatch()
            Text(name)
                .font(StrideFont.body(TypeScale.small))
                .foregroundStyle(BrandColors.text.color)
                .fixedSize(horizontal: false, vertical: true)
        }
    }
}

/// The audio graph: the VDOT steps and the band's median as two series over the dates, the engine's text as each
/// step's label.
struct VdotAudioGraph: AXChartDescriptorRepresentable {
    let chart: VdotChartModel
    let progression: VdotProgressionModel
    let summary: String

    func makeChartDescriptor() -> AXChartDescriptor {
        let stepDates = progression.steps.map { FitnessDates.shortDate($0.date) }
        let bandDates = progression.band.map { FitnessDates.shortDate($0.date) }
        var categories: [String] = []
        for date in stepDates + bandDates where !categories.contains(date) {
            categories.append(date)
        }
        let steps = zip(progression.steps, chart.points).map { step, point in
            AXDataPoint(x: FitnessDates.shortDate(step.date), y: point.vdot, label: step.vdotText)
        }
        let median = zip(progression.band, chart.band).map { row, point in
            let range = VdotText.range(row.lowTimeText, row.highTimeText)
            return AXDataPoint(x: FitnessDates.shortDate(row.date), y: point.median, label: range)
        }
        var series = [AXDataSeriesDescriptor(name: VdotText.series, isContinuous: true, dataPoints: steps)]
        if !median.isEmpty {
            series.append(AXDataSeriesDescriptor(name: VdotText.band, isContinuous: true, dataPoints: median))
        }
        let ticks = chart.yTicks
        let yAxis = AXNumericDataAxisDescriptor(
            title: VdotText.tableVdot, range: chart.yMin...max(chart.yMin, chart.yMax),
            gridlinePositions: ticks.map(\.vdot)
        ) { value in
            ticks.first { $0.vdot == value }?.label ?? (try? StrideEngine.shared.formatNumber(value, decimals: 1)) ?? ""
        }
        return AXChartDescriptor(
            title: VdotText.chartTitle, summary: summary,
            xAxis: AXCategoricalDataAxisDescriptor(title: VdotText.dateAxis, categoryOrder: categories), yAxis: yAxis,
            additionalAxes: [], series: series)
    }
}
