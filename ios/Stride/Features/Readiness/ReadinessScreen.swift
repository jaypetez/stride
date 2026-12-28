import StrideEngine
import SwiftUI

/// Accessibility identifiers shared with the UI tests: Android's tags (docs/design/revamp/TESTTAGS.md). The page's own is
/// `Route.screenID`, there only once there is an answer to read.
enum ReadinessID {
    static let loading = "readiness.loading"
    static let error = "readiness.error"
    static let hero = "readiness.hero"
    static let stop = "readiness.stop"
    static let change = "readiness.change"
    static let problem = "readiness.problem"
    static let how = "readiness.how"
    static let methods = "readiness.methods"

    static func signal(_ signal: ReadinessSignalModel.Signal) -> String { "readiness.signal.\(signal.rawValue)" }
}

/// Everything the readiness page can do, beside its links.
struct ReadinessActions {
    var onRetry: () -> Void = {}
    /// The three answers about energy, soreness and stress.
    var onFeel: (_ energy: Int, _ soreness: Int, _ stress: Int) -> Void = { _, _, _ in }
    var onRemoveFeel: () -> Void = {}
    /// Opens the check-in at a topic.
    var onCheckIn: (CheckInTopic) -> Void = { _ in }
}

/// Readiness in the app (IOS-123): the same day as Today, read again whenever a sync finishes, an answer changes or the
/// day does. The answers are saved by the plan's model, so the plan, the widget and the watch follow them.
struct ReadinessRoute: View {
    @State private var model = TodayModel.app()
    @State private var plan = PlanModel(context: .live)

    var body: some View {
        ReadinessScreen(
            state: model.state, problem: plan.adaptMessage, feelFailed: plan.checkIn.feelFailed,
            actions: ReadinessActions(
                onRetry: { [model] in Task { await model.retry() } },
                onFeel: { [plan] energy, soreness, stress in
                    Task { await plan.saveFeel(energy: energy, soreness: soreness, stress: stress) }
                },
                onRemoveFeel: { [plan] in Task { await plan.removeFeel() } },
                onCheckIn: plan.holdActions.onCheckIn)
        )
        .checkInSheet(plan)
        .task { await model.load() }
        .reloadsOnDataChange { [model] in await model.load() }
    }
}

/// Readiness (Android `ReadinessScreen`): the verdict, what it did to today's session, how the runner feels, each signal
/// against their own normal range, and how it is worked out. While training is stopped only the stop is there. It lays
/// out the engine's text and does no maths (ADR 0012).
struct ReadinessScreen: View {
    let state: TodayState
    /// What the last tap could not do, in words.
    var problem: String?
    var feelFailed = false
    var actions = ReadinessActions()

    var body: some View {
        FloodlitPage(subtitle: date.map { TodayDates.day($0) }) {
            ReadinessContent(state: state, problem: problem, feelFailed: feelFailed, actions: actions)
        }
        .navigationTitle(ReadinessText.title)
        .navigationBarTitleDisplayMode(.inline)
        .onChange(of: isStopped) { _, stopped in
            if stopped { AccessibilityNotification.Announcement(PlanAdaptText.checkInStopTitle).post() }
        }
    }

    private var date: String? {
        if case .loaded(let page) = state { page.report.answer.date } else { nil }
    }

    private var isStopped: Bool {
        if case .stop = ReadinessShown(state) { true } else { false }
    }
}

/// What the page shows. While training is stopped neither the verdict nor what it made of the session is there.
enum ReadinessShown {
    case loading
    case error
    case stop(TodayPage)
    case readiness(ReadinessScreenModel, page: TodayPage)

    init(_ state: TodayState) {
        switch state {
        case .loading: self = .loading
        case .failed: self = .error
        case .loaded(let page):
            if page.report.answer.kind == .halted {
                self = .stop(page)
            } else if let model = page.report.readiness {
                self = .readiness(model, page: page)
            } else {
                self = .error
            }
        }
    }
}

/// What the page shows for its state, without the scroll view.
struct ReadinessContent: View {
    let state: TodayState
    var problem: String?
    var feelFailed = false
    var actions = ReadinessActions()

    var body: some View {
        switch ReadinessShown(state) {
        case .loading:
            SkeletonScreen(label: ReadinessText.loading)
                .accessibilityIdentifier(ReadinessID.loading)
        case .error:
            error
        case .stop(let page):
            content {
                SafetyStopHero(today: page, messages: [], onCheckIn: actions.onCheckIn)
                    .accessibilityIdentifier(ReadinessID.stop)
            }
        case .readiness(let model, let page):
            content { readiness(model, on: page) }
        }
    }

    private func content<Parts: View>(@ViewBuilder _ parts: () -> Parts) -> some View {
        VStack(alignment: .leading, spacing: FloodlitSpacing.large) { parts() }
            .accessibilityElement(children: .contain)
            .accessibilityIdentifier(Route.readiness.screenID)
    }

    private var error: some View {
        ErrorState(
            message: TodayText.loadErrorMessage, title: TodayText.loadErrorTitle, retryLabel: TodayText.tryAgain,
            onRetry: actions.onRetry
        )
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier(ReadinessID.error)
    }

    /// On a day a check-in holds, the engine's headline says so first, whatever the signals say. The word and the sentence
    /// are those of Today's card, so the two never disagree.
    @ViewBuilder private func readiness(_ model: ReadinessScreenModel, on page: TodayPage) -> some View {
        let heading = ReadinessHeading(model, on: page.report)
        let isWaiting = model.waitingForToday
        StrideHero(
            tone: Self.tone(model.verdict), tag: TodayText.title,
            // Waiting is no verdict, so it is said in words and not set as a figure.
            title: isWaiting ? heading.title : heading.headline,
            supporting: isWaiting ? heading.headline : nil,
            number: isWaiting ? nil : heading.word.map { HeroNumber(value: $0, size: .metric) }
        )
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier(ReadinessID.hero)
        ReadinessChangeCard(change: model.change)
        if let problem {
            CheckInProblem(problem)
                .accessibilityIdentifier(ReadinessID.problem)
        }
        FeelCard(feel: page.feel, failed: feelFailed, onSave: actions.onFeel, onRemove: actions.onRemoveFeel)
        SectionHeader(ReadinessText.signals)
        ForEach(model.signals, id: \.id) { ReadinessSignalCard(signal: $0) }
        how
    }

    static func tone(_ verdict: ReadinessScreenModel.Verdict) -> HeroTone {
        switch verdict {
        case .ready: .go
        case .watch, .ease: .caution
        case .unknown: .calm
        }
    }

    private var how: some View {
        FloodlitCard(title: ReadinessText.how) {
            CheckInLine(ReadinessScreenModel.howItWorks)
            CheckInLine(ReadinessScreenModel.disclaimer, isQuiet: true)
            NavigationLink(value: Route.methods(anchor: "readiness")) {
                Text(ReadinessText.methods)
            }
            .buttonStyle(.floodlit(.text))
            // The button's own padding would indent it; its text lines up with the card's.
            .padding(.leading, -FloodlitSpacing.medium)
            .accessibilityIdentifier(ReadinessID.methods)
        }
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier(ReadinessID.how)
    }
}

/// What readiness, or another rule, did to today's session.
private struct ReadinessChangeCard: View {
    let change: SessionChange

    var body: some View {
        FloodlitCard(title: ReadinessText.changed) {
            if let planned = change.planned, !change.sentence.contains(planned) {
                Text(ReadinessText.was(planned))
                    .strikethrough()
                    .font(StrideFont.body(TypeScale.small))
                    .foregroundStyle(FloodlitColors.textMuted.color)
            }
            CheckInLine(change.sentence)
        }
        .accessibilityElement(children: .combine)
        .accessibilityIdentifier(ReadinessID.change)
    }
}

/// One signal: its lane, the runner's own normal range and what it says today, or what is missing. It opens the trend
/// when it has one.
private struct ReadinessSignalCard: View {
    let signal: ReadinessSignalModel

    var body: some View {
        if let metric = signal.id.metric {
            NavigationLink(value: Route.metric(id: metric.rawValue)) {
                card(opens: true)
            }
            .buttonStyle(.floodlitPress)
            .accessibilityHint(ReadinessText.seeTrend)
            .accessibilityIdentifier(ReadinessID.signal(signal.id))
        } else {
            card(opens: false)
                .accessibilityElement(children: .contain)
                .accessibilityIdentifier(ReadinessID.signal(signal.id))
        }
    }

    private func card(opens: Bool) -> some View {
        FloodlitCard {
            ReadinessLane(signal: signal, status: signal.word)
            if let normal = signal.normal {
                Text(ReadinessText.normal(normal))
                    .font(StrideFont.body(TypeScale.small, weight: .semiBold))
                    .foregroundStyle(FloodlitColors.textMuted.color)
            }
            CheckInLine(signal.sentence)
            if opens {
                Text(ReadinessText.seeTrend)
                    .font(StrideFont.body(TypeScale.small, weight: .semiBold))
                    .foregroundStyle(FloodlitColors.action.color)
                    .accessibilityHidden(true)
            }
        }
    }
}

#Preview("Error") {
    NavigationStack {
        ReadinessScreen(state: .failed)
    }
}
