import Foundation
import StrideEngine

/// The session page's words (IOS-122), from the `Session` String Catalog: the copy of Android's `feature/session`
/// strings. Every number in them is engine text.
enum SessionText {
    private static func text(_ value: String.LocalizationValue) -> String {
        String(localized: value, table: "Session")
    }

    static var title: String { text("Session") }
    static var loading: String { text("Loading the session…") }
    static var noneTitle: String { text("No session here") }
    static var noneMessage: String { text("This day is a rest day, or your plan has changed since.") }
    static var openPlan: String { text("See the plan") }
    static var waitingTitle: String { text("Working out today's session") }
    static var waitingMessage: String { text("One moment. Your plan is safe.") }

    // MARK: Hero

    static func about(_ time: String) -> String { text("About \(time)") }
    static func about(_ time: String, at pace: String) -> String { text("About \(time) at \(pace)") }
    static func about(_ time: String, with work: String, at pace: String) -> String {
        text("About \(time), with \(work) at \(pace)")
    }
    static func at(_ pace: String) -> String { text("At \(pace)") }

    static var tagToday: String { text("Today") }
    static var tagPlanned: String { text("Planned") }
    static var tagChanged: String { text("Changed") }
    static var tagRace: String { text("Race day") }
    static var tagSuggested: String { text("Suggested") }
    /// A run without a verdict.
    static var tagRun: String { text("Run") }
    static var tagDone: String { text("Done") }
    static var tagPartial: String { text("Partly done") }
    static var tagMissed: String { text("Missed") }
    static var tagSkipped: String { text("Skipped") }

    static func planned(_ session: String) -> String { text("Planned: \(session)") }

    // MARK: Marks

    static var markDone: String { text("Mark done") }
    static var skip: String { text("Skip it") }
    static var clear: String { text("Clear the mark") }
    static var openRun: String { text("See the run") }
    static var markFailed: String { text("That could not be saved. Try again.") }

    /// What a mark did, for VoiceOver and the line under the hero.
    static func marked(_ action: PlanMarkAction) -> String {
        switch action {
        case .done: text("Marked done")
        case .skipped: text("Skipped. No need to catch up.")
        case .unlink: text("Mark cleared")
        }
    }

    // MARK: Cards

    static var steps: String { text("What to do") }
    static func times(_ count: Int) -> String { text("\(count) times") }
    static func step(_ name: String, effort: String) -> String { text("\(name), \(effort)") }
    static var why: String { text("Why this session") }
    static var coach: String { text("Ask the coach") }
    static var coachHint: String { text("About this session") }
}
