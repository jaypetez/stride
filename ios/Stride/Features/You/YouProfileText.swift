import Foundation

/// The profile form's wording (Android core:ui's `profile_*` strings). The rules and their bounds are the engine's
/// (`ProfileRules`); the errors, sexes, units and race distances use onboarding's words (`ProfileError.message`,
/// `ProfileSex.label`, `ProfileUnits.label`, `RaceLabel`).
enum YouProfileText {
    private static func text(_ value: String.LocalizationValue) -> String {
        String(localized: value, table: "You")
    }

    /// A long sentence: its key is split into parts only to keep the lines short.
    private static func text(joining parts: String...) -> String {
        String(localized: String.LocalizationValue(stringLiteral: parts.joined()), table: "You")
    }

    static var name: String { text("Name") }
    static var birthYear: String { text("Birth year") }
    static var sex: String { text("Sex") }
    static var heartRate: String { text("Heart rate (optional)") }
    static var heartRateHint: String {
        text(
            joining: "Leave blank and Stride estimates max and threshold HR from your workouts. ",
            "For resting HR it uses 60.")
    }
    static var maxHr: String { text("Max HR (bpm)") }
    static var restingHr: String { text("Resting HR (bpm)") }
    static var thresholdHr: String { text("Threshold HR (bpm)") }
    static var raceGoal: String { text("Race goal (optional)") }
    static var raceNone: String { text("None") }
    static var raceDay: String { text("Race day") }
    static var pickRaceDay: String { text("Pick race date") }
    static func useRaceDay(_ day: String) -> String { text("Use \(day)") }
    static var save: String { text("Save") }
    static var saveNote: String {
        text(
            joining: "Saving works out your zones, training load and fitness again ",
            "from all your runs.")
    }
    static var saveFailed: String { text("Couldn't save your profile. Please try again.") }
}
