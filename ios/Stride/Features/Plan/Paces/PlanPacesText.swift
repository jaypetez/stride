import Foundation
import StrideEngine

/// The Paces view's identifiers for the UI tests.
enum PlanPacesID {
    static let card = "plan.paces"
    static let fitness = "plan.paces.fitness"
    static let heat = "plan.heat"
    static let heatSwitch = "plan.heat.switch"
    static let heatResult = "plan.heat.result"
    static let add = "plan.trial.add"
    static let notice = "plan.trial.notice"
    static let undo = "plan.trial.undo"
    static let rebuild = "plan.trial.rebuild"
    static let sheet = "plan.trial.sheet"
    static let close = "plan.trial.close"
    static let time = "plan.trial.time"
    static let distance = "plan.trial.distance"
    static let date = "plan.trial.date"
    static let temperature = "plan.trial.temp"
    static let error = "plan.trial.error"
    static let save = "plan.trial.save"

    static func pace(_ zone: String) -> String { "plan.pace.\(zone)" }
    static func choice(_ metres: Double?) -> String { "plan.trial.\(metres.map { String(Int($0)) } ?? "other")" }
    static func change(_ id: String) -> String { "plan.trial.edit.\(id)" }
    static func remove(_ id: String) -> String { "plan.trial.remove.\(id)" }
}

/// The words of Plan → Paces (IOS-127), from the `PlanPaces` String Catalog: the copy of Android's `feature/plan`
/// strings. Every number in them is engine text.
enum PlanPacesText {
    private static func text(_ value: String.LocalizationValue) -> String {
        String(localized: value, table: "PlanPaces")
    }

    static var title: String { text("Your training paces") }
    static func subtitle(_ score: String) -> String { text("From your fitness score, \(score)") }

    /// A pace's name, for its letter.
    static func zone(_ letter: String) -> String {
        switch letter {
        case "E": text("Easy")
        case "M": text("Marathon")
        case "T": text("Threshold")
        case "I": text("Interval")
        default: text("Fast repeats")
        }
    }

    static func feel(_ letter: String) -> String {
        switch letter {
        case "E": text("You can chat")
        case "M": text("Steady for hours")
        case "T": text("Comfortably hard")
        case "I": text("Hard, for minutes")
        default: text("Quick and smooth")
        }
    }

    static func usual(_ range: String) -> String { text("Usually \(range)") }
    static var byFeel: String { text("By feel") }

    // MARK: Fitness score

    static var fitnessTitle: String { text("Your fitness score today") }

    /// "45.3, from your time trial on Sun 22 Nov: 5 km in 19:00."
    static func fitness(_ fitness: FitnessScore) -> String {
        let score = fitness.vdotText
        if let date = fitness.date, let distance = fitness.distanceText, let time = fitness.timeText {
            let day = PlanDates.day(date)
            return fitness.source == .timeTrial
                ? text("\(score), from your time trial on \(day): \(distance) in \(time).")
                : text("\(score), from your race on \(day): \(distance) in \(time).")
        }
        return fitness.source == .profile
            ? text("\(score), from your profile.") : text("\(score), worked out from your training.")
    }

    static func planScore(_ score: String) -> String { text("This plan's paces use \(score).") }

    // MARK: Heat

    static var heatTitle: String { text("Running in the heat?") }
    static var heatText: String { text("Slow these paces for the weather") }
    static var temperature: String { text("Temperature") }
    static var dewPoint: String { text("Dew point") }
    static var dewPointHint: String { text("The dew point says how sticky the air is. Weather apps list it.") }
    static var cooler: String { text("Cooler") }
    static var warmer: String { text("Warmer") }
    static var drier: String { text("Lower dew point") }
    static var damper: String { text("Higher dew point") }

    // MARK: Time trials

    static var trials: String { text("Time trials") }
    static var trialsText: String { text("A hard solo run shows how fit you are now, without a race.") }
    static var add: String { text("Add a time trial") }
    static var change: String { text("Change this time trial") }
    static var formText: String { text("One hard effort over a known distance, on your own.") }
    static func laps(_ laps: String) -> String { text("\(laps) track laps") }
    static var distance: String { text("Distance") }
    static var other: String { text("Other") }
    static var yourTime: String { text("Your time") }
    static var timePrompt: String { text("mm:ss") }
    static var date: String { text("The day you ran it") }
    static var addTemperature: String { text("It was warm or cold? Add the temperature") }
    static var save: String { text("Save") }
    static var close: String { text("Close") }

    static func line(_ trial: TimeTrialText) -> String {
        let distance = trial.distance
        let time = trial.time
        return text("\(distance) in \(time)")
    }
    static func changeLabel(_ distance: String, _ day: String) -> String { text("Change \(distance) on \(day)") }
    static func removeLabel(_ distance: String, _ day: String) -> String { text("Remove \(distance) on \(day)") }

    static var undo: String { text("Undo") }
    static var rebuild: String { text("Rebuild") }
    static var notSaved: String { text("Not saved yet") }
    static var saveFailed: String { text("The time trial could not be saved.") }

    static func notice(_ notice: TimeTrialNotice) -> String {
        switch notice {
        case .saved: text("Time trial saved. It counts from your next sync, or rebuild now.")
        case .changed: text("Time trial changed. It counts from your next sync.")
        case .removed: text("Time trial removed")
        case .failed: text("The change could not be saved.")
        }
    }

    /// Why a form cannot be saved.
    static func problem(_ check: TimeTrialCheck, units: Units) -> String {
        switch check.problem {
        case .distance where units == .imperial: text("Enter a distance from 1 to 62 miles.")
        case .distance: text("Enter a distance from 1 to 100 km.")
        case .time: text("Enter your time as mm:ss or h:mm:ss.")
        default: check.message ?? saveFailed
        }
    }
}
