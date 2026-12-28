import Foundation
import StrideEngine

/// The week review's words around the engine's sentences, from the `WeekReview` String Catalog (Android's `week_*`).
enum WeekText {
    static var title: String { weekString("Week review") }
    static var cardTitle: String { weekString("Your week") }
    static var cardLoading: String { weekString("Looking at your week…") }
    static var previous: String { weekString("Previous week") }
    static var next: String { weekString("Next week") }
    static var soFar: String { weekString("So far") }
    static var figures: String { weekString("The week in numbers") }
    static var plannedAndDone: String { weekString("Planned and done") }
    static func ofPlanned(_ planned: String) -> String { weekString("of \(planned) planned") }
    static var keySessions: String { weekString("Key sessions") }
    static var openRun: String { weekString("Open the run") }
    static var openSession: String { weekString("Open the session") }
    static var body: String { weekString("How your body did") }
    static func normal(_ normal: String) -> String { weekString("your normal \(normal)") }
    static var records: String { weekString("Records") }
    static var newRecord: String { weekString("New record") }
    static var changes: String { weekString("What changed in your plan") }
    static var nextWeek: String { weekString("What matters next week") }
    static func nextDistance(_ distance: String) -> String { weekString("\(distance) planned in all") }
    static var kept: String { weekString("Plan kept") }
    static var share: String { weekString("Share this week") }
    static var sharePrivacy: String {
        weekString(
            """
            The picture is made on your phone and holds only what you see here: no name, no route, no heart rate and no \
            sleep.
            """)
    }
    static var shareSend: String { weekString("Choose where to share") }
    static var shareFailed: String { weekString("The picture could not be made. Close this and try again.") }
    static var picture: String { weekString("Picture of your week") }
    static var pictureTag: String { weekString("My week") }
    static var brand: String { weekString("Stride") }
    static var close: String { weekString("Close") }

    static func dates(_ start: String, _ end: String) -> String {
        weekString("\(FitnessDates.shortDate(start)) – \(FitnessDates.shortDate(end))")
    }

    /// "This week", "Last week", or nothing for an earlier one.
    static func name(_ week: WeekReviewPage.Week) -> String? {
        switch week {
        case .this: weekString("This week")
        case .last: weekString("Last week")
        case .earlier: nil
        }
    }

    /// What VoiceOver reads of the picture: all that is on it.
    static func spoken(_ share: WeekShare) -> String {
        let kept = share.keptText.map { ["\(Self.kept) \($0)"] } ?? []
        let words =
            [picture, dates(share.weekStart, share.weekEnd), share.headline]
            + share.figures.map { "\($0.label) \($0.valueText)" } + kept
            + share.records.map { "\(newRecord) \($0.label) \($0.valueText)" }
        return words.joined(separator: ". ")
    }

    /// A stored reason of the plan in plain words, with its dates in the phone's language.
    static func change(_ reason: String, engine: StrideEngine = .shared) -> String {
        engine.plainReason(reason).replacing(#/\d{4}-\d{2}-\d{2}/#) { PlanDates.day(String($0.output)) }
    }
}

/// Accessibility identifiers of the week review, shared with the UI tests (`docs/design/revamp/TESTTAGS.md`).
enum WeekID {
    static let previous = "week.previous"
    static let next = "week.next"
    static let nextNote = "week.next.note"
    static let share = "week.share"
    static let shareSheet = "week.share.sheet"
    static let shareSend = "week.share.send"

    static func session(_ key: String) -> String { "week.session.\(key)" }
}

/// A string from the `WeekReview` String Catalog.
private func weekString(_ value: String.LocalizationValue) -> String {
    String(localized: value, table: "WeekReview")
}
