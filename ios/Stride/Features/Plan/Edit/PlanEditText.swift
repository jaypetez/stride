import Foundation
import StrideEngine

/// The identifiers of "Change your plan" and of a change's sheet: Android's tags (docs/design/revamp/TESTTAGS.md).
enum PlanEditID {
    static let loading = "plan.edit.loading"
    static let error = "plan.edit.error"
    static let none = "plan.edit.none"
    static let paused = "plan.paused"
    static let open = "plan.edit"
    static let notice = "plan.message"
    static let undo = "plan.message.undo"
    static let problem = "plan.edit.problem"

    static func section(_ section: PlanEditSection) -> String { "plan.edit.\(section.rawValue)" }

    static let previousWeek = "plan.move.previous"
    static let nextWeek = "plan.move.next"
    static func move(_ date: String) -> String { "plan.move.\(date)" }
    static func moveTo(_ date: String) -> String { "plan.move.to.\(date)" }

    static let offFrom = "plan.off.from"
    static let offTo = "plan.off.to"
    static let offPreview = "plan.off.preview"

    static func runDays(_ days: Int) -> String { "plan.days.\(days)" }
    static func longRunDay(_ day: Int) -> String { "plan.days.longRun.\(day)" }
    static func noRunDay(_ day: Int) -> String { "plan.days.never.\(day)" }
    static let daysPreview = "plan.days.preview"

    static let raceDate = "plan.race.date"
    static func race(_ distance: RaceDistance) -> String { "plan.race.\(distance.rawValue)" }
    static let customDistance = "plan.race.customDistance"
    static let goalTime = "plan.race.goalTime"
    static let racePreview = "plan.race.preview"

    static let tuneUpDate = "plan.tuneUp.date"
    static func tuneUp(_ distance: RaceDistance) -> String { "plan.tuneUp.\(distance.rawValue)" }
    static let tuneUpName = "plan.tuneUp.name"
    static let tuneUpPreview = "plan.tuneUp.preview"
    static func moveTuneUp(_ date: String) -> String { "plan.tuneUp.move.\(date)" }
    static func previewTuneUpMove(_ date: String) -> String { "plan.tuneUp.move.preview.\(date)" }
    static func removeTuneUp(_ date: String) -> String { "plan.tuneUp.remove.\(date)" }

    static let preview = "plan.preview"
    static let previewNew = "plan.preview.new"
    static let previewAll = "plan.preview.all"
    static let apply = "plan.preview.apply"
    static let alternative = "plan.preview.alternative"
    static let cancel = "plan.preview.cancel"
    static let close = "plan.preview.close"

    static let sessionMove = "session.move"
    static let sessionShorten = "session.shorten"
    static func sessionMoveTo(_ date: String) -> String { "session.move.\(date)" }
    static func sessionShortenTo(_ minutes: Int) -> String { "session.shorten.\(minutes)" }
}

/// The words of changing the plan (IOS-126), from the `PlanEdit` String Catalog: the copy of Android's `feature/plan`
/// and `feature/session` strings. Every number in them is engine text or a count.
enum PlanEditText {
    private static func text(_ value: String.LocalizationValue) -> String {
        String(localized: value, table: "PlanEdit")
    }

    static var title: String { text("Change your plan") }
    static var subtitle: String { text("Check before you save") }
    static var openHint: String { text("Move a run, take days off, change your race") }
    static var loading: String { text("Loading your plan…") }
    static var open: String { text("Open") }
    static var closed: String { text("Closed") }
    static var none: String { text("No plan to change") }
    static var noneText: String { text("Build one first, then you can change it here.") }
    static var backToPlan: String { text("Back to Plan") }

    static func title(_ section: PlanEditSection) -> String {
        switch section {
        case .move: text("Move a run")
        case .timeOff: text("Take days off")
        case .days: text("Change your running days")
        case .race: text("Change your race")
        case .tuneUp: text("Add a race on the way")
        }
    }

    static func hint(_ section: PlanEditSection) -> String {
        switch section {
        case .move: text("Drag it, or pick another day")
        case .timeOff: text("A holiday, a busy week, a break")
        case .days: text("How many, and which")
        case .race: text("Its day, distance or goal time")
        case .tuneUp: text("A smaller race before the big one")
        }
    }

    // MARK: Fields

    static var seeChanges: String { text("See what changes") }
    static func today(_ day: String) -> String { text("\(day) · today") }
    static var move: String { text("Move") }
    static func moveSpoken(_ run: String, on day: String) -> String { text("Move \(run) on \(day)") }
    static var moveHere: String { text("Move here") }
    static var firstDayOff: String { text("First day off") }
    static var lastDayOff: String { text("Last day off") }
    static func daysOff(_ count: Int) -> String { text("\(count) days off. The days after them start easy.") }
    static var runDays: String { text("Running days a week") }
    static func runDays(_ count: Int) -> String { text("\(count) running days a week") }
    static var longRunDay: String { text("Day of your long run") }
    static var raceDay: String { text("Race day") }
    static var pickDay: String { text("Pick a day") }
    static var distance: String { text("Distance") }
    static var otherDistance: String { text("Other") }
    static func distance(in unit: String) -> String { text("Distance in \(unit)") }
    static var goalTime: String { text("Goal time (optional)") }
    static var goalTimeHint: String { text("Leave it empty to just finish well") }
    static var goalTimePrompt: String { text("h:mm:ss") }
    static var neverRun: String { text("Days you never run") }
    static var tuneUpName: String { text("Name (optional)") }
    static var noTuneUpDay: String { text("Your race is too close for another one before it.") }
    static func moveTuneUp(_ name: String) -> String { text("Move \(name) to another day") }
    static func removeTuneUp(_ name: String) -> String { text("Remove \(name)") }

    static func problem(_ problem: PlanEditAsk.Problem, units: Units) -> String {
        switch problem {
        case .goalTime: text("Enter the goal time as h:mm:ss or mm:ss.")
        case .distance:
            if units == .imperial {
                text("Enter a distance from 1 to 62 miles.")
            } else {
                text("Enter a distance from 1 to 100 km.")
            }
        }
    }

    // MARK: The change on show

    static var checking: String { text("Working out what changes…") }
    static var stale: String {
        text(
            """
            Your plan changed meanwhile, so nothing was saved. This is the change on your plan as it is now.
            """)
    }
    static func status(_ status: PlanEditPreview.Status) -> String {
        switch status {
        case .ready: text("This works")
        case .adjusted: text("This works with some easing")
        case .refused: text("This does not fit")
        }
    }
    static var perWeek: String { text("Distance per week") }
    static var changedDays: String { text("Days that change") }
    static func change(_ before: String?, _ after: String?) -> String {
        let nothing = text("none")
        let was = before ?? nothing
        let now = after ?? nothing
        return text("\(was), now \(now)")
    }
    static func moreWeeks(_ count: Int) -> String { text("And \(count) more weeks") }
    static func showDays(_ count: Int) -> String { text("Show all \(count) days") }
    static func note(_ note: MovedNote) -> String {
        switch note {
        case .untilRebuild:
            text(
                """
                If you rebuild your plan later, this run goes back to its usual day. Days off and races stay.
                """)
        case .goesBack:
            text(
                """
                This rebuilds your plan, so the runs you moved go back to their usual days. Days off and other races \
                stay.
                """)
        }
    }
    static func apply(_ status: PlanEditPreview.Status) -> String {
        status == .adjusted ? text("Change it, with the easing") : text("Change my plan")
    }
    static func alternative(canApply: Bool) -> String {
        canApply ? text("Or do this instead") : text("What would work")
    }
    static var cancel: String { text("Keep my plan as it is") }
    static var close: String { text("Close") }

    // MARK: Afterwards

    static func applied(_ change: String) -> String { text("Done: \(change)") }
    static var undo: String { text("Undo") }
    static var undone: String { text("Your plan is back as it was") }
    static var undoRefused: String {
        text("Nothing was undone. This change is too old, or your plan has changed since.")
    }
    static var failed: String { text("That didn't work. Your plan is as it was.") }
    static var refusedWhilePaused: String { text("Training is paused, so the plan was not changed.") }

    // MARK: From the session page

    static var shorten: String { text("Shorten") }
    static var moveTitle: String { text("Move it to") }
    static var moveHint: String { text("You see what it does to your plan before anything changes.") }
    static var moveFree: String { text("No run that day") }
    static var moveSwap: String { text("Swaps with that day's run") }
    static var shortenTitle: String { text("How long do you have?") }
    static var shortenHint: String { text("The key part stays for as long as it fits.") }
    static func minutes(_ count: Int) -> String { text("\(count) minutes") }
}
