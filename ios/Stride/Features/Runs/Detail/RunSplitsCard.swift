import StrideEngine
import SwiftUI

/// Each km or mile as a bar, longer is faster, in the colour and letter of its pace band (Android `SplitsCard`). The
/// watch's own laps are the table behind the button, or stand alone when nothing else is known.
struct RunSplitsCard: View {
    let page: RunPage
    @State private var showsLaps = false

    private var splits: [RunDetail.Split] { page.detail.splits }
    private var unit: String { page.detail.splitUnit }
    /// The bands in use, slow to fast.
    private var bands: [String] {
        ["slow", "E", "M", "T", "I", "R"].filter(page.splitBands.contains)
    }

    var body: some View {
        FloodlitCard(
            title: RunsText.splits, subtitle: splits.isEmpty ? RunsText.lapsFromWatch : RunsText.longerIsFaster
        ) {
            if let first = splits.first, let last = splits.last {
                SplitBars(
                    splits: splits.indices.map(bar),
                    summary: RunsText.splitsSummary(
                        splits.count, from: "\(first.paceText) /\(unit)", to: "\(last.paceText) /\(unit)"))
                if !bands.isEmpty {
                    ChartKey(
                        items: bands.map {
                            ChartKeyItem(
                                text: RunsText.bandLabel($0), color: RouteBandColors.color($0),
                                swatch: .line(dash: [], isFaint: false))
                        })
                }
            }
            if !page.laps.isEmpty {
                if !splits.isEmpty {
                    StrideButton(showsLaps ? RunsText.hideLaps : RunsText.showLaps, kind: .text) {
                        showsLaps.toggle()
                    }
                    .padding(.leading, -FloodlitSpacing.medium)
                    .accessibilityIdentifier(RunDetailID.laps)
                }
                if showsLaps || splits.isEmpty {
                    RunLapTable(laps: page.laps, unit: unit)
                }
            }
        }
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier(RunDetailID.splits)
    }

    private func bar(_ index: Int) -> SplitBar {
        let split = splits[index]
        let band = page.splitBands.indices.contains(index) ? page.splitBands[index] : nil
        return SplitBar(
            label: split.label, value: split.fraction, valueText: split.paceText,
            color: band.map(RouteBandColors.color) ?? ChartColors.fitness,
            band: band.map { $0 == "slow" ? "–" : $0 }, detail: split.heartRateText,
            spoken: RunsText.spoken(split, band: band, unit: unit))
    }
}

/// The watch's laps: a table, or a lap under the other at the large text sizes. One element read lap by lap.
struct RunLapTable: View {
    let laps: [RunLapRow]
    let unit: String
    @Environment(\.dynamicTypeSize) private var dynamicTypeSize
    private let missing = StrideEngine.shared.missingValue

    var body: some View {
        Group {
            if dynamicTypeSize >= .xxLarge {
                VStack(alignment: .leading, spacing: FloodlitSpacing.medium) {
                    ForEach(laps, id: \.number) { lap in
                        UnitText(stacked(lap))
                    }
                }
            } else {
                table
            }
        }
        .font(StrideFont.body(TypeScale.small))
        .ownHeight()
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(laps.map { RunsText.spoken($0, unit: unit) }.joined(separator: ". "))
        .accessibilityAddTraits(.isStaticText)
    }

    private var table: some View {
        Grid(alignment: .leading, horizontalSpacing: FloodlitSpacing.medium, verticalSpacing: FloodlitSpacing.small) {
            row([
                "#", unit, RunsText.label(RunFigure.Kind.pace), RunsText.heartRateShort, RunsText.elevationShort,
            ])
            .font(StrideFont.body(TypeScale.xSmall, weight: .semiBold))
            .foregroundStyle(FloodlitColors.textMuted.color)
            ForEach(laps, id: \.number) { lap in
                row([
                    String(lap.number), lap.distance, lap.pace, lap.heartRate ?? missing,
                    lap.climb.map { "+\($0)" } ?? missing,
                ])
            }
        }
    }

    private func row(_ cells: [String]) -> some View {
        GridRow {
            ForEach(cells.indices, id: \.self) { index in
                Text(cells[index])
                    .frame(maxWidth: .infinity, alignment: .leading)
            }
        }
    }

    private func stacked(_ lap: RunLapRow) -> String {
        let heartRate = lap.heartRate.map { "\(RunsText.heartRateShort) \($0)" }
        let parts = ["\(lap.distance) \(unit)", "\(lap.pace) /\(unit)", heartRate, lap.climb.map { "+\($0)" }]
        return "\(lap.number). " + parts.compactMap { $0 }.joined(separator: " · ")
    }
}
