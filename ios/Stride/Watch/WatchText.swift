import Foundation
import StrideEngine

/// "Send to Apple Watch"'s words (IOS-091), from the `Watch` String Catalog. Session names are engine text.
enum WatchText {
    private static func text(_ value: String.LocalizationValue) -> String {
        String(localized: value, table: "Watch")
    }

    static var send: String { text("Send to Apple Watch") }
    static var title: String { text("This week on Apple Watch") }
    static var intro: String {
        text(
            """
            The next seven days of your plan go to the Workout app on your Apple Watch, with each step's distance or \
            time and pace alerts. Sending again, or a re-plan, replaces the workouts Stride sent before.
            """)
    }
    static var empty: String { text("There are no runs left in your plan for the next seven days.") }
    static var demo: String { text("Not in demo mode: only your own plan goes to your Apple Watch.") }
    static var preview: String { text("Preview") }
    static func previewLabel(_ name: String) -> String { text("Preview \(name)") }
    static var close: String { text("Close") }
    static var cancel: String { text("Cancel") }
    static var okay: String { text("OK") }
    static var openSettings: String { text("Open Settings") }
    static var unsupportedTitle: String { text("Apple Watch isn't available") }
    static var unsupportedMessage: String { text("This device can't schedule workouts on an Apple Watch.") }
    static var deniedTitle: String { text("Workout scheduling is off") }
    static var deniedMessage: String {
        text("Stride can only send workouts with permission to schedule them. Turn it on in Settings.")
    }
    static var sentTitle: String { text("Sent to Apple Watch") }
    static func sent(_ count: Int) -> String {
        text("Sent \(count) workouts. Find them in the Workout app on your Apple Watch.")
    }

    /// What a fallback changes, for the session's row.
    static func fallback(_ fallback: WatchFallback) -> String {
        guard let step = fallback.step else {
            if fallback.reason == .noSteps {
                return text("No structured steps: one step for the whole run, without pace alerts.")
            }
            return text("No distance or time: runs as an open workout.")
        }
        return switch fallback.reason {
        case .openGoal: text("Step \(step) has no distance or time: it runs as an open step.")
        case .warmupAsWork: text("Step \(step) is a second warm-up: it runs as a work step.")
        case .cooldownAsWork: text("Step \(step) is a cool-down before the end: it runs as a work step.")
        case .noSteps: text("No structured steps: one step for the whole run, without pace alerts.")
        }
    }
}
