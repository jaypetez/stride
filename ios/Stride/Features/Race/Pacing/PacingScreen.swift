import StrideEngine
import SwiftUI
import UniformTypeIdentifiers

/// Accessibility identifiers shared with the UI tests: Android's tags (`RaceTags`, docs/design/revamp/TESTTAGS.md).
enum PacingID {
    static let loading = "pacing.loading"
    static let error = "pacing.error"
    static let over = "pacing.over"
    static let target = "pacing.target"
    static let less = "pacing.target.less"
    static let more = "pacing.target.more"
    static let useGoal = "pacing.target.goal"
    static let useGoalConfirm = "pacing.target.goal.confirm"
    static let usePrediction = "pacing.target.prediction"
    static let even = "pacing.strategy.even"
    static let negative = "pacing.strategy.negative"
    static let chart = "pacing.course.chart"
    static let pickCourse = "pacing.course.import"
    static let removeCourse = "pacing.course.remove"
    static let courseProblem = "pacing.course.problem"
    static let weather = "pacing.weather"
    static let addWeather = "pacing.weather.add"
    static let removeWeather = "pacing.weather.remove"
    static let kilometres = "pacing.unit.km"
    static let miles = "pacing.unit.mi"
    static let splits = "pacing.splits"
    static let allSplits = "pacing.splits.all"
    static let ready = "pacing.save"
    static let band = "pacing.band"
    static let sharePicture = "pacing.share.image"
    static let shareText = "pacing.share.text"
}

/// Everything the pacing page can do.
struct PacingActions {
    var onRetry: () -> Void = {}
    var onOpenPlan: () -> Void = {}
    var onOpenRace: () -> Void = {}
    var onSave: (PacingEdit) -> Void = { _ in }
    /// Asks before racing at a goal that is too fast for now.
    var onAskGoal: () -> Void = {}
    var onPickCourse: () -> Void = {}
    var onCourse: (URL) -> Void = { _ in }
    var onRemoveCourse: () -> Void = {}
}

/// Race pacing in the app (IOS-142): the model over the open database, and a reload whenever a sync finishes, a
/// check-in changes or the day does.
struct PacingRoute: View {
    @Environment(\.planContext) private var context
    @Environment(AppNavigation.self) private var navigation: AppNavigation?
    @State private var model: PacingPageModel?

    var body: some View {
        PacingScreen(
            state: model?.state ?? .loading, saveFailed: model?.saveFailed == true,
            courseProblem: model?.courseProblem, isReadingCourse: model?.isReadingCourse == true,
            actions: PacingActions(
                onRetry: { [model] in Task { await model?.retry() } },
                onOpenPlan: { [navigation] in navigation?.open(NavigationTarget(destination: .plan)) },
                onOpenRace: { [navigation] in
                    navigation?.open(NavigationTarget(destination: .plan, path: [.race]))
                },
                onSave: { [model] edit in Task { await model?.save(edit) } },
                onCourse: { [model] file in Task { await model?.importCourse(file) } },
                onRemoveCourse: { [model] in Task { await model?.removeCourse() } })
        )
        .strideHaptic(.reject, trigger: model?.failures ?? 0)
        .onChange(of: model?.failures ?? 0) {
            AccessibilityNotification.Announcement(RaceWeekText.notSaved).post()
        }
        .task {
            let model = self.model ?? PacingPageModel(context: context)
            self.model = model
            await model.load()
        }
        .reloadsOnDataChange { [model] in await model?.load() }
    }
}

/// The time to race for and how to run it (Android `PacingScreen`): the target, the course, the weather, the splits and
/// the pace band. While training is stopped only the stop is there, and while a check-in holds race day only until
/// when: no target, no split and no band. It lays out the engine's text and does no maths (ADR 0012).
struct PacingScreen: View {
    let state: PacingState
    var saveFailed = false
    var courseProblem: String?
    var isReadingCourse = false
    var actions = PacingActions()

    @State private var isAskingGoal = false
    @State private var isPicking = false

    private var ahead: PacingPage.Ahead? { state.content?.ahead }

    var body: some View {
        FloodlitPage {
            PacingPageContent(
                state: state, saveFailed: saveFailed, courseProblem: courseProblem, isReadingCourse: isReadingCourse,
                actions: wired)
        }
        .navigationTitle(PacingText.title)
        .navigationBarTitleDisplayMode(.inline)
        .confirmationDialog(
            PacingText.confirmGoal(ahead?.goal.timeText ?? ""), isPresented: $isAskingGoal, titleVisibility: .visible,
            presenting: ahead
        ) { ahead in
            Button(PacingText.useGoal) { actions.onSave(.target(ahead.goal.timeSec)) }
                .accessibilityIdentifier(PacingID.useGoalConfirm)
            Button(PacingText.cancel, role: .cancel) {}
        } message: { ahead in
            Text(PacingText.confirmGoalMessage(ahead.goal.gapText ?? ahead.goal.ratingText))
        }
        // Apps disagree about GPX's type, so every file is offered and the engine's reader checks what is in it.
        .fileImporter(isPresented: $isPicking, allowedContentTypes: [.data]) { result in
            // A cancelled or failed picker changes nothing.
            guard case .success(let file) = result else { return }
            actions.onCourse(file)
        }
        .onChange(of: ahead == nil) { _, isGone in
            // Nothing of the race stays open over a stop.
            guard isGone else { return }
            isAskingGoal = false
            isPicking = false
        }
        .onChange(of: Self.warning(state)) { _, warning in
            if let warning { AccessibilityNotification.Announcement(warning).post() }
        }
        .onChange(of: courseProblem) { _, problem in
            if let problem {
                AccessibilityNotification.Announcement("\(PacingText.courseProblem). \(problem)").post()
            }
        }
    }

    private var wired: PacingActions {
        var actions = actions
        actions.onAskGoal = { isAskingGoal = true }
        actions.onPickCourse = { isPicking = true }
        return actions
    }

    /// What VoiceOver says when the page turns into a stop while it is open.
    static func warning(_ state: PacingState) -> String? {
        guard let content = state.content else { return nil }
        if content.isStopped { return PlanAdaptText.checkInStopTitle }
        return content.page.state.kind == .held ? RaceText.holdStopTitle : nil
    }
}

/// What the page shows for its state, without the scroll view.
struct PacingPageContent: View {
    let state: PacingState
    var saveFailed = false
    var courseProblem: String?
    var isReadingCourse = false
    var actions = PacingActions()

    var body: some View {
        switch state {
        case .loading:
            SkeletonScreen(label: RaceText.loading)
                .accessibilityIdentifier(PacingID.loading)
        case .failed:
            ErrorState(
                message: TodayText.loadErrorMessage, title: TodayText.loadErrorTitle, retryLabel: TodayText.tryAgain,
                onRetry: actions.onRetry
            )
            .accessibilityElement(children: .contain)
            .accessibilityIdentifier(PacingID.error)
        case .loaded(let content):
            VStack(alignment: .leading, spacing: FloodlitSpacing.large) {
                if content.isStopped {
                    SafetyStopHero(today: content.stop, messages: content.page.state.messages)
                        .accessibilityIdentifier(RaceID.stop)
                    if content.hasRace { CheckInLine(RaceText.kept, isQuiet: true) }
                } else {
                    page(content)
                }
            }
            .accessibilityElement(children: .contain)
            .accessibilityIdentifier(Route.racePacing.screenID)
        }
    }

    @ViewBuilder private func page(_ content: PacingContent) -> some View {
        let race = content.page.state
        switch race.kind {
        case .held:
            RaceHeldHero(hold: race.hold)
            CheckInLine(RaceText.kept, isQuiet: true)
        case .passed:
            EmptyState(
                title: RaceWeekText.overTitle, message: PacingText.over, icon: .brand(.flagCheckered),
                actionLabel: RaceWeekText.overAction, action: actions.onOpenRace
            )
            .accessibilityElement(children: .contain)
            .accessibilityIdentifier(PacingID.over)
        case .ahead, .none, .halted:
            if let ahead = content.ahead {
                if let hold = race.hold { RaceHoldNotice(hold: hold) }
                if saveFailed { RaceNotSaved() }
                PacingView(
                    ahead: ahead, courseProblem: courseProblem, isReadingCourse: isReadingCourse, actions: actions)
            } else {
                RaceNone(hasPlan: race.hasPlan, onOpenPlan: actions.onOpenPlan)
            }
        }
    }
}

/// The page before the race, in Android's order.
struct PacingView: View {
    let ahead: PacingPage.Ahead
    var courseProblem: String?
    var isReadingCourse = false
    var actions = PacingActions()

    /// The engine's id of the note that is on every page.
    private static let generalNote = "general"

    var body: some View {
        PacingHero(ahead: ahead, actions: actions)
        if let model = ahead.splits {
            // Too hot is already the hero's whole message, and leaves no target to warn about.
            let cautions = model.byEffort ? [] : model.notes.filter { $0.id != Self.generalNote }
            if !cautions.isEmpty {
                NoticeCard(
                    title: PacingText.headsUp, text: cautions.map(\.text).joined(separator: " "),
                    icon: .system("exclamationmark.triangle"))
            }
            if !model.byEffort {
                PacingStrategyCard(isNegative: ahead.negativeSplit, halves: model.halves?.text, onSave: actions.onSave)
            }
            PacingCourseCard(
                ahead: ahead, climb: model.course?.text, problem: courseProblem, isReading: isReadingCourse,
                actions: actions)
            PacingWeatherCard(ahead: ahead, heat: model.heat, onSave: actions.onSave)
            if !model.byEffort {
                PacingSplitsCard(ahead: ahead, splits: model.splits, onSave: actions.onSave)
            }
            if let band = ahead.band {
                PaceBandCard(band: band, text: model.bandText)
            }
            if let form = model.form { PacingFormCard(form: form) }
            CheckInLine(
                model.notes.first { $0.id == Self.generalNote }?.text ?? RaceWeekText.notMedical, isQuiet: true)
        }
    }
}

/// The time to race for, and the ways to change it.
struct PacingHero: View {
    let ahead: PacingPage.Ahead
    var actions = PacingActions()

    @State private var steps = 0

    var body: some View {
        let words = PacingHeroContent(ahead)
        Group {
            if words.canChange {
                StrideHero(
                    tag: PacingText.estimate, title: words.title, supporting: words.supporting,
                    number: words.number.map { HeroNumber(value: $0) },
                    content: { readyMark }, actions: { buttons })
            } else {
                StrideHero(
                    tone: words.tone, tag: PacingText.estimate, title: words.title, supporting: words.supporting)
            }
        }
        .strideHaptic(.tick, trigger: steps)
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier(PacingID.target)
    }

    @ViewBuilder private var readyMark: some View {
        if ahead.ready, ahead.splits != nil {
            HStack(spacing: FloodlitSpacing.small) {
                GlyphImage(.system("checkmark"), size: 14)
                Text(PacingText.ready)
                    .font(StrideFont.body(TypeScale.medium, weight: .semiBold))
            }
            .accessibilityElement(children: .combine)
        }
    }

    @ViewBuilder private var buttons: some View {
        HeroButton(PacingText.minusShort, isQuiet: true) { step(-1) }
            .accessibilityLabel(PacingText.minus)
            .accessibilityIdentifier(PacingID.less)
        HeroButton(PacingText.plusShort, isQuiet: true) { step(1) }
            .accessibilityLabel(PacingText.plus)
            .accessibilityIdentifier(PacingID.more)
        if let goal = ahead.toGoal {
            HeroButton(PacingText.useGoal, isQuiet: true) {
                if goal.ask { actions.onAskGoal() } else { actions.onSave(.target(goal.targetSec)) }
            }
            .accessibilityIdentifier(PacingID.useGoal)
        }
        if let likely = ahead.toPrediction {
            HeroButton(PacingText.usePrediction, isQuiet: true) { actions.onSave(.target(likely.targetSec)) }
                .accessibilityIdentifier(PacingID.usePrediction)
        }
    }

    private func step(_ minutes: Int) {
        steps += 1
        actions.onSave(.step(minutes: minutes, shownSec: ahead.splits?.goalSec))
    }
}

/// The hero's words.
struct PacingHeroContent: Equatable {
    let title: String
    let supporting: String
    var number: String?
    var tone: HeroTone = .go
    /// There is a time to change: not without one, nor when it is too hot to race for any.
    var canChange = false

    init(_ ahead: PacingPage.Ahead) {
        guard let model = ahead.splits else {
            title = PacingText.noTargetTitle
            // A time that cannot be paced can be changed back here.
            supporting = ahead.problem ?? PacingText.noTarget
            canChange = ahead.target != nil
            return
        }
        if model.byEffort {
            title = PacingText.tooHotTitle
            supporting = PacingText.tooHot
            tone = .stop
            return
        }
        title = PacingText.average(model.averagePaceText)
        supporting = [
            ahead.target.map { PacingText.pacedFor($0, goal: ahead.goal.timeText ?? "") },
            ahead.prediction.map { PacingText.predicted($0.rangeText) } ?? PacingText.noPrediction,
        ].compactMap { $0 }.joined(separator: " ")
        number = model.targetText
        canChange = true
    }
}
