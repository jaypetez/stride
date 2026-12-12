internal import StrideEngineKt

// Onboarding (IOS-040): the profile form's rules, the PAR-Q screening and the health disclaimer, exactly as Android's
// onboarding runs them (`core:shared` ProfileRules, `core:science` Safety.kt, `safety.ts`). The app shows the result
// in its own words: errors are codes with the bounds their messages name, never text.

/// Sex as the stored profile spells it (`core:model` `Sex`).
public enum ProfileSex: String, Codable, Sendable, CaseIterable {
    case female = "FEMALE"
    case male = "MALE"
    case unspecified = "UNSPECIFIED"
}

/// The unit system as the stored profile spells it (`core:model` `UnitSystem`).
public enum ProfileUnits: String, Codable, Sendable, CaseIterable {
    case metric = "METRIC"
    case imperial = "IMPERIAL"
}

/// A field of the profile form that can be wrong (`ProfileField`).
public enum ProfileField: String, Codable, Sendable, CaseIterable {
    case name = "NAME"
    case birthYear = "BIRTH_YEAR"
    case maxHr = "MAX_HR"
    case restingHr = "RESTING_HR"
    case thresholdHr = "THRESHOLD_HR"
    case raceDate = "RACE_DATE"
}

/// What is wrong with a field (`ProfileProblem`); ``ProfileError/min`` and ``ProfileError/max`` carry the bounds.
public enum ProfileProblem: String, Codable, Sendable {
    case nameEmpty = "NAME_EMPTY"
    /// Longer than `max` characters.
    case nameTooLong = "NAME_TOO_LONG"
    case birthYearEmpty = "BIRTH_YEAR_EMPTY"
    /// Not a year from `min` to `max`.
    case birthYearRange = "BIRTH_YEAR_RANGE"
    /// Not a whole number of bpm from `min` to `max`.
    case bpmRange = "BPM_RANGE"
    case thresholdNotBelowMax = "THRESHOLD_NOT_BELOW_MAX"
    case restingNotBelowMax = "RESTING_NOT_BELOW_MAX"
    case raceDateMissing = "RACE_DATE_MISSING"
    case raceDatePast = "RACE_DATE_PAST"
}

/// One field's error (`ProfileError`).
public struct ProfileError: Codable, Sendable, Equatable {
    public let field: ProfileField
    public let problem: ProfileProblem
    public let min: Int?
    public let max: Int?

    public init(field: ProfileField, problem: ProfileProblem, min: Int? = nil, max: Int? = nil) {
        self.field = field
        self.problem = problem
        self.min = min
        self.max = max
    }
}

/// A race-goal distance the form offers (`ProfileRaceDistance`): `key` is `5k`, `10k`, `half` or `marathon`.
public struct ProfileRaceDistance: Codable, Sendable, Equatable, Identifiable {
    public let key: String
    public let metres: Double

    public var id: String { key }
}

/// The profile form as the user filled it in (`ProfileEntry`): numbers stay the text they typed.
public struct ProfileEntry: Codable, Sendable, Equatable {
    public var name = ""
    public var birthYear = ""
    public var sex = ProfileSex.unspecified
    public var unitSystem = ProfileUnits.metric
    public var maxHr = ""
    public var restingHr = ""
    public var thresholdHr = ""
    /// A ``ProfileRaceDistance/key``, or nil for no race goal.
    public var raceDistance: String?
    /// The race day, `YYYY-MM-DD`.
    public var raceDate: String?

    public init() {}

    public init(from decoder: any Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        name = try c.decodeIfPresent(String.self, forKey: .name) ?? ""
        birthYear = try c.decodeIfPresent(String.self, forKey: .birthYear) ?? ""
        sex = try c.decodeIfPresent(ProfileSex.self, forKey: .sex) ?? .unspecified
        unitSystem = try c.decodeIfPresent(ProfileUnits.self, forKey: .unitSystem) ?? .metric
        maxHr = try c.decodeIfPresent(String.self, forKey: .maxHr) ?? ""
        restingHr = try c.decodeIfPresent(String.self, forKey: .restingHr) ?? ""
        thresholdHr = try c.decodeIfPresent(String.self, forKey: .thresholdHr) ?? ""
        raceDistance = try c.decodeIfPresent(String.self, forKey: .raceDistance)
        raceDate = try c.decodeIfPresent(String.self, forKey: .raceDate)
    }
}

/// The result of ``StrideEngine/checkProfile(_:today:base:)``.
public struct ProfileCheck: Sendable, Equatable {
    /// The errors, in form order.
    public let errors: [ProfileError]
    /// The profile to store, in Android's stored format; nil unless there are no errors.
    public let profileJSON: String?

    public init(errors: [ProfileError], profileJSON: String?) {
        self.errors = errors
        self.profileJSON = profileJSON
    }

    public var isValid: Bool { errors.isEmpty }

    /// The error shown under `field`, if any.
    public func error(for field: ProfileField) -> ProfileError? {
        errors.first { $0.field == field }
    }
}

/// The PAR-Q screening (`safety.ts#ReadinessScreening`).
public struct ReadinessScreening: Codable, Sendable, Equatable {
    /// True only when every question was answered "no".
    public let cleared: Bool
    /// The questions answered "yes".
    public let flaggedQuestions: [String]
    /// Short labels for them (stored as the profile's health flags).
    public let healthFlags: [String]
}

extension StrideEngine {
    /// Checks the profile form against `today` (`YYYY-MM-DD`) with the rules Android's form uses. Fields the form does
    /// not edit are kept from `base`, a stored profile (``ProfileCheck/profileJSON``).
    public func checkProfile(_ entry: ProfileEntry, today: String, base: String? = nil) throws -> ProfileCheck {
        let json = try Bridge.json(entry)
        let check = try Bridge.call { try Bridge.kotlin.profileCheck(entryJson: json, today: today, baseJson: base) }
        let errors = try check.errors.map { error in
            guard
                let field = ProfileField(rawValue: Bridge.wire(error.field)),
                let problem = ProfileProblem(rawValue: Bridge.wire(error.problem))
            else {
                throw EngineError(message: "unknown profile error \(error.field) \(error.problem)")
            }
            return ProfileError(field: field, problem: problem, min: error.min.int, max: error.max.int)
        }
        return ProfileCheck(errors: errors, profileJSON: check.profileJson)
    }

    /// The form filled in from a stored profile (``ProfileCheck/profileJSON``), for editing it.
    public func profileEntry(stored profileJSON: String) throws -> ProfileEntry {
        let json = try Bridge.call { try Bridge.kotlin.profileEntry(profileJson: profileJSON) }
        do {
            return try JSONDecoder().decode(ProfileEntry.self, from: Data(json.utf8))
        } catch {
            throw EngineError(message: "could not read the profile entry: \(error)")
        }
    }

    /// What a number field keeps of `text` as it is typed: its digits, at most as many as the field takes.
    public func profileDigits(_ text: String, field: ProfileField) -> String {
        (try? Bridge.call { try Bridge.kotlin.profileDigits(text: text, field: field.rawValue) }) ?? ""
    }

    /// The race-goal distances the form offers, in order: 5K, 10K, half marathon, marathon.
    public var profileRaceDistances: [ProfileRaceDistance] {
        Bridge.kotlin.profileRaceDistances().map { ProfileRaceDistance(key: $0.key, metres: $0.metres) }
    }

    /// The PAR-Q questions, in order (contract text, `safety.ts#PARQ_QUESTIONS`).
    public var parqQuestions: [String] {
        Bridge.kotlin.parqQuestions()
    }

    /// The health disclaimer every surface shows (contract text, `safety.ts#DISCLAIMER`).
    public var healthDisclaimer: String {
        Bridge.kotlin.healthDisclaimer()
    }

    /// The PAR-Q screening of `answers` (true = yes, one per ``parqQuestions``), `safety.ts#screenReadiness`.
    public func screenReadiness(_ answers: [Bool]) -> ReadinessScreening {
        let screening = Bridge.kotlin.screenReadiness(answers: answers.map { KotlinBoolean(bool: $0) })
        return ReadinessScreening(
            cleared: screening.cleared,
            flaggedQuestions: screening.flaggedQuestions,
            healthFlags: screening.healthFlags
        )
    }
}
