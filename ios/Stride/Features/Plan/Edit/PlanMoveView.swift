import StrideEngine
import SwiftUI

/// A week of runs to move (Android `MoveRuns`): pick another day from a run's Move menu, or drag it there.
struct PlanMoveView: View {
    let model: PlanEditModel

    var body: some View {
        if let week = model.week {
            VStack(alignment: .leading, spacing: FloodlitSpacing.small) {
                switcher(week)
                ForEach(week.days, id: \.date) { day in
                    PlanMoveRow(
                        day: day, others: week.days.filter { $0.date != day.date && $0.canEdit },
                        isBusy: model.change.isChecking
                    ) { day, target in
                        Task { await model.move(from: day, to: target) }
                    }
                }
            }
        }
    }

    private func switcher(_ week: PlanWeekModel) -> some View {
        HStack(spacing: FloodlitSpacing.small) {
            arrow("chevron.backward", PlanPageText.previousWeek, to: week.weekNumber - 1)
                .accessibilityIdentifier(PlanEditID.previousWeek)
            VStack(spacing: FloodlitSpacing.xxSmall) {
                Text(week.isCurrent ? PlanPageText.thisWeek : week.title)
                    .font(StrideFont.body(TypeScale.medium, weight: .bold))
                    .foregroundStyle(FloodlitColors.text.color)
                Text(PlanPageText.weekDates(PlanDates.shortDate(week.startDate), PlanDates.shortDate(week.endDate)))
                    .font(StrideFont.body(TypeScale.small))
                    .foregroundStyle(FloodlitColors.textMuted.color)
            }
            .multilineTextAlignment(.center)
            .frame(maxWidth: .infinity)
            .accessibilityElement(children: .combine)
            .accessibilityAddTraits(.isHeader)
            arrow("chevron.forward", PlanPageText.nextWeek, to: week.weekNumber + 1)
                .accessibilityIdentifier(PlanEditID.nextWeek)
        }
        .ownHeight()
    }

    private func arrow(_ symbol: String, _ label: String, to number: Int) -> some View {
        let isEnabled = model.weekRange.contains(number)
        return Button {
            model.showWeek(number)
        } label: {
            GlyphImage(.system(symbol), size: 18)
                .foregroundStyle((isEnabled ? FloodlitColors.action : FloodlitColors.textMuted).color)
                .frame(minWidth: Spacing.step10, minHeight: Spacing.step10)
                .contentShape(Rectangle())
                .hoverEffect(.highlight)
        }
        .buttonStyle(.plain)
        .disabled(!isEnabled)
        .accessibilityLabel(label)
    }
}

/// One day of the week: what is on it, and where its run can go.
struct PlanMoveRow: View {
    let day: PlanWeekDay
    /// The days of the week that may take it.
    let others: [PlanWeekDay]
    var isBusy = false
    let onMove: (_ from: String, _ to: String) -> Void
    @State private var isTarget = false

    private var canMove: Bool { day.canEdit && day.hasRun && !others.isEmpty }

    var body: some View {
        if canMove, !isBusy {
            // Dragged to another app, it is only a date.
            row.draggable(day.date)
                .dropDestination(for: String.self, action: drop, isTargeted: { isTarget = $0 })
        } else if day.canEdit, !isBusy {
            row.dropDestination(for: String.self, action: drop, isTargeted: { isTarget = $0 })
        } else {
            row
        }
    }

    /// Only a run of this week goes here.
    private func drop(_ dates: [String], _: CGPoint) -> Bool {
        guard let from = others.first(where: { $0.date == dates.first && $0.hasRun }) else { return false }
        onMove(from.date, day.date)
        return true
    }

    private var row: some View {
        SideBySide(alignment: .center) {
            VStack(alignment: .leading, spacing: FloodlitSpacing.xxSmall) {
                CheckInLine(
                    day.isToday ? PlanEditText.today(PlanDates.day(day.date)) : PlanDates.day(day.date), isQuiet: true)
                CheckInLine(day.words, weight: canMove ? .semiBold : .regular)
                if let note = day.note { CheckInLine(note, isQuiet: true) }
                if isTarget { CheckInLine(PlanEditText.moveHere, isQuiet: true) }
            }
            .accessibilityElement(children: .combine)
            if canMove { menu }
        }
        .padding(.horizontal, FloodlitSpacing.medium)
        .padding(.vertical, FloodlitSpacing.small)
        .frame(maxWidth: .infinity, minHeight: 56, alignment: .leading)
        .background(
            (isTarget ? FloodlitColors.accentContainer : FloodlitColors.control).color,
            in: RoundedRectangle(cornerRadius: FloodlitRadius.medium))
    }

    private var menu: some View {
        Menu {
            ForEach(others, id: \.date) { other in
                Button {
                    onMove(day.date, other.date)
                } label: {
                    Text(PlanDates.day(other.date))
                    Text(other.words)
                }
                .accessibilityIdentifier(PlanEditID.moveTo(other.date))
            }
        } label: {
            Text(PlanEditText.move)
                .font(StrideFont.body(TypeScale.medium, weight: .semiBold))
                .foregroundStyle((isBusy ? FloodlitColors.textMuted : FloodlitColors.action).color)
                .padding(.horizontal, FloodlitSpacing.medium)
                .frame(minWidth: Spacing.step10, minHeight: Spacing.step10)
                .contentShape(Rectangle())
                .hoverEffect(.highlight)
        }
        .disabled(isBusy)
        .accessibilityLabel(PlanEditText.moveSpoken(day.words, on: PlanDates.day(day.date)))
        .accessibilityIdentifier(PlanEditID.move(day.date))
    }
}

extension PlanWeekDay {
    var hasRun: Bool { sessions.contains { $0.state != .rest } }

    /// The day's runs in words, or that it is a rest day.
    var words: String {
        let runs = sessions.filter { $0.state != .rest }.map(\.title)
        return runs.isEmpty ? PlanPageText.restDay : runs.joined(separator: ", ")
    }
}
