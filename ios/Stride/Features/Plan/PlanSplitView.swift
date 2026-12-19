import StrideEngine
import SwiftUI

/// A day of the plan: its week's number and its weekday (1 Monday ... 7 Sunday).
struct PlanDayKey: Hashable, Sendable {
    let week: Int
    let day: Int

    /// The day the split opens on: today, else the first day of this week, else the plan's first day.
    static func opening(in view: PlanView) -> PlanDayKey? {
        for week in view.weeks {
            if let day = week.days.first(where: \.isToday) {
                return PlanDayKey(week: week.weekNumber, day: day.day)
            }
        }
        let current = view.currentWeekIndex.flatMap { view.weeks.indices.contains($0) ? view.weeks[$0] : nil }
        guard let week = current ?? view.weeks.first, let day = week.days.first else { return nil }
        return PlanDayKey(week: week.weekNumber, day: day.day)
    }
}

/// The saved plan on regular width (IOS-060): the week agenda on the left, a selectable list whose selection the
/// arrow keys move, and on the right the selected day's sessions with their steps, paces and marks, under the plan's
/// header and above the season strip, the caps and the pace ladder, which take the pane's width.
struct PlanSplitView: View {
    let view: PlanView
    var repairs: [String] = []
    var adapt: PlanAdaptBannerContent?
    var onMark: ((String, PlanMarkAction) -> Void)?
    var onDelete: () -> Void = {}
    /// The detail pane is wide enough for the caps and the pace ladder side by side.
    var sideBySide = false
    @State private var selection: PlanDayKey?

    private var selected: PlanDayKey? { selection ?? PlanDayKey.opening(in: view) }

    private var selectionBinding: Binding<PlanDayKey?> {
        Binding(get: { selected }, set: { selection = $0 })
    }

    /// The selected day and its week, when the plan has it.
    private var selectedDay: (week: PlanWeekView, day: PlanDayView)? {
        guard let key = selected, let week = view.weeks.first(where: { $0.weekNumber == key.week }),
            let day = week.days.first(where: { $0.day == key.day })
        else { return nil }
        return (week, day)
    }

    var body: some View {
        HStack(spacing: 0) {
            PlanAgendaList(view: view, selection: selectionBinding)
                .frame(width: WideLayout.listWidth)
            Divider()
            detail
                .frame(maxWidth: .infinity, maxHeight: .infinity)
        }
    }

    private var detail: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: Spacing.step4) {
                PlanHeaderCard(view: view, repairs: repairs)
                if let adapt {
                    PlanAdaptBannerCard(content: adapt)
                }
                if let shown = selectedDay {
                    PlanSelectedDay(week: shown.week, day: shown.day, paceUnit: view.paceUnit, onMark: onMark)
                }
                SeasonStripCard(view: view)
                // The caps and the ladder side by side when the pane has room for both, else one above the other.
                if sideBySide {
                    HStack(alignment: .top, spacing: Spacing.step4) { capsAndLadder }
                } else {
                    capsAndLadder
                }
                Button(action: onDelete) {
                    Text(PlanText.delete)
                        .frame(maxWidth: .infinity)
                }
                .buttonStyle(.strideOutlined)
                .accessibilityIdentifier(PlanID.deleteBottom)
            }
            .padding(Spacing.step5)
            .frame(maxWidth: WideLayout.maxContentWidth, alignment: .leading)
            .frame(maxWidth: .infinity)
        }
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier(PlanID.detail)
    }

    @ViewBuilder private var capsAndLadder: some View {
        if let caps = view.caps {
            CapsCard(caps: caps)
        }
        if let ladder = view.ladder {
            PaceLadderCard(ladder: ladder)
        }
    }
}

/// The selected day beside the agenda: its week and phase, then the day's lane with every session's steps and paces.
struct PlanSelectedDay: View {
    let week: PlanWeekView
    let day: PlanDayView
    let paceUnit: String
    var onMark: ((String, PlanMarkAction) -> Void)?

    var body: some View {
        VStack(alignment: .leading, spacing: Spacing.step2) {
            Text(PlanAgendaWeekHeader.title(week))
                .font(StrideFont.body(TypeScale.large, weight: .bold))
                .foregroundStyle(BrandColors.text.color)
                .accessibilityAddTraits(.isHeader)
            PlanDayLane(day: day, paceUnit: paceUnit, onMark: onMark)
        }
    }
}

/// The week agenda: each week's days as selectable rows under the week's header, opening at the selected day.
struct PlanAgendaList: View {
    let view: PlanView
    @Binding var selection: PlanDayKey?

    var body: some View {
        ScrollViewReader { proxy in
            List(selection: $selection) {
                ForEach(view.weeks, id: \.weekNumber) { week in
                    Section {
                        ForEach(week.days, id: \.day) { day in
                            let key = PlanDayKey(week: week.weekNumber, day: day.day)
                            PlanAgendaRow(day: day, isSelected: selection == key)
                                .tag(key as PlanDayKey?)
                                .id(key)
                                .listRowBackground(BrandColors.background.color)
                        }
                    } header: {
                        PlanAgendaWeekHeader(week: week)
                    }
                }
            }
            .listStyle(.plain)
            .scrollContentBackground(.hidden)
            // The selected row's fill: the raised surface, on which the rows' text keeps its contrast.
            .tint(BrandColors.surfaceRaised.color)
            .onAppear {
                if let selection {
                    proxy.scrollTo(selection, anchor: .top)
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
            .foregroundStyle(BrandColors.text.color)
            .accessibilityAddTraits(.isHeader)
    }
}

/// One day in the agenda: the weekday and date (with the today marker), then each session's quality letter and
/// title, or "Rest". A selected row shows all its text in the body colour, which keeps its contrast on the fill.
struct PlanAgendaRow: View {
    let day: PlanDayView
    let isSelected: Bool

    private var secondary: Color {
        isSelected ? BrandColors.text.color : BrandColors.textMuted.color
    }

    var body: some View {
        HStack(alignment: .top, spacing: Spacing.step3) {
            VStack(alignment: .leading, spacing: Spacing.step1) {
                Text(day.date.map { PlanDates.weekday($0) } ?? PlanText.day(day.day))
                    .font(StrideFont.body(TypeScale.small, weight: day.isToday ? .bold : .semiBold))
                    .foregroundStyle(BrandColors.text.color)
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
                            .foregroundStyle(BrandColors.text.color)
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
        .accessibilityHint("Shows the day's steps and paces")
        .accessibilityAddTraits(isSelected ? .isSelected : [])
    }
}
