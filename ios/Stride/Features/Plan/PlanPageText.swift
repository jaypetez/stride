import Foundation
import StrideEngine

/// The words of the plan's three pages (IOS-124), from the `PlanPages` String Catalog: the copy of Android's
/// `feature/plan` strings. Every number in them is engine text; dates are printed by ``PlanDates``.
enum PlanPageText {
    static func text(_ value: String.LocalizationValue) -> String {
        String(localized: value, table: "PlanPages")
    }

    static var views: String { text("Plan views") }
    static var thisWeek: String { text("This week") }
    static var season: String { text("Season") }
    static var paces: String { text("Paces") }
    static var loading: String { text("Loading your plan…") }

    // MARK: The plan's name

    static func racePlan(_ race: String) -> String { text("\(race) plan") }
    static func fitnessPlan(_ weeks: Int) -> String { text("\(weeks)-week fitness plan") }
    static func goal(_ time: String) -> String { text("Goal \(time)") }
    static func until(_ day: String) -> String { text("Until \(day)") }

    // MARK: Hero

    static func daysToGo(_ days: Int) -> String { days == 1 ? text("day to go") : text("days to go") }
    static func weeksToGo(_ weeks: Int) -> String { weeks == 1 ? text("week to go") : text("weeks to go") }
    static var openRace: String { text("Race page") }
    static var raceDay: String { text("Race day") }
    static var raceDayTitle: String { text("Good luck") }
    static var raceDayText: String { text("The training is done. Start easier than you want to.") }
    static var heldToday: String { text("No racing today") }
    static var heldTitle: String { text("No racing for now") }
    static var heldRace: String { text("Do not race while you are recovering.") }
    static var raceRunTitle: String { text("You ran your race") }
    static var raceRunText: String { text("That was the race this plan was built for.") }
    static func starts(_ day: String) -> String { text("Starts \(day)") }
    static var finished: String { text("Finished") }
    static var overTitle: String { text("You reached the end of this plan") }
    static var overText: String { text("Take some easy days, then build the next one.") }
    static var overRest: String { text("Rest for now. You can build the next one when you feel ready.") }

    /// What a phase is for; nil for one this version does not know.
    static func purpose(_ phase: String) -> String? {
        switch phase {
        case "base": text("Mostly easy running, so your body can take more later.")
        case "build": text("Faster sessions raise the pace you can hold.")
        case "peak": text("The work closest to your race. Sleep and eat well.")
        case "taper": text("Less running, so you start fresh. Trust the work you did.")
        case "recovery": text("Less running this week, so the training sinks in.")
        default: nil
        }
    }

    // MARK: Week

    static var previousWeek: String { text("Previous week") }
    static var nextWeek: String { text("Next week") }
    static func weekDates(_ first: String, _ last: String) -> String { text("\(first) to \(last)") }
    static func done(_ done: String, of planned: String) -> String { text("\(done) done of \(planned)") }
    static func planned(_ distance: String, runs: Int, time: String) -> String {
        runs == 1 ? text("\(distance) in 1 run, about \(time)") : text("\(distance) in \(runs) runs, about \(time)")
    }
    static var today: String { text("Today") }
    static var restDay: String { text("Rest day") }
    static var openSession: String { text("Open the session") }

    /// Where a session stands. One whose day is over waits for the next sync to find its run or mark it missed.
    /// Nil for a past session that was run and that nothing else is known of any more: it has no mark
    /// (`PlanProgress.unmarked`).
    static func state(_ state: SessionState, isPast: Bool, wasRun: Bool = false) -> String? {
        switch state {
        case .done: text("Done")
        case .partlyDone: text("Partly done")
        case .missed: text("Missed")
        case .skipped: text("Skipped")
        case .today: today
        case .planned where isPast && wasRun: nil
        case .planned where isPast, .rest where isPast: text("Not matched yet")
        case .planned, .rest: text("Planned")
        }
    }

    /// "Planned: Threshold run. Easy running only for now.", never why.
    static func held(_ change: HeldChange) -> String {
        switch change.kind {
        case .race: return heldRace
        case .rest: return text("Planned: \(change.planned). No running for now.")
        case .easy: return text("Planned: \(change.planned). Easy running only for now.")
        case .shorter:
            guard let before = change.cutFrom, let most = change.maxMin else {
                return text("Planned: \(change.planned). Easy running only for now.")
            }
            return most == 1
                ? text("Planned: \(change.planned), \(before) minutes. Up to 1 minute for now.")
                : text("Planned: \(change.planned), \(before) minutes. Up to \(most) minutes for now.")
        }
    }

    // MARK: Changes

    static func headline(_ change: PlanChange, isRebuilt: Bool) -> String {
        switch change.kind {
        case .checkpointRaise: text("You got fitter, so your paces are a little faster")
        case .gap: text("Made easier after your break")
        case .eased: text("Made easier for now")
        case .manual where isRebuilt: text("You rebuilt your plan")
        case .manual: text("You changed your plan")
        }
    }
    static var waiting: String { text("Waiting for another day") }
    static var showDays: String { text("See the days") }
    static var hideDays: String { text("Hide the days") }
    static func before(_ session: String) -> String { text("Before: \(session)") }
    static func now(_ session: String) -> String { text("Now: \(session)") }
    static var undo: String { text("Undo") }

    /// A reason with its dates (YYYY-MM-DD in the engine's sentence) as the phone writes them.
    static func reason(_ reason: String) -> String {
        reason.replacing(#/\d{4}-\d{2}-\d{2}/#) { PlanDates.day(String($0.output)) }
    }

    // MARK: Limits

    static var limitsTitle: String { text("How hard this week is") }
    static func limitsEasy(_ share: String) -> String { text("\(share)% of it is easy running") }
    static func limit(_ distance: String, most: String, status: String) -> String {
        text("\(distance) of \(most) at most · \(status)")
    }
    static var longRun: String { text("Long run") }
    static func limitStatus(_ status: String) -> String {
        switch status {
        case "over": text("Over the limit")
        case "at": text("Near the limit")
        default: text("OK")
        }
    }
    /// A pace zone's name by its letter; the letter itself for one this version does not know.
    static func zone(_ letter: String) -> String {
        switch letter {
        case "E": text("Easy")
        case "M": text("Marathon")
        case "T": text("Threshold")
        case "I": text("Interval")
        case "R": text("Fast repeats")
        default: letter
        }
    }

    // MARK: Menu

    static var rebuild: String { text("Rebuild from today") }
    static var rebuildTitle: String { text("Rebuild from today?") }
    static var rebuildText: String {
        text("The runs you moved go back to their usual days. Days off, races and rest for pain stay as they are.")
    }
    static var rebuildConfirm: String { text("Rebuild") }
    static var undoLast: String { text("Undo the last change") }
    static var more: String { text("More plan actions") }
    static var delete: String { text("Delete plan") }
    static var deleteTitle: String { text("Delete your plan?") }
    static var deleteText: String {
        text("Your runs and your race goal stay. You can undo this until you make another plan.")
    }
    static var deleteConfirm: String { text("Delete") }
    static var deleted: String { text("Plan deleted") }
    static var deletedText: String { text("You can bring it back until you make another plan.") }
    static var restored: String { text("Your plan is back") }
    static var restoreFailed: String { text("Couldn't bring the plan back.") }
    static var askCoach: String { text("Ask the coach") }

    // MARK: Stop

    static var pausedTitle: String { text("Your plan waits") }
    static var pausedText: String {
        text(
            """
            While training is paused, Stride shows no runs or paces and changes nothing. Your plan is saved and comes \
            back when the pause ends.
            """)
    }
    static var pausedNone: String { text("You can build a plan when the pause ends.") }

    static var noPaces: String { text("No paces for this plan yet") }
    static var noPacesText: String { text("Stride needs a recent run or race to work them out.") }
}
