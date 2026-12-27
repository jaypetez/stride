import SwiftUI

/// Where a value sits against its normal band, `low` to `high`, all from the engine and in one unit. `value` nil means
/// no reading today: the lane shows only the band.
struct RangeLaneScale: Hashable, Sendable {
    let value: Double?
    let low: Double
    let high: Double

    /// The place of `value` on the lane, 0 to 1. The band takes the middle 40%; a value far outside stops at the end.
    func place(of value: Double) -> CGFloat {
        let span = max(high - low, 0)
        let margin = span > 0 ? span * 0.75 : 1
        return CGFloat(min(max((value - (low - margin)) / (span + 2 * margin), 0), 1))
    }
}

/// A body signal against its normal range: the label, the lane with its band and a dot, and the value. `status` is the
/// word for it ("Normal", "Higher than usual"), always shown; `tone` colours it and the dot. `scale` nil (no range
/// yet) hides the lane. At the accessibility text sizes the parts go under each other.
struct RangeLane: View {
    let label: String
    let valueText: String
    let status: String
    let scale: RangeLaneScale?
    var tone: StrideTone = .neutral
    /// What VoiceOver reads for the value, e.g. "46 beats per minute".
    var spoken: String?

    @Environment(\.dynamicTypeSize) private var dynamicTypeSize

    private var words: String {
        [label, status, spoken ?? valueText].filter { !$0.isEmpty }.joined(separator: ", ")
    }

    var body: some View {
        Group {
            if dynamicTypeSize.isAccessibilitySize {
                VStack(alignment: .leading, spacing: FloodlitSpacing.small) {
                    names
                    value
                    lane
                }
            } else {
                HStack(spacing: FloodlitSpacing.medium) {
                    names
                        .frame(maxWidth: .infinity, alignment: .leading)
                    lane
                        .frame(maxWidth: .infinity)
                    value
                        .frame(minWidth: 56, alignment: .trailing)
                }
            }
        }
        .padding(.vertical, FloodlitSpacing.small)
        .frame(maxWidth: .infinity, alignment: .leading)
        .ownHeight()
        .barVoice(summary: words, items: [], graph: graph)
    }

    private var names: some View {
        VStack(alignment: .leading, spacing: FloodlitSpacing.xxSmall) {
            Text(label)
                .font(StrideFont.body(TypeScale.small))
                .foregroundStyle(FloodlitColors.text.color)
            Text(status)
                .font(StrideFont.body(TypeScale.xSmall, weight: .semiBold))
                .foregroundStyle(tone.textColor.color)
        }
    }

    private var value: some View {
        Text(valueText)
            .font(StrideFont.display(NumeralScale.row, weight: .semiBold))
            .foregroundStyle(FloodlitColors.text.color)
            .lineLimit(1)
    }

    @ViewBuilder private var lane: some View {
        if let scale {
            ZStack {
                LanePiece(from: 0, to: 1, thickness: 6)
                    .fill(FloodlitColors.track.color)
                // Thicker than the lane, so that the band shows without its colour too.
                LanePiece(from: scale.place(of: scale.low), to: scale.place(of: scale.high), thickness: 12)
                    .fill(FloodlitColors.accentContainer.color)
                if let value = scale.value {
                    LaneDot(place: scale.place(of: value), radius: 9)
                        .fill(FloodlitColors.surface.color)
                    LaneDot(place: scale.place(of: value), radius: 7)
                        .fill(tone.markColor.color)
                }
            }
            .flipsForRightToLeftLayoutDirection(true)
            .frame(height: 20)
        }
    }

    var graph: ChartAudioGraph {
        let scale = scale
        let words = words
        let points = scale?.value.map { value in
            [ChartAudioGraph.Series.Point(index: 0, value: Double(scale?.place(of: value) ?? 0), text: words)]
        }
        return ChartAudioGraph(
            title: label, summary: words, alongTitle: FloodlitText.today, count: 1, along: { _ in FloodlitText.today },
            valueTitle: label, values: 0...1,
            value: { place in
                guard let scale else { return "" }
                if CGFloat(place) < scale.place(of: scale.low) { return FloodlitText.belowRange }
                return CGFloat(place) > scale.place(of: scale.high) ? FloodlitText.aboveRange : FloodlitText.inRange
            },
            series: [ChartAudioGraph.Series(name: label, points: points ?? [])])
    }
}

/// A rounded piece of the lane between two places on it.
private struct LanePiece: Shape {
    let from: CGFloat
    let to: CGFloat
    let thickness: CGFloat

    func path(in rect: CGRect) -> Path {
        let piece = CGRect(
            x: rect.minX + from * rect.width, y: rect.midY - thickness / 2,
            width: max((to - from) * rect.width, thickness), height: thickness)
        return Path(roundedRect: piece, cornerRadius: thickness / 2, style: .circular)
    }
}

/// The value's dot, kept whole at both ends.
private struct LaneDot: Shape {
    let place: CGFloat
    let radius: CGFloat

    func path(in rect: CGRect) -> Path {
        let edge: CGFloat = 9
        let centre = min(max(rect.minX + place * rect.width, rect.minX + edge), rect.maxX - edge)
        return Path(
            ellipseIn: CGRect(x: centre - radius, y: rect.midY - radius, width: radius * 2, height: radius * 2))
    }
}
