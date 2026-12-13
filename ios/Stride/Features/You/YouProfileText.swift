import Foundation
import StrideEngine

/// The profile form's wording (Android core:ui's `profile_*` strings). The rules and their bounds are the engine's
/// (`ProfileRules`); this only words its error codes.
enum YouProfileText {
    static let name = String(localized: "Name")
    static let birthYear = String(localized: "Birth year")
    static let sex = String(localized: "Sex")
    static let female = String(localized: "Female")
    static let male = String(localized: "Male")
    static let unspecified = String(localized: "Prefer not to say")
    static let heartRate = String(localized: "Heart rate (optional)")
    static let heartRateHint = String(localized: "Leave blank and Stride estimates these from your runs.")
    static let maxHr = String(localized: "Max HR (bpm)")
    static let restingHr = String(localized: "Resting HR (bpm)")
    static let thresholdHr = String(localized: "Threshold HR (bpm)")
    static let raceGoal = String(localized: "Race goal (optional)")
    static let raceNone = String(localized: "None")
    static let raceDay = String(localized: "Race day")
    static let save = String(localized: "Save")
    static let saveNote = String(
        localized: """
            Saving recalculates your zones, training load and fitness \
            from all your runs.
            """)
    static let saveFailed = String(localized: "Couldn't save your profile. Please try again.")

    /// "FEMALE", "MALE", "UNSPECIFIED" in the form's order.
    static let sexes = ["FEMALE", "MALE", "UNSPECIFIED"]

    static func sexLabel(_ sex: String) -> String {
        switch sex {
        case "FEMALE": female
        case "MALE": male
        default: unspecified
        }
    }

    /// "5K", "10K", "Half marathon", "Marathon" for the engine's race distance keys; nil is "None".
    static func raceLabel(_ key: String?) -> String {
        switch key {
        case "5k": String(localized: "5K")
        case "10k": String(localized: "10K")
        case "half": String(localized: "Half marathon")
        case "marathon": String(localized: "Marathon")
        default: raceNone
        }
    }

    /// The words for the codes without bounds.
    private static let messages = [
        "nameEmpty": String(localized: "Enter your name"),
        "birthYearEmpty": String(localized: "Enter your birth year"),
        "thresholdAboveMax": String(localized: "Threshold HR must be below max HR"),
        "restingAboveMax": String(localized: "Resting HR must be below max HR"),
        "raceDateMissing": String(localized: "Pick the race date"),
        "raceDatePast": String(localized: "The race date must be today or later"),
    ]

    /// The words for an engine error code, with its bounds.
    static func error(_ error: ProfileFieldError) -> String {
        let first = error.first ?? 0
        let last = error.last ?? 0
        switch error.code {
        case "nameLong":
            return String(localized: "Use at most \(first) characters")
        case "birthYearRange":
            return String(localized: "Enter a year between \(String(first)) and \(String(last))")
        case "bpmRange":
            return String(localized: "Enter \(first)–\(last) bpm, or leave blank")
        default:
            return messages[error.code] ?? YouText.failed
        }
    }
}
