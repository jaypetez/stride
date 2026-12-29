import SwiftUI

/// One split of a run.
struct SplitBar: Hashable, Sendable {
    /// Which split it is, e.g. "1".
    let label: String
    /// Only sets the bar's length, e.g. seconds per kilometre: longer is slower.
    let value: Double
    /// What is read at the end of the bar, e.g. "5:12".
    let valueText: String
    let color: ColorToken
    /// The pace band's letter, so that the colour is never the only cue.
    var band: String?
    /// A second, quieter number behind the first, e.g. "133 bpm"; under it at the accessibility text sizes.
    var detail: String?
    /// What VoiceOver reads for the split: "Kilometre 1, 5 minutes 12, easy". Nil reads the texts above.
    var spoken: String?
}

/// Splits as horizontal bars with the number at their end. The bars run from 35% to the full width between the fastest
/// and the slowest split, so that small differences show. Offer the table as the alternative.
struct SplitBars: View {
    let splits: [SplitBar]
    /// The splits in words: "10 splits, from 5:02 to 5:31 per kilometre, the last the fastest".
    let summary: String

    @Environment(\.dynamicTypeSize) private var dynamicTypeSize

    private var values: [Double] { splits.map(\.value) }

    var body: some View {
        Group {
            if splits.isEmpty {
                EmptyChart(height: 48)
            } else {
                bars
            }
        }
        .ownHeight()
        .barVoice(summary: summary, items: splits.map(Self.spoken), graph: graph)
    }

    nonisolated static func spoken(_ split: SplitBar) -> String {
        split.spoken
            ?? [split.label, split.valueText, split.band, split.detail].compactMap { $0 }.joined(separator: ", ")
    }

    /// How much of the width the bar of `value` takes.
    nonisolated static func share(of value: Double, among values: [Double]) -> CGFloat {
        guard let fastest = values.min(), let slowest = values.max(), slowest > fastest else { return 1 }
        let shortest: CGFloat = 0.35
        return shortest + (1 - shortest) * CGFloat((value - fastest) / (slowest - fastest))
    }

    private var bars: some View {
        ChartEntry { progress in
            Grid(horizontalSpacing: FloodlitSpacing.small, verticalSpacing: FloodlitSpacing.small) {
                ForEach(splits.indices, id: \.self) { index in
                    row(splits[index], progress: progress)
                    // Not in a row of the grid, so it has the whole width.
                    if dynamicTypeSize.isAccessibilitySize, splits[index].detail != nil {
                        detail(splits[index])
                            .frame(maxWidth: .infinity, alignment: .trailing)
                    }
                }
            }
        }
    }

    private func row(_ split: SplitBar, progress: CGFloat) -> some View {
        GridRow {
            Text(split.label)
                .font(StrideFont.body(TypeScale.xSmall, weight: .semiBold))
                .foregroundStyle(FloodlitColors.textMuted.color)
                .gridColumnAlignment(.trailing)
            SplitBarShape(share: Self.share(of: split.value, among: values) * progress)
                .fill(split.color.color)
                .flipsForRightToLeftLayoutDirection(true)
                .frame(maxWidth: .infinity, minHeight: 16, maxHeight: 16)
            if splits.contains(where: { $0.band != nil }) {
                Text(split.band ?? "")
                    .font(StrideFont.body(TypeScale.xSmall, weight: .bold))
                    .foregroundStyle(FloodlitColors.text.color)
            }
            Text(split.valueText)
                .font(StrideFont.display(NumeralScale.row, weight: .semiBold))
                .foregroundStyle(FloodlitColors.text.color)
                .gridColumnAlignment(.trailing)
            if !dynamicTypeSize.isAccessibilitySize, splits.contains(where: { $0.detail != nil }) {
                detail(split)
                    .gridColumnAlignment(.trailing)
            }
        }
        .lineLimit(1)
    }

    private func detail(_ split: SplitBar) -> some View {
        Text(split.detail ?? "")
            .font(StrideFont.body(TypeScale.xSmall))
            .foregroundStyle(FloodlitColors.textMuted.color)
    }

    var graph: ChartAudioGraph {
        let splits = splits
        let scale = PlotScale(covering: values)
        return ChartAudioGraph(
            title: FloodlitText.splits, summary: summary, alongTitle: FloodlitText.split, count: splits.count,
            along: { splits[$0].label }, valueTitle: FloodlitText.time, values: scale.low...scale.high,
            // The words of the split nearest to the value: the engine wrote them, so none is made up here.
            value: { value in
                splits.min { abs($0.value - value) < abs($1.value - value) }?.valueText ?? ""
            },
            series: [
                ChartAudioGraph.Series(
                    name: FloodlitText.splits,
                    points: splits.enumerated().map { index, split in
                        ChartAudioPoint(index: index, value: split.value, text: Self.spoken(split))
                    })
            ])
    }
}

/// A bar from the leading edge that takes `share` of the width.
private struct SplitBarShape: Shape {
    var share: CGFloat

    var animatableData: CGFloat {
        get { share }
        set { share = newValue }
    }

    func path(in rect: CGRect) -> Path {
        var path = Path()
        let lean = rect.height * LeanShape.shift
        path.addLeanBar(
            left: rect.minX, width: max(rect.width - lean, 0) * share, top: rect.minY, base: rect.maxY)
        return path
    }
}
