import StrideEngine
import SwiftUI

/// A day of the plan: its week's number and its weekday (1 Monday ... 7 Sunday).
struct PlanDayKey: Hashable, Sendable {
    let week: Int
    let day: Int

    /// The day the agenda opens `week` on: today, else its first day; nil for a week the plan does not have.
    static func opening(in view: PlanView, week number: Int) -> PlanDayKey? {
        guard let week = view.weeks.first(where: { $0.weekNumber == number }),
            let day = week.days.first(where: \.isToday) ?? week.days.first
        else { return nil }
        return PlanDayKey(week: number, day: day.day)
    }
}

extension EnvironmentValues {
    /// Off in a picture: it is taken before the list has drawn the days it jumped to.
    @Entry var agendaOpensAtDay = true
}

/// The selected day beside the agenda: its week, phase and distance, then the day's lane with every session's steps and
/// paces. A session opens its page.
struct PlanSelectedDay: View {
    let week: PlanWeekView
    let day: PlanDayView
    let paceUnit: String
    /// The same week with its distance planned and done.
    var totals: PlanWeekModel?
    /// What a check-in changed on it, in words.
    var held: [String] = []
    /// Whether the session with this key may be marked done.
    var canBeDone: (String) -> Bool = { _ in true }
    var onMark: ((String, PlanMarkAction) -> Void)?
    var titleFocus: AccessibilityFocusState<Bool>.Binding?

    var body: some View {
        VStack(alignment: .leading, spacing: Spacing.step2) {
            Text(PlanAgendaWeekHeader.title(week))
                .font(StrideFont.body(TypeScale.large, weight: .bold))
                .foregroundStyle(BrandColors.text.color)
                .accessibilityAddTraits(.isHeader)
                .voiceOverFocus(titleFocus)
            if let totals {
                PlanWeekTotalsView(week: totals, alignment: .leading)
            }
            PlanDayLane(day: day, paceUnit: paceUnit, canBeDone: canBeDone, onMark: onMark)
            ForEach(held, id: \.self) { CheckInLine($0) }
        }
    }
}

/// A day as a row of the agenda. A list picks a row by the identity its loop gives it, so that is the selection's.
private struct AgendaDay: Identifiable {
    let id: PlanDayKey
    let day: PlanDayView

    static func all(of week: PlanWeekView) -> [AgendaDay] {
        week.days.map { AgendaDay(id: PlanDayKey(week: week.weekNumber, day: $0.day), day: $0) }
    }
}

/// The week agenda: each week's days as selectable rows under the week's header, opening at `opensAt`.
struct PlanAgendaList: View {
    let view: PlanView
    /// The day it scrolls to when it appears, also while none is selected.
    let opensAt: PlanDayKey?
    @Binding var selection: PlanDayKey?
    @Environment(\.agendaOpensAtDay) private var opensAtDay

    var body: some View {
        ScrollViewReader { proxy in
            List(selection: $selection) {
                ForEach(view.weeks, id: \.weekNumber) { week in
                    Section {
                        ForEach(AgendaDay.all(of: week)) { item in
                            let day = item.day
                            let key = item.id
                            PlanAgendaRow(day: day, isSelected: selection == key)
                                .tag(key)
                                .id(key)
                                // VoiceOver opens the day by this and not by a tap on the row's middle, which is under
                                // the sidebar.
                                .accessibilityAction { selection = key }
                                // The list does not select a row that is tapped, so the row does it itself.
                                .simultaneousGesture(
                                    TapGesture().onEnded {
                                        // Helper branch only.
                                        if !ProcessInfo.processInfo.arguments.contains("-AgendaNoGesture") {
                                            selection = key
                                        }
                                    }
                                )
                                .accessibilityIdentifier(PlanID.agendaDay(key))
                                .listRowBackground(FloodlitColors.background.color)
                        }
                    } header: {
                        PlanAgendaWeekHeader(week: week)
                    }
                }
            }
            .listStyle(.plain)
            .scrollContentBackground(.hidden)
            .background(FloodlitColors.background.color)
            // The selected row's fill: the raised surface, on which the rows' text keeps its contrast.
            .tint(FloodlitColors.surfaceRaised.color)
            .onAppear {
                if opensAtDay, let opensAt {
                    proxy.scrollTo(opensAt, anchor: .top)
                }
            }
        }
    }
}

/// A week's header in the agenda: its number (and "this week") and its phase.
struct PlanAgendaWeekHeader: View {
    let week: PlanWeekView

    /// "Week 6 · this week · Phase II", the header's words.
    static func title(_ week: PlanWeekView) -> String {
        let number = week.isCurrent ? PlanText.currentWeek(week.weekNumber) : PlanText.week(week.weekNumber)
        let phase = week.danielsPhase.map(PlanText.phaseDaniels) ?? PlanText.phase(week.phase)
        return "\(number) · \(phase)"
    }

    var body: some View {
        Text(Self.title(week))
            .font(StrideFont.body(TypeScale.small, weight: .semiBold))
            .foregroundStyle(FloodlitColors.text.color)
            .accessibilityAddTraits(.isHeader)
    }
}

/// One day in the agenda: the weekday and date (with the today marker), then each session's quality letter and
/// title, or "Rest". A selected row shows all its text in the body colour, which keeps its contrast on the fill.
struct PlanAgendaRow: View {
    let day: PlanDayView
    let isSelected: Bool

    private var secondary: Color {
        isSelected ? FloodlitColors.text.color : FloodlitColors.textMuted.color
    }

    var body: some View {
        HStack(alignment: .top, spacing: Spacing.step3) {
            VStack(alignment: .leading, spacing: Spacing.step1) {
                Text(day.date.map { PlanDates.weekday($0) } ?? PlanText.day(day.day))
                    .font(StrideFont.body(TypeScale.small, weight: day.isToday ? .bold : .semiBold))
                    .foregroundStyle(FloodlitColors.text.color)
                if let date = day.date {
                    Text(PlanDates.shortDate(date))
                        .font(StrideFont.body(TypeScale.small))
                        .foregroundStyle(secondary)
                }
                if day.isToday {
                    TodayMarker()
                }
            }
            .frame(minWidth: Spacing.step11, alignment: .leading)
            VStack(alignment: .leading, spacing: Spacing.step2) {
                let runs = day.sessions.filter { !$0.rest }
                if runs.isEmpty {
                    Text(PlanText.rest)
                        .font(StrideFont.body(TypeScale.small))
                        .foregroundStyle(secondary)
                }
                ForEach(runs, id: \.index) { session in
                    HStack(spacing: Spacing.step2) {
                        if let quality = session.quality {
                            ZoneBadge(letter: quality, zoneIndex: session.qualityZoneIndex)
                        }
                        Text(session.title)
                            .font(StrideFont.body(TypeScale.small, weight: .semiBold))
                            .foregroundStyle(FloodlitColors.text.color)
                            .fixedSize(horizontal: false, vertical: true)
                    }
                }
            }
            .frame(maxWidth: .infinity, alignment: .leading)
        }
        .padding(.vertical, Spacing.step2)
        .frame(minHeight: Spacing.step10)
        .contentShape(Rectangle())
        .accessibilityElement(children: .combine)
        // The list runs on under the iPad's sidebar and the row's element with it: its middle, where VoiceOver taps,
        // would be on the sidebar.
        .accessibilityActivationPoint(UnitPoint(x: 0.9, y: 0.5))
        .accessibilityHint("Shows the day's steps and paces")
        .accessibilityAddTraits(isSelected ? .isSelected : [])
    }
}
