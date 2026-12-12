import Foundation
import StrideEngine

/// The plan screen's words (IOS-046), from the `Plan` String Catalog (`Plan.xcstrings`): the copy of Android's
/// `feature/plan` strings, in plain words and sentence case. Every number in them is engine text; dates are printed
/// for the phone's locale by ``PlanDates``.
enum PlanText {
    private static func text(_ value: String.LocalizationValue) -> String {
        String(localized: value, table: "Plan")
    }

    // MARK: Screen

    static var title: String { text("Training plan") }
    static var loadErrorTitle: String { text("Couldn't load this screen") }
    static var loadErrorMessage: String {
        text("Stride couldn't read your data. It is still on this device; try again.")
    }
    static var tryAgain: String { text("Try again") }

    // MARK: Form

    static var kindRace: String { text("Race") }
    static var kindBuild: String { text("Build fitness") }
    static var kindLabel: String { text("Plan type") }
    static var raceIntro: String {
        text(
            """
            Set a race goal and Stride builds a periodised plan — base, build, peak and taper — that passes the \
            safety guardrails (ramp rate, rest days, no back-to-back hard days, long-run cap).
            """)
    }
    static var buildIntro: String {
        text(
            """
            No race? Stride builds your fitness from where you are — base then build, with a recovery week every \
            4th week and no taper — and checks it against the same safety guardrails.
            """)
    }
    static var raceDistance: String { text("Race distance") }
    static var custom: String { text("Custom") }
    static func customDistanceLabel(_ unit: String) -> String { text("Distance in \(unit)") }
    static var raceDate: String { text("Race date") }
    static var goalTime: String { text("Goal time (optional)") }
    static var goalTimePlaceholder: String { text("h:mm:ss") }
    static var create: String { text("Create plan") }
    static func startNote(_ earliest: String) -> String {
        text("Plans end on race day and run up to 24 weeks. Earliest race: \(earliest).")
    }
    static var buildStartNote: String { text("Fitness builds start next Monday and run 4 to 16 weeks.") }
    static var goalTimeError: String { text("Enter the goal time as h:mm:ss or mm:ss.") }
    static var customDistanceError: String { text("Enter a race distance between 1 and 100 km.") }
    static var createFailed: String { text("The plan could not be created. Try again.") }
    static var nowhereToSave: String { text("There is nowhere to save the plan.") }
    static var buildLength: String { text("Plan length") }
    static func buildWeeks(_ weeks: Int) -> String { text("\(weeks) weeks") }
    static var fewerWeeks: String { text("Fewer weeks") }
    static var moreWeeks: String { text("More weeks") }
    static func seed(hours: String, longest: String) -> String {
        text("Based on your last 4 weeks: \(hours) h/week · longest run \(longest) min")
    }
    static var noSeed: String { text("Not enough recent runs — starting from a gentle default") }
    static var runDays: String { text("Run days per week") }
    static func runDaysValue(_ days: Int) -> String { text("\(days) run days a week") }
    static var longRunDay: String { text("Long-run day") }
    static var availabilityHint: String {
        text("The week keeps at least one rest day; hard days never land back to back.")
    }
    static var notSaved: String { text("Plan not saved") }
    static var notSavedSubtitle: String { text("It broke the safety guardrails even after repair") }
    static var notSavedHint: String { text("Try a later race date or a shorter distance.") }

    /// A race distance's name, as Android's form chips show it.
    static func distance(_ distance: RaceDistance) -> String {
        switch distance {
        case .fiveK: text("5K")
        case .tenK: text("10K")
        case .half: text("Half")
        case .marathon: text("Marathon")
        case .custom: custom
        }
    }

    // MARK: Plan header

    static func goal(_ time: String) -> String { text("Goal \(time)") }
    static var noGoal: String { text("No goal time") }
    static func buildTitle(_ weeks: Int) -> String { text("\(weeks)-week fitness build") }
    static var buildSubtitle: String { text("No race · base and build") }
    static func dates(_ start: String, _ end: String) -> String {
        text("\(start) – \(end) · checked against the safety guardrails")
    }
    static func repairs(_ list: String) -> String { text("Adjusted to stay safe: \(list)") }

    // MARK: Season strip

    static var stripTitle: String { text("Season") }
    static func stripDescription(_ summary: String) -> String {
        text("Season strip, planned and completed distance per week. \(summary)")
    }
    static var stripRace: String { text("Race") }
    static func stripPlanned(_ unit: String) -> String { text("Planned \(unit)") }
    static func stripDone(_ unit: String) -> String { text("Completed \(unit)") }
    static var stripLetters: String { text("M T I R: quality sessions") }
    static func stripCheckpoint(week: Int, from before: String, to after: String) -> String {
        text("VDOT checkpoint in week \(week): \(before) to \(after).")
    }
    static func phaseDaniels(_ phase: String) -> String { text("Phase \(phase)") }

    // MARK: Caps

    static func capsTitle(_ week: Int) -> String { text("Intensity vs caps · week \(week)") }
    static var capsSubtitle: String { text("Longest session per zone vs its cap") }
    static func capsDescription(_ week: Int) -> String {
        text("Intensity against the per-session caps, week \(week)")
    }
    static func capsEasy(_ distance: String, share: String) -> String {
        text("\(distance) easy, \(share)% of the week")
    }
    static func capsValue(_ session: String, cap: String) -> String { text("\(session) of \(cap)") }
    static var capsLong: String { text("Long") }

    /// A cap status in words: colour never carries it alone.
    static func capStatus(_ status: String) -> String {
        switch status {
        case "over": text("over cap")
        case "at": text("near cap")
        default: text("within cap")
        }
    }

    // MARK: Pace ladder

    static var ladderTitle: String { text("Training paces") }
    static func ladderSubtitle(_ vdot: String) -> String { text("VDOT \(vdot) · E M T I R, slow to fast") }
    static func ladderDescription(_ vdot: String) -> String { text("Pace ladder at VDOT \(vdot), slow to fast") }
    static func ladderValue(_ label: String, unit: String, per400: String, per400Unit: String) -> String {
        text("\(label) \(unit) · \(per400) \(per400Unit)")
    }

    // MARK: Agenda

    static func week(_ number: Int) -> String { text("Week \(number)") }
    static func currentWeek(_ number: Int) -> String { text("Week \(number) · this week") }
    static var raceWeek: String { text("Race week") }
    static func weekTss(_ tss: String) -> String { text("\(tss) TSS") }
    static var today: String { text("Today") }
    static func day(_ number: Int) -> String { text("Day \(number)") }
    static var rest: String { text("Rest") }
    static func zone(_ letter: String) -> String { text("Zone \(letter)") }

    /// A mesocycle phase's name ("base" ... "recovery").
    static func phase(_ phase: String) -> String {
        switch phase {
        case "base": text("Base")
        case "build": text("Build")
        case "peak": text("Peak")
        case "taper": text("Taper")
        default: text("Recovery")
        }
    }

    // MARK: Delete

    static var delete: String { text("Delete plan") }
    static var deleteTitle: String { text("Delete plan?") }
    static var deleteText: String {
        text("Your race goal stays on your profile; you can create a new plan any time.")
    }
    static var deleteConfirm: String { text("Delete") }
    static var cancel: String { text("Cancel") }
}
