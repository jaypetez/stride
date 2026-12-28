import StrideEngine
import SwiftUI

/// The predicted finish as a range, as large as the middle estimate, with the runner's goal as a flag on the same lane
/// (Android `PredictionRange`). It stands on a hero. VoiceOver hears it as one sentence.
struct RaceRangeView: View {
    let goal: CockpitGoal
    let prediction: CockpitPrediction?
    let range: RaceRange?

    @Environment(\.dynamicTypeSize) private var dynamicTypeSize
    @ScaledMetric(relativeTo: .body) private var laneHeight: CGFloat = 36

    private var goalText: String? { goal.timeText.map(RaceText.goal) }

    var body: some View {
        if let prediction, let range {
            VStack(alignment: .leading, spacing: FloodlitSpacing.small) {
                small(RaceText.predictionLabel)
                Text(prediction.rangeText)
                    .font(StrideFont.display(NumeralScale.metric, weight: .bold))
                    .lineLimit(1)
                    .minimumScaleFactor(0.5)
                lane(range)
                if let evidence = prediction.evidenceText {
                    Text(evidence)
                        .font(StrideFont.body(TypeScale.medium))
                }
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            .accessibilityElement(children: .ignore)
            .accessibilityLabel(Self.spoken(goal: goal, prediction: prediction))
            .accessibilityIdentifier(RaceID.prediction)
        } else {
            VStack(alignment: .leading, spacing: FloodlitSpacing.xSmall) {
                if let goalText {
                    Text(goalText)
                        .font(StrideFont.body(TypeScale.medium, weight: .semiBold))
                }
                Text(RaceText.predictionNone)
                    .font(StrideFont.body(TypeScale.medium))
            }
            .accessibilityElement(children: .combine)
            .accessibilityIdentifier(RaceID.prediction)
        }
    }

    /// "You could finish in 1:42 to 1:51. Goal 1:45:00. Within reach."
    nonisolated static func spoken(goal: CockpitGoal, prediction: CockpitPrediction) -> String {
        [
            RaceText.predictionSpoken(prediction.rangeText), goal.timeText.map(RaceText.goal),
            goal.rating == nil ? nil : goal.ratingText, prediction.evidenceText,
        ].compactMap { $0 }.joined(separator: ". ")
    }

    /// At the largest text sizes the labels do not fit above and under the lane: the goal then stands under it.
    @ViewBuilder private func lane(_ range: RaceRange) -> some View {
        let isLarge = dynamicTypeSize.isAccessibilitySize
        if !isLarge, let goalAt = range.goal, let goalText {
            LaneLabels(places: [goalAt]) { flag(goalText) }
        }
        RaceLane(range: range)
            .frame(height: min(laneHeight, 56))
        if isLarge {
            if let goalText { flag(goalText) }
        } else {
            LaneLabels(places: [range.low, range.high]) {
                small(RaceText.goodDay)
                small(RaceText.hardDay)
            }
        }
    }

    private func flag(_ text: String) -> some View {
        Text(text)
            .font(StrideFont.body(TypeScale.small, weight: .semiBold))
            .foregroundStyle(FloodlitColors.heroGoAccent.color)
    }

    private func small(_ text: String) -> some View {
        Text(text)
            .font(StrideFont.body(TypeScale.small))
            .foregroundStyle(FloodlitColors.onHeroMuted.color)
    }
}

/// The lane: the range as a band, the middle estimate as a dot, the goal as a flag. Slower is further along.
private struct RaceLane: View {
    let range: RaceRange

    var body: some View {
        ZStack {
            LaneBand(start: 0, end: 1)
                .fill(Color.black.opacity(0.24))
            LaneBand(start: range.low, end: range.high)
                .fill(FloodlitColors.onHero.color.opacity(0.55))
            LaneBand(start: range.median, end: range.median)
                .fill(FloodlitColors.onHero.color)
            if let goal = range.goal {
                GoalFlag(place: goal)
                    .fill(FloodlitColors.heroGoAccent.color)
            }
        }
        .flipsForRightToLeftLayoutDirection(true)
    }
}

/// A rounded piece of the lane, which lies at the bottom of its room; a dot when both ends are one place.
private struct LaneBand: Shape {
    let start: Double
    let end: Double

    func path(in rect: CGRect) -> Path {
        let lane = rect.height * 0.4
        let from = rect.minX + start * rect.width
        let width = start == end ? lane : (end - start) * rect.width
        let left = start == end ? from - lane / 2 : from
        return Path(
            roundedRect: CGRect(x: left, y: rect.maxY - lane, width: width, height: lane), cornerRadius: lane / 2,
            style: .circular)
    }
}

/// A pole over the full height with a pennant at its top.
private struct GoalFlag: Shape {
    let place: Double

    func path(in rect: CGRect) -> Path {
        let pole = rect.height / 12
        let tall = rect.height * 0.3
        let left = rect.minX + place * rect.width
        var path = Path(
            roundedRect: CGRect(x: left - pole / 2, y: rect.minY, width: pole, height: rect.height),
            cornerRadius: pole / 2, style: .circular)
        path.move(to: CGPoint(x: left, y: rect.minY))
        path.addLine(to: CGPoint(x: left + tall * 1.25, y: rect.minY + tall / 2))
        path.addLine(to: CGPoint(x: left, y: rect.minY + tall))
        path.closeSubpath()
        return path
    }
}

/// Labels centred on their place along a lane, 0 to 1, kept inside its ends and off each other.
struct LaneLabels: Layout {
    let places: [Double]
    var gap: CGFloat = 8

    func sizeThatFits(proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) -> CGSize {
        let sizes = subviews.map { $0.sizeThatFits(.unspecified) }
        let own = sizes.map(\.width).reduce(0, +)
        return CGSize(width: proposal.width ?? own, height: sizes.map(\.height).max() ?? 0)
    }

    func placeSubviews(in bounds: CGRect, proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) {
        let widths = subviews.map { $0.sizeThatFits(.unspecified).width }
        for (subview, left) in zip(subviews, lefts(widths, in: bounds.width)) {
            subview.place(at: CGPoint(x: bounds.minX + left, y: bounds.minY), proposal: .unspecified)
        }
    }

    /// Where each label starts, first to last: those that would touch are moved apart, from the end back.
    func lefts(_ widths: [CGFloat], in width: CGFloat) -> [CGFloat] {
        var starts: [CGFloat] = []
        var taken: CGFloat = 0
        for (place, label) in zip(places, widths) {
            let start = max(place * width - label / 2, taken)
            starts.append(start)
            taken = start + label + gap
        }
        var limit = width
        for index in starts.indices.reversed() {
            starts[index] = max(min(starts[index], limit - widths[index]), 0)
            limit = starts[index] - gap
        }
        return starts
    }
}
