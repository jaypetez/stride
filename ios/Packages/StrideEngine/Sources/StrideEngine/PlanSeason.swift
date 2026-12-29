import Foundation

/// The Plan tab's Season view (IOS-125), as Android's: for the app's own screen only, as it shows the weeks a check-in left.
public struct PlanSeason: Codable, Sendable, Equatable {
    /// One bar: the week's running planned and done. Only their sizes matter.
    public struct Bar: Codable, Sendable, Equatable {
        public enum Kind: String, Codable, Sendable, CaseIterable {
            case normal
            /// The week of today.
            case current
            /// The week of the race: the bar is the running around it.
            case race
        }

        public let weekNumber: Int
        public let plannedKm: Double
        public let doneKm: Double
        public let kind: Kind
    }

    /// Consecutive weeks with the same purpose: `phase` is the wire name, `name` its plain words.
    public struct Part: Codable, Sendable, Equatable {
        public let phase: String
        public let name: String
        public let weekNumbers: [Int]
    }

    /// The runner's fitness moved the training paces in this week, from one VDOT to another.
    public struct PaceChange: Codable, Sendable, Equatable {
        public let weekNumber: Int
        public let from: String
        public let to: String
        public let faster: Bool
    }

    public struct Biggest: Codable, Sendable, Equatable {
        public let weekNumber: Int
        public let distance: String
    }

    /// The race's own week: "42.2 km" of racing and "18 km" of running around it.
    public struct Race: Codable, Sendable, Equatable {
        public let weekNumber: Int
        public let raceText: String
        public let aroundText: String
    }

    public let bars: [Bar]
    /// The bars in words.
    public let summary: String
    public let doneText: String
    public let plannedText: String
    public let biggest: Biggest?
    public let race: Race?
    public let parts: [Part]
    public let paceChanges: [PaceChange]
    /// What was changed to keep the plan safe as it was built and is still in it.
    public let safety: [SafetyLine]
    /// The plan was built without any such change. False too when that is not known, for a plan an older version made.
    public let nothingChanged: Bool
}

/// Why a guardrail changed part of a new plan; the screens have the words.
public enum SafetyReason: String, Codable, Sendable, CaseIterable {
    case buildUp = "build_up"
    case longJump = "long_jump"
    case weekShare = "week_share"
    case timeOnFeet = "time_on_feet"
    case spacing
    case hardRuns = "hard_runs"
    case hardPart = "hard_part"
    case restDay = "rest_day"
    case limit
}

/// One changed run, or a whole week without a ``date``: "Long run, 9.4 km" before, "Long run, 8.6 km" now.
public struct SafetyLine: Codable, Sendable, Equatable {
    public let weekNumber: Int
    /// YYYY-MM-DD; nil for a whole week.
    public let date: String?
    /// Nil for a rest day.
    public let before: String?
    public let after: String?
    public let reasons: [SafetyReason]
    /// Other runs of the week took over some of the distance.
    public let moved: Bool
}
