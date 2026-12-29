import StrideEngine
import SwiftUI

/// The seven days before the race: the countdown, what is set for the day, each day's run and what to tick off.
struct RaceWeekView: View {
    let ahead: RaceWeekPage.Ahead
    var actions = RaceWeekActions()

    var body: some View {
        RaceWeekHero(ahead: ahead)
        RaceDetails(ahead: ahead, onPickTime: actions.onPickTime)
        ForEach(ahead.week.week.days) { day in
            RaceDayCard(ahead: ahead, day: day, onSave: actions.onSave, onEdit: actions.onEdit)
        }
        StrideButton(RaceWeekText.add, icon: .system("plus"), kind: .tonal) { actions.onEdit(nil) }
            .accessibilityIdentifier(RaceWeekID.add)
        CheckInLine(RaceWeekText.notMedical, isQuiet: true)
    }
}

/// The days left and how much is ticked off: the page's one hero.
struct RaceWeekHero: View {
    let ahead: RaceWeekPage.Ahead

    private var week: RaceWeekModel.Week { ahead.week.week }
    private var isEarly: Bool { week.phase == .before }

    var supporting: String {
        if isEarly, let first = week.days.first { return RaceWeekText.weekStarts(PlanDates.day(first.date)) }
        return PlanDates.dayWithYear(ahead.raceDate)
    }

    var body: some View {
        StrideHero(
            tag: isEarly ? RaceText.tag : RaceText.tagWeek, title: ahead.raceName, supporting: supporting,
            number: HeroNumber(
                value: "\(week.daysToRace)", unit: RaceText.daysUnit(week.daysToRace), spoken: ahead.countdownText)
        ) {
            VStack(alignment: .leading, spacing: FloodlitSpacing.small) {
                Text(RaceText.todoCount(week.doneCount, of: week.itemCount))
                    .font(StrideFont.body(TypeScale.medium, weight: .semiBold))
                // The words above say the same.
                ProgressView(value: Double(week.doneCount), total: Double(max(week.itemCount, 1)))
                    .tint(FloodlitColors.achievement.color)
                    .accessibilityHidden(true)
            }
        }
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier(RaceWeekID.week)
    }
}

/// The start time, and the time and the fuel the race is planned with. The last two lead to their pages once the app
/// has them.
struct RaceDetails: View {
    let ahead: RaceWeekPage.Ahead
    let onPickTime: () -> Void

    var body: some View {
        VStack(alignment: .leading, spacing: FloodlitSpacing.medium) {
            SectionHeader(RaceWeekText.details)
            RowGroup {
                LinkRow(
                    RaceWeekText.startTime, subtitle: RaceTimes.text(ahead.startTime) ?? RaceWeekText.set,
                    icon: .system("clock"), action: onPickTime
                )
                .accessibilityIdentifier(RaceWeekID.startTime)
                if let pacing = ahead.pacing {
                    row(
                        RaceWeekText.pace, RaceWeekText.pacingLine(pacing, target: ahead.target),
                        icon: .system("stopwatch"), route: BuiltPage.racePacing
                    )
                    .accessibilityIdentifier(RaceID.openPacing)
                }
                if let fuel = ahead.week.fuel {
                    row(
                        RaceWeekText.fuel, RaceWeekText.grams(fuel.targetG), icon: .system("bolt"),
                        route: BuiltPage.fuel
                    )
                    .accessibilityIdentifier(RaceID.openFuel)
                }
            }
        }
    }

    @ViewBuilder private func row(_ title: String, _ value: String, icon: StrideGlyph, route: Route?) -> some View {
        if let route {
            NavigationLink(value: route) { LinkRowLabel(title, subtitle: value, icon: icon) }
                .buttonStyle(.floodlitPress)
        } else {
            GroupItem {
                HStack(spacing: FloodlitSpacing.large) {
                    IconTile(icon: icon, tint: FloodlitColors.textMuted)
                    VStack(alignment: .leading, spacing: FloodlitSpacing.xxSmall) {
                        Text(title)
                            .font(StrideFont.body(TypeScale.medium, weight: .semiBold))
                        UnitText(value)
                            .font(StrideFont.body(TypeScale.small))
                            .foregroundStyle(FloodlitColors.textMuted.color)
                    }
                    .frame(maxWidth: .infinity, alignment: .leading)
                }
                .accessibilityElement(children: .combine)
            }
        }
    }
}

/// One day: the planned run, then what to tick off. A day with neither is left out.
struct RaceDayCard: View {
    let ahead: RaceWeekPage.Ahead
    let day: RaceWeekModel.Day
    var onSave: (RaceWeekEdit) -> Void = { _ in }
    /// Nil on race day itself: only ticks are left to make.
    var onEdit: ((RaceChecklistItem?) -> Void)?

    /// The day's runs as today's rules leave them; a day that is not known yet has none.
    private var sessions: [SessionModel] { ahead.sessions[day.date] ?? [] }

    static func title(_ day: RaceWeekModel.Day) -> String {
        let name = PlanDates.day(day.date)
        if day.isToday { return RaceWeekText.today(name) }
        return day.daysBefore == 0 ? RaceWeekText.raceDay(name) : name
    }

    private var planned: String? {
        guard !sessions.isEmpty else { return nil }
        return sessions.map { [$0.title, $0.totalsText].compactMap { $0 }.joined(separator: " · ") }
            .joined(separator: " + ")
    }

    var body: some View {
        if !sessions.isEmpty || !day.items.isEmpty {
            FloodlitCard(title: Self.title(day), subtitle: planned) {
                if day.isToday, let was = ahead.todayWas {
                    CheckInLine(RaceWeekText.changed(was))
                }
                ForEach(sessions, id: \.key) { session in
                    if ahead.explained.contains(session.key) {
                        CheckInLine(session.purpose, isQuiet: true)
                    }
                    ForEach(RaceWeekText.steps(session), id: \.self) { CheckInLine($0) }
                }
                ForEach(day.items) { row($0) }
            }
        }
    }

    private func row(_ item: RaceChecklistItem) -> some View {
        SideBySide(alignment: .center, spacing: FloodlitSpacing.small) {
            ChecklistRow(
                RaceWeekText.wording(item), supporting: item.overdue ? RaceWeekText.overdue : nil,
                isChecked: item.done
            ) { onSave(.tick(item: item.id, done: $0)) }
            .accessibilityIdentifier(RaceWeekID.item(item.id))
            if let onEdit {
                Button {
                    onEdit(item)
                } label: {
                    GlyphImage(.system("pencil"), size: 20)
                        .foregroundStyle(FloodlitColors.action.color)
                        .frame(minWidth: 44, minHeight: 44)
                }
                .buttonStyle(.floodlitPress)
                .accessibilityLabel(RaceWeekText.editItem(RaceWeekText.wording(item)))
                .accessibilityIdentifier(RaceWeekID.edit(item.id))
            }
        }
    }
}
