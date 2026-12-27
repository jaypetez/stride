import SwiftUI

/// A small line without axes that shows where a number is heading, with a dot at the last value and, behind it, the
/// range that is `normal` for the runner. Under two values it is a dashed stub. VoiceOver skips it: put the number, its
/// status and its change in words beside it.
struct Sparkline: View {
    /// One value per sample, oldest first; nil is a gap.
    let values: [Double?]
    let color: ColorToken
    var normal: ClosedRange<Double>?
    /// Draws larger values lower, for a pace or a race time: up is faster.
    var isInverted = false
    var height: CGFloat = 36

    private static let dot: CGFloat = 3

    /// The samples from the top (0) to the bottom (1), and the normal range between the same edges.
    var places: (line: [CGFloat?], normal: ClosedRange<CGFloat>?) {
        let edges = normal.map { [$0.lowerBound, $0.upperBound] } ?? []
        let scale = PlotScale(covering: values.compactMap { $0 } + edges, isInverted: isInverted)
        let line = values.map { value in value.flatMap { $0.isFinite ? scale.place(of: $0) : nil } }
        let lane = edges.map { scale.place(of: $0) }.sorted()
        return (line, lane.count == 2 ? lane[0]...lane[1] : nil)
    }

    var body: some View {
        let places = places
        Group {
            if places.line.compactMap({ $0 }).count < 2 {
                HorizontalLines(places: [0.5]).stroke(FloodlitColors.outline.color, style: PlotStroke.limit)
            } else {
                drawing(places.line, normal: places.normal)
            }
        }
        .padding(Self.dot)
        .frame(maxWidth: .infinity)
        .frame(height: height)
        // Time runs from left to right in every language.
        .environment(\.layoutDirection, .leftToRight)
        .accessibilityHidden(true)
    }

    private func drawing(_ line: [CGFloat?], normal: ClosedRange<CGFloat>?) -> some View {
        ChartEntry { progress in
            ZStack {
                if let normal {
                    BandShape(top: normal.lowerBound, bottom: normal.upperBound)
                        .fill(ChartColors.formBandNeutral.color.opacity(PlotStroke.bandOpacity))
                }
                CurveShape(places: line)
                    .trim(from: 0, to: progress)
                    .stroke(color.color, style: StrokeStyle(lineWidth: 2, lineCap: .round, lineJoin: .round))
                if let last = line.lastIndex(where: { $0 != nil }), let place = line[last] {
                    PlaceMark(along: SamplePlaces.along(last, of: line.count), place: place, radius: Self.dot)
                        .fill(color.color)
                        .opacity(progress)
                }
            }
        }
    }
}
