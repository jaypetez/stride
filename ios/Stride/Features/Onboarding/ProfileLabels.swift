import Foundation
import StrideEngine

// The words the first start and You → Edit profile share, in Localizable.xcstrings.

/// The race-goal labels (Android's `race_*` strings), by the engine's distance key.
enum RaceLabel {
    static func text(for key: String) -> String {
        switch key {
        case "5k": String(localized: "5K")
        case "10k": String(localized: "10K")
        case "half": String(localized: "Half marathon")
        case "marathon": String(localized: "Marathon")
        default: key
        }
    }
}

extension ProfileSex {
    var label: String {
        switch self {
        case .female: String(localized: "Female")
        case .male: String(localized: "Male")
        case .unspecified: String(localized: "Prefer not to say")
        }
    }
}

extension ProfileUnits {
    var label: String {
        switch self {
        case .metric: String(localized: "Kilometres")
        case .imperial: String(localized: "Miles")
        }
    }
}

extension ProfileEntry {
    /// The text of a number field.
    subscript(field: ProfileField) -> String {
        get {
            switch field {
            case .birthYear: birthYear
            case .maxHr: maxHr
            case .restingHr: restingHr
            case .thresholdHr: thresholdHr
            case .name: name
            case .raceDate: raceDate ?? ""
            }
        }
        set {
            switch field {
            case .birthYear: birthYear = newValue
            case .maxHr: maxHr = newValue
            case .restingHr: restingHr = newValue
            case .thresholdHr: thresholdHr = newValue
            case .name: name = newValue
            case .raceDate: raceDate = newValue.isEmpty ? nil : newValue
            }
        }
    }
}

extension ProfileError {
    /// The message shown under the field (Android's `profile_error_*` strings). The bounds come from the engine.
    var message: String {
        let low = min.map(String.init) ?? ""
        let high = max.map(String.init) ?? ""
        switch problem {
        case .nameEmpty: return String(localized: "Enter your name")
        case .nameTooLong: return String(localized: "Use at most \(high) characters")
        case .birthYearEmpty: return String(localized: "Enter your birth year")
        case .birthYearRange: return String(localized: "Enter a year between \(low) and \(high)")
        case .bpmRange: return String(localized: "Enter \(low)–\(high) bpm, or leave blank")
        case .thresholdNotBelowMax: return String(localized: "Threshold HR must be below max HR")
        case .restingNotBelowMax: return String(localized: "Resting HR must be below max HR")
        case .raceDateMissing: return String(localized: "Pick the race date")
        case .raceDatePast: return String(localized: "The race date must be today or later")
        }
    }
}
