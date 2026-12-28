import StrideEngine
import SwiftUI

/// Accessibility identifiers shared with the UI tests: Android's tags (docs/design/revamp/TESTTAGS.md).
enum TodayID {
    static let screen = Route.today.screenID
    /// The content, only once there is an answer to read.
    static let ready = "today.ready"
    static let loading = "today.loading"
    static let empty = "today.empty"
    static let error = "today.error"
    static let session = "today.session"
    static let openSession = "today.session.open"
    static let openRun = "today.session.run"
    static let change = "today.session.change"
    static let replacedYes = "today.replaced.yes"
    static let replacedNo = "today.replaced.no"
    static let adjust = "today.adjust"
    static let adjustSheet = "today.adjust.sheet"
    static let adjustSession = "today.adjust.session"
    static let adjustCheckIn = "today.adjust.checkin"
    static let adjustPlan = "today.adjust.plan"
    static let adjustClose = "today.adjust.close"
    static let plan = "today.plan"
    static let readiness = "today.readiness"
    static let checkIn = "today.checkin"
    static let feel = "today.feel"
    static let feelChange = "today.feel.change"
    static let feelRemove = "today.feel.remove"
    static let coach = "today.coach"
    static let askCoach = "today.coach.ask"
    static let week = "today.week"
    static let lastRun = "today.lastrun"
    static let syncing = "today.sync"
    static let syncFailed = "today.sync.failed"
    static let problem = "today.problem"

    static func readiness(_ signal: ReadinessSignalModel.Signal) -> String { "\(readiness).\(signal.rawValue)" }
    static func body(_ tile: String) -> String { "today.body.\(tile)" }
}

/// Everything Today can do, beside its links.
struct TodayActions {
    /// Opens a page from the "Adjust" sheet, which has no stack of its own, and from a tile.
    var onOpen: (Route) -> Void = { _ in }
    var onRetry: () -> Void = {}
    /// Pull to refresh; it ends when the page is new.
    var onRefresh: @MainActor () async -> Void = {}
    /// The empty state's "Sync now"; nil without sync (the unit-test host).
    var onSyncNow: (() -> Void)?
    var onOpenPlan: () -> Void = {}
    /// Whether today's run replaced the session.
    var onReplaced: (Bool) -> Void = { _ in }
    var hold = CheckInHoldActions()
    /// The three answers about energy, soreness and stress.
    var onFeel: (_ energy: Int, _ soreness: Int, _ stress: Int) -> Void = { _, _, _ in }
}

/// Today in the app (IOS-120): the model over the open database, the sync controller for pull-to-refresh and
/// "Sync now", and a reload whenever a sync finishes, a check-in changes or the day does. The check-in opens here, with
/// or without a plan (#1134).
struct TodayRoute: View {
    @Environment(SyncController.self) private var sync: SyncController?
    @Environment(AppNavigation.self) private var navigation: AppNavigation?
    @State private var model = TodayModel.app()
    /// The check-in, the hold's buttons and the marks are the plan's.
    @State private var plan = PlanModel(context: .live)

    var body: some View {
        TodayScreen(
            state: model.state, sync: sync?.progress ?? .idle, problem: plan.adaptMessage,
            feelFailed: plan.checkIn.feelFailed,
            actions: TodayActions(
                onOpen: { [navigation] route in navigation?.push(route, on: .today) },
                onRetry: { [model] in Task { await model.retry() } }, onRefresh: refresh, onSyncNow: syncNow,
                onOpenPlan: { [navigation] in navigation?.selected = .plan }, onReplaced: replaced,
                hold: plan.holdActions, onFeel: saveFeel)
        )
        .checkInSheet(plan)
        .onChange(of: plan.checkInRevision) { [model] in Task { await model.load() } }
        .task { await model.load() }
        .reloadsOnDataChange { [model] in await model.load() }
    }

    /// Syncs, then shows what the sync stored.
    private func refresh() async {
        if let sync {
            await sync.syncNow()
        }
        await model.load()
    }

    private var syncNow: (() -> Void)? {
        guard let sync else { return nil }
        return { Task { await sync.syncNow() } }
    }

    private func saveFeel(energy: Int, soreness: Int, stress: Int) {
        Task { [plan] in await plan.saveFeel(energy: energy, soreness: soreness, stress: stress) }
    }

    /// Marks the session done, or keeps it and does not ask about that run again.
    private func replaced(_ did: Bool) {
        guard case .loaded(let page) = model.state, let session = page.report.answer.session else { return }
        let key = "\(page.report.answer.date).\(session.index)"
        let run = page.report.beside.lastRun?.activityId
        Task { [model, plan] in
            if did {
                await plan.mark(key, action: .done)
                await model.load()
            } else if let run {
                await model.stillToDo(after: run)
            }
        }
    }
}

extension SyncController {
    /// When the last sync succeeded, as a date.
    var lastSyncDate: Date? { lastSyncEpochSec.map { Date(timeIntervalSince1970: TimeInterval($0)) } }
}

/// Today (Android `TodayScreen`): one hero with the day's single answer, then what the body says, the ways to say that
/// something is off, the week, the last run and last night's readings. While training is stopped only the stop is
/// shown. It lays out the engine's text and does no maths (ADR 0012).
struct TodayScreen: View {
    let state: TodayState
    var sync: SyncProgress = .idle
    /// What the last tap could not do, in words.
    var problem: String?
    /// The answers about energy could not be saved.
    var feelFailed = false
    var actions = TodayActions()

    @Environment(\.horizontalSizeClass) private var sizeClass
    @Environment(\.dynamicTypeSize) private var dynamicTypeSize
    @State private var isAdjusting = false
    /// What was picked on the sheet; done once it is gone, for two sheets cannot be open at once.
    @State private var choice: TodayAdjustSheet.Choice?

    var body: some View {
        GeometryReader { geometry in
            let isWide =
                WideLayout.splits(sizeClass, width: geometry.size.width) && !dynamicTypeSize.isAccessibilitySize
            FloodlitPage(
                subtitle: page.map { Self.subtitle($0.report, isShort: dynamicTypeSize.isAccessibilitySize) },
                maxWidth: isWide ? WideLayout.maxContentWidth : 720
            ) {
                TodayContent(
                    state: state, sync: sync, problem: problem, feelFailed: feelFailed, actions: actions,
                    isWide: isWide,
                    onAdjust: { isAdjusting = true }
                )
            }
            // On the scroll view: around the content SwiftUI makes one container of this and ``TodayID/ready``, and
            // only this name is left.
            .accessibilityIdentifier(TodayID.screen)
            // On the page and not around the sheet, which would take it over and start a sync when pulled.
            .refreshable { [refresh = actions.onRefresh] in await refresh() }
        }
        .background(FloodlitColors.background.color.ignoresSafeArea())
        .navigationTitle(TodayText.title)
        // At the accessibility sizes the large title leaves too little for the answer.
        .navigationBarTitleDisplayMode(dynamicTypeSize.isAccessibilitySize ? .inline : .automatic)
        .toolbar {
            if let page, page.report.answer.kind != .halted, !page.report.beside.isEmpty {
                ToolbarItem(placement: .topBarTrailing) {
                    NavigationLink(value: Self.coach(page.report)) {
                        Label(TodayText.askCoach, systemImage: "bubble.left.and.bubble.right")
                    }
                    .accessibilityIdentifier(TodayID.coach)
                }
            }
        }
        .sheet(isPresented: $isAdjusting, onDismiss: choose) {
            TodayAdjustSheet(
                session: page?.report.answer.session.flatMap {
                    BuiltPage.session(date: page?.report.answer.date ?? "", index: $0.index)
                },
                onChoose: {
                    choice = $0
                    isAdjusting = false
                },
                onClose: { isAdjusting = false })
        }
        // A stop closes the sheet, whose choices are about a session that is no longer there.
        .onChange(of: page?.report.answer.kind) { _, kind in
            if kind == .halted, let page {
                isAdjusting = false
                AccessibilityNotification.Announcement(TodayHeroContent(page).title).post()
            }
        }
    }

    private var page: TodayPage? {
        if case .loaded(let page) = state { page } else { nil }
    }

    private func choose() {
        defer { choice = nil }
        switch choice {
        case .page(let route): actions.onOpen(route)
        case .checkIn: actions.hold.onCheckIn(.illness)
        case .plan: actions.onOpenPlan()
        case nil: break
        }
    }

    /// "Thu 24 Dec · Week 9 of 17 · 66 days to race". Short: only the date fits, and the week card says the rest.
    static func subtitle(_ report: DayReport, isShort: Bool) -> String {
        let day = TodayDates.day(report.answer.date)
        guard !isShort, report.answer.kind != .halted else { return day }
        let week = report.week.weekNumber.flatMap { number in
            report.week.weekCount.map { TodayText.week(number, of: $0) }
        }
        return [day, week, race(report)].compactMap { $0 }.joined(separator: " · ")
    }

    /// The countdown. The engine gives none for a race a check-in holds, whose day is not called race day.
    static func race(_ report: DayReport) -> String? {
        if report.answer.kind == .halted { return nil }
        if report.beside.raceHeldToday { return TodayText.noRacing }
        return report.beside.race.map { $0.daysToGo == 0 ? TodayText.raceDay : TodayText.daysToRace($0.daysToGo) }
    }

    /// The coach, about today's session once it can be (IOS-112).
    static func coach(_ report: DayReport) -> Route {
        let session = Route.coach(sessionDate: report.answer.date)
        return report.answer.session != nil && session.hasScreen ? session : .coach()
    }
}

/// What Today shows for its state, without the scroll view. On a wide iPad window the hero and the week sit beside the
/// rest.
struct TodayContent: View {
    let state: TodayState
    var sync: SyncProgress = .idle
    var problem: String?
    var feelFailed = false
    var actions = TodayActions()
    var isWide = false
    var onAdjust: () -> Void = {}

    @Environment(\.dynamicTypeSize) private var dynamicTypeSize

    var body: some View {
        VStack(alignment: .leading, spacing: FloodlitSpacing.large) {
            if let problem {
                FloodlitCard(title: problem) {}
                    .accessibilityIdentifier(TodayID.problem)
            }
            switch state {
            case .loading:
                SkeletonScreen(label: TodayText.loading)
                    .accessibilityIdentifier(TodayID.loading)
            case .failed:
                ErrorState(
                    message: TodayText.loadErrorMessage, title: TodayText.loadErrorTitle,
                    retryLabel: TodayText.tryAgain, onRetry: actions.onRetry
                )
                .accessibilityElement(children: .contain)
                .accessibilityIdentifier(TodayID.error)
            case .loaded(let page):
                loaded(page)
                    .accessibilityElement(children: .contain)
                    .accessibilityIdentifier(TodayID.ready)
            }
        }
    }

    @ViewBuilder private func loaded(_ page: TodayPage) -> some View {
        let report = page.report
        if report.answer.kind == .halted {
            VStack(alignment: .leading, spacing: FloodlitSpacing.large) {
                hero(page)
                hold(page)
            }
            .frame(maxWidth: 720)
            .frame(maxWidth: .infinity)
        } else if report.beside.isEmpty {
            VStack(alignment: .leading, spacing: FloodlitSpacing.large) {
                TodaySyncLine(progress: sync)
                hold(page)
                EmptyState(
                    title: TodayText.emptyTitle, message: TodayText.emptyMessage,
                    actionLabel: actions.onSyncNow == nil ? nil : TodayText.syncNow, action: actions.onSyncNow ?? {}
                )
                .accessibilityElement(children: .contain)
                .accessibilityIdentifier(TodayID.empty)
            }
        } else if isWide {
            VStack(alignment: .leading, spacing: FloodlitSpacing.large) {
                TodaySyncLine(progress: sync)
                HStack(alignment: .top, spacing: FloodlitSpacing.large) {
                    VStack(alignment: .leading, spacing: FloodlitSpacing.large) {
                        hero(page)
                        hold(page)
                        week(report)
                    }
                    .frame(maxWidth: .infinity)
                    VStack(alignment: .leading, spacing: FloodlitSpacing.large) {
                        signals(page)
                        latest(report)
                    }
                    .frame(maxWidth: .infinity)
                }
            }
        } else {
            VStack(alignment: .leading, spacing: FloodlitSpacing.large) {
                TodaySyncLine(progress: sync)
                hero(page)
                hold(page)
                signals(page)
                week(report)
                latest(report)
            }
        }
    }

    private func hero(_ page: TodayPage) -> some View {
        TodayHero(hero: TodayHeroContent(page), actions: actions, onAdjust: onAdjust)
    }

    /// The check-ins that still count: what is paused, why, since when and how it ends. One that cannot be read is the
    /// hero itself, which also says when to call for help.
    private func hold(_ page: TodayPage) -> some View {
        CheckInCards(
            checkIn: page.report.checkIn, canTakeBack: page.canTakeBack, actions: actions.hold,
            underStop: page.report.answer.kind == .halted)
    }

    /// Readiness, then how the runner feels: three taps, or the check-in; and the coach.
    @ViewBuilder private func signals(_ page: TodayPage) -> some View {
        let report = page.report
        if let readiness = report.readiness {
            TodayReadinessCard(model: readiness)
        }
        FeelCard(feel: page.feel, failed: feelFailed, onSave: actions.onFeel)
        SideBySide {
            ActionTile(
                TodayText.checkIn, subtitle: TodayText.checkInHint, icon: .brand(.thermometer)
            ) { actions.hold.onCheckIn(.illness) }
            .accessibilityIdentifier(TodayID.checkIn)
            ActionTile(
                TodayText.askCoach, subtitle: TodayText.askCoachHint, icon: .system("bubble.left.and.bubble.right")
            ) { actions.onOpen(TodayScreen.coach(report)) }
            .accessibilityIdentifier(TodayID.askCoach)
        }
    }

    private func week(_ report: DayReport) -> some View {
        // The line under the title has the countdown until the text is too large for it.
        TodayWeekCard(
            week: report.week, race: dynamicTypeSize.isAccessibilitySize ? TodayScreen.race(report) : nil)
    }

    @ViewBuilder private func latest(_ report: DayReport) -> some View {
        if let run = report.beside.lastRun {
            VStack(alignment: .leading, spacing: FloodlitSpacing.small) {
                SectionHeader(TodayText.lastRun)
                TodayLastRunCard(run: run)
            }
        }
        VStack(alignment: .leading, spacing: FloodlitSpacing.small) {
            SectionHeader(TodayText.body(TodayDates.day(report.answer.date)))
            TodayBodyTiles(readings: TodayReading.all(report.beside))
        }
    }
}

#Preview("Error") {
    NavigationStack {
        TodayScreen(state: .failed)
    }
}
