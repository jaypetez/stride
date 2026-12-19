import Accessibility
import Charts
import StrideEngine
import SwiftUI

/// The three shares, in stacking order, with their colours (not tied to a view, so the audio graph can read them).
enum IntensitySegments {
    static let all: [(name: String, color: ColorToken)] = [
        ("Easy", ChartColors.zone2), ("Moderate", ChartColors.zone3), ("Hard", ChartColors.zone5),
    ]
}

/// Weekly easy, moderate and hard running time against the 80/20 target (Android `ZonesCard`).
struct IntensityCard: View {
    let card: IntensityCardModel

    /// The week and share labels the chart's axes show.
    private var axisWords: String {
        let weeks = stride(from: 0, to: card.weeks.count, by: max(card.labelEvery, 1)).map { card.weeks[$0].weekStart }
        return ChartAxisWords.describe(dates: weeks, ticks: card.yTicks)
    }

    private var summary: String {
        let weeks = card.weeks.count == 1 ? "1 week" : "\(card.weeks.count) weeks"
        return "Weekly easy, moderate and hard running time over \(weeks). This week \(card.latestEasy) percent "
            + "easy, \(card.latestModerate) moderate, \(card.latestHard) hard; target \(card.targetText) percent easy."
    }

    var body: some View {
        StrideCard(
            title: "Intensity distribution",
            subtitle: "Easy share this week \(card.latestEasy) % · target ~\(card.targetText) %"
        ) {
            IntensityLegend(card: card)
            IntensityChart(card: card)
                .accessibilityElement(children: .combine)
                .accessibilityLabel("\(summary) \(axisWords)")
                .accessibilityChartDescriptor(IntensityAudioGraph(card: card, summary: summary))
        }
        .accessibilityIdentifier(FitnessID.intensity)
    }
}

/// The stacked weekly bars with the target line.
struct IntensityChart: View {
    let card: IntensityCardModel

    /// The weeks with an x label: every `labelEvery`-th.
    private var labelled: [String] {
        stride(from: 0, to: card.weeks.count, by: max(card.labelEvery, 1)).map { card.weeks[$0].weekStart }
    }

    var body: some View {
        Chart { marks }
            .chartYScale(domain: (card.yTicks.first?.value ?? 0)...(card.yTicks.last?.value ?? 1))
            .chartXAxis { xAxis }
            .chartYAxis { yAxis }
            .chartLegend(.hidden)
            .frame(minHeight: FitnessLayout.chartHeight)
    }

    @ChartContentBuilder private var marks: some ChartContent {
        ForEach(card.weeks, id: \.weekStart) { week in
            let shares = [week.easyPct, week.moderatePct, week.hardPct]
            ForEach(Array(IntensitySegments.all.enumerated()), id: \.offset) { segment, style in
                BarMark(x: .value("Week", week.weekStart), y: .value("Share", shares[segment]))
                    .foregroundStyle(style.color.color)
            }
        }
        RuleMark(y: .value("Target", card.targetPct))
            .foregroundStyle(BrandColors.text.color)
            .lineStyle(StrokeStyle(lineWidth: FitnessLayout.lineWidth, dash: FitnessChartStyle.ruleDash))
    }

    @AxisContentBuilder private var xAxis: some AxisContent {
        AxisMarks(values: labelled) { mark in
            AxisValueLabel {
                Text(mark.as(String.self).map(FitnessDates.shortDate) ?? "")
                    .font(StrideFont.body(TypeScale.xSmall))
                    // The first week's date was cut to "Se…" in a narrow card.
                    .fixedSize()
                    .foregroundStyle(ChartColors.axis.color)
            }
        }
    }

    @AxisContentBuilder private var yAxis: some AxisContent {
        AxisMarks(position: .leading, values: card.yTicks.map(\.value)) { mark in
            AxisGridLine().foregroundStyle(ChartColors.grid.color)
            AxisValueLabel {
                Text(card.yTicks.first { $0.value == mark.as(Double.self) }?.label ?? "")
                    .font(StrideFont.body(TypeScale.xSmall))
                    .foregroundStyle(ChartColors.axis.color)
            }
        }
    }
}

/// Swatches with names and this week's share, so the segments are told apart without colour.
struct IntensityLegend: View {
    let card: IntensityCardModel

    private var latest: [String] { [card.latestEasy, card.latestModerate, card.latestHard] }

    var body: some View {
        // One item per line: the names grow with Dynamic Type and wrap instead of being cut.
        VStack(alignment: .leading, spacing: Spacing.step2) { items }
            .accessibilityElement(children: .combine)
    }

    @ViewBuilder private var items: some View {
        ForEach(Array(IntensitySegments.all.enumerated()), id: \.offset) { segment, style in
            HStack(spacing: Spacing.step2) {
                RoundedRectangle(cornerRadius: Radius.small)
                    .fill(style.color.color)
                    .frame(width: Spacing.step4, height: Spacing.step4)
                    .accessibilityHidden(true)
                Text("\(style.name) \(latest[segment]) %")
                    .font(StrideFont.body(TypeScale.small))
                    .foregroundStyle(BrandColors.text.color)
                    .fixedSize(horizontal: false, vertical: true)
            }
        }
        // The dashed target line.
        HStack(spacing: Spacing.step2) {
            LegendSwatch(color: BrandColors.text, dash: FitnessChartStyle.ruleDash)
            Text("\(card.targetText)/20 target")
                .font(StrideFont.body(TypeScale.small))
                .foregroundStyle(BrandColors.text.color)
                .fixedSize(horizontal: false, vertical: true)
        }
    }
}

/// The audio graph of the weekly split: one series per intensity, the weeks as categories.
struct IntensityAudioGraph: AXChartDescriptorRepresentable {
    let card: IntensityCardModel
    let summary: String

    func makeChartDescriptor() -> AXChartDescriptor {
        let weeks = card.weeks.map { FitnessDates.shortDate($0.weekStart) }
        let shares: [[(value: Double, text: String)]] = [
            card.weeks.map { (value: $0.easyPct, text: $0.easyText) },
            card.weeks.map { (value: $0.moderatePct, text: $0.moderateText) },
            card.weeks.map { (value: $0.hardPct, text: $0.hardText) },
        ]
        let series = zip(IntensitySegments.all, shares).map { style, values in
            AXDataSeriesDescriptor(
                name: style.name, isContinuous: false,
                dataPoints: zip(weeks, values).map { week, share in
                    AXDataPoint(x: week, y: share.value, label: "\(share.text) %")
                })
        }
        return AXChartDescriptor(
            title: "Intensity distribution", summary: summary,
            xAxis: AXCategoricalDataAxisDescriptor(title: "Week", categoryOrder: weeks),
            yAxis: AudioGraphAxis.numeric(title: "Share of running time", ticks: card.yTicks), additionalAxes: [],
            series: series)
    }
}

/// Your heart-rate and pace zones (Android `ZoneTablesCard`).
struct FitnessZonesCard: View {
    let card: ZonesCardModel

    var body: some View {
        StrideCard(title: "Your zones") {
            if !card.hr.isEmpty {
                ZoneTable(title: "Heart rate (bpm)", rows: card.hr)
            }
            if !card.pace.isEmpty {
                ZoneTable(title: "Pace (\(card.paceUnit))", rows: card.pace)
            }
        }
        .accessibilityIdentifier(FitnessID.zones)
    }
}

/// One zone table: a coloured marker, the tag, the name and the range on each row.
struct ZoneTable: View {
    let title: String
    let rows: [ZoneRowModel]

    var body: some View {
        VStack(alignment: .leading, spacing: Spacing.step3) {
            Text(title)
                .font(StrideFont.body(TypeScale.medium, weight: .semiBold))
                .foregroundStyle(BrandColors.text.color)
                .accessibilityAddTraits(.isHeader)
            ForEach(rows, id: \.zone) { row in
                ZoneTableRow(row: row)
            }
        }
    }
}

struct ZoneTableRow: View {
    let row: ZoneRowModel
    @Environment(\.dynamicTypeSize) private var typeSize

    private var range: String { row.openEnded ? "slower than \(row.range)" : row.range }

    private var marker: ColorToken {
        ChartColors.zones.indices.contains(row.zone - 1) ? ChartColors.zones[row.zone - 1] : ChartColors.zone1
    }

    /// Side by side at the usual sizes; stacked at the accessibility sizes, where the text wraps instead.
    private var layout: AnyLayout {
        if typeSize.isAccessibilitySize {
            return AnyLayout(VStackLayout(alignment: .leading, spacing: Spacing.step1))
        }
        return AnyLayout(HStackLayout(spacing: Spacing.step4))
    }

    var body: some View {
        layout {
            tag
            Text(row.name)
                .frame(maxWidth: .infinity, alignment: .leading)
                .fixedSize(horizontal: false, vertical: true)
            Text(range)
                .fixedSize(horizontal: false, vertical: true)
        }
        .font(StrideFont.body(TypeScale.medium))
        .foregroundStyle(BrandColors.text.color)
        .accessibilityElement(children: .combine)
        .accessibilityLabel("\(row.tag), \(row.name), \(range)")
    }

    private var tag: some View {
        HStack(spacing: Spacing.step2) {
            Circle()
                .fill(marker.color)
                .frame(width: Spacing.step3, height: Spacing.step3)
            Text(row.tag)
                .font(StrideFont.body(TypeScale.medium, weight: .semiBold))
        }
        .frame(minWidth: Spacing.step9, alignment: .leading)
    }
}
