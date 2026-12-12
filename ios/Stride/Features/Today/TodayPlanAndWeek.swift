import StrideEngine
import SwiftUI

/// Today's planned session after the adaptation rules (PLAN-064, Android `PlanTodayCard`): what to run and, when
/// readiness moved it, where to and why, then the rules' reasons and the check-in entry. Halted by the safety layer it
/// shows only the safety message. Words carry every fact.
struct TodayPlanCardView: View {
    let plan: TodayPlanSummary?
    var onCheckIn: () -> Void = {}

    var body: some View {
        StrideCard(title: TodayText.planTitle) {
            if let plan {
                if plan.halted {
                    ForEach(plan.reasons, id: \.self) { reason in
                        TodayBody(text: reason)
                    }
                } else {
                    sessions(plan)
                }
            }
            Button(TodayText.checkIn, action: onCheckIn)
                .buttonStyle(.strideText)
                .accessibilityIdentifier(TodayID.checkIn)
        }
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier(TodayID.plan)
    }

    @ViewBuilder
    private func sessions(_ plan: TodayPlanSummary) -> some View {
        let today = plan.sessions.isEmpty ? TodayText.planRest : plan.sessions.joined(separator: ", ")
        Text(TodayText.planSession(today))
            .font(StrideFont.body(TypeScale.large, weight: .semiBold))
            .foregroundStyle(BrandColors.text.color)
            .fixedSize(horizontal: false, vertical: true)
        if !plan.planned.isEmpty {
            TodayBody(text: TodayText.planPlanned(plan.planned.joined(separator: ", ")), muted: true)
        }
        if let title = plan.deferredTitle {
            let why = plan.deferredWhy ?? TodayText.planLowReadiness
            Text(
                plan.deferredTo.map { TodayText.planMoved(title, day: TodayDates.weekday($0), why: why) }
                    ?? TodayText.planEased(title, why: why)
            )
            .font(StrideFont.body(TypeScale.medium, weight: .semiBold))
            .foregroundStyle(BrandColors.text.color)
            .fixedSize(horizontal: false, vertical: true)
        }
        ForEach(plan.reasons, id: \.self) { reason in
            TodayBody(text: TodayText.bullet(reason), small: true)
        }
    }
}

/// This week against last week: distance, time, load and runs (Android `WeekCard`).
struct TodayWeekCardView: View {
    let week: TodayWeekSummary
    @Environment(\.dynamicTypeSize) private var dynamicTypeSize

    private var rows: [(label: String, line: TodayWeekLine)] {
        [
            (TodayText.distanceIn(week.distanceUnit), week.distance),
            (TodayText.time, week.time),
            (TodayText.load, week.load),
            (TodayText.runs, week.runs),
        ]
    }

    var body: some View {
        StrideCard(title: TodayText.thisWeek, subtitle: TodayText.weekSubtitle) {
            if dynamicTypeSize.isAccessibilitySize {
                VStack(alignment: .leading, spacing: Spacing.step4) {
                    ForEach(rows, id: \.label) { row in
                        stacked(row.label, row.line)
                    }
                }
            } else {
                Grid(alignment: .leading, horizontalSpacing: Spacing.step3, verticalSpacing: Spacing.step3) {
                    GridRow {
                        Color.clear.gridCellUnsizedAxes([.horizontal, .vertical])
                        header(TodayText.thisWeek)
                        header(TodayText.lastWeek)
                        header(TodayText.change)
                    }
                    ForEach(rows, id: \.label) { row in
                        GridRow {
                            cell(row.label, muted: true)
                            cell(row.line.current)
                            cell(row.line.previous)
                            cell(row.line.change)
                        }
                    }
                }
                // Modifiers on a GridRow leave every cell its own small node: the table is one element that reads
                // row by row.
                .accessibilityElement(children: .ignore)
                .accessibilityLabel(tableLabel)
            }
        }
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier(TodayID.week)
    }

    /// The table read row by row, from the engine's text.
    private var tableLabel: String {
        rows.map { row in
            let line = row.line
            return TodayText.weekRow(row.label, current: line.current, previous: line.previous, change: line.change)
        }
        .joined(separator: "\n")
    }

    private func header(_ text: String) -> some View {
        Text(text)
            .font(StrideFont.body(TypeScale.xSmall, weight: .semiBold))
            .foregroundStyle(BrandColors.textMuted.color)
    }

    private func cell(_ text: String, muted: Bool = false) -> some View {
        Text(text)
            .font(StrideFont.body(TypeScale.medium))
            .foregroundStyle((muted ? BrandColors.textMuted : BrandColors.text).color)
            .fixedSize(horizontal: false, vertical: true)
    }

    private func stacked(_ label: String, _ line: TodayWeekLine) -> some View {
        VStack(alignment: .leading, spacing: Spacing.step1) {
            Text(label)
                .font(StrideFont.body(TypeScale.small, weight: .semiBold))
                .foregroundStyle(BrandColors.textMuted.color)
            Text(TodayText.weekRow(label, current: line.current, previous: line.previous, change: line.change))
                .font(StrideFont.body(TypeScale.medium))
                .foregroundStyle(BrandColors.text.color)
                .fixedSize(horizontal: false, vertical: true)
        }
        .accessibilityElement(children: .combine)
    }
}

/// The newest wellness day's tiles, two to a row (Android `WellnessSection`).
struct TodayWellnessView: View {
    let wellness: TodayWellnessSummary
    @Environment(\.dynamicTypeSize) private var dynamicTypeSize

    var body: some View {
        VStack(alignment: .leading, spacing: Spacing.step4) {
            Text(TodayText.wellness(TodayDates.day(wellness.date)))
                .font(StrideFont.body(TypeScale.large, weight: .semiBold))
                .foregroundStyle(BrandColors.text.color)
                .accessibilityAddTraits(.isHeader)
            LazyVGrid(columns: columns, alignment: .leading, spacing: Spacing.step4) {
                ForEach(wellness.items, id: \.kind) { item in
                    tile(item)
                }
            }
        }
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier(TodayID.wellness)
    }

    /// Two tiles to a row; one at the accessibility text sizes.
    private var columns: [GridItem] {
        let item = GridItem(.flexible(), spacing: Spacing.step4, alignment: .top)
        return dynamicTypeSize.isAccessibilitySize ? [item] : [item, item]
    }

    private func tile(_ item: TodayWellnessItem) -> StatTile {
        switch item.kind {
        case "restingHr":
            StatTile(label: TodayText.restingHr, value: item.value, unit: TodayText.bpm, icon: .heartbeat)
        case "hrv":
            StatTile(
                label: TodayText.hrv, value: item.value, unit: TodayText.milliseconds, caption: item.caption,
                icon: .lightning)
        case "sleep":
            StatTile(
                label: TodayText.sleep, value: item.value, caption: item.caption.map(TodayText.sleepScore), icon: .moon)
        case "bodyBattery":
            StatTile(
                label: TodayText.bodyBattery, value: item.value, caption: item.caption.map(TodayText.bodyBatteryLow),
                icon: .sun)
        default:
            StatTile(label: TodayText.stress, value: item.value, unit: TodayText.average, icon: .thermometer)
        }
    }
}
