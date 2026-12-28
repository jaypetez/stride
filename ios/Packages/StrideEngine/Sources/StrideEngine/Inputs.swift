// Engine inputs: plain Swift values in the engine's wire format (packages/schemas field names and enum spellings).
// They cross the bridge as JSON and are decoded by the engine's own serializers, so every field means exactly what
// it means on Android. Fields with an engine default decode leniently (missing = the default).

public enum RaceDistance: String, Codable, Sendable, CaseIterable {
    case fiveK = "5k"
    case tenK = "10k"
    case half
    case marathon
    case custom
}

public enum Sex: String, Codable, Sendable {
    case male, female, unspecified
}

public enum Units: String, Codable, Sendable {
    case metric, imperial
}

public enum ExperienceLevel: String, Codable, Sendable {
    case beginner, intermediate, advanced
}

/// Where a resolved VDOT came from (`vdot-resolver.ts#VdotSource`).
public enum VdotSource: String, Codable, Sendable {
    case race
    case timeTrial = "time_trial"
    case profile
    case training
}

/// A race plan (nil kind) or a build block.
public enum PlanKind: String, Codable, Sendable {
    case race, build
}

/// When the athlete can run (`athlete.ts#PlanPreferences`).
public struct PlanPreferences: Codable, Sendable, Equatable {
    public var runDaysPerWeek: Int = 5
    /// 1 (Monday) - 7 (Sunday).
    public var longRunDay: Int = 7
    public var qualityDays: [Int]?
    public var unavailableDays: [Int]?
    /// "km" or "mi".
    public var units: String = "km"
    /// The runner asks for long runs of 28 to 32 km in a marathon plan (#1219); nil means off.
    public var extraLongRuns: Bool?

    public init(
        runDaysPerWeek: Int = 5, longRunDay: Int = 7, qualityDays: [Int]? = nil, unavailableDays: [Int]? = nil,
        units: String = "km", extraLongRuns: Bool? = nil
    ) {
        self.runDaysPerWeek = runDaysPerWeek
        self.longRunDay = longRunDay
        self.qualityDays = qualityDays
        self.unavailableDays = unavailableDays
        self.units = units
        self.extraLongRuns = extraLongRuns
    }

    public init(from decoder: any Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        runDaysPerWeek = try c.decodeIfPresent(Int.self, forKey: .runDaysPerWeek) ?? 5
        longRunDay = try c.decodeIfPresent(Int.self, forKey: .longRunDay) ?? 7
        qualityDays = try c.decodeIfPresent([Int].self, forKey: .qualityDays)
        unavailableDays = try c.decodeIfPresent([Int].self, forKey: .unavailableDays)
        units = try c.decodeIfPresent(String.self, forKey: .units) ?? "km"
        extraLongRuns = try c.decodeIfPresent(Bool.self, forKey: .extraLongRuns)
    }
}

/// A race goal (`athlete.ts#RaceGoal`).
public struct RaceGoal: Codable, Sendable, Equatable {
    public var distance: RaceDistance = .tenK
    public var customDistanceM: Double?
    public var name: String?
    /// YYYY-MM-DD.
    public var date: String?
    public var goalTimeSec: Double?
    public var preferences: PlanPreferences?

    public init(
        distance: RaceDistance = .tenK, customDistanceM: Double? = nil, name: String? = nil, date: String? = nil,
        goalTimeSec: Double? = nil, preferences: PlanPreferences? = nil
    ) {
        self.distance = distance
        self.customDistanceM = customDistanceM
        self.name = name
        self.date = date
        self.goalTimeSec = goalTimeSec
        self.preferences = preferences
    }

    public init(from decoder: any Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        distance = try c.decodeIfPresent(RaceDistance.self, forKey: .distance) ?? .tenK
        customDistanceM = try c.decodeIfPresent(Double.self, forKey: .customDistanceM)
        name = try c.decodeIfPresent(String.self, forKey: .name)
        date = try c.decodeIfPresent(String.self, forKey: .date)
        goalTimeSec = try c.decodeIfPresent(Double.self, forKey: .goalTimeSec)
        preferences = try c.decodeIfPresent(PlanPreferences.self, forKey: .preferences)
    }
}

/// The athlete model (`athlete.ts#AthleteProfile`).
public struct AthleteProfile: Codable, Sendable, Equatable {
    public var id: String = "me"
    public var name: String?
    public var sex: Sex = .unspecified
    public var age: Int?
    public var weightKg: Double?
    public var units: Units = .metric
    public var experienceLevel: ExperienceLevel = .intermediate
    /// Functional threshold speed, m/s.
    public var thresholdSpeedMps: Double?
    public var lthr: Double?
    public var maxHr: Double?
    public var restingHr: Double?
    public var vdot: Double?
    public var anchorsUpdatedAt: String?
    public var goals: String?
    public var injuryHistory: [String] = []
    public var medicalClearance: Bool = false
    public var healthFlags: [String] = []
    public var updatedAt: String?

    public init() {}

    public init(from decoder: any Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        id = try c.decodeIfPresent(String.self, forKey: .id) ?? "me"
        name = try c.decodeIfPresent(String.self, forKey: .name)
        sex = try c.decodeIfPresent(Sex.self, forKey: .sex) ?? .unspecified
        age = try c.decodeIfPresent(Int.self, forKey: .age)
        weightKg = try c.decodeIfPresent(Double.self, forKey: .weightKg)
        units = try c.decodeIfPresent(Units.self, forKey: .units) ?? .metric
        experienceLevel = try c.decodeIfPresent(ExperienceLevel.self, forKey: .experienceLevel) ?? .intermediate
        thresholdSpeedMps = try c.decodeIfPresent(Double.self, forKey: .thresholdSpeedMps)
        lthr = try c.decodeIfPresent(Double.self, forKey: .lthr)
        maxHr = try c.decodeIfPresent(Double.self, forKey: .maxHr)
        restingHr = try c.decodeIfPresent(Double.self, forKey: .restingHr)
        vdot = try c.decodeIfPresent(Double.self, forKey: .vdot)
        anchorsUpdatedAt = try c.decodeIfPresent(String.self, forKey: .anchorsUpdatedAt)
        goals = try c.decodeIfPresent(String.self, forKey: .goals)
        injuryHistory = try c.decodeIfPresent([String].self, forKey: .injuryHistory) ?? []
        medicalClearance = try c.decodeIfPresent(Bool.self, forKey: .medicalClearance) ?? false
        healthFlags = try c.decodeIfPresent([String].self, forKey: .healthFlags) ?? []
        updatedAt = try c.decodeIfPresent(String.self, forKey: .updatedAt)
    }
}

/// A race result as predictions read it (`predictions.ts#PredictionRace`).
public struct PredictionRace: Codable, Sendable, Equatable {
    public var activityId: String
    /// YYYY-MM-DD.
    public var date: String
    public var name: String
    /// Metres.
    public var distance: Double
    /// Seconds.
    public var movingTime: Double
    public var vdot: Double
    public var isRace: Bool
    /// "scorer" or "user".
    public var decidedBy: String?

    public init(
        activityId: String, date: String, name: String, distance: Double, movingTime: Double, vdot: Double,
        isRace: Bool, decidedBy: String? = nil
    ) {
        self.activityId = activityId
        self.date = date
        self.name = name
        self.distance = distance
        self.movingTime = movingTime
        self.vdot = vdot
        self.isRace = isRace
        self.decidedBy = decidedBy
    }
}

/// One day of load (`metrics.ts#DailyLoad`).
public struct DailyLoad: Codable, Sendable, Equatable {
    /// YYYY-MM-DD.
    public var date: String
    public var tss: Double
    public var durationSec: Double
    public var distanceM: Double
    /// "rtss", "hrtss", "trimp", "duration" or "none".
    public var method: String
    public var activityIds: [String] = []

    public init(
        date: String, tss: Double, durationSec: Double, distanceM: Double, method: String, activityIds: [String] = []
    ) {
        self.date = date
        self.tss = tss
        self.durationSec = durationSec
        self.distanceM = distanceM
        self.method = method
        self.activityIds = activityIds
    }

    public init(from decoder: any Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        date = try c.decode(String.self, forKey: .date)
        tss = try c.decode(Double.self, forKey: .tss)
        durationSec = try c.decode(Double.self, forKey: .durationSec)
        distanceM = try c.decode(Double.self, forKey: .distanceM)
        method = try c.decode(String.self, forKey: .method)
        activityIds = try c.decodeIfPresent([String].self, forKey: .activityIds) ?? []
    }
}

/// A run as the plan inputs read it (`plan-inputs.ts#PlanHistoryRun`).
public struct PlanHistoryRun: Codable, Sendable, Equatable {
    /// YYYY-MM-DD (the local day).
    public var date: String
    public var distanceM: Double
    /// The schema's wire value: "run", "trail_run", ...
    public var sportType: String
    /// The source marked it as a race.
    public var race: Bool?

    public init(date: String, distanceM: Double, sportType: String = "run", race: Bool? = nil) {
        self.date = date
        self.distanceM = distanceM
        self.sportType = sportType
        self.race = race
    }
}

/// The resolver's current VDOT the caller already has.
public struct GivenVdot: Codable, Sendable, Equatable {
    public var vdot: Double?
    public var source: VdotSource?

    public init(vdot: Double? = nil, source: VdotSource? = nil) {
        self.vdot = vdot
        self.source = source
    }
}

/// The athlete side of the guardrail context: seed CTL/ATL and experience.
public struct AthleteGuardrailContext: Codable, Sendable, Equatable {
    public var seedCtl: Double?
    public var seedAtl: Double?
    public var experienceLevel: ExperienceLevel?

    public init(seedCtl: Double? = nil, seedAtl: Double? = nil, experienceLevel: ExperienceLevel? = nil) {
        self.seedCtl = seedCtl
        self.seedAtl = seedAtl
        self.experienceLevel = experienceLevel
    }
}

/// A run of days that must stay as easy as they are, first and last day included (`disruptions.ts#HeldDays`).
public struct HeldDays: Codable, Sendable, Equatable {
    public var from: String
    public var to: String
    /// Fever or severe pain today: a changed plan puts no run back on any day. Whoever holds days has to say it.
    public var stop: Bool

    public init(from: String, to: String, stop: Bool) {
        self.from = from
        self.to = to
        self.stop = stop
    }
}

/// A training break a re-plan starts from (`replan.ts#ReplanGap`).
public struct ReplanGap: Codable, Sendable, Equatable {
    public var days: Int
    /// DRF4 Table 9.1 multiplier on the current VDOT, 0-1.
    public var vdotFactor: Double

    public init(days: Int, vdotFactor: Double) {
        self.days = days
        self.vdotFactor = vdotFactor
    }
}

/// A normalized activity as the plan matcher reads it (`activity.ts#Activity`, without streams).
public struct Activity: Codable, Sendable, Equatable {
    public var id: String
    /// "strava", "upload" or "manual".
    public var source: String
    /// "run", "trail_run", "treadmill_run", "walk", "hike" or "other".
    public var sportType: String
    public var name: String
    /// ISO-8601 UTC start.
    public var startDate: String
    /// ISO-8601 local start; its first 10 characters are the activity's day.
    public var startDateLocal: String?
    public var timezone: String?
    /// Metres.
    public var distance: Double
    /// Seconds.
    public var movingTime: Double
    /// Seconds.
    public var elapsedTime: Double
    public var totalElevationGain: Double = 0
    public var averageSpeed: Double?
    public var maxSpeed: Double?
    public var averageHeartrate: Double?
    public var maxHeartrate: Double?
    public var hasHeartrate: Bool = false
    public var averageCadence: Double?
    public var trainer: Bool = false
    public var manual: Bool = false
    public var isRaceFlagged: Bool?

    public init(
        id: String, source: String = "upload", sportType: String = "run", name: String, startDate: String,
        startDateLocal: String? = nil, distance: Double, movingTime: Double, elapsedTime: Double
    ) {
        self.id = id
        self.source = source
        self.sportType = sportType
        self.name = name
        self.startDate = startDate
        self.startDateLocal = startDateLocal
        self.distance = distance
        self.movingTime = movingTime
        self.elapsedTime = elapsedTime
    }
}

/// A user override of one plan session (`coach.ts#PlanProgressOverride`).
public struct PlanProgressOverride: Codable, Sendable, Equatable {
    public enum Action: String, Codable, Sendable {
        case done, skipped, unlink
    }

    /// `<date>.<index>`.
    public var key: String
    public var action: Action
    /// ISO-8601.
    public var setAt: String

    public init(key: String, action: Action, setAt: String) {
        self.key = key
        self.action = action
        self.setAt = setAt
    }
}
