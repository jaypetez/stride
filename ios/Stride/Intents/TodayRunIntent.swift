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

/// The Siri answer: today's, from the database. When that cannot be read Siri says to open Stride: the widget's last
/// snapshot may hold a session that a check-in has stopped since.
struct TodayRunAnswer: Sendable {
    /// Today's snapshot from the database (blocking).
    let live: @Sendable () throws -> TodayWidget
    /// Whether the runner has finished the first start; before that there is no run to suggest (IOS-135).
    var isReady: @Sendable () -> Bool = { true }

    /// The answer, or what to do when there is none.
    func text() async -> String {
        guard isReady() else { return WidgetText.noAnswer }
        let live = live
        return await Task.detached { try? live() }.value?.answer ?? WidgetText.noAnswer
    }

    /// The app's answer: its database (demo or real) in the display units.
    static func app() -> TodayRunAnswer {
        TodayRunAnswer(
            live: { try TodayLoader.app().widget() }, isReady: { OnboardingStore().onboardingComplete })
    }
}
