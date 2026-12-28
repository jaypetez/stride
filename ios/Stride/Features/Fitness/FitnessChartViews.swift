import Accessibility
import StrideEngine
import SwiftUI

// What the Fitness cards' charts share (ADR 0012): the values, the axis ticks and every label come from the engine;
// nothing here computes a training number.

/// The words a chart's axes show (its date labels and tick labels), for its accessibility label: VoiceOver reads
/// the chart as one element, so the visible axis text is folded into it. Each card makes the chart that one element
/// with `.accessibilityElement(children: .combine)` before labelling it: on its own, a Swift Charts chart exposes its
/// marks as children whose frames leave the axis labels outside any element, which the audit flags as text without
/// one ("Potentially inaccessible text").
enum ChartAxisWords {
    static func describe(dates: [String], ticks: [ChartTick]) -> String {
        FitnessText.axes(
            dates: dates.map(FitnessDates.shortDate).joined(separator: ", "),
            values: ticks.map(\.label).joined(separator: ", "))
    }
}

/// Chart styling tokens (opacity and stroke, not training numbers).
enum FitnessChartStyle {
    static let bandOpacity = 0.18
    static let ruleDash: [CGFloat] = [4, 4]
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

/// An explanation under a chart.
struct FitnessNote: View {
    let text: String

    var body: some View {
        Text(text)
            .font(StrideFont.body(TypeScale.small))
            .foregroundStyle(FloodlitColors.textMuted.color)
            .fixedSize(horizontal: false, vertical: true)
    }
}

/// A short sample of a series' line.
struct LegendSwatch: View {
    let color: ColorToken
    let dash: [CGFloat]

    var body: some View {
        Path { path in
            path.move(to: CGPoint(x: 0, y: Spacing.step3 / 2))
            path.addLine(to: CGPoint(x: Spacing.step7, y: Spacing.step3 / 2))
        }
        .stroke(color.color, style: StrokeStyle(lineWidth: FitnessLayout.lineWidth, dash: dash))
        .frame(width: Spacing.step7, height: Spacing.step3)
        .accessibilityHidden(true)
    }
}
