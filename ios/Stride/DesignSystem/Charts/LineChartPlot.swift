import SwiftUI

/// A label on an axis or at a line's end, `place` of the way along or down the plot.
struct PlotLabel: Hashable, Sendable {
    let place: CGFloat
    let text: String
}

/// The plot of a `LineChart` with its labels and the picked moment. Only this view reads the scrubber, so the lines
/// themselves are not drawn again while it moves.
struct ScrubbedPlot: View {
    enum PickedWords {
        case bubble
        case underPlot
        /// Not on the chart: the screen shows them.
        case elsewhere
    }

    let model: PlotModel
    let height: CGFloat
    let scrubber: ChartScrubber
    /// Where the picked values stand.
    let pickedWords: PickedWords
    let valueLabels: [PlotLabel]
    let sampleLabels: [PlotLabel]
    let endLabels: [PlotLabel]
    /// The picked moment in words.
    let words: (Int) -> [String]

    var body: some View {
        let picked = model.isEmpty ? nil : scrubber.picked(of: model.count)
        VStack(alignment: .leading, spacing: FloodlitSpacing.small) {
            PlotLayout(plotHeight: height) {
                plot(picked)
                    .layoutValue(key: PlotRole.self, value: .plot)
                ForEach(Array(valueLabels.enumerated()), id: \.offset) { _, label in
                    axisText(label.text)
                        .layoutValue(key: PlotRole.self, value: .valueLabel(label.place))
                }
                ForEach(Array(sampleLabels.enumerated()), id: \.offset) { _, label in
                    axisText(label.text)
                        .layoutValue(key: PlotRole.self, value: .sampleLabel(label.place))
                }
                ForEach(Array(endLabels.enumerated()), id: \.offset) { _, label in
                    Text(label.text)
                        .font(StrideFont.body(TypeScale.xSmall, weight: .semiBold))
                        .foregroundStyle(FloodlitColors.text.color)
                        .lineLimit(1)
                        .minimumScaleFactor(0.7)
                        .layoutValue(key: PlotRole.self, value: .endLabel(label.place))
                }
                if pickedWords == .bubble, let picked {
                    bubble(words(picked))
                        .layoutValue(key: PlotRole.self, value: .bubble(model.along(picked)))
                }
            }
            if pickedWords == .underPlot, let picked {
                pickedText(words(picked).joined(separator: ", "))
            }
        }
        // Time runs from left to right in every language.
        .environment(\.layoutDirection, .leftToRight)
    }

    private func plot(_ picked: Int?) -> some View {
        ZStack {
            StillPlot(model: model, height: height)
                .equatable()
            if let picked {
                PickedMoment(model: model, index: picked)
            }
            if model.isEmpty {
                EmptyChart(height: 0)
            } else {
                ScrubSurface(
                    scrubber: scrubber, count: model.count, latest: model.latest, stops: model.marks.map(\.index),
                    inSlots: model.hasBars)
            }
        }
    }

    private func axisText(_ text: String) -> some View {
        Text(text)
            .font(StrideFont.body(TypeScale.xSmall))
            .foregroundStyle(FloodlitColors.textMuted.color)
            .lineLimit(1)
            .fixedSize()
    }

    private func pickedText(_ text: String) -> some View {
        UnitText(text)
            .font(StrideFont.body(TypeScale.xSmall, weight: .semiBold))
            .foregroundStyle(FloodlitColors.text.color)
    }

    private func bubble(_ lines: [String]) -> some View {
        VStack(alignment: .leading, spacing: FloodlitSpacing.xxSmall) {
            ForEach(Array(lines.enumerated()), id: \.offset) { _, line in
                pickedText(line)
            }
        }
        .padding(.horizontal, FloodlitSpacing.small)
        .padding(.vertical, FloodlitSpacing.xSmall)
        .background(FloodlitColors.track.color, in: RoundedRectangle(cornerRadius: FloodlitRadius.small))
        .allowsHitTesting(false)
    }
}

/// What a child of a `PlotLayout` is, with its place on the plot.
enum PlotRole: LayoutValueKey, Equatable {
    case plot
    case valueLabel(CGFloat)
    case sampleLabel(CGFloat)
    case endLabel(CGFloat)
    case bubble(CGFloat)

    static let defaultValue = PlotRole.plot
}

/// Lays out a plot of a fixed height with its labels around it: values at the start, samples under it, the lines'
/// names at the end, and the bubble at the top. Labels without room are left out.
struct PlotLayout: Layout {
    let plotHeight: CGFloat

    /// Between the plot and the labels at its sides.
    private static let gap: CGFloat = 8
    /// Room for the dot at the latest value, which reaches over the plot's edge.
    private static let dot: CGFloat = 6
    /// Where a label without room goes: out of sight. A layout cannot leave a child out.
    private static let nowhere = CGPoint(x: -10_000, y: -10_000)

    /// The room around the plot.
    private struct Insets {
        var start: CGFloat = 0
        var end: CGFloat = PlotLayout.dot
        var top: CGFloat = PlotLayout.dot
        var bottom: CGFloat = PlotLayout.dot
        /// From the plot's lower edge to the top of the labels under it.
        var toSamples: CGFloat = PlotLayout.dot
    }

    /// A label with its place on the plot and the size it would like.
    private struct Piece {
        let view: LayoutSubview
        let place: CGFloat
        let size: CGSize
    }

    private static func pieces(
        _ subviews: Subviews, where matches: (PlotRole) -> CGFloat?
    ) -> [Piece] {
        subviews.compactMap { view in
            matches(view[PlotRole.self]).map { place in
                Piece(view: view, place: place, size: view.sizeThatFits(.unspecified))
            }
        }
    }

    private static func valueLabel(_ role: PlotRole) -> CGFloat? {
        if case .valueLabel(let place) = role { place } else { nil }
    }

    private static func sampleLabel(_ role: PlotRole) -> CGFloat? {
        if case .sampleLabel(let place) = role { place } else { nil }
    }

    private static func endLabel(_ role: PlotRole) -> CGFloat? {
        if case .endLabel(let place) = role { place } else { nil }
    }

    private static func bubble(_ role: PlotRole) -> CGFloat? {
        if case .bubble(let place) = role { place } else { nil }
    }

    private func room(around subviews: Subviews, width: CGFloat) -> Insets {
        var insets = Insets()
        let values = Self.pieces(subviews, where: Self.valueLabel).map(\.size)
        if let widest = values.map(\.width).max(), let highest = values.map(\.height).max() {
            insets.start = widest + Self.gap
            insets.top = max(insets.top, highest / 2)
            insets.bottom = max(insets.bottom, highest / 2)
            insets.toSamples = max(insets.toSamples, highest / 2)
        }
        if let highest = Self.pieces(subviews, where: Self.sampleLabel).map(\.size.height).max() {
            insets.bottom = insets.toSamples + highest
        }
        if let widest = Self.pieces(subviews, where: Self.endLabel).map(\.size.width).max() {
            insets.end = min(widest, width * 0.4) + Self.gap + Self.dot
        }
        return insets
    }

    private static func width(_ proposal: ProposedViewSize) -> CGFloat {
        guard let width = proposal.width, width.isFinite else { return 300 }
        return width
    }

    func sizeThatFits(proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) -> CGSize {
        let width = Self.width(proposal)
        let insets = room(around: subviews, width: width)
        return CGSize(width: width, height: insets.top + plotHeight + insets.bottom)
    }

    func placeSubviews(in bounds: CGRect, proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) {
        let insets = room(around: subviews, width: bounds.width)
        let plot = CGRect(
            x: bounds.minX + insets.start, y: bounds.minY + insets.top,
            width: max(bounds.width - insets.start - insets.end, 1), height: plotHeight)
        for view in subviews where view[PlotRole.self] == .plot {
            view.place(at: plot.origin, proposal: ProposedViewSize(plot.size))
        }
        placeValues(subviews, plot: plot)
        placeSamples(subviews, plot: plot, top: plot.maxY + insets.toSamples, bounds: bounds)
        placeEnds(subviews, plot: plot, bounds: bounds)
        for bubble in Self.pieces(subviews, where: Self.bubble) {
            let width = min(bubble.size.width, bounds.width)
            let left = plot.minX + bubble.place * plot.width - width / 2
            bubble.view.place(
                at: CGPoint(x: min(max(left, bounds.minX), bounds.maxX - width), y: bounds.minY),
                proposal: ProposedViewSize(width: bubble.size.width > bounds.width ? width : nil, height: nil))
        }
    }

    private func placeValues(_ subviews: Subviews, plot: CGRect) {
        let labels = Self.pieces(subviews, where: Self.valueLabel)
        let tops = labels.map { plot.minY + $0.place * plot.height - $0.size.height / 2 }
        let kept = LabelRoom.kept(
            zip(labels, tops).map { LabelRoom.Span(start: $1, length: $0.size.height) }, gap: 0)
        for (index, label) in labels.enumerated() {
            let origin = CGPoint(x: plot.minX - Self.gap - label.size.width, y: tops[index])
            label.view.place(at: kept.contains(index) ? origin : Self.nowhere, proposal: .unspecified)
        }
    }

    /// Centred under their samples, but kept inside the chart.
    private func placeSamples(_ subviews: Subviews, plot: CGRect, top: CGFloat, bounds: CGRect) {
        let labels = Self.pieces(subviews, where: Self.sampleLabel)
        let lefts = labels.map { label in
            let left = plot.minX + label.place * plot.width - label.size.width / 2
            return max(min(left, bounds.maxX - label.size.width), bounds.minX)
        }
        let kept = LabelRoom.kept(
            zip(labels, lefts).map { LabelRoom.Span(start: $1, length: $0.size.width) }, gap: Self.gap)
        for (index, label) in labels.enumerated() {
            let origin = CGPoint(x: lefts[index], y: top)
            label.view.place(at: kept.contains(index) ? origin : Self.nowhere, proposal: .unspecified)
        }
    }

    /// Beside each line's latest value, moved apart where two lines end close together.
    private func placeEnds(_ subviews: Subviews, plot: CGRect, bounds: CGRect) {
        let labels = Self.pieces(subviews, where: Self.endLabel)
        guard let highest = labels.map(\.size.height).max() else { return }
        let centres = LabelRoom.spread(
            labels.map { plot.minY + $0.place * plot.height }, gap: highest, in: bounds.minY...bounds.maxY)
        let left = plot.maxX + Self.gap + Self.dot
        for (label, centre) in zip(labels, centres) {
            label.view.place(
                at: CGPoint(x: left, y: centre), anchor: .leading,
                proposal: ProposedViewSize(width: max(bounds.maxX - left, 1), height: nil))
        }
    }
}
