import SwiftUI

/// One step of a session. `seconds` sets the bar's width and `intensity` (0 easy to 1 hardest) its height.
struct StepBar: Hashable, Sendable {
    /// What the step is, for VoiceOver: "Warm-up, 15 minutes easy".
    let label: String
    let seconds: Double
    let intensity: Double
    /// Nil for a quiet step. Give the steps that matter `ChartColors.routeBands["T"]`, or
    /// `FloodlitColors.achievement` on a hero.
    var color: ColorToken?
}

/// The shape of a workout: one leaning bar per step, in order. The bars carry no text, so `summary` must say the
/// session in words: "Warm-up 15 minutes, 3 times 8 minutes at threshold...". Works on a hero and on a card.
struct StepBars: View {
    let steps: [StepBar]
    let summary: String
    var height: CGFloat = 48

    @Environment(\.heroTone) private var heroTone

    var body: some View {
        Group {
            if steps.contains(where: { $0.seconds > 0 }) {
                bars
            } else {
                EmptyChart(height: height)
            }
        }
        .ownHeight()
        .barVoice(summary: summary, items: steps.map(\.label), graph: graph)
    }

    private var bars: some View {
        let seconds = steps.map(\.seconds)
        let quiet = (heroTone == nil ? FloodlitColors.text : FloodlitColors.onHero).color.opacity(0.45)
        return ChartEntry { progress in
            ZStack {
                ForEach(steps.indices, id: \.self) { index in
                    StepBarShape(seconds: seconds, index: index, intensity: steps[index].intensity, progress: progress)
                        .fill(steps[index].color?.color ?? quiet)
                }
            }
        }
        .flipsForRightToLeftLayoutDirection(true)
        .frame(maxWidth: .infinity, minHeight: height, maxHeight: height)
    }

    var graph: ChartAudioGraph {
        let steps = steps
        return ChartAudioGraph(
            title: FloodlitText.session, summary: summary, alongTitle: FloodlitText.step, count: steps.count,
            along: { steps[$0].label }, valueTitle: FloodlitText.effort, values: 0...1, value: FloodlitText.percent,
            series: [
                ChartAudioGraph.Series(
                    name: FloodlitText.session,
                    points: steps.enumerated().map { index, step in
                        ChartAudioGraph.Series.Point(
                            index: index, value: min(max(step.intensity, 0), 1), text: step.label)
                    })
            ])
    }
}

private struct StepBarShape: Shape {
    let seconds: [Double]
    let index: Int
    let intensity: Double
    var progress: CGFloat

    /// The lowest bar, so that an easy step is still seen.
    private static let least = 0.2

    var animatableData: CGFloat {
        get { progress }
        set { progress = newValue }
    }

    func path(in rect: CGRect) -> Path {
        var path = Path()
        let slots = StepBarGeometry.slots(seconds: seconds, in: rect.size)
        guard slots.indices.contains(index) else { return path }
        let share = CGFloat(min(max(intensity, Self.least), 1)) * progress
        path.addLeanBar(
            left: rect.minX + slots[index].left, width: slots[index].width, top: rect.maxY - rect.height * share,
            base: rect.maxY)
        return path
    }
}
