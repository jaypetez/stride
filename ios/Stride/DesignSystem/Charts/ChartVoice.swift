import Accessibility
import SwiftUI

/// One tone of an audio graph: its place along the chart, its value and what is said for it.
struct ChartAudioPoint: Equatable, Sendable {
    let index: Int
    let value: Double
    let text: String
}

/// A chart for VoiceOver's audio graph. Every text is the engine's.
struct ChartAudioGraph: AXChartDescriptorRepresentable, Sendable {
    struct Series: Sendable {
        let name: String
        let points: [ChartAudioPoint]
        var isContinuous = false
    }

    /// The most points of one series: a longer one is thinned, for nobody listens to 3,600 tones.
    static let mostPoints = 240

    let title: String
    let summary: String
    /// What lies along the chart, e.g. "Week", and how many of them there are.
    let alongTitle: String
    let count: Int
    /// The words for place `index` along the chart, e.g. a date.
    let along: @Sendable (Int) -> String
    let valueTitle: String
    let values: ClosedRange<Double>
    /// The words for a value on the upright axis.
    let value: @Sendable (Double) -> String
    let series: [Series]

    func makeChartDescriptor() -> AXChartDescriptor {
        let count = count
        let along = along
        let value = value
        let places = AXNumericDataAxisDescriptor(
            title: alongTitle, range: 0...Double(max(count - 1, 1)), gridlinePositions: []
        ) { place in
            // For a series without points the system asks for the words of "not a number".
            guard place.isFinite, place > -1, place < Double(count) else { return "" }
            return along(min(Int(max(place, 0).rounded()), count - 1))
        }
        let upright = AXNumericDataAxisDescriptor(title: valueTitle, range: values, gridlinePositions: []) { place in
            place.isFinite ? value(place) : ""
        }
        let data = series.map { series in
            AXDataSeriesDescriptor(
                name: series.name, isContinuous: series.isContinuous,
                dataPoints: series.points.map { point in
                    AXDataPoint(x: Double(point.index), y: point.value, label: point.text)
                })
        }
        return AXChartDescriptor(
            title: title, summary: summary, xAxis: places, yAxis: upright, additionalAxes: [], series: data)
    }

    /// Every so-manieth index of `count`, and always the last, so that at most `mostPoints` (and the last) are left.
    static func thinned(_ count: Int) -> [Int] {
        guard count > mostPoints else { return Array(0..<count) }
        let step = (count + mostPoints - 1) / mostPoints
        let indices = Array(stride(from: 0, to: count, by: step))
        return indices.last == count - 1 ? indices : indices + [count - 1]
    }
}

/// Makes a chart one VoiceOver element: its summary, an audio graph, and a value that swiping up and down moves on.
private struct ChartVoice: ViewModifier {
    let label: String
    let value: String
    let graph: ChartAudioGraph
    /// Nil when there is nothing to step through.
    let onStep: ((Int) -> Void)?

    func body(content: Content) -> some View {
        let element =
            content
            .accessibilityElement(children: .ignore)
            .accessibilityLabel(label)
            .accessibilityAddTraits(.isImage)
            .accessibilityChartDescriptor(graph)
        if let onStep {
            element
                .accessibilityValue(value)
                .accessibilityAdjustableAction { direction in
                    switch direction {
                    case .increment: onStep(1)
                    case .decrement: onStep(-1)
                    @unknown default: break
                    }
                }
        } else {
            element
        }
    }
}

/// The voice of a chart you can scrub: it moves the scrubber and says what is picked, the latest sample at first.
struct ScrubVoice: ViewModifier {
    let label: String
    let graph: ChartAudioGraph
    let scrubber: ChartScrubber
    let count: Int
    /// The sample read before anything is picked.
    let latest: Int
    /// The samples a step does not pass.
    let stops: [Int]
    let text: (Int) -> String

    func body(content: Content) -> some View {
        content.modifier(
            ChartVoice(
                label: label, value: count > 1 ? text(scrubber.picked(of: count) ?? latest) : "", graph: graph,
                onStep: count > 1 ? { scrubber.step($0, of: count, from: latest, stops: stops) } : nil))
    }
}

/// The voice of a chart that is only a picture: swiping up and down reads its bars one by one.
private struct BarVoice: ViewModifier {
    let label: String
    let graph: ChartAudioGraph
    let items: [String]

    @State private var index: Int?

    func body(content: Content) -> some View {
        content
            // The whole chart, not only its bars: an easy session draws one bar 19 points high.
            .contentShape([.interaction, .accessibility], Rectangle())
            .modifier(
                ChartVoice(
                    label: label, value: index.flatMap { items.indices.contains($0) ? items[$0] : nil } ?? "",
                    graph: graph,
                    onStep: items.isEmpty
                        ? nil : { index = min(max((index ?? -1) + $0, 0), items.count - 1) }))
    }
}

extension View {
    /// Makes a chart of bars one VoiceOver element: `summary`, then `items` one at a time by swiping up or down.
    func barVoice(summary: String, items: [String], graph: ChartAudioGraph) -> some View {
        modifier(BarVoice(label: summary, graph: graph, items: items))
    }
}

/// Lets a chart grow in once: `content` gets how far it has come, 0 to 1. With Reduce Motion on that is 1 at once.
struct ChartEntry<Content: View>: View {
    private let content: (CGFloat) -> Content

    @Environment(\.strideMotion) private var motion
    @State private var hasEntered = false

    init(@ViewBuilder content: @escaping (CGFloat) -> Content) {
        self.content = content
    }

    var body: some View {
        content(hasEntered || motion.isReduced ? 1 : 0)
            .onAppear {
                withAnimation(motion.timed(MotionTokens.chart)) {
                    hasEntered = true
                }
            }
    }
}

/// What a chart shows when it has nothing to draw.
struct EmptyChart: View {
    let height: CGFloat

    @Environment(\.heroTone) private var heroTone

    var body: some View {
        Text(FloodlitText.noData)
            .font(StrideFont.body(TypeScale.small))
            .foregroundStyle((heroTone == nil ? FloodlitColors.textMuted : FloodlitColors.onHeroMuted).color)
            .multilineTextAlignment(.center)
            .frame(maxWidth: .infinity, minHeight: height)
    }
}
