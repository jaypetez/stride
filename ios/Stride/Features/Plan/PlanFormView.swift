import StrideEngine
import SwiftUI

/// The plan builder form (Android `PlanFormContent`): Race (distance, date, optional goal time) or Build fitness
/// (weeks), then the run days and the long-run day, and "Create plan". The engine checks and builds the plan.
struct PlanFormView: View {
    @Bindable var model: PlanModel
    let snapshot: PlanSnapshot

    private var isBuild: Bool { model.form.kind == .build }

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: Spacing.step5) {
                kindPicker
                PlanBodyText(isBuild ? PlanText.buildIntro : PlanText.raceIntro)
                if isBuild {
                    buildFields
                } else {
                    raceFields
                }
                availability
                if let error = model.error {
                    Text(error)
                        .font(StrideFont.body(TypeScale.small, weight: .semiBold))
                        .foregroundStyle(BrandColors.dangerText.color)
                }
                if let notSaved = model.notSaved {
                    StrideCard(title: PlanText.notSaved, subtitle: PlanText.notSavedSubtitle) {
                        PlanBodyText(notSaved)
                        PlanBodyText(PlanText.notSavedHint, muted: true)
                    }
                }
                createButton
                PlanBodyText(startNote, muted: true)
            }
            .padding(Spacing.step5)
            .frame(maxWidth: 720, alignment: .leading)
            .frame(maxWidth: .infinity)
        }
        .scrollDismissesKeyboard(.interactively)
        .accessibilityIdentifier(PlanID.form)
    }

    private var startNote: String {
        isBuild ? PlanText.buildStartNote : PlanText.startNote(PlanDates.day(snapshot.defaults.earliestRaceDate))
    }

    private var kindPicker: some View {
        Picker(PlanText.kindLabel, selection: Binding(get: { model.form.kind }, set: { model.setKind($0) })) {
            Text(PlanText.kindRace).tag(PlanKind.race)
            Text(PlanText.kindBuild).tag(PlanKind.build)
        }
        .pickerStyle(.segmented)
        .frame(minHeight: Spacing.step10)
        .accessibilityIdentifier(PlanID.kind)
    }

    // MARK: Race

    @ViewBuilder private var raceFields: some View {
        PlanHeading(text: PlanText.raceDistance)
        PlanFlow {
            ForEach(RaceDistance.allCases, id: \.self) { distance in
                PlanChip(label: PlanText.distance(distance), selected: model.form.distance == distance) {
                    model.setDistance(distance)
                }
                .accessibilityIdentifier(PlanID.distance(distance))
            }
        }
        if model.form.distance == .custom {
            PlanTextField(
                label: PlanText.customDistanceLabel(snapshot.units == .imperial ? "mi" : "km"),
                text: $model.form.customDistance, prompt: "15", keyboard: .decimalPad,
                identifier: PlanID.customDistance)
        }
        DatePicker(selection: raceDate, in: earliestRaceDate..., displayedComponents: .date) {
            PlanBodyText(PlanText.raceDate)
        }
        .datePickerStyle(.compact)
        .environment(\.timeZone, .gmt)
        .frame(minHeight: Spacing.step10)
        .accessibilityIdentifier(PlanID.raceDate)
        PlanTextField(
            label: PlanText.goalTime, text: $model.form.goalTime, prompt: PlanText.goalTimePlaceholder,
            keyboard: .numbersAndPunctuation, identifier: PlanID.goalTime)
    }

    private var earliestRaceDate: Date {
        PlanDates.date(fromKey: snapshot.defaults.earliestRaceDate) ?? .distantPast
    }

    private var raceDate: Binding<Date> {
        Binding(
            get: { PlanDates.date(fromKey: model.form.raceDate) ?? earliestRaceDate },
            set: { model.form.raceDate = PlanDates.key(from: $0) })
    }

    // MARK: Build

    @ViewBuilder private var buildFields: some View {
        PlanHeading(text: PlanText.buildLength)
        HStack(spacing: Spacing.step4) {
            let weeks = model.form.buildWeeks
            stepButton(PlanText.fewerWeeks, symbol: "minus", enabled: weeks > snapshot.defaults.minBuildWeeks) {
                model.setBuildWeeks(weeks - 1)
            }
            Text(PlanText.buildWeeks(model.form.buildWeeks))
                .font(StrideFont.body(TypeScale.large, weight: .semiBold))
                .foregroundStyle(BrandColors.text.color)
                .accessibilityAddTraits(.updatesFrequently)
            stepButton(PlanText.moreWeeks, symbol: "plus", enabled: weeks < snapshot.defaults.maxBuildWeeks) {
                model.setBuildWeeks(weeks + 1)
            }
        }
        PlanBodyText(
            snapshot.seed.map { PlanText.seed(hours: $0.weeklyHoursText, longest: $0.longestRunMinText) }
                ?? PlanText.noSeed,
            muted: true)
    }

    private func stepButton(_ label: String, symbol: String, enabled: Bool, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            Image(systemName: symbol)
                .font(StrideFont.body(TypeScale.large, weight: .bold))
                .foregroundStyle(BrandColors.accentText.color)
                .frame(width: Spacing.step10, height: Spacing.step10)
                .overlay { Circle().strokeBorder(BrandColors.border.color, lineWidth: 1) }
        }
        .buttonStyle(.plain)
        .disabled(!enabled)
        .opacity(enabled ? 1 : 0.4)
        .accessibilityLabel(label)
    }

    // MARK: Availability

    @ViewBuilder private var availability: some View {
        PlanHeading(text: PlanText.runDays)
        PlanFlow {
            ForEach(snapshot.defaults.minRunDays...snapshot.defaults.maxRunDays, id: \.self) { days in
                PlanChip(
                    label: String(days), selected: model.form.runDays == days,
                    accessibilityText: PlanText.runDaysValue(days)
                ) { model.setRunDays(days) }
                .accessibilityIdentifier(PlanID.runDays(days))
            }
        }
        PlanHeading(text: PlanText.longRunDay)
        PlanFlow {
            ForEach(1...7, id: \.self) { day in
                PlanChip(
                    label: PlanDates.weekdayName(isoDay: day), selected: model.form.longRunDay == day,
                    accessibilityText: PlanDates.fullWeekdayName(isoDay: day)
                ) { model.setLongRunDay(day) }
                .accessibilityIdentifier(PlanID.longRunDay(day))
            }
        }
        PlanBodyText(PlanText.availabilityHint, muted: true)
    }

    private var createButton: some View {
        Button {
            Task { await model.create() }
        } label: {
            HStack(spacing: Spacing.step3) {
                if model.creating {
                    ProgressView().tint(BrandColors.onAccent.color)
                }
                Text(PlanText.create)
            }
            .frame(maxWidth: .infinity)
        }
        .buttonStyle(.stridePrimary)
        .disabled(model.creating)
        .accessibilityIdentifier(PlanID.create)
    }
}

/// A labelled text field: the label above, at least 44 pt tall.
struct PlanTextField: View {
    let label: String
    @Binding var text: String
    let prompt: String
    let keyboard: UIKeyboardType
    let identifier: String

    var body: some View {
        VStack(alignment: .leading, spacing: Spacing.step2) {
            PlanHeading(text: label)
            TextField(label, text: $text, prompt: Text(prompt).foregroundStyle(BrandColors.textMuted.color))
                .font(StrideFont.body(TypeScale.medium))
                .foregroundStyle(BrandColors.text.color)
                .keyboardType(keyboard)
                .autocorrectionDisabled()
                .padding(.horizontal, Spacing.step4)
                .frame(minHeight: Spacing.step10)
                .background(BrandColors.surface.color, in: RoundedRectangle(cornerRadius: Radius.medium))
                .overlay {
                    RoundedRectangle(cornerRadius: Radius.medium).strokeBorder(BrandColors.border.color, lineWidth: 1)
                }
                .accessibilityIdentifier(identifier)
        }
    }
}

/// Chips that wrap onto as many lines as they need (Android `FlowRow`).
struct PlanFlow: Layout {
    var spacing: CGFloat = Spacing.step3

    func sizeThatFits(proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) -> CGSize {
        let rows = arrange(subviews, width: proposal.width ?? .infinity)
        let height = rows.map(\.height).reduce(0, +) + spacing * CGFloat(max(rows.count - 1, 0))
        let width = rows.map(\.width).max() ?? 0
        return CGSize(width: proposal.width ?? width, height: height)
    }

    func placeSubviews(in bounds: CGRect, proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) {
        var top = bounds.minY
        for row in arrange(subviews, width: bounds.width) {
            var left = bounds.minX
            for index in row.indices {
                let size = Self.size(of: subviews[index], width: bounds.width)
                subviews[index].place(at: CGPoint(x: left, y: top), proposal: ProposedViewSize(size))
                left += size.width + spacing
            }
            top += row.height + spacing
        }
    }

    private struct Row {
        var indices: [Int] = []
        var width: CGFloat = 0
        var height: CGFloat = 0
    }

    /// A chip's size, never wider than the row: a long label wraps instead of running off the screen.
    private static func size(of subview: LayoutSubview, width: CGFloat) -> CGSize {
        let ideal = subview.sizeThatFits(.unspecified)
        guard ideal.width > width, width.isFinite else { return ideal }
        return subview.sizeThatFits(ProposedViewSize(width: width, height: nil))
    }

    private func arrange(_ subviews: Subviews, width: CGFloat) -> [Row] {
        var rows: [Row] = [Row()]
        for index in subviews.indices {
            let size = Self.size(of: subviews[index], width: width)
            let needed = rows[rows.count - 1].indices.isEmpty ? size.width : size.width + spacing
            if rows[rows.count - 1].width + needed > width && !rows[rows.count - 1].indices.isEmpty {
                rows.append(Row())
            }
            let gap = rows[rows.count - 1].indices.isEmpty ? 0 : spacing
            rows[rows.count - 1].indices.append(index)
            rows[rows.count - 1].width += size.width + gap
            rows[rows.count - 1].height = max(rows[rows.count - 1].height, size.height)
        }
        return rows
    }
}
