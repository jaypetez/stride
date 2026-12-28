internal import StrideEngineKt

// The plan builder form (IOS-046): its dates and limits, the goal-time and custom-distance text, and the Daniels
// generation behind "Create plan", from core:shared's `PlanBuilder` (Android's plan generation runs the same code).

/// What the plan form collects (Android `PlanRequest`): a race (distance, race date, optional goal time) or a
/// fitness build of `weeks` weeks, and when the athlete can run.
public struct PlanFormRequest: Codable, Sendable, Equatable {
    public var kind: PlanKind = .race
    public var distance: RaceDistance = .tenK
    /// A custom race's distance, metres.
    public var customDistanceM: Double?
    /// YYYY-MM-DD.
    public var raceDate: String?
    public var goalTimeSec: Double?
    /// A build plan's length, 4-16.
    public var weeks: Int = 8
    public var preferences: PlanPreferences?

    public init(
        kind: PlanKind = .race, distance: RaceDistance = .tenK, customDistanceM: Double? = nil,
        raceDate: String? = nil, goalTimeSec: Double? = nil, weeks: Int = 8, preferences: PlanPreferences? = nil
    ) {
        self.kind = kind
        self.distance = distance
        self.customDistanceM = customDistanceM
        self.raceDate = raceDate
        self.goalTimeSec = goalTimeSec
        self.weeks = weeks
        self.preferences = preferences
    }

    public init(from decoder: any Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        kind = try c.decodeIfPresent(PlanKind.self, forKey: .kind) ?? .race
        distance = try c.decodeIfPresent(RaceDistance.self, forKey: .distance) ?? .tenK
        customDistanceM = try c.decodeIfPresent(Double.self, forKey: .customDistanceM)
        raceDate = try c.decodeIfPresent(String.self, forKey: .raceDate)
        goalTimeSec = try c.decodeIfPresent(Double.self, forKey: .goalTimeSec)
        weeks = try c.decodeIfPresent(Int.self, forKey: .weeks) ?? 8
        preferences = try c.decodeIfPresent(PlanPreferences.self, forKey: .preferences)
    }
}

/// One stored activity as the plan builder reads it. `sport` is the stored sport name ("RUN", "TREADMILL_RUN").
public struct PlanActivityRow: Codable, Sendable, Equatable {
    public var id: String
    /// The activity's local day, YYYY-MM-DD.
    public var localDate: String
    public var sport: String
    public var distanceM: Double
    public var durationSec: Double
    public var movingTimeSec: Double?
    /// The source marked it as a race.
    public var race: Bool?

    public init(
        id: String, localDate: String, sport: String, distanceM: Double, durationSec: Double,
        movingTimeSec: Double? = nil, race: Bool? = nil
    ) {
        self.id = id
        self.localDate = localDate
        self.sport = sport
        self.distanceM = distanceM
        self.durationSec = durationSec
        self.movingTimeSec = movingTimeSec
        self.race = race
    }
}

/// The CTL-ramp seed of the guardrails: today's fitness and fatigue, and the athlete's experience.
public struct PlanGuardrailSeed: Codable, Sendable, Equatable {
    public var seedCtl: Double?
    public var seedAtl: Double?
    public var experienceLevel: ExperienceLevel?

    public init(seedCtl: Double? = nil, seedAtl: Double? = nil, experienceLevel: ExperienceLevel? = nil) {
        self.seedCtl = seedCtl
        self.seedAtl = seedAtl
        self.experienceLevel = experienceLevel
    }
}

/// Everything the builder reads besides the form: the day, the new plan's identity, the athlete and the history.
public struct PlanBuildContext: Codable, Sendable, Equatable {
    /// YYYY-MM-DD.
    public var today: String
    /// ISO-8601 instant.
    public var createdAt: String
    public var planId: String
    public var profile = AthleteProfile()
    public var guardrail = PlanGuardrailSeed()
    public var activities: [PlanActivityRow] = []
    /// The score a time trial gives (``StrideEngine/planVdot(_:today:zone:)``); nil builds from recent training.
    public var currentVdot: GivenVdot?

    public init(today: String, createdAt: String, planId: String, activities: [PlanActivityRow] = []) {
        self.today = today
        self.createdAt = createdAt
        self.planId = planId
        self.activities = activities
    }

    public init(from decoder: any Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        today = try c.decode(String.self, forKey: .today)
        createdAt = try c.decode(String.self, forKey: .createdAt)
        planId = try c.decode(String.self, forKey: .planId)
        profile = try c.decodeIfPresent(AthleteProfile.self, forKey: .profile) ?? AthleteProfile()
        guardrail = try c.decodeIfPresent(PlanGuardrailSeed.self, forKey: .guardrail) ?? PlanGuardrailSeed()
        activities = try c.decodeIfPresent([PlanActivityRow].self, forKey: .activities) ?? []
        currentVdot = try c.decodeIfPresent(GivenVdot.self, forKey: .currentVdot)
    }
}

/// The plan form's dates (YYYY-MM-DD) and limits as of a day.
public struct PlanFormDefaults: Sendable, Equatable {
    /// The Monday the next plan starts on.
    public let planStartDate: String
    /// The earliest race date the form accepts: the Sunday that ends the first plan week.
    public let earliestRaceDate: String
    /// The race date the form opens with.
    public let defaultRaceDate: String
    public let minRunDays: Int
    public let maxRunDays: Int
    public let minBuildWeeks: Int
    public let maxBuildWeeks: Int
    public let defaultBuildWeeks: Int
}

/// A new plan's id and creation instant, as Android names them.
public struct PlanIdentity: Sendable, Equatable {
    public let planId: String
    public let createdAt: String
}

/// The recent running a new plan starts from (`FitnessSeed`), with its numbers as the build form prints them.
public struct PlanSeed: Sendable, Equatable {
    public let runCount: Int
    /// Hours per week, "3.5".
    public let weeklyHoursText: String
    /// The longest run in minutes, "95".
    public let longestRunMinText: String
}

/// What ``StrideEngine/buildFormPlan(_:context:kept:replacing:state:progress:deleted:log:)`` made of a request.
public enum FormPlanBuild: Sendable {
    /// Passed the guardrails, possibly after the `repairs`. `adaptState` is the state to store with the plan (the
    /// guardrail context it passed), which the adaptation loop reads (IOS-047). `isChanged`: runs or weeks were changed
    /// to keep it safe.
    case built(
        plan: TrainingPlan, validation: PlanValidation, repairs: [GuardrailViolation], adaptState: String?,
        isChanged: Bool)
    /// The request is unusable (the race is too soon, a build is too long...).
    case invalid(message: String)
    /// No plan passed the guardrails.
    case failed(message: String)
}

// MARK: - Entry points

extension StrideEngine {
    static var plans: PlanBridge { PlanBridge.shared }

    /// The form's dates and limits as of `today` (YYYY-MM-DD).
    public func planFormDefaults(today: String) throws -> PlanFormDefaults {
        let k = try Bridge.call { try Self.plans.formDefaults(today: today) }
        return PlanFormDefaults(
            planStartDate: k.planStartDate, earliestRaceDate: k.earliestRaceDate, defaultRaceDate: k.defaultRaceDate,
            minRunDays: Int(k.minRunDays), maxRunDays: Int(k.maxRunDays), minBuildWeeks: Int(k.minBuildWeeks),
            maxBuildWeeks: Int(k.maxBuildWeeks), defaultBuildWeeks: Int(k.defaultBuildWeeks))
    }

    /// A goal time typed as "1:45:00", "45:30" or "45" (minutes), in seconds; nil when it does not parse.
    public func parseGoalTime(_ text: String) -> Double? {
        Self.plans.parseGoalTime(text: text)?.doubleValue
    }

    /// Seconds as the goal-time field shows them, "1:45:00".
    public func formatGoalTime(_ seconds: Double) -> String {
        Self.plans.formatGoalTime(seconds: seconds)
    }

    /// A custom race distance typed in the display units ("15", "15.5"), in metres; nil outside 1-100 km.
    public func parseCustomDistance(_ text: String, units: Units) -> Double? {
        Self.plans.parseCustomDistance(text: text, imperial: units == .imperial)?.doubleValue
    }

    /// Metres as the custom-distance field shows them, "15.0".
    public func formatCustomDistance(_ metres: Double, units: Units) -> String {
        Self.plans.formatCustomDistance(metres: metres, imperial: units == .imperial)
    }

    /// The standard race a stored goal distance is (within 2 %), if any.
    public func raceDistance(forMetres metres: Double) -> RaceDistance? {
        Self.plans.raceDistanceFor(metres: metres).flatMap(RaceDistance.init(rawValue:))
    }

    /// The id and createdAt of a plan made at `epochSec` (whole seconds) in `zone` (IANA or offset): the engine reads
    /// the day it was made from createdAt.
    public func newPlanIdentity(epochSec: Int64, zone: String) -> PlanIdentity {
        PlanIdentity(
            planId: Self.plans.planId(epochSec: epochSec),
            createdAt: Self.plans.createdAt(epochSec: epochSec, zone: zone))
    }

    /// The last 4 weeks of running as of `today`; nil with fewer than 3 runs.
    public func fitnessSeed(_ rows: [PlanActivityRow], today: String) throws -> PlanSeed? {
        let json = try Bridge.json(rows)
        guard let k = try Bridge.call({ try Self.plans.fitnessSeed(rowsJson: json, today: today) }) else {
            return nil
        }
        let text = Self.plans.seedText(seed: k)
        return PlanSeed(
            runCount: Int(k.runCount), weeklyHoursText: text.weeklyHours, longestRunMinText: text.longestRunMin)
    }

    /// What to keep of a plan that is deleted, for the one built next: only the weeks of its longer long runs (#1219),
    /// with nothing of the runner's health; nil when it has none.
    public func longerLongRunsOnly(_ plan: TrainingPlan) -> TrainingPlan? {
        Self.plans.longerLongRunsOnly(plan: plan.ref.value).map { TrainingPlan($0) }
    }

    /// Builds the form's Daniels plan from the stored history (Android `generatePlan`). The plan passed the
    /// guardrails; nothing is stored. The days the `kept` check-ins hold are eased, and get no more than `before`, the
    /// plan it replaces, had on them. Longer long runs wait for what they, `before`, its stored adaptation `state` and
    /// its `progress` know of a break, an illness or pain (#1219). Without a plan to replace, `deleted` is the one
    /// deleted last, or what ``longerLongRunsOnly(_:)`` kept of it, with its state and progress: only longer long runs wait for
    /// it, and no day is eased for it. Of the `log` of the plans' days they wait for the last break.
    public func buildFormPlan(
        _ request: PlanFormRequest, context: PlanBuildContext, kept: KeptCheckIns,
        replacing before: TrainingPlan? = nil, state: String? = nil, progress: PlanProgress? = nil,
        deleted: TrainingPlan? = nil, log: PlanDayLog
    ) throws -> FormPlanBuild {
        let requestJson = try Bridge.json(request)
        let contextJson = try Bridge.json(context)
        let k = try Bridge.call {
            try Self.plans.buildFormPlan(
                requestJson: requestJson, contextJson: contextJson, kept: kept.kotlin, before: before?.ref.value,
                beforeState: state, progress: progress?.ref.value, deleted: deleted?.ref.value, log: log.stored)
        }
        switch k.outcome {
        case "built":
            guard let plan = k.plan, let validation = k.validation else {
                throw EngineError(message: "buildFormPlan: a built outcome without a plan")
            }
            return .built(
                plan: TrainingPlan(plan), validation: PlanValidation(validation),
                repairs: k.repairs.map(GuardrailViolation.init), adaptState: k.stateJson, isChanged: k.changed)
        case "invalid":
            return .invalid(message: k.message ?? "")
        default:
            return .failed(message: k.message ?? "")
        }
    }
}
