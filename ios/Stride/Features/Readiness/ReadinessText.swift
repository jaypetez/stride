import Foundation
import StrideEngine

/// The words of the readiness page and of "How did it feel?" (IOS-123), from the `Readiness` String Catalog: the copy of
/// Android's `readiness_*` and `run_feel_*` strings. What a signal says, what it did to today and every number are the
/// engine's text.
enum ReadinessText {
    private static func text(_ value: String.LocalizationValue) -> String {
        String(localized: value, table: "Readiness")
    }

    // MARK: The page

    static var title: String { text("Readiness") }
    static var loading: String { text("Loading your readiness…") }
    static var changed: String { text("What it means for today") }
    static func was(_ planned: String) -> String { text("Was: \(planned)") }
    static var signals: String { text("Your signals") }
    static func normal(_ range: String) -> String { text("Your normal: \(range)") }
    static var seeTrend: String { text("See the trend") }
    static var how: String { text("How this is worked out") }
    static var methods: String { text("Read the method") }

    // MARK: How a run felt

    static var runFeelTitle: String { text("How did it feel?") }
    static var runFeelEmpty: String { text("Add your effort and a note") }
    static var effortHint: String { text("Pick your effort, from 1 to 10") }
    static var effort: String { text("Effort") }
    static func effort(_ value: Int) -> String {
        text("\(value) of \(RunFeel.effortScale.upperBound) · \(RunFeel.word(value))")
    }
    /// What VoiceOver says for one choice: "7, Hard".
    static func effortChoice(_ value: Int) -> String { text("\(value), \(RunFeel.word(value))") }
    static var note: String { text("Note") }
    static var noteHint: String { text("Private: it stays on this device unless you export your data.") }
    static var save: String { text("Save") }
    static var remove: String { text("Remove") }
    static var notSaved: String { text("Your answer could not be saved. Try again.") }
}
