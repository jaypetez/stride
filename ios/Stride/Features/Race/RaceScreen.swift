import StrideEngine
import SwiftUI

/// Accessibility identifiers shared with the UI tests: Android's tags (`RaceTags`, docs/design/revamp/TESTTAGS.md). The
/// page's own is `Route.screenID`, there only once there is an answer to read.
enum RaceID {
    static let loading = "race.loading"
    static let error = "race.error"
    static let hero = "race.hero"
    static let prediction = "race.prediction"
    static let goal = "race.goal"
    static let checklist = "race.checklist"
    static let stop = "race.stop"
    static let holdStop = "race.hold.stop"
    static let holdNotice = "race.hold.notice"
    static let createPlan = "race.createPlan"
    static let openPacing = "race.open.pacing"
    static let openFuel = "race.open.fuel"
    static let openDay = "race.open.day"
    static let nextGoal = "race.nextGoal"
    static let over = "race.over"

    static func todo(_ id: String) -> String { "race.todo.\(id)" }
}

/// Everything the race page can do, beside its links.
struct RaceActions {
    var onRetry: () -> Void = {}
    /// Opens the Plan tab at its root: where a plan is made, read and changed.
    var onOpenPlan: () -> Void = {}
}

/// The goal race in the app (IOS-141): the model over the open database, and a reload whenever a sync finishes, a
/// check-in changes or the day does.
struct RaceRoute: View {
    @Environment(\.planContext) private var context
    @Environment(AppNavigation.self) private var navigation: AppNavigation?
    @State private var model: RacePageModel?

    var body: some View {
        RaceScreen(
            state: model?.state ?? .loading,
            actions: RaceActions(
                onRetry: { [model] in Task { await model?.retry() } },
                onOpenPlan: { [navigation] in
                    navigation?.open(NavigationTarget(destination: .plan))
                })
        )
        .task {
            let model = self.model ?? RacePageModel(context: context)
            self.model = model
            await model.load()
        }
        .reloadsOnDataChange { [model] in await model?.load() }
    }
}

/// The race page (Android `RaceScreen`): how far off the race is, what the runner could finish in, their goal against
/// it, what the build has done and what still needs doing. While training is stopped, only the stop; while a check-in
/// holds race day, only until when. It lays out the engine's text and does no maths (ADR 0012).
struct RaceScreen: View {
    let state: RacePageState
    var actions = RaceActions()

    var body: some View {
        FloodlitPage {
            RacePageContent(state: state, actions: actions)
        }
        .navigationTitle(RaceText.title)
        .navigationBarTitleDisplayMode(.inline)
        .onChange(of: Self.warning(state)) { _, warning in
            if let warning { AccessibilityNotification.Announcement(warning).post() }
        }
    }

    /// What VoiceOver says when the page turns into a stop while it is open.
    static func warning(_ state: RacePageState) -> String? {
        guard case .loaded(let content) = state else { return nil }
        if content.isStopped { return PlanAdaptText.checkInStopTitle }
        return content.page.kind == .held ? RaceText.holdStopTitle : nil
    }
}

/// What the page shows for its state, without the scroll view.
struct RacePageContent: View {
    let state: RacePageState
    var actions = RaceActions()

    var body: some View {
        switch state {
        case .loading:
            SkeletonScreen(label: RaceText.loading)
                .accessibilityIdentifier(RaceID.loading)
        case .failed:
            ErrorState(
                message: TodayText.loadErrorMessage, title: TodayText.loadErrorTitle, retryLabel: TodayText.tryAgain,
                onRetry: actions.onRetry
            )
            .accessibilityElement(children: .contain)
            .accessibilityIdentifier(RaceID.error)
        case .loaded(let content):
            VStack(alignment: .leading, spacing: FloodlitSpacing.large) {
                if content.isStopped {
                    SafetyStopHero(today: content.stop, messages: content.page.messages)
                        .accessibilityIdentifier(RaceID.stop)
                    if content.hasRace { CheckInLine(RaceText.kept, isQuiet: true) }
                } else {
                    page(content.page)
                }
            }
            .accessibilityElement(children: .contain)
            .accessibilityIdentifier(Route.race.screenID)
        }
    }

    @ViewBuilder private func page(_ page: RacePage) -> some View {
        switch page.kind {
        case .none, .halted:
            none(hasPlan: page.hasPlan)
        case .held:
            RaceHeldHero(hold: page.hold)
            CheckInLine(RaceText.kept, isQuiet: true)
        case .ahead:
            if let ahead = page.ahead {
                RaceAheadView(ahead: ahead, hold: page.hold, actions: actions)
            } else {
                none(hasPlan: page.hasPlan)
            }
        case .passed:
            if let passed = page.passed {
                RaceOverView(passed: passed, actions: actions)
            } else {
                none(hasPlan: page.hasPlan)
            }
        }
    }

    private func none(hasPlan: Bool) -> some View { RaceNone(hasPlan: hasPlan, onOpenPlan: actions.onOpenPlan) }
}

/// There is no race: how to get one.
struct RaceNone: View {
    let hasPlan: Bool
    let onOpenPlan: () -> Void

    var body: some View {
        EmptyState(
            title: RaceText.noneTitle, message: hasPlan ? RaceText.noneBuild : RaceText.noneMessage,
            icon: .brand(.flagCheckered), actionLabel: hasPlan ? RaceText.openPlan : RaceText.makePlan,
            action: onOpenPlan
        )
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier(RaceID.createPlan)
    }
}

/// Race day is one of the days a check-in holds: this takes the place of every target, and says until when. It never
/// says what was reported.
struct RaceHeldHero: View {
    let hold: RacePage.Hold?

    var message: String? { hold.map { RaceText.holdStopMessage(PlanDates.day($0.until)) } }

    var body: some View {
        StrideHero(
            tone: .stop, tag: TodayText.tagStop, title: RaceText.holdStopTitle,
            supporting: message
        )
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier(RaceID.holdStop)
    }
}

/// On top of the page while a hold runs out before race day.
struct RaceHoldNotice: View {
    let hold: RacePage.Hold

    var body: some View {
        NoticeCard(
            title: RaceText.holdNoticeTitle(PlanDates.day(hold.until)), text: RaceText.holdNotice,
            icon: .system("bed.double")
        )
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier(RaceID.holdNotice)
    }
}

/// The page before the race.
struct RaceAheadView: View {
    let ahead: RacePage.Ahead
    let hold: RacePage.Hold?
    var actions = RaceActions()

    private var cockpit: RaceCockpit { ahead.cockpit }

    var body: some View {
        if let hold { RaceHoldNotice(hold: hold) }
        RaceHero(ahead: ahead)
        RaceGoalCard(goal: cockpit.goal, basis: cockpit.prediction?.basisText)
        RaceBuildCard(ahead: ahead)
        RaceTodoList(items: cockpit.checklist, actions: actions)
        if let taper = cockpit.taper {
            RaceTaperCard(taper: taper, bars: ahead.bars.taper)
        }
        if !cockpit.advisories.isEmpty {
            FloodlitCard(title: RaceText.worthKnowing) {
                ForEach(cockpit.advisories) { note in
                    HStack(alignment: .top, spacing: FloodlitSpacing.medium) {
                        GlyphImage(.system("exclamationmark.triangle"), size: 20)
                            .foregroundStyle(StrideTone.caution.textColor.color)
                        CheckInLine(note.text)
                    }
                    .accessibilityElement(children: .combine)
                }
            }
        }
        CheckInLine(RaceText.estimateNote, isQuiet: true)
    }
}

/// How far off the race is and what the runner could finish in: the page's one hero. It offers the page that is next,
/// once the app has it.
struct RaceHero: View {
    let ahead: RacePage.Ahead

    var body: some View {
        Group {
            // Without a link the hero has no actions at all: an empty row of them would leave a gap.
            if let next = RaceNext(ahead) {
                hero {
                    NavigationLink(value: next.route) { Text(next.label) }
                        .buttonStyle(.floodlit(next.kind))
                        .accessibilityIdentifier(next.id)
                }
            } else {
                hero { EmptyView() }
            }
        }
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier(RaceID.hero)
    }

    private func hero(@ViewBuilder actions: () -> some View) -> some View {
        let words = RaceHeroContent(ahead)
        return StrideHero(
            tag: words.tag, title: words.title, supporting: words.supporting,
            number: HeroNumber(value: words.number, unit: words.unit, spoken: words.spoken),
            content: {
                RaceRangeView(goal: ahead.cockpit.goal, prediction: ahead.cockpit.prediction, range: ahead.range)
            }, actions: actions)
    }
}

/// The page the hero opens: race week from seven days out, pacing before that. Nil until the app has it.
struct RaceNext {
    let route: Route
    let label: String
    let id: String
    let kind: StrideButtonKind

    init?(_ ahead: RacePage.Ahead) {
        guard let route = ahead.isRaceWeek ? BuiltPage.raceDay : BuiltPage.racePacing else { return nil }
        self.route = route
        id = ahead.isRaceWeek ? RaceID.openDay : RaceID.openPacing
        kind = ahead.isRaceWeek ? .hero : .heroQuiet
        if ahead.isRaceWeek {
            label = ahead.cockpit.daysToRace == 0 ? RaceText.openDay : RaceText.openWeek
        } else {
            label = RaceText.openPacing
        }
    }
}

/// The hero's words.
struct RaceHeroContent: Equatable {
    let tag: String
    let title: String
    let supporting: String
    let number: String
    let unit: String?
    let spoken: String?

    init(_ ahead: RacePage.Ahead) {
        let cockpit = ahead.cockpit
        tag = ahead.isRaceWeek ? RaceText.tagWeek : RaceText.tag
        title = cockpit.eventName ?? cockpit.raceName
        let distance = cockpit.eventName == nil ? nil : cockpit.raceName
        supporting = [distance, PlanDates.dayWithYear(cockpit.raceDate)].compactMap { $0 }.joined(separator: " · ")
        let isToday = cockpit.daysToRace == 0
        number = isToday ? RaceText.raceDay : "\(cockpit.daysToRace)"
        unit = isToday ? nil : RaceText.daysUnit(cockpit.daysToRace)
        spoken = isToday ? nil : cockpit.countdownText
    }
}

/// The race is over: what is known of it. How it went and the gentle days after it come with IOS-144.
struct RaceOverView: View {
    let passed: RacePage.Passed
    var actions = RaceActions()

    var body: some View {
        let words = RaceOverContent(passed)
        StrideHero(
            tone: .calm, tag: words.tag, title: words.title, supporting: words.supporting,
            number: words.time.map { HeroNumber(value: $0, size: .display) }
        )
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier(RaceID.over)
        if passed.nextGoal {
            FloodlitCard(title: RaceText.nextTitle) {
                CheckInLine(RaceText.nextReady)
                StrideButton(RaceText.nextAction, kind: .tonal, action: actions.onOpenPlan)
                    .accessibilityIdentifier(RaceID.nextGoal)
            }
        }
    }
}

/// What the page says of a race that is over.
struct RaceOverContent: Equatable {
    let tag: String
    let title: String
    var supporting: String?
    var time: String?

    init(_ passed: RacePage.Passed) {
        tag = passed.outcome == .finished ? RaceText.tagFinished : RaceText.tag
        switch passed.outcome {
        case .finished:
            title = passed.raceName.map(RaceText.finished) ?? RaceText.finishedUnnamed
            time = passed.finish?.timeText
            supporting =
                passed.finish.map { finish in
                    [finish.goalText.map { "\($0)." }, RaceText.ownTime].compactMap { $0 }.joined(separator: " ")
                } ?? RaceText.finishWaiting
        case .notFinished:
            title = RaceText.notFinishedTitle
            supporting = RaceText.notFinishedMessage
        case .notStarted:
            title = RaceText.notStartedTitle
            supporting = RaceText.notStartedMessage
        case nil:
            title = RaceText.overTitle
            supporting = PlanDates.dayWithYear(passed.raceDate)
        }
    }
}
