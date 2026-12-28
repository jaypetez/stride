import StrideEngine
import SwiftUI

/// The week on show with an arrow either side, its distance planned and done, and its seven days. A swipe turns the week
/// too, the way the arrows do, mirrored right to left.
struct PlanWeekCard: View {
    let shown: PlanPageWeek
    let range: ClosedRange<Int>
    let actions: PlanWeekActions
    @Environment(\.strideMotion) private var motion
    @Environment(\.layoutDirection) private var direction
    @State private var turns = 0

    /// How far a finger must go sideways to turn the week.
    private static let swipeDistance: CGFloat = 56

    private var week: PlanWeekModel { shown.week }

    var body: some View {
        VStack(alignment: .leading, spacing: FloodlitSpacing.small) {
            switcher
            days
                .id(week.weekNumber)
                .transition(.opacity)
        }
        .animation(motion.effects, value: week.weekNumber)
        .contentShape(Rectangle())
        // Not SwiftUI's own drag: that one would also open the session under the finger.
        .gesture(
            SidewaysDrag(onEnd: { across in
                guard abs(across) >= Self.swipeDistance else { return }
                turn((across < 0) == (direction == .leftToRight) ? 1 : -1)
            })
        )
        .strideHaptic(.tick, trigger: turns)
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier(PlanID.week(week.weekNumber))
    }

    private func turn(_ step: Int) {
        guard range.contains(week.weekNumber + step) else { return }
        turns += 1
        actions.onWeek(week.weekNumber + step)
    }

    private var switcher: some View {
        VStack(spacing: FloodlitSpacing.xSmall) {
            HStack(spacing: FloodlitSpacing.small) {
                arrow("chevron.backward", PlanPageText.previousWeek, by: -1, key: "[")
                    .accessibilityIdentifier(PlanID.previousWeek)
                VStack(spacing: FloodlitSpacing.xxSmall) {
                    Text(week.isCurrent ? PlanPageText.thisWeek : week.title)
                        .font(StrideFont.body(TypeScale.large, weight: .bold))
                        .foregroundStyle(FloodlitColors.text.color)
                    Text(PlanPageText.weekDates(PlanDates.shortDate(week.startDate), PlanDates.shortDate(week.endDate)))
                        .font(StrideFont.body(TypeScale.small))
                        .foregroundStyle(FloodlitColors.textMuted.color)
                }
                .frame(maxWidth: .infinity)
                .accessibilityElement(children: .combine)
                .accessibilityAddTraits(.isHeader)
                .voiceOverFocus(actions.titleFocus)
                arrow("chevron.forward", PlanPageText.nextWeek, by: 1, key: "]")
                    .accessibilityIdentifier(PlanID.nextWeek)
            }
            PlanWeekTotalsView(week: week)
        }
        .multilineTextAlignment(.center)
        .ownHeight()
    }

    private func arrow(_ symbol: String, _ label: String, by step: Int, key: KeyEquivalent) -> some View {
        let isEnabled = range.contains(week.weekNumber + step)
        return Button {
            turn(step)
        } label: {
            GlyphImage(.system(symbol), size: 18)
                .foregroundStyle((isEnabled ? FloodlitColors.action : FloodlitColors.textMuted).color)
                .frame(minWidth: Spacing.step10, minHeight: Spacing.step10)
                .contentShape(Rectangle())
                .hoverEffect(.highlight)
        }
        .buttonStyle(.plain)
        .disabled(!isEnabled)
        .keyboardShortcut(key, modifiers: .command)
        .accessibilityLabel(label)
    }

    private var days: some View {
        VStack(spacing: FloodlitSpacing.xSmall) {
            ForEach(week.days, id: \.date) { day in
                PlanDayRows(day: day, held: shown.held, onMark: actions.onMark)
            }
        }
    }
}

/// A week's distance planned and done, with a track once something is done.
struct PlanWeekTotalsView: View {
    let week: PlanWeekModel
    var alignment: Alignment = .center

    private var text: String {
        let totals = week.totals
        return totals.doneRuns > 0
            ? PlanPageText.done(totals.doneText, of: totals.plannedText)
            : PlanPageText.planned(totals.plannedText, runs: totals.plannedRuns, time: totals.plannedTimeText)
    }

    var body: some View {
        VStack(spacing: FloodlitSpacing.xSmall) {
            Text(UnitText.unbroken(text))
                .font(StrideFont.body(TypeScale.small))
                .foregroundStyle(FloodlitColors.text.color)
                .frame(maxWidth: .infinity, alignment: alignment)
                .accessibilityLabel(text)
                .accessibilityIdentifier(PlanID.weekTotals)
            if week.totals.doneRuns > 0 {
                PlanTrack(fraction: week.totals.doneFraction, color: ChartColors.form.color)
            }
        }
    }
}

extension PlanWeekDay {
    /// The matcher takes no race as done before its day (#1280), and one a check-in holds is not to be run (Android
    /// `canBeDone`): a run is matched by itself.
    func canBeDone(_ session: PlanWeekSession, change: HeldChange?) -> Bool {
        session.type != "race" || ((isPast || isToday) && change?.kind != .race)
    }
}

extension PlanPage {
    /// The same for the session with `key`, for the iPad's selected day.
    func canBeDone(_ key: String) -> Bool {
        for week in weeks {
            for day in week.week.days {
                if let session = day.sessions.first(where: { $0.key == key }) {
                    return day.canBeDone(session, change: week.held[key])
                }
            }
        }
        return true
    }
}

/// One day: its date, then each session with its shape, distance and status. A session opens its page; a rest day is a
/// quiet line. Today is filled and says so.
struct PlanDayRows: View {
    let day: PlanWeekDay
    let held: [String: HeldChange]
    var onMark: ((String, PlanMarkAction) -> Void)?

    private var runs: [PlanWeekSession] { day.sessions.filter { $0.state != .rest } }

    private var fill: Color {
        if day.isToday { return FloodlitColors.todayContainer.color }
        return runs.isEmpty ? .clear : FloodlitColors.surface.color
    }

    var body: some View {
        VStack(spacing: 0) {
            if runs.isEmpty {
                rest
            } else {
                ForEach(Array(runs.enumerated()), id: \.element.key) { place, session in
                    PlanSessionRow(
                        day: day, session: session, showsDate: place == 0, change: held[session.key], onMark: onMark)
                }
            }
        }
        .background(fill, in: RoundedRectangle(cornerRadius: FloodlitRadius.large))
    }

    private var rest: some View {
        HStack(alignment: .firstTextBaseline, spacing: FloodlitSpacing.medium) {
            PlanDateColumn(day: day)
            VStack(alignment: .leading, spacing: FloodlitSpacing.xxSmall) {
                PlanRowLine(PlanPageText.restDay, day: day)
                if day.isToday {
                    PlanRowLine(PlanPageText.today, day: day, weight: .bold)
                }
                if let change = day.sessions.first.flatMap({ held[$0.key] }) {
                    PlanRowLine(PlanPageText.held(change), day: day)
                }
                if let note = day.note {
                    PlanRowLine(note, day: day)
                }
            }
            .frame(maxWidth: .infinity, alignment: .leading)
        }
        .padding(.horizontal, FloodlitSpacing.medium)
        .padding(.vertical, FloodlitSpacing.small)
        .frame(minHeight: Spacing.step10)
        .accessibilityElement(children: .combine)
    }
}

/// A quiet line of a day's row. On today's fill every text has the full text colour, which keeps its contrast there.
private struct PlanRowLine: View {
    let text: String
    let day: PlanWeekDay
    let weight: BodyWeight

    init(_ text: String, day: PlanWeekDay, weight: BodyWeight = .regular) {
        self.text = text
        self.day = day
        self.weight = weight
    }

    var body: some View {
        Text(UnitText.unbroken(text))
            .font(StrideFont.body(TypeScale.small, weight: weight))
            .foregroundStyle((day.isToday ? FloodlitColors.text : FloodlitColors.textMuted).color)
            .multilineTextAlignment(.leading)
            .ownHeight()
            .accessibilityLabel(text)
    }
}

/// "Tue" over "24 Mar", read as the whole day.
private struct PlanDateColumn: View {
    let day: PlanWeekDay
    @ScaledMetric(relativeTo: .footnote) private var width: CGFloat = 52

    var body: some View {
        VStack(alignment: .leading, spacing: FloodlitSpacing.xxSmall) {
            PlanRowLine(PlanDates.weekday(day.date), day: day, weight: .semiBold)
            PlanRowLine(PlanDates.shortDate(day.date), day: day)
        }
        .frame(minWidth: min(width, 120), alignment: .leading)
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(PlanDates.day(day.date))
        .accessibilityAddTraits(.isStaticText)
    }
}

/// One session: a link to its page, and its marks beside it.
private struct PlanSessionRow: View {
    let day: PlanWeekDay
    let session: PlanWeekSession
    let showsDate: Bool
    let change: HeldChange?
    let onMark: ((String, PlanMarkAction) -> Void)?

    var body: some View {
        HStack(alignment: .top, spacing: 0) {
            NavigationLink(value: route) { label }
                .buttonStyle(.floodlitPress)
                .accessibilityHint(PlanPageText.openSession)
                .accessibilityIdentifier(PlanID.session(session.key))
            if let onMark {
                PlanSessionMenu(
                    title: session.title, date: day.date, key: session.key, status: status,
                    canBeDone: day.canBeDone(session, change: change)
                ) { action in
                    onMark(session.key, action)
                }
                .padding(.top, FloodlitSpacing.xSmall)
            }
        }
    }

    /// The session's place in its day is the end of its key, `<date>.<index>`.
    private var route: Route {
        .session(date: day.date, index: Int(session.key.split(separator: ".").last ?? "") ?? 0)
    }

    private var label: some View {
        SideBySide(spacing: FloodlitSpacing.medium) {
            if showsDate {
                PlanDateColumn(day: day)
            } else {
                PlanDateColumn(day: day).hidden()
            }
            VStack(alignment: .leading, spacing: FloodlitSpacing.xSmall) {
                Text(session.title)
                    .font(StrideFont.body(TypeScale.medium, weight: .semiBold))
                    .foregroundStyle(FloodlitColors.text.color)
                    .multilineTextAlignment(.leading)
                    .ownHeight()
                if let totals = session.totalsText {
                    PlanRowLine(totals, day: day)
                }
                state
                bars
                if let stop = session.stopText {
                    PlanRowLine(stop, day: day)
                }
                if let change {
                    PlanRowLine(PlanPageText.held(change), day: day)
                }
                if let note = day.note {
                    PlanRowLine(note, day: day)
                }
            }
            .frame(maxWidth: .infinity, alignment: .leading)
        }
        .padding(.leading, FloodlitSpacing.medium)
        .padding(.vertical, FloodlitSpacing.medium)
        .frame(minHeight: Spacing.step10)
        .contentShape(Rectangle())
        .accessibilityElement(children: .combine)
    }

    private var state: some View {
        HStack(spacing: FloodlitSpacing.xSmall) {
            PlanStatusGlyph(status: status)
                .frame(width: Spacing.step4, height: Spacing.step4)
                .accessibilityHidden(true)
            PlanRowLine(
                PlanPageText.state(session.state, isPast: day.isPast), day: day,
                weight: session.state == .today ? .bold : .semiBold)
        }
    }

    /// The session's shape, as long as its share of the week's longest one. The words beside it say the same.
    @ViewBuilder private var bars: some View {
        if !session.bars.isEmpty {
            GeometryReader { space in
                StepBars(
                    steps: session.bars.map { bar in
                        Stride.StepBar(
                            label: bar.zone, seconds: bar.width, intensity: bar.height,
                            color: bar.zoneIndex.flatMap { $0 > 0 ? ZoneBadge.colorToken(forZoneIndex: $0) : nil })
                    }, summary: session.title, height: space.size.height
                )
                .frame(width: space.size.width * min(max(session.lengthFraction, 0.12), 1))
            }
            .frame(height: 22)
            .accessibilityHidden(true)
        }
    }

    private var status: PlanSessionStatus {
        switch session.state {
        case .done: .completed
        case .partlyDone: .partial
        case .missed: .missed
        case .skipped: .skipped
        case .today, .planned, .rest: .pending
        }
    }
}
