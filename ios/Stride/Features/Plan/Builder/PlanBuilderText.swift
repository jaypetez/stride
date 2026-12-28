import Foundation
import StrideEngine

/// The plan builder's words (IOS-128), from the `PlanBuilder` String Catalog: the copy of Android's `feature/plan`
/// strings. Distances, times and reasons in them are engine text; dates are printed for the phone's locale by
/// ``PlanDates``.
enum PlanBuilderText {
    private static func text(_ value: String.LocalizationValue) -> String {
        String(localized: value, table: "PlanBuilder")
    }

    // MARK: The plan to be

    static var tag: String { text("Your plan") }
    static func weeksUnit(_ weeks: Int) -> String { weeks == 1 ? text("week") : text("weeks") }
    static func raceTitle(_ race: String, _ day: String) -> String { text("\(race) on \(day)") }
    static var buildTitle: String { text("Get fitter, no race") }
    static func summary(runDays: Int, longRunDay: String, start: String) -> String {
        text("\(runDays) runs a week, the long one on \(longRunDay). First week starts \(start).")
    }

    // MARK: The race, or none

    static var goalQuestion: String { text("What are you training for?") }
    static var other: String { text("Other") }
    static var otherName: String { text("Race") }
    static func otherRace(_ distance: String, _ unit: String) -> String { text("\(distance) \(unit)") }
    static var noRace: String { text("No race") }
    static var raceQuestion: String { text("When is it?") }
    static var raceDay: String { text("Race day") }
    static var goalTime: String { text("Goal time (optional)") }
    static var goalTimePlaceholder: String { text("h:mm:ss") }
    static var goalTimeHint: String { text("Leave it empty to just finish well") }
    static var length: String { text("How long?") }
    static var lengthHint: String { text("Steady weeks that grow a little, with a lighter one every fourth week") }
    static func weeks(_ weeks: Int) -> String { text("\(weeks) weeks") }

    // MARK: The week

    static var weekQuestion: String { text("When can you run?") }
    static func seed(hours: String, longest: String) -> String {
        text("Lately you run \(hours) hours a week, \(longest) minutes at the longest. The plan starts there.")
    }
    static var noSeed: String { text("There are not enough recent runs to go by, so the plan starts gently.") }
    static var runDays: String { text("Running days a week") }
    static func runDaysValue(_ days: Int) -> String { text("\(days) running days a week") }
    static var longRunDay: String { text("Day of your long run") }
    static var availabilityHint: String { text("There is always a rest day, and never two hard days in a row.") }

    // MARK: Before it is made

    static var working: String { text("Working out your plan") }
    static var lightTitle: String { text("Some days stay light for now") }
    static var lightText: String {
        text("These days are not as a new plan would have them. They stay short and easy, or free.")
    }
    static var raceHeldTitle: String { text("Your race") }
    static func planned(_ distance: String) -> String { text("\(distance) of running in all") }
    static func part(_ name: String, weeks: ClosedRange<Int>) -> String {
        let first = weeks.lowerBound
        let last = weeks.upperBound
        return first == last ? text("\(name): week \(first)") : text("\(name): weeks \(first) to \(last)")
    }
    static func safety(_ count: Int) -> String {
        count == 1
            ? text("1 part was too much, so it is changed") : text("\(count) parts were too much, so they are changed")
    }
    static var previewFailed: String { text("Your plan could not be worked out, so it cannot be built yet.") }
    static var noPlanTitle: String { text("No plan fits this yet") }

    // MARK: Making it

    static var create: String { text("Build my plan") }
    static var createdNormalLongRuns: String {
        text("Your plan is ready, with normal long runs. Longer ones do not fit now.")
    }
    static var refusedTitle: String { text("This plan would be too much") }
    static var refusedHint: String {
        text("Nothing was saved. Try a later race day, a shorter distance or fewer running days.")
    }
    static var goalTimeError: String { text("Enter the goal time as h:mm:ss or mm:ss.") }
    static func customDistanceError(_ units: Units) -> String {
        units == .imperial
            ? text("Enter a distance from 1 to 62 miles.") : text("Enter a distance from 1 to 100 km.")
    }
    static var createFailed: String { text("The plan could not be built. Try again.") }
    static var nowhereToSave: String { text("There is nowhere to save the plan.") }
}
