import StrideEngine
import SwiftUI

/// Accessibility identifiers shared with the UI tests: Android's tags (docs/design/revamp/TESTTAGS.md). The page's own is
/// `Route.screenID`, there only once there is an answer to read.
enum SessionID {
    static let loading = "session.loading"
    static let error = "session.error"
    static let hero = "session.hero"
    static let stop = "session.stop"
    static let none = "session.none"
    static let openPlan = "session.plan"
    static let change = "session.change"
    static let run = "session.run"
    static let done = "session.done"
    static let skip = "session.skip"
    static let clear = "session.clear"
    static let watch = "session.watch"
    static let message = "session.message"
    static let steps = "session.steps"
    static let why = "session.why"
    static let coach = "session.coach"
}

/// Everything the session page can do, beside its links.
struct SessionActions {
    var onRetry: () -> Void = {}
    var onOpenPlan: () -> Void = {}
    var onMark: (PlanMarkAction) -> Void = { _ in }
    var onEdit: (SessionEditKind) -> Void = { _ in }
    var onUndo: () -> Void = {}
    /// Opens the check-in at a topic.
    var onCheckIn: (CheckInTopic) -> Void = { _ in }
}

/// One session of the plan in the app (IOS-122): the model over the open database, and a reload whenever a sync
/// finishes, a check-in changes or the day does.
struct SessionRoute: View {
    let date: String
    let index: Int

    @Environment(\.planContext) private var context
    @Environment(AppNavigation.self) private var navigation: AppNavigation?
    @State private var model: SessionPageModel?
    /// The check-in is the plan's, as on Today.
    @State private var plan = PlanModel(context: .live)

    var body: some View {
        SessionScreen(
            date: model?.date ?? date, state: model?.state ?? .loading, message: model?.message,
            notice: model?.change.notice, isUndoing: model?.change.isUndoing ?? false,
            actions: SessionActions(
                onRetry: { [model] in Task { await model?.retry() } },
                onOpenPlan: { [navigation] in
                    navigation?.open(NavigationTarget(destination: .plan))
                },
                onMark: { [model] action in Task { await model?.mark(action) } },
                onEdit: { [model] in model?.openEdit($0) },
                onUndo: { [model] in Task { await model?.undoEdit() } },
                onCheckIn: plan.holdActions.onCheckIn),
            context: context
        )
        .sheet(item: edit) { kind in
            if let model, let session = model.editing {
                SessionEditSheet(
                    kind: kind, model: session, change: model.change,
                    onMove: { day in Task { await model.previewMove(to: day) } },
                    onShorten: { minutes in Task { await model.previewShorter(minutes) } },
                    onApply: { Task { await model.applyEdit() } }, onClose: { model.closeEdit() })
            }
        }
        .strideHaptic(.confirm, trigger: model?.change.successes ?? 0)
        .strideHaptic(.reject, trigger: model?.change.failures ?? 0)
        .checkInSheet(plan)
        .strideHaptic(.confirm, trigger: model?.marks ?? 0)
        .strideHaptic(.reject, trigger: model?.failures ?? 0)
        .onChange(of: (model?.marks ?? 0) + (model?.failures ?? 0)) {
            if let message = model?.message { AccessibilityNotification.Announcement(message).post() }
        }
        .task {
            let model = self.model ?? SessionPageModel(date: date, index: index, context: context)
            self.model = model
            await model.load()
        }
        .reloadsOnDataChange { [model] in await model?.load() }
    }

    private var edit: Binding<SessionEditKind?> {
        Binding(get: { model?.edit }, set: { if $0 == nil { model?.closeEdit() } })
    }
}

/// The session page (Android `SessionScreen`): what to run, step by step, why, and what to do with it. While training is
/// stopped, only the stop. It lays out the engine's text and does no maths (ADR 0012).
struct SessionScreen: View {
    let date: String
    let state: SessionPageState
    var message: String?
    /// What came of moving or shortening it.
    var notice: PlanChangeNotice?
    var isUndoing = false
    var actions = SessionActions()
    var context: PlanContext = .preview

    var body: some View {
        FloodlitPage(subtitle: PlanDates.day(date)) {
            SessionPageContent(
                date: date, state: state, message: message, notice: notice, isUndoing: isUndoing, actions: actions,
                context: context)
        }
        .navigationTitle(SessionText.title)
        .navigationBarTitleDisplayMode(.inline)
        .onChange(of: isStopped) { _, stopped in
            if stopped { AccessibilityNotification.Announcement(PlanAdaptText.checkInStopTitle).post() }
        }
    }

    private var isStopped: Bool {
        if case .loaded(let content) = state { content.page.kind == .halted } else { false }
    }
}

/// What the page shows for its state, without the scroll view.
struct SessionPageContent: View {
    let date: String
    let state: SessionPageState
    var message: String?
    /// What came of moving or shortening it.
    var notice: PlanChangeNotice?
    var isUndoing = false
    var actions = SessionActions()
    var context: PlanContext = .preview

    var body: some View {
        switch state {
        case .loading:
            SkeletonScreen(label: SessionText.loading)
                .accessibilityIdentifier(SessionID.loading)
        case .failed:
            ErrorState(
                message: TodayText.loadErrorMessage, title: TodayText.loadErrorTitle, retryLabel: TodayText.tryAgain,
                onRetry: actions.onRetry
            )
            .accessibilityElement(children: .contain)
            .accessibilityIdentifier(SessionID.error)
        case .loaded(let content):
            VStack(alignment: .leading, spacing: FloodlitSpacing.large) {
                loaded(content)
            }
            .accessibilityElement(children: .contain)
            .accessibilityIdentifier(Route.session(date: date, index: 0).screenID)
        }
    }

    @ViewBuilder private func loaded(_ content: SessionContent) -> some View {
        switch content.page.kind {
        case .halted:
            SessionStop(page: content.page, today: content.stop, onCheckIn: actions.onCheckIn)
        case .waiting:
            StrideHero(tone: .calm, title: SessionText.waitingTitle, supporting: SessionText.waitingMessage)
        case .none:
            none(content.page)
        case .session:
            if let model = content.page.model {
                session(model, content)
            } else {
                none(content.page)
            }
        }
    }

    private func none(_ page: SessionPage) -> some View {
        EmptyState(
            title: SessionText.noneTitle, message: page.reason ?? SessionText.noneMessage,
            actionLabel: SessionText.openPlan, action: actions.onOpenPlan
        )
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier(SessionID.none)
    }

    @ViewBuilder private func session(_ model: SessionPage.Model, _ content: SessionContent) -> some View {
        SessionHero(hero: SessionHeroContent(model), actions: actions)
        if let notice {
            PlanChangeNoticeCard(notice: notice, isUndoing: isUndoing, onUndo: actions.onUndo)
        }
        if let message {
            FloodlitCard(title: message) {}
                .accessibilityIdentifier(SessionID.message)
        }
        SessionSecondActions(model: model, watch: content.watch, actions: actions, context: context)
        if !model.detail.steps.isEmpty {
            SessionStepsCard(steps: model.detail.steps)
        }
        // What a race is for would say how to start one the check-in rules out.
        if !model.isHeldRace {
            SessionWhyCard(purpose: model.detail.purpose, reason: model.reason.map(PlanPageText.reason))
        }
        RowGroup {
            NavigationLink(value: Self.coach(date)) {
                LinkRowLabel(
                    SessionText.coach, subtitle: SessionText.coachHint,
                    icon: .system("bubble.left.and.bubble.right"))
            }
            .buttonStyle(.floodlitPress)
            .accessibilityIdentifier(SessionID.coach)
        }
    }

    /// The coach, about this session once it can be (IOS-112).
    static func coach(_ date: String) -> Route {
        let session = Route.coach(sessionDate: date)
        return session.hasScreen ? session : .coach()
    }
}

/// Why training is stopped, in Today's own words and with its way to answer again, whatever day was asked for.
struct SessionStop: View {
    let page: SessionPage
    let today: TodayPage?
    var onCheckIn: (CheckInTopic) -> Void = { _ in }

    var body: some View {
        SafetyStopHero(today: today, messages: page.messages, onCheckIn: onCheckIn)
            .accessibilityIdentifier(SessionID.stop)
    }
}
