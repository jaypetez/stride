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

    // MARK: Race

    static func customDistanceLabel(_ unit: String) -> String { text("Distance in \(unit)") }

    /// A race distance's name, as Android's form chips show it.
    static func distance(_ distance: RaceDistance) -> String {
        switch distance {
        case .fiveK: text("5K")
        case .tenK: text("10K")
        case .half: text("Half")
        case .marathon: text("Marathon")
        case .custom: text("Custom")
        }
    }

    // MARK: Agenda

    static func phaseDaniels(_ phase: String) -> String { text("Phase \(phase)") }

    static func week(_ number: Int) -> String { text("Week \(number)") }
    static func currentWeek(_ number: Int) -> String { text("Week \(number) · this week") }
    static var today: String { text("Today") }
    static func day(_ number: Int) -> String { text("Day \(number)") }
    static var rest: String { text("Rest") }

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

    static var cancel: String { text("Cancel") }
}
