import AppIntents
import Foundation
import StrideEngine

/// "What's my run today?" for Siri and Shortcuts (IOS-092): answers with the engine's sentence for today's session
/// after the adaptation rules, in the plan screen's own words (its title, totals and step text), the same text the
/// Today widget's snapshot carries. It answers without bringing the app to the front.
struct TodayRunIntent: AppIntent {
    static let title: LocalizedStringResource = "What's my run today?"

    func perform() async throws -> some IntentResult & ReturnsValue<String> & ProvidesDialog {
        let text = await TodayRunAnswer.app().text()
        return .result(value: text, dialog: "\(text)")
    }
}

/// The phrases that ask Siri for today's run.
struct StrideShortcuts: AppShortcutsProvider {
    static var appShortcuts: [AppShortcut] {
        AppShortcut(
            intent: TodayRunIntent(),
            phrases: [
                "What's my run today in \(.applicationName)",
                "What's my \(.applicationName) run today",
                "What's today's run in \(.applicationName)",
            ],
            shortTitle: "Today's run",
            systemImageName: "figure.run")
    }
}

/// Where the answer comes from: the database through the Today session when the app has one open (the freshest), else
/// the snapshot the app last wrote for the widget, if it is today's.
struct TodayRunAnswer: Sendable {
    /// Today's snapshot from the database (blocking); nil without a database.
    let live: (@Sendable () throws -> TodayWidget)?
    /// The widget's file; nil without an app group.
    let file: TodaySnapshotFile?
    /// Today, YYYY-MM-DD, to tell a snapshot from an earlier day.
    let today: @Sendable () -> String
    /// Whether the runner has finished the first start; before that there is no run to suggest (IOS-135).
    var isReady: @Sendable () -> Bool = { true }

    /// The answer, or what to do when there is none.
    func text() async -> String {
        guard isReady() else { return WidgetText.noAnswer }
        let live = live
        if let live, let widget = await Task.detached(operation: { try? live() }).value {
            return widget.answer
        }
        if let snapshot = file?.read(), snapshot.date == today() {
            return snapshot.answer
        }
        return WidgetText.noAnswer
    }

    /// The app's answer: its database (demo or real) in the display units, then the widget's snapshot.
    static func app() -> TodayRunAnswer {
        let clock = AppServices.clock
        var live: (@Sendable () throws -> TodayWidget)?
        if let holder = AppServices.holder {
            live = { @Sendable () throws -> TodayWidget in
                let loader = TodayLoader(
                    store: holder.current, preferences: SyncPreferences(), clock: clock,
                    imperial: UnitsSetting().units == .imperial, checkIns: .app)
                return try loader.widget()
            }
        }
        return TodayRunAnswer(
            live: live, file: TodaySnapshotFile.appGroupFile(), today: { clock.today },
            isReady: { OnboardingStore().onboardingComplete })
    }
}
