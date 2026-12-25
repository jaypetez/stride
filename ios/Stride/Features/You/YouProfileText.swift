import Foundation

/// The profile form's wording (Android core:ui's `profile_*` strings). The rules and their bounds are the engine's
/// (`ProfileRules`); the errors, sexes, units and race distances use onboarding's words (`ProfileError.message`,
/// `ProfileSex.label`, `ProfileUnits.label`, `RaceLabel`).
enum YouProfileText {
    static let name = String(localized: "Name")
    static let birthYear = String(localized: "Birth year")
    static let sex = String(localized: "Sex")
    static let heartRate = String(localized: "Heart rate (optional)")
    static let heartRateHint = String(
        localized: """
            Leave blank and Stride estimates max and threshold HR from your workouts. \
            For resting HR it uses 60.
            """)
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
}
