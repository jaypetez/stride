import StrideEngine
import SwiftUI

/// The training-load card: the load, its method and the intensity factor, with what the method means.
struct LoadCard: View {
    let load: RunLoadModel

    var body: some View {
        StrideCard(title: "Training load", subtitle: load.method) {
            HStack(alignment: .top, spacing: Spacing.step3) {
                StatTile(label: "Load", value: load.value, caption: load.methodShort, icon: .fire)
                if let intensity = load.intensity {
                    StatTile(label: "Intensity", value: intensity, caption: "IF vs threshold", icon: .lightning)
                }
            }
            Text(load.explanation)
                .font(StrideFont.body(TypeScale.small))
                .foregroundStyle(BrandColors.textMuted.color)
                .fixedSize(horizontal: false, vertical: true)
        }
    }
}

/// The splits card, per lap from the watch: a table, or one line a lap at the accessibility text sizes.
struct SplitsCard: View {
    let splits: RunSplitsModel
    @Environment(\.dynamicTypeSize) private var dynamicTypeSize

    var body: some View {
        StrideCard(title: "Splits", subtitle: "Per lap from the watch") {
            if dynamicTypeSize.isAccessibilitySize {
                VStack(alignment: .leading, spacing: Spacing.step3) {
                    ForEach(splits.rows) { row in
                        Text(stacked(row))
                            .font(StrideFont.body(TypeScale.medium))
                            .foregroundStyle(BrandColors.text.color)
                            .fixedSize(horizontal: false, vertical: true)
                    }
                }
            } else {
                table
            }
        }
    }

    private var table: some View {
        Grid(alignment: .leading, horizontalSpacing: Spacing.step3, verticalSpacing: Spacing.step2) {
            GridRow {
                heading("#")
                heading(splits.distanceUnit)
                heading("Pace")
                heading("HR")
                heading("Elev")
            }
            ForEach(splits.rows) { row in
                GridRow {
                    cell(row.number)
                    cell(row.distance)
                    cell(row.pace)
                    cell(row.heartRate)
                    cell(row.elevation)
                }
            }
        }
        // One element read lap by lap: modifiers on a GridRow reach its cells, not the row, so per-row elements
        // left every cell as its own tiny node.
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(splits.rows.map(spoken).joined(separator: ". "))
    }

    private func heading(_ text: String) -> some View {
        Text(text)
            .font(StrideFont.body(TypeScale.xSmall, weight: .semiBold))
            .foregroundStyle(BrandColors.textMuted.color)
    }

    private func cell(_ text: String) -> some View {
        Text(text)
            .font(StrideFont.body(TypeScale.small))
            .foregroundStyle(BrandColors.text.color)
    }

    private func stacked(_ row: RunSplitRow) -> String {
        let unit = splits.distanceUnit
        return "\(row.number). \(row.distance) \(unit) · \(row.pace) · HR \(row.heartRate) · \(row.elevation)"
    }

    private func spoken(_ row: RunSplitRow) -> String {
        "Lap \(row.number): \(row.distance) \(splits.distanceUnit), pace \(row.pace), heart rate \(row.heartRate), "
            + "elevation \(row.elevation)"
    }
}

/// Efficiency factor and aerobic decoupling, each with what it means.
struct EfficiencyCard: View {
    let rows: [RunExplained]

    var body: some View {
        StrideCard(title: "Aerobic efficiency") {
            ForEach(rows) { row in
                VStack(alignment: .leading, spacing: Spacing.step1) {
                    HStack(alignment: .firstTextBaseline) {
                        Text(row.label)
                            .frame(maxWidth: .infinity, alignment: .leading)
                        Text(row.value)
                    }
                    .font(StrideFont.body(TypeScale.medium, weight: .semiBold))
                    .foregroundStyle(BrandColors.text.color)
                    .accessibilityElement(children: .combine)
                    Text(row.text)
                        .font(StrideFont.body(TypeScale.small))
                        .foregroundStyle(BrandColors.textMuted.color)
                        .fixedSize(horizontal: false, vertical: true)
                }
            }
        }
    }
}

/// The run page's full-screen message: a run that is gone, or an error with "Try again".
struct RunsMessage: View {
    let title: String
    let message: String
    let icon: StrideIcon
    var onRetry: (() -> Void)?

    var body: some View {
        ScrollView {
            VStack(spacing: Spacing.step4) {
                icon.image
                    .resizable()
                    .scaledToFit()
                    .frame(width: Spacing.step10, height: Spacing.step10)
                    .foregroundStyle(BrandColors.accentText.color)
                    .accessibilityHidden(true)
                Text(title)
                    .font(StrideFont.display(TypeScale.xxLarge))
                    .foregroundStyle(BrandColors.text.color)
                    .multilineTextAlignment(.center)
                    .accessibilityAddTraits(.isHeader)
                Text(message)
                    .font(StrideFont.body(TypeScale.medium))
                    .foregroundStyle(BrandColors.textMuted.color)
                    .multilineTextAlignment(.center)
                if let onRetry {
                    Button("Try again", action: onRetry)
                        .buttonStyle(.stridePrimary)
                        .accessibilityIdentifier(RunsID.retry)
                }
            }
            .frame(maxWidth: .infinity)
            .padding(Spacing.step6)
        }
    }
}
