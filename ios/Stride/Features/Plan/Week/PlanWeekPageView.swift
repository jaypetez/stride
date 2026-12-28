import StrideEngine
import SwiftUI

/// What the This week view does.
struct PlanWeekActions {
    var onWeek: (Int) -> Void = { _ in }
    var onUndo: () -> Void = {}
    var onCheckIn: () -> Void = {}
    var onSafety: () -> Void = {}
    var onMark: ((String, PlanMarkAction) -> Void)?
    var hold = CheckInHoldActions()
    /// Puts VoiceOver on the title of the week on show.
    var titleFocus: AccessibilityFocusState<Bool>.Binding?
}

extension View {
    /// Takes VoiceOver's focus when `focus` turns true.
    @ViewBuilder func voiceOverFocus(_ focus: AccessibilityFocusState<Bool>.Binding?) -> some View {
        if let focus { accessibilityFocused(focus) } else { self }
    }
}

/// Plan → This week (Android `PlanWeekPage`): how far the race is, then one week at a time, with a swipe, the arrows
/// or ⌘[ and ⌘] to the next. It lays out the engine's page and works nothing out (ADR 0012).
struct PlanWeekPageView: View {
    let saved: SavedPlan
    let page: PlanPage
    let weekNumber: Int
    /// A re-plan or an undo is running.
    var isBusy = false
    /// The outcome of the last re-plan, undo or mark, in words.
    var message: String?
    var actions = PlanWeekActions()
    /// The day picked in the agenda beside this page (iPad): its sessions stand here instead of the week's rows.
    var picked: PlanDayKey?

    private var shown: PlanPageWeek? { page.weeks.first { $0.week.weekNumber == weekNumber } ?? page.weeks.first }

    var body: some View {
        if let shown {
            VStack(alignment: .leading, spacing: FloodlitSpacing.large) {
                PlanHeroCard(hero: PlanHeroContent(page.hero, hasRace: saved.view.raceDate != nil))
                if shown.showsHold, let checkIn = saved.checkIn {
                    CheckInCards(checkIn: checkIn, canTakeBack: saved.canTakeBack, actions: actions.hold)
                }
                if let message {
                    FloodlitCard(title: message) {
                        if message == PlanSeasonText.createdChanged {
                            StrideButton(PlanSeasonText.see, kind: .text, action: actions.onSafety)
                                .accessibilityIdentifier(PlanSeasonID.safetyOpen)
                        }
                    }
                    .accessibilityElement(children: .contain)
                    .accessibilityIdentifier(PlanID.message)
                }
                if page.changes.news != nil || !page.changes.pending.isEmpty {
                    PlanNoticeCard(
                        changes: page.changes, canUndo: saved.adapt.canUndo && page.changes.mayUndo, isBusy: isBusy,
                        onUndo: actions.onUndo)
                }
                if let picked {
                    pickedDay(picked)
                } else {
                    PlanWeekCard(shown: shown, range: saved.weekRange, actions: actions)
                }
                RowGroup {
                    NavigationLink(value: Route.planEdit) {
                        LinkRowLabel(PlanEditText.title, subtitle: PlanEditText.openHint, icon: .brand(.calendar))
                    }
                    .buttonStyle(.floodlitPress)
                    .accessibilityIdentifier(PlanEditID.open)
                    LinkRow(PlanAdaptText.checkInOpen, icon: .system("heart.text.square"), action: actions.onCheckIn)
                        .accessibilityIdentifier(PlanID.checkInOpen)
                    NavigationLink(value: Self.coach) {
                        LinkRowLabel(PlanPageText.askCoach, icon: .system("bubble.left.and.bubble.right"))
                    }
                    .buttonStyle(.floodlitPress)
                    .accessibilityIdentifier(PlanID.coach)
                }
                if let caps = shown.caps {
                    PlanLimitsCard(caps: caps)
                }
            }
        }
    }

    /// The coach, about this plan once it can be (IOS-112).
    private static var coach: Route {
        let plan = Route.coach(plan: true)
        return plan.hasScreen ? plan : .coach()
    }

    /// The agenda's day with its steps and paces, and what a check-in changed on it.
    @ViewBuilder private func pickedDay(_ key: PlanDayKey) -> some View {
        if let week = saved.view.weeks.first(where: { $0.weekNumber == key.week }),
            let day = week.days.first(where: { $0.day == key.day })
        {
            PlanSelectedDay(
                week: week, day: day, paceUnit: saved.view.paceUnit, totals: shown?.week, held: held(on: day.date),
                canBeDone: page.canBeDone, onMark: actions.onMark, titleFocus: actions.titleFocus)
        }
    }

    private func held(on date: String?) -> [String] {
        guard let date else { return [] }
        let changes = page.weeks.flatMap { $0.held.filter { $0.key.hasPrefix("\(date).") } }
        return changes.sorted { $0.key < $1.key }.map { PlanPageText.held($0.value) }
    }
}

/// How far off the race is and what this part of the plan is for: the page's one hero.
struct PlanHeroCard: View {
    let hero: PlanHeroContent

    var body: some View {
        Group {
            // Without the link the hero has no actions at all: an empty row of them would leave a gap.
            if hero.opensRace {
                card {
                    NavigationLink(value: Route.race) { Text(PlanPageText.openRace) }
                        .buttonStyle(.floodlit(.heroQuiet))
                        .accessibilityIdentifier(PlanID.openRace)
                }
            } else {
                card { EmptyView() }
            }
        }
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier(PlanID.hero)
    }

    private func card(@ViewBuilder actions: () -> some View) -> some View {
        StrideHero(
            tone: hero.tone, tag: hero.tag, title: hero.title, supporting: hero.supporting,
            number: hero.number.map { HeroNumber(value: $0, unit: hero.unit, size: .metric) }, content: { EmptyView() },
            actions: actions)
    }
}

/// What changed the plan and why, with Undo, and what waits for another day. The days it changed open on demand.
struct PlanNoticeCard: View {
    let changes: PlanChanges
    let canUndo: Bool
    var isBusy = false
    var onUndo: () -> Void = {}
    @State private var isOpen = false

    var body: some View {
        FloodlitCard(title: title, subtitle: changes.news.map { PlanDates.day($0.date) }) {
            VStack(alignment: .leading, spacing: FloodlitSpacing.small) {
                lines(changes.news?.reasons ?? [])
                if isOpen {
                    ForEach(Array((changes.news?.changes ?? []).enumerated()), id: \.offset) { _, day in
                        PlanChangedDay(change: day)
                    }
                }
                if changes.news != nil, !changes.pending.isEmpty {
                    CheckInLine(PlanPageText.waiting, weight: .semiBold)
                        .accessibilityAddTraits(.isHeader)
                }
                lines(changes.pending)
            }
            if canUndo || hasDays {
                FlowRows(spacing: FloodlitSpacing.small) {
                    if canUndo, changes.news != nil {
                        StrideButton(PlanPageText.undo, kind: .text, action: onUndo)
                            .disabled(isBusy)
                            .accessibilityIdentifier(PlanID.noticeUndo)
                    }
                    if hasDays {
                        StrideButton(isOpen ? PlanPageText.hideDays : PlanPageText.showDays, kind: .text) {
                            isOpen.toggle()
                        }
                        .accessibilityIdentifier(PlanID.noticeDays)
                    }
                }
            }
        }
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier(PlanID.notice)
    }

    private var hasDays: Bool { changes.news?.changes.isEmpty == false }

    private var title: String {
        changes.news.map { PlanPageText.headline($0, isRebuilt: changes.rebuilt.contains($0.key)) }
            ?? PlanPageText.waiting
    }

    private func lines(_ sentences: [String]) -> some View {
        ForEach(sentences, id: \.self) { CheckInLine(PlanPageText.reason($0)) }
    }
}

/// One changed day: what it was, and what it is now.
struct PlanChangedDay: View {
    let change: PlanDayChange

    var body: some View {
        VStack(alignment: .leading, spacing: FloodlitSpacing.xxSmall) {
            CheckInLine(PlanDates.day(change.date), weight: .semiBold)
            CheckInLine(PlanPageText.before(change.before), isQuiet: true)
            CheckInLine(PlanPageText.now(change.after))
        }
        .accessibilityElement(children: .combine)
    }
}

/// How much hard running the week holds: the longest session at each pace it uses, and the long run, by their limits.
struct PlanLimitsCard: View {
    let caps: PlanCapsView

    private var easy: String? { caps.rows.first(where: \.easy)?.shareText }

    var body: some View {
        FloodlitCard(title: PlanPageText.limitsTitle, subtitle: easy.map(PlanPageText.limitsEasy)) {
            ForEach(Array(caps.rows.enumerated()), id: \.offset) { _, row in
                if !row.easy, let most = row.capKmText {
                    PlanLimitRow(row: row, most: most)
                }
            }
            MethodsLink(.caps)
        }
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier(PlanID.limits)
    }
}

private struct PlanLimitRow: View {
    let row: CapsRowView
    let most: String

    var body: some View {
        VStack(alignment: .leading, spacing: FloodlitSpacing.xSmall) {
            CheckInLine(row.letter.map(PlanPageText.zone) ?? PlanPageText.longRun, weight: .semiBold)
            CheckInLine(
                PlanPageText.limit(
                    row.kmText, most: most, status: PlanPageText.limitStatus(row.status ?? "under")),
                isQuiet: true)
            PlanTrack(fraction: row.fraction, mark: row.capFraction, color: planZoneColor(row.zoneIndex ?? 0))
        }
        .accessibilityElement(children: .combine)
    }
}
