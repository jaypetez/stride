import StrideEngine
import SwiftUI

/// VDOT progression and race estimates (IOS-045; Android `VdotCard`, PLAN-065): the predicted goal-race time as a
/// hero numeral with its 80% range, the current VDOT, the step chart with its evidence, estimate band and goal line,
/// a table alternative (collapsed by default), and the fused estimates per distance. Every value comes from the
/// engine's ``VdotCardModel``; this view only lays it out.
struct VdotCard: View {
    let card: VdotCardModel
    @State private var tableOpen: Bool

    init(card: VdotCardModel, tableOpen: Bool = false) {
        self.card = card
        _tableOpen = State(initialValue: tableOpen)
    }

    var body: some View {
        StrideCard(title: probeOn("noVTitle") ? "VDOT" : VdotText.title, subtitle: card.currentVdotText.map(VdotText.current)) {
            if let progression = card.progression {
                VdotProgression(progression: progression, tableOpen: $tableOpen)
            }
            if !card.predictions.isEmpty {
                VdotEstimates(rows: card.predictions)
            }
        }
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier(FitnessID.vdot)
    }
}

/// The history: the hero, then the chart, its legend and key, and the table; or the engine's reason when there is
/// nothing to draw.
struct VdotProgression: View {
    let progression: VdotProgressionModel
    @Binding var tableOpen: Bool

    var body: some View {
        if let prediction = progression.prediction {
            VdotHero(prediction: prediction, goal: progression.goal)
        }
        if let chart = progression.chart {
            let summary = VdotText.summary(progression)
            if !probeOn("noVChart") {
            let words = "\(summary) \(VdotChartWords.describe(chart))"
            let graph = VdotAudioGraph(chart: chart, progression: progression, summary: summary)
            if probeOn("overlay") {
                VdotProgressionChart(chart: chart)
                    .accessibilityHidden(true)
                    .overlay {
                        Color.clear
                            .contentShape(Rectangle())
                            .accessibilityElement()
                            .accessibilityLabel(words)
                            .accessibilityChartDescriptor(graph)
                            .accessibilityIdentifier(FitnessID.vdotChart)
                    }
            } else if probeOn("shape") {
                VdotProgressionChart(chart: chart)
                    .contentShape(.accessibility, Rectangle())
                    .accessibilityElement(children: .combine)
                    .accessibilityLabel(words)
                    .accessibilityChartDescriptor(graph)
                    .accessibilityIdentifier(FitnessID.vdotChart)
            } else if probeOn("noGraph") {
                VdotProgressionChart(chart: chart)
                    .accessibilityElement(children: .combine)
                    .accessibilityLabel(words)
                    .accessibilityIdentifier(FitnessID.vdotChart)
            } else if probeOn("short") {
                VdotProgressionChart(chart: chart)
                    .accessibilityElement(children: .combine)
                    .accessibilityLabel(VdotChartWords.describe(chart))
                    .accessibilityIdentifier(FitnessID.vdotChart)
            } else {
                VdotProgressionChart(chart: chart)
                    .accessibilityElement(children: .combine)
                    .accessibilityLabel(words)
                    .accessibilityChartDescriptor(graph)
                    .accessibilityIdentifier(FitnessID.vdotChart)
                    .padding(.top, probeOn("pad8") ? 8 : probeOn("pad16") ? 16 : 0)
            }
            }
            if !probeOn("noVLegend") { VdotLegend(chart: chart) }
            if !probeOn("noNote") { FitnessNote(text: VdotText.key) }
            if let bandReason = progression.bandReason {
                FitnessNote(text: bandReason)
            }
            VdotTable(progression: progression, open: $tableOpen)
        } else if let reason = progression.reason {
            Text(reason)
                .font(StrideFont.body(TypeScale.medium))
                .foregroundStyle(BrandColors.text.color)
                .fixedSize(horizontal: false, vertical: true)
        }
    }
}

/// The chart's visible axis words, folded into its one accessibility element (see ``ChartAxisWords``).
enum VdotChartWords {
    static func describe(_ chart: VdotChartModel) -> String {
        let dates = chart.xTicks.map { FitnessDates.shortDate($0.date) }.joined(separator: ", ")
        let values = chart.yTicks.map(\.label).joined(separator: ", ")
        let times = chart.yTicks.compactMap(\.endLabel).joined(separator: ", ")
        return VdotText.axisWords(dates: dates, values: values, times: times)
    }
}

/// The predicted goal-race time, its 80% range and the goal's VDOT (Android `VdotHero`).
struct VdotHero: View {
    let prediction: VdotPredictionModel
    let goal: VdotGoalModel?

    var body: some View {
        VStack(alignment: .leading, spacing: Spacing.step1) {
            Text(VdotText.predicted(VdotText.goalName(goal)))
                .font(StrideFont.body(TypeScale.small, weight: .semiBold))
                .foregroundStyle(BrandColors.textMuted.color)
            Text(prediction.medianText)
                .font(StrideFont.display(TypeScale.xxxLarge))
                .foregroundStyle(BrandColors.text.color)
            Text(VdotText.predictedRange(low: prediction.lowText, high: prediction.highText))
                .font(StrideFont.body(TypeScale.small))
                .foregroundStyle(BrandColors.textMuted.color)
                .fixedSize(horizontal: false, vertical: true)
            if let time = goal?.goalTimeText, let vdot = goal?.goalVdotText {
                Text(VdotText.goalNeeds(time: time, vdot: vdot))
                    .font(StrideFont.body(TypeScale.small))
                    .foregroundStyle(BrandColors.textMuted.color)
                    .fixedSize(horizontal: false, vertical: true)
            }
        }
        .accessibilityElement(children: .combine)
    }
}

/// The text alternative to the chart (Android `VdotTable`): every step with its evidence, then the band by week.
/// Collapsed by default behind a text button at least 48 pt tall.
struct VdotTable: View {
    let progression: VdotProgressionModel
    @Binding var open: Bool

    var body: some View {
        Button(open ? VdotText.tableHide : VdotText.tableShow) {
            open.toggle()
        }
        .buttonStyle(.strideText)
        .accessibilityIdentifier(FitnessID.vdotTable)
        if open {
            VStack(alignment: .leading, spacing: Spacing.step3) {
                VdotTableRow(
                    date: VdotText.tableDate, vdot: VdotText.tableVdot, detail: VdotText.tableEvidence, header: true)
                ForEach(Array(progression.steps.enumerated()), id: \.offset) { _, step in
                    VdotTableRow(
                        date: FitnessDates.shortDate(step.date), vdot: step.vdotText,
                        detail: VdotText.evidence(step.evidence, separator: "; "))
                }
                if !progression.band.isEmpty {
                    Divider().overlay(BrandColors.border.color)
                    VdotTableRow(
                        date: VdotText.tableDate, vdot: VdotText.tableVdot, detail: VdotText.tableBand, header: true)
                    ForEach(Array(progression.band.enumerated()), id: \.offset) { _, row in
                        VdotTableRow(
                            date: FitnessDates.shortDate(row.date),
                            vdot: VdotText.range(row.lowVdotText, row.highVdotText),
                            detail: VdotText.range(row.lowTimeText, row.highTimeText))
                    }
                }
            }
            .accessibilityElement(children: .contain)
            .accessibilityIdentifier(FitnessID.vdotTableRows)
        }
    }
}

/// One row of the table, read as one element; side by side, or stacked at the accessibility text sizes.
struct VdotTableRow: View {
    let date: String
    let vdot: String
    let detail: String
    var header = false
    @Environment(\.dynamicTypeSize) private var typeSize

    var body: some View {
        Group {
            if typeSize.isAccessibilitySize {
                VStack(alignment: .leading, spacing: Spacing.step1) {
                    cell(date)
                    cell(vdot)
                    cell(detail)
                }
            } else {
                HStack(alignment: .firstTextBaseline, spacing: Spacing.step3) {
                    cell(date).frame(minWidth: VdotLayout.dateColumn, alignment: .leading)
                    cell(vdot).frame(minWidth: VdotLayout.vdotColumn, alignment: .trailing)
                    cell(detail).frame(maxWidth: .infinity, alignment: .leading)
                }
            }
        }
        .accessibilityElement(children: .combine)
        .accessibilityAddTraits(header ? [.isHeader] : [])
    }

    private func cell(_ text: String) -> some View {
        Text(text)
            .font(StrideFont.body(TypeScale.small, weight: header ? .semiBold : .regular))
            .foregroundStyle((header ? BrandColors.textMuted : BrandColors.text).color)
            .fixedSize(horizontal: false, vertical: true)
    }
}

/// Column widths of the VDOT table (points, not training numbers).
enum VdotLayout {
    static let dateColumn: CGFloat = 56
    static let vdotColumn: CGFloat = 72
}

/// The fused race estimates with their 80% ranges (Android `Predictions`).
struct VdotEstimates: View {
    let rows: [VdotEstimateRow]

    var body: some View {
        Text(VdotText.predictions)
            .font(StrideFont.body(TypeScale.medium, weight: .semiBold))
            .foregroundStyle(BrandColors.text.color)
            .accessibilityAddTraits(.isHeader)
        ForEach(Array(rows.enumerated()), id: \.offset) { _, row in
            VdotEstimateLine(row: row)
        }
        FitnessNote(text: VdotText.predictionsNote)
    }
}

/// One distance: its name, the fused time and the 80% range, read as one element.
struct VdotEstimateLine: View {
    let row: VdotEstimateRow

    var body: some View {
        ViewThatFits(in: .horizontal) {
            HStack(alignment: .firstTextBaseline, spacing: Spacing.step3) {
                name
                Spacer(minLength: Spacing.step3)
                VStack(alignment: .trailing, spacing: Spacing.step1) { times }
            }
            VStack(alignment: .leading, spacing: Spacing.step1) {
                name
                times
            }
        }
        .accessibilityElement(children: .combine)
    }

    private var name: some View {
        Text(VdotText.race(row.race, distanceKm: row.distanceKmText))
            .font(StrideFont.body(TypeScale.medium))
            .foregroundStyle(BrandColors.text.color)
    }

    @ViewBuilder private var times: some View {
        Text(row.timeText)
            .font(StrideFont.body(TypeScale.medium, weight: .semiBold))
            .foregroundStyle(BrandColors.text.color)
        if let low = row.lowText, let high = row.highText {
            Text(VdotText.predictionRange(low: low, high: high))
                .font(StrideFont.body(TypeScale.small))
                .foregroundStyle(BrandColors.textMuted.color)
        }
    }
}
