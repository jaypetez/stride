import StrideEngine
import SwiftUI

/// Accessibility identifiers shared with the UI tests: Android's tags (`RaceTags`, docs/design/revamp/TESTTAGS.md).
enum RaceWeekID {
    static let loading = "raceday.loading"
    static let error = "raceday.error"
    static let week = "raceday.week"
    static let live = "raceday.live"
    static let add = "raceday.add"
    static let startTime = "raceday.startTime"
    static let saveTime = "raceday.startTime.save"
    static let start = "raceday.start"
    static let correct = "raceday.start.correct"
    static let restart = "raceday.start.again"
    static let finish = "raceday.finish"
    static let finishConfirm = "raceday.finish.confirm"
    static let stoppedConfirm = "raceday.finish.stopped"
    static let screenOn = "raceday.screenOn"
    static let clock = "raceday.clock"
    static let signs = "raceday.signs"
    static let signList = "raceday.signs.list"
    static let itemText = "raceday.item.text"
    static let itemDay = "raceday.item.day"
    static let itemSave = "raceday.item.save"
    static let itemRemove = "raceday.item.remove"
    static let close = "raceday.close"
    static let over = "raceday.over"
    static let message = "raceday.message"

    static func item(_ id: String) -> String { "raceday.item.\(id)" }
    static func edit(_ id: String) -> String { "raceday.edit.\(id)" }
}

/// Everything race week and race day can do.
struct RaceWeekActions {
    var onRetry: () -> Void = {}
    var onOpenPlan: () -> Void = {}
    var onOpenRace: () -> Void = {}
    var onSave: (RaceWeekEdit) -> Void = { _ in }
    /// Nil: a new item of the runner's own.
    var onEdit: (RaceChecklistItem?) -> Void = { _ in }
    var onPickTime: () -> Void = {}
    /// Asks how to put the start right.
    var onCorrect: () -> Void = {}
    /// Asks whether the race is over.
    var onFinish: () -> Void = {}
    /// Saves how the race ended, and opens the race page.
    var onOver: (RaceOutcome) -> Void = { _ in }
}

/// Race week and race day in the app (IOS-143): the model over the open database, a reload whenever a sync finishes, a
/// check-in changes or the day does, and the race clock while race day is on screen.
struct RaceWeekRoute: View {
    @Environment(\.planContext) private var context
    @Environment(AppNavigation.self) private var navigation: AppNavigation?
    @State private var model: RaceWeekPageModel?

    private static let race = NavigationTarget(destination: .plan, path: [.race])

    var body: some View {
        RaceWeekScreen(
            state: model?.state ?? .loading, clock: model?.raceClock, saveFailed: model?.saveFailed == true,
            sheets: navigation?.raceWeek,
            actions: RaceWeekActions(
                onRetry: { [model] in Task { await model?.retry() } },
                onOpenPlan: { [navigation] in navigation?.open(NavigationTarget(destination: .plan)) },
                onOpenRace: { [navigation] in navigation?.open(Self.race) },
                onSave: { [model] edit in Task { await model?.save(edit) } },
                onOver: { [model, navigation] outcome in
                    Task {
                        if await model?.save(.over(outcome)) == true { navigation?.open(Self.race) }
                    }
                })
        )
        .strideHaptic(.confirm, trigger: model?.starts ?? 0)
        .strideHaptic(.reject, trigger: model?.failures ?? 0)
        .onChange(of: model?.failures ?? 0) {
            AccessibilityNotification.Announcement(RaceWeekText.notSaved).post()
        }
        .onChange(of: navigation?.raceWeek.saves) { [model] in model?.formSaved() }
        .task {
            let model = self.model ?? RaceWeekPageModel(context: context)
            self.model = model
            await model.load()
        }
        // More often than each second, so that no second is left out; the page changes only when a text does.
        .task(id: model?.state.content?.isRaceDay == true) {
            guard model?.state.content?.isRaceDay == true else { return }
            while !Task.isCancelled {
                await model?.tick()
                try? await Task.sleep(for: .milliseconds(250))
            }
        }
        .reloadsOnDataChange { [model] in await model?.load() }
    }
}

/// Race week, day by day, and on race day the clock (Android `RaceDayScreen`). While training is stopped only the stop
/// is there, and while a check-in holds race day only until when: no start clock, target or fuel. It lays out the
/// engine's text and does no maths (ADR 0012).
struct RaceWeekScreen: View {
    let state: RaceWeekState
    var clock: RaceClock?
    var saveFailed = false
    /// The window's forms; nil in previews.
    var sheets: RaceWeekSheets?
    var actions = RaceWeekActions()

    @State private var isCorrecting = false
    @State private var isFinishing = false
    /// The race clock as it was when the question was asked, so that its words stand still.
    @State private var correctedClock: String?

    private var ahead: RaceWeekPage.Ahead? { state.content?.ahead }
    private var isRaceDay: Bool { state.content?.isRaceDay == true }

    var body: some View {
        Group {
            if let ahead, isRaceDay {
                RaceDayView(
                    ahead: ahead, clock: clock, saveFailed: saveFailed, keepsScreenOn: keepsScreenOn,
                    actions: wired(ahead)
                )
                .background(KeepsScreenOn(isOn: keepsScreenOn.wrappedValue))
                // Black under the bar too, in light mode as well: without a background of its own the bar may keep its
                // dark title.
                .toolbarBackground(Color.black, for: .navigationBar)
                .toolbarBackgroundVisibility(.visible, for: .navigationBar)
                .toolbarColorScheme(.dark, for: .navigationBar)
            } else {
                FloodlitPage {
                    RaceWeekPageContent(state: state, saveFailed: saveFailed, actions: ahead.map(wired) ?? actions)
                }
            }
        }
        .navigationTitle(isRaceDay ? RaceText.raceDay : RaceWeekText.title)
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            // In the bar, so that it is one tap away wherever the page is scrolled to.
            if let ahead, isRaceDay {
                ToolbarItem(placement: .primaryAction) {
                    Button(RaceWeekText.signsButton) { sheets?.showSigns(ahead.stopSigns) }
                        .accessibilityIdentifier(RaceWeekID.signs)
                }
            }
        }
        .confirmationDialog(RaceWeekText.correct, isPresented: $isCorrecting, titleVisibility: .visible) {
            corrections
        } message: {
            Text(correctedClock.map(RaceWeekText.correctMessage) ?? RaceWeekText.correctStopped)
        }
        // The finish ends the clock: never on one wrong tap. The race page takes the answer back.
        .confirmationDialog(RaceWeekText.finishAsk, isPresented: $isFinishing, titleVisibility: .visible) {
            Button(RaceWeekText.finish) { actions.onOver(.finished) }
                .accessibilityIdentifier(RaceWeekID.finishConfirm)
            Button(RaceWeekText.stopped) { actions.onOver(.notFinished) }
                .accessibilityIdentifier(RaceWeekID.stoppedConfirm)
            Button(RaceWeekText.cancel, role: .cancel) {}
        } message: {
            Text(RaceWeekText.finishMessage)
        }
        .onChange(of: ahead == nil) { _, isGone in
            // Nothing of the race stays open over a stop.
            guard isGone else { return }
            isCorrecting = false
            isFinishing = false
            sheets?.close()
        }
        .onChange(of: Self.warning(state)) { _, warning in
            if let warning { AccessibilityNotification.Announcement(warning).post() }
        }
    }

    private var keepsScreenOn: Binding<Bool> {
        Binding(get: { [sheets] in sheets?.keepsScreenOn ?? true }, set: { [sheets] in sheets?.keepsScreenOn = $0 })
    }

    /// The actions that open a form of `ahead`, beside the route's own.
    private func wired(_ ahead: RaceWeekPage.Ahead) -> RaceWeekActions {
        var actions = actions
        actions.onEdit = { [sheets] item in sheets?.edit(item, of: ahead.week.week) }
        actions.onPickTime = { [sheets] in sheets?.pickTime(ahead.startTime, raceDate: ahead.raceDate) }
        actions.onCorrect = {
            correctedClock = clock?.elapsedText
            isCorrecting = true
        }
        actions.onFinish = { isFinishing = true }
        return actions
    }

    /// Ways to put the start right; nothing changes until one is chosen, so one wrong tap cannot wipe the race time.
    @ViewBuilder private var corrections: some View {
        if let ahead {
            Button(RaceWeekText.correctType) { sheets?.pickTime(ahead.startTime, raceDate: ahead.raceDate) }
            // Only when the clock runs from a tap: otherwise it counts from the planned start already.
            if ahead.started, let planned = RaceTimes.text(ahead.startTime) {
                Button(RaceWeekText.correctPlanned(planned)) { actions.onSave(.undoStart) }
            }
            Button(RaceWeekText.startAgain) { actions.onSave(.start) }
                .accessibilityIdentifier(RaceWeekID.restart)
        }
        Button(RaceWeekText.cancel, role: .cancel) {}
    }

    /// What VoiceOver says when the page turns into a stop while it is open.
    static func warning(_ state: RaceWeekState) -> String? {
        guard let content = state.content else { return nil }
        if content.isStopped { return PlanAdaptText.checkInStopTitle }
        return content.page.state.kind == .held ? RaceText.holdStopTitle : nil
    }
}

/// Holds the screen on while it is shown and `isOn`; the phone's own setting is back once the runner leaves.
private struct KeepsScreenOn: View {
    let isOn: Bool

    var body: some View {
        Color.clear
            .accessibilityHidden(true)
            .onAppear { UIApplication.shared.isIdleTimerDisabled = isOn }
            .onChange(of: isOn) { _, isOn in UIApplication.shared.isIdleTimerDisabled = isOn }
            .onDisappear { UIApplication.shared.isIdleTimerDisabled = false }
    }
}

/// What the page shows before race day, and for a stop on race day too, without the scroll view.
struct RaceWeekPageContent: View {
    let state: RaceWeekState
    var saveFailed = false
    var actions = RaceWeekActions()

    var body: some View {
        switch state {
        case .loading:
            SkeletonScreen(label: RaceText.loading)
                .accessibilityIdentifier(RaceWeekID.loading)
        case .failed:
            ErrorState(
                message: TodayText.loadErrorMessage, title: TodayText.loadErrorTitle, retryLabel: TodayText.tryAgain,
                onRetry: actions.onRetry
            )
            .accessibilityElement(children: .contain)
            .accessibilityIdentifier(RaceWeekID.error)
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
            .accessibilityIdentifier(Route.raceDay.screenID)
        }
    }

    @ViewBuilder private func page(_ content: RaceWeekContent) -> some View {
        let race = content.page.state
        switch race.kind {
        case .held:
            RaceHeldHero(hold: race.hold)
            CheckInLine(RaceText.kept, isQuiet: true)
        case .passed:
            EmptyState(
                title: RaceWeekText.overTitle, message: RaceWeekText.overMessage, icon: .brand(.flagCheckered),
                actionLabel: RaceWeekText.overAction, action: actions.onOpenRace
            )
            .accessibilityElement(children: .contain)
            .accessibilityIdentifier(RaceWeekID.over)
        case .ahead, .none, .halted:
            if let ahead = content.ahead {
                if let hold = race.hold { RaceHoldNotice(hold: hold) }
                if saveFailed { RaceNotSaved() }
                RaceWeekView(ahead: ahead, actions: actions)
            } else {
                RaceNone(hasPlan: race.hasPlan, onOpenPlan: actions.onOpenPlan)
            }
        }
    }
}

/// The last change did not reach the phone's database.
struct RaceNotSaved: View {
    var body: some View {
        NoticeCard(
            title: RaceWeekText.notSaved, text: RaceWeekText.notSavedText, icon: .system("exclamationmark.triangle"),
            tone: .critical
        )
        .accessibilityElement(children: .combine)
        .accessibilityIdentifier(RaceWeekID.message)
    }
}
