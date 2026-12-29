import Foundation
import StrideEngine

/// The Season view's identifiers for the UI tests.
enum PlanSeasonID {
    static let card = "plan.season.card"
    static let safetyOpen = "plan.safety.open"
    static let safety = "plan.safety"
    static let safetyClose = "plan.safety.close"
    static let unchanged = "plan.safety.none"
    static let paceChanges = "plan.season.paces"
    static let history = "plan.history"
    static let historyMore = "plan.history.more"

    static func week(_ number: Int) -> String { "plan.season.week.\(number)" }
}

/// The words of Plan → Season (IOS-125), from the `PlanSeason` String Catalog: the copy of Android's `feature/plan`
/// strings. Every number in them is engine text.
enum PlanSeasonText {
    private static func text(_ value: String.LocalizationValue) -> String {
        String(localized: value, table: "PlanSeason")
    }

    static var title: String { text("Week by week") }
    static func biggest(_ biggest: PlanSeason.Biggest) -> String {
        let week = biggest.weekNumber
        let distance = biggest.distance
        return text("Your biggest week is week \(week), with \(distance).")
    }
    static func raceDot(_ race: PlanSeason.Race) -> String {
        let raceText = race.raceText
        let around = race.aroundText
        return text("The dot marks your race: \(raceText), on top of \(around) that week.")
    }
    static func withRace(_ distance: String) -> String { text("With your \(distance) race") }
    static var open: String { text("Open this week") }

    static func week(_ week: Int) -> String { text("Week \(week)") }

    /// "Week 9 · this week".
    static func heading(_ model: PlanWeekModel) -> String {
        let week = model.weekNumber
        if model.isCurrent { return text("Week \(week) · this week") }
        if model.isRaceWeek { return text("Week \(week) · race week") }
        return model.phase == "recovery" ? text("Week \(week) · lighter") : Self.week(week)
    }

    /// "31.0 km done of 46.0 km", or what is planned.
    static func distance(_ totals: PlanWeekTotals) -> String {
        totals.doneRuns > 0 ? PlanPageText.done(totals.doneText, of: totals.plannedText) : totals.plannedText
    }

    // MARK: Paces

    static var paceChanges: String { text("When your paces changed") }
    static func paceChange(_ change: PlanSeason.PaceChange) -> String {
        let week = change.weekNumber
        let from = change.from
        let after = change.to
        return change.faster
            ? text("Week \(week): you got fitter (\(from) to \(after)), so your paces got faster.")
            : text("Week \(week): your paces were eased (\(from) to \(after)).")
    }

    // MARK: History

    static var history: String { text("Earlier changes") }
    static var historyAll: String { text("Show all changes") }
    static var historyLess: String { text("Show fewer") }

    // MARK: Safety

    static var safetyTitle: String { text("Changed to keep you safe") }
    static func safetyCount(_ count: Int) -> String {
        count == 1 ? text("1 change in your plan") : text("\(count) changes in your plan")
    }
    static var safetyText: String {
        text(
            """
            Stride checks your plan each time it is built or rebuilt. These parts were too much, so they were \
            changed to keep you safe.
            """)
    }
    static var unchangedTitle: String { text("Checked to keep you safe") }
    static var unchangedText: String { text("Stride checked this plan when it was built. Nothing had to change.") }
    static var createdChanged: String { text("Your plan is ready. Some of it was changed to keep you safe.") }
    static var created: String { text("Your plan is ready") }
    static var see: String { text("See what") }
    static var close: String { text("Close") }

    /// "Sun 24 Jan · week 6", or "All of week 6".
    static func safetyPlace(_ line: SafetyLine) -> String {
        let week = line.weekNumber
        guard let day = line.date.map({ PlanDates.day($0) }) else { return text("All of week \(week)") }
        return text("\(day) · week \(week)")
    }

    static func safetyReasons(_ line: SafetyLine) -> String {
        let reasons = line.reasons.map { reason($0, isWholeWeek: line.date == nil) }
        let moved = line.moved ? [text("Some of that distance went to other runs that week.")] : []
        return (reasons + moved).joined(separator: " ")
    }

    private static func reason(_ reason: SafetyReason, isWholeWeek: Bool) -> String {
        switch reason {
        case .buildUp where isWholeWeek:
            text("That week was too much more than you are used to.")
        case .buildUp:
            text("That week was too much more than you are used to, so this run was made shorter.")
        case .longJump: text("It was too big a jump from your longest run in the 30 days before it.")
        case .weekShare: text("It was too big a part of that week's running.")
        case .timeOnFeet: text("It took too long for one run.")
        case .spacing: text("It was too close to another hard day.")
        case .hardRuns: text("That week had enough hard runs already.")
        case .hardPart: text("The hard part was too much for that week, so it was made easier.")
        case .restDay: text("Every week needs a day without running.")
        case .limit: text("It was more than is safe for you now.")
        }
    }
}
