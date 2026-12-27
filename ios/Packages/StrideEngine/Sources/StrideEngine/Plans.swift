internal import StrideEngineKt

// Plans and plan progress are engine documents: Swift reads them through the typed views below and stores them as
// `json` (the same JSON Android stores), but never builds or edits one itself. The engine builds, matches and
// re-plans them.

/// A prescribed session (`coach.ts#WorkoutSuggestion`), read-only. Structured steps stay in the plan's JSON.
public struct PlanSession: Codable, Sendable, Equatable {
    /// "easy", "long", "recovery", "tempo", "threshold", "interval", "repetition", "race", "rest", "cross_training".
    public let type: String
    /// The intensity label ("E", "M", "T", "I", "R"...), when set.
    public let label: String?
    public let title: String
    public let description: String
    public let date: String?
    public let targetDistanceM: Double?
    public let targetDurationSec: Double?
    public let targetPaceSecPerKm: Double?
    public let targetHrZone: Int?
    public let targetTss: Double?
    public let rationale: String
    public let vdot: Double?
    public let thresholdSpeedMps: Double?
    public let libraryId: String?
    public let source: String?
}

/// One day of a plan week (day 1 = Monday ... 7 = Sunday).
public struct PlanDay: Encodable, Sendable {
    public let day: Int
    /// YYYY-MM-DD, when the plan dates its days.
    public let date: String?
    public let sessions: [PlanSession]

    let ref: KotlinRef<StrideEngineKt.SciencePlanDay>

    private enum CodingKeys: String, CodingKey {
        case day, date, sessions
    }

    /// A PlanDay from engine JSON.
    public init(json: String) throws {
        self.init(try Bridge.call { try Bridge.kotlin.decodeDay(json: json) })
    }
}

/// One week of a plan (`coach.ts#PlanWeek`).
public struct PlanWeek: Encodable, Sendable {
    public let weekNumber: Int
    /// "base", "build", "peak", "taper" or "recovery".
    public let phase: String
    /// Daniels phase "I"-"IV"; nil on legacy plans and marathon 2Q weeks.
    public let danielsPhase: String?
    public let focus: String
    public let targetTss: Double?
    public let targetDistanceKm: Double?
    /// This week's long run may go past the normal limits (#1219); nil in every other week.
    public let extraLongRun: Bool?
    public let days: [PlanDay]

    let ref: KotlinRef<StrideEngineKt.SciencePlanWeek>

    private enum CodingKeys: String, CodingKey {
        case weekNumber, phase, danielsPhase, focus, targetTss, targetDistanceKm, extraLongRun, days
    }

    /// PlanWeeks from an engine JSON array.
    public static func list(json: String) throws -> [PlanWeek] {
        try Bridge.call { try Bridge.kotlin.decodeWeeks(json: json) }.map(PlanWeek.init)
    }
}

/// A training plan (`coach.ts#TrainingPlan`): an engine document with a typed, read-only view.
public struct TrainingPlan: Encodable, Sendable {
    public let id: String
    public let createdAt: String
    public let goal: RaceGoal
    /// YYYY-MM-DD.
    public let startDate: String
    public let endDate: String?
    public let summary: String?
    public let weeks: [PlanWeek]
    /// Nil: a race plan.
    public let kind: PlanKind?
    /// "daniels", or nil on a legacy plan.
    public let methodology: String?
    public let revision: Int?
    public let replannedFrom: String?
    public let replanReason: String?

    let ref: KotlinRef<StrideEngineKt.ScienceTrainingPlan>

    private enum CodingKeys: String, CodingKey {
        case id, createdAt, goal, startDate, endDate, summary, weeks, kind, methodology, revision, replannedFrom
        case replanReason
    }

    /// A stored plan, read by the engine (throws on a document the engine cannot read).
    public init(json: String) throws {
        self.init(try Bridge.call { try Bridge.kotlin.decodePlan(json: json) })
    }

    /// The plan as engine JSON, for storage: the format Android stores and `init(json:)` reads.
    public var json: String { Bridge.kotlin.encodePlan(plan: ref.value) }
}

/// One planned session's progress (`coach.ts#PlanProgressEntry`).
public struct PlanProgressEntry: Codable, Sendable, Equatable {
    public enum Status: String, Codable, Sendable {
        case completed, partial, missed, skipped
    }

    public enum Source: String, Codable, Sendable {
        case matcher, user
    }

    /// `<date>.<index>`.
    public let key: String
    public let date: String
    public let index: Int
    public let status: Status
    public let activityId: String?
    public let actualDistanceM: Double?
    public let actualDurationSec: Double?
    public let actualPaceSecPerKm: Double?
    public let matchedAt: String?
    public let source: Source
}

/// Durable plan progress (`coach.ts#PlanProgress`): an engine document with a typed, read-only view.
public struct PlanProgress: Encodable, Sendable {
    public let planId: String
    public let updatedAt: String
    public let entries: [PlanProgressEntry]
    public let overrides: [PlanProgressOverride]

    let ref: KotlinRef<StrideEngineKt.SciencePlanProgress>

    private enum CodingKeys: String, CodingKey {
        case planId, updatedAt, entries, overrides
    }

    /// Stored progress, read by the engine.
    public init(json: String) throws {
        self.init(try Bridge.call { try Bridge.kotlin.decodeProgress(json: json) })
    }

    /// The progress as engine JSON, for storage.
    public var json: String { Bridge.kotlin.encodeProgress(progress: ref.value) }
}

/// Session counts and adherence (`coach.ts#PlanProgressSummary`).
public struct PlanProgressSummary: Codable, Sendable, Equatable {
    public let planId: String
    public let asOf: String
    public let total: Int
    public let completed: Int
    public let partial: Int
    public let missed: Int
    public let skipped: Int
    public let pending: Int
    /// Nil with nothing decided yet.
    public let adherencePct: Double?
}

/// A guardrail finding (`coach.ts#GuardrailViolation`). `severity`: "error" or "warning".
public struct GuardrailViolation: Codable, Sendable, Equatable {
    public let rule: String
    public let message: String
    public let severity: String
    public let weekNumber: Int?
    /// "strong", "moderate" or "weak"; nil on legacy rules.
    public let evidence: String?
}

/// A plan's guardrail verdict.
public struct PlanValidation: Codable, Sendable, Equatable {
    public let valid: Bool
    public let violations: [GuardrailViolation]
    public let repaired: Bool
}

/// The history-derived inputs a plan was built from (`plan-inputs.ts#DanielsPlanInputs`).
public struct PlanInputs: Codable, Sendable, Equatable {
    public let vdot: Double
    /// "race", "time_trial", "profile", "training" or "threshold".
    public let vdotSource: String
    public let recentWeeklyKm: Double
    public let measuredWeeklyKm: Double
    /// How many recent runs the inputs read.
    public let recentRunCount: Int
}

/// What ``StrideEngine/buildPlan(_:)`` builds.
public struct PlanBuild: Sendable {
    public let plan: TrainingPlan
    public let validation: PlanValidation
    /// What the repair passes changed.
    public let repairs: [GuardrailViolation]
    public let inputs: PlanInputs
}

/// A plan request: the athlete's history and the goal (`danielsPlanInputs` + `buildAthletePlan`).
public struct PlanRequest: Codable, Sendable, Equatable {
    public var profile = AthleteProfile()
    /// Every run the athlete has (the inputs read the last weeks before `asOf`).
    public var runs: [PlanHistoryRun] = []
    /// The reference instant (ISO-8601 or YYYY-MM-DD).
    public var asOf: String
    public var currentVdot: GivenVdot?
    public var trainingVdot: Double?
    public var goal: RaceGoal
    /// YYYY-MM-DD, a Monday.
    public var startDate: String
    public var weeks: Int
    public var planId: String
    public var preferences: PlanPreferences?
    public var kind: PlanKind?
    public var peakKm: Double?
    public var athleteContext: AthleteGuardrailContext?

    public init(asOf: String, goal: RaceGoal, startDate: String, weeks: Int, planId: String) {
        self.asOf = asOf
        self.goal = goal
        self.startDate = startDate
        self.weeks = weeks
        self.planId = planId
    }
}

/// Options of a re-plan (`replan.ts#ReplanOptions`).
public struct ReplanOptions: Codable, Sendable, Equatable {
    /// The reference instant: days before its date are history.
    public var asOf: String
    public var profile = AthleteProfile()
    /// Every real run the athlete has.
    public var runs: [PlanHistoryRun] = []
    /// Free text, stored as the plan's replanReason.
    public var reason: String?
    public var currentVdot: GivenVdot?
    public var trainingVdot: Double?
    public var athleteContext: AthleteGuardrailContext?
    public var gap: ReplanGap?
    /// Days a check-in holds: the rebuild gives none of them more than the plan had, and nothing hard.
    public var held: [HeldDays] = []

    public init(asOf: String) {
        self.asOf = asOf
    }

    public init(from decoder: any Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        asOf = try c.decode(String.self, forKey: .asOf)
        profile = try c.decodeIfPresent(AthleteProfile.self, forKey: .profile) ?? AthleteProfile()
        runs = try c.decodeIfPresent([PlanHistoryRun].self, forKey: .runs) ?? []
        reason = try c.decodeIfPresent(String.self, forKey: .reason)
        currentVdot = try c.decodeIfPresent(GivenVdot.self, forKey: .currentVdot)
        trainingVdot = try c.decodeIfPresent(Double.self, forKey: .trainingVdot)
        athleteContext = try c.decodeIfPresent(AthleteGuardrailContext.self, forKey: .athleteContext)
        gap = try c.decodeIfPresent(ReplanGap.self, forKey: .gap)
        held = try c.decodeIfPresent([HeldDays].self, forKey: .held) ?? []
    }
}

/// Whether a plan has the longer long runs the runner asked for (#1219), and why not.
public struct ExtraLongRuns: Sendable, Equatable {
    public let on: Bool
    /// The refusal's wire value: "weekly_km", "paused", ...
    public let refusal: String?
    /// The refusal in the runner's words.
    public let reason: String?
}

/// A re-planned season (`replan.ts#ReplanResult`).
public struct ReplanResult: Sendable {
    /// Kept history plus the regenerated remainder.
    public let plan: TrainingPlan
    /// Kept entries unchanged, regenerated keys dropped.
    public let progress: PlanProgress?
    public let validation: PlanValidation
    public let inputs: PlanInputs
    /// The first day that may have been regenerated (YYYY-MM-DD).
    public let replannedFrom: String
    /// 1-based number of the first week rebuilt.
    public let fromWeek: Int
    public let keptDays: [String]
    public let regeneratedDays: [String]
    public let repairs: [GuardrailViolation]
    /// No rebuild was safe, so the saved plan was only made easier.
    public let savedPlanEased: Bool
    /// The longer long runs of the rebuilt weeks; nil when the runner did not ask for them, or the last one is over.
    public let extraLongRuns: ExtraLongRuns?
}

/// The phase-allocation options a re-plan enters with (`season.ts#DanielsAllocationOptions`).
public struct EntryOptions: Codable, Sendable, Equatable {
    public let skipPhaseI: Bool?
    public let startAtIII: Bool?
    public let returningFromBreak: Bool?
}

/// matchPlan's activities, overrides and options.
public struct MatchRequest: Codable, Sendable, Equatable {
    public var activities: [Activity]
    public var overrides: [PlanProgressOverride] = []
    /// The reference instant (ISO-8601).
    public var asOf: String
    /// The athlete's anchors, for each activity's intensity.
    public var profile: AthleteProfile?
    /// Activities deleted upstream: their kept matches are dropped.
    public var removedActivityIds: [String]?

    public init(activities: [Activity], asOf: String) {
        self.activities = activities
        self.asOf = asOf
    }
}

// MARK: - Mapping from the Kotlin objects

extension PlanSession {
    init(_ k: StrideEngineKt.ScienceWorkoutSuggestion) {
        self.init(
            type: Bridge.wire(k.type), label: k.label.map { Bridge.wire($0) }, title: k.title,
            description: Bridge.kotlin.sessionDescription(session: k), date: k.date,
            targetDistanceM: k.targetDistanceM.double, targetDurationSec: k.targetDurationSec.double,
            targetPaceSecPerKm: k.targetPaceSecPerKm.double, targetHrZone: k.targetHrZone.int,
            targetTss: k.targetTss.double, rationale: k.rationale, vdot: k.vdot.double,
            thresholdSpeedMps: k.thresholdSpeedMps.double, libraryId: k.libraryId, source: k.source)
    }
}

extension PlanDay {
    init(_ k: StrideEngineKt.SciencePlanDay) {
        ref = KotlinRef(k)
        day = Int(k.day)
        date = k.date
        sessions = k.sessions.map(PlanSession.init)
    }
}

extension PlanWeek {
    init(_ k: StrideEngineKt.SciencePlanWeek) {
        ref = KotlinRef(k)
        weekNumber = Int(k.weekNumber)
        phase = Bridge.wire(k.phase)
        danielsPhase = k.danielsPhase.map { Bridge.wire($0) }
        focus = k.focus
        targetTss = k.targetTss.double
        targetDistanceKm = k.targetDistanceKm.double
        extraLongRun = k.extraLongRun.bool
        days = k.days.map(PlanDay.init)
    }
}

extension RaceGoal {
    init(_ k: StrideEngineKt.ScienceRaceGoal) {
        self.init(
            distance: RaceDistance(rawValue: Bridge.wire(k.distance)) ?? .custom,
            customDistanceM: k.customDistanceM.double, name: k.name, date: k.date, goalTimeSec: k.goalTimeSec.double,
            preferences: k.preferences.map { p in
                PlanPreferences(
                    runDaysPerWeek: Int(p.runDaysPerWeek), longRunDay: Int(p.longRunDay),
                    qualityDays: p.qualityDays?.map { Int($0.int32Value) },
                    unavailableDays: p.unavailableDays?.map { Int($0.int32Value) }, units: p.units,
                    extraLongRuns: p.extraLongRuns.bool)
            })
    }
}

extension TrainingPlan {
    init(_ k: StrideEngineKt.ScienceTrainingPlan) {
        ref = KotlinRef(k)
        id = k.id
        createdAt = k.createdAt
        goal = RaceGoal(k.goal)
        startDate = k.startDate
        endDate = k.endDate
        summary = k.summary
        weeks = k.weeks.map(PlanWeek.init)
        kind = k.kind.flatMap { PlanKind(rawValue: Bridge.wire($0)) }
        methodology = k.methodology.map { Bridge.wire($0) }
        revision = k.revision.int
        replannedFrom = k.replannedFrom
        replanReason = k.replanReason
    }
}

extension PlanProgress {
    init(_ k: StrideEngineKt.SciencePlanProgress) {
        ref = KotlinRef(k)
        planId = k.planId
        updatedAt = k.updatedAt
        entries = k.entries.map { e in
            PlanProgressEntry(
                key: e.key, date: e.date, index: Int(e.index),
                status: PlanProgressEntry.Status(rawValue: Bridge.wire(e.status)) ?? .missed,
                activityId: e.activityId, actualDistanceM: e.actualDistanceM.double,
                actualDurationSec: e.actualDurationSec.double, actualPaceSecPerKm: e.actualPaceSecPerKm.double,
                matchedAt: e.matchedAt, source: PlanProgressEntry.Source(rawValue: Bridge.wire(e.source)) ?? .matcher)
        }
        overrides = k.overrides.map { o in
            PlanProgressOverride(
                key: o.key, action: PlanProgressOverride.Action(rawValue: Bridge.wire(o.action)) ?? .done,
                setAt: o.setAt)
        }
    }
}

extension GuardrailViolation {
    init(_ k: StrideEngineKt.ScienceGuardrailViolation) {
        self.init(
            rule: k.rule, message: k.message, severity: k.severity, weekNumber: k.weekNumber.int,
            evidence: k.evidence.map { Bridge.wire($0) })
    }
}

extension PlanValidation {
    init(_ k: StrideEngineKt.SciencePlanValidation) {
        self.init(valid: k.valid, violations: k.violations.map(GuardrailViolation.init), repaired: k.repaired)
    }
}

extension PlanInputs {
    init(_ k: StrideEngineKt.ScienceDanielsPlanInputs) {
        self.init(
            vdot: k.vdot, vdotSource: Bridge.wire(k.vdotSource), recentWeeklyKm: k.recentWeeklyKm,
            measuredWeeklyKm: k.measuredWeeklyKm, recentRunCount: k.recentRuns.count)
    }
}

// MARK: - Entry points

extension StrideEngine {
    /// A Daniels plan for the goal from the athlete's history (`danielsPlanInputs` + `buildAthletePlan`). Throws
    /// when no plan passes the guardrails.
    public func buildPlan(_ request: PlanRequest) throws -> PlanBuild {
        let json = try Bridge.json(request)
        let k = try Bridge.call { try Bridge.kotlin.buildPlan(requestJson: json) }
        return PlanBuild(
            plan: TrainingPlan(k.plan), validation: PlanValidation(k.validation),
            repairs: k.repairs.map(GuardrailViolation.init), inputs: PlanInputs(k.inputs))
    }

    /// Matches the plan's sessions to activities (`matchPlan`). Feed the result back as `prior` next time.
    public func matchPlan(_ plan: TrainingPlan, request: MatchRequest, prior: PlanProgress? = nil) throws
        -> PlanProgress
    {
        let json = try Bridge.json(request)
        return PlanProgress(
            try Bridge.call {
                try Bridge.kotlin.matchPlan(plan: plan.ref.value, requestJson: json, prior: prior?.ref.value)
            })
    }

    /// Session counts and adherence as of `asOf` (`summarizeProgress`).
    public func progressSummary(_ plan: TrainingPlan, progress: PlanProgress?, asOf: String) throws
        -> PlanProgressSummary
    {
        let k = try Bridge.call {
            try Bridge.kotlin.summarizeProgress(plan: plan.ref.value, progress: progress?.ref.value, asOf: asOf)
        }
        return PlanProgressSummary(
            planId: k.planId, asOf: k.asOf, total: Int(k.total), completed: Int(k.completed), partial: Int(k.partial),
            missed: Int(k.missed), skipped: Int(k.skipped), pending: Int(k.pending), adherencePct: k.adherencePct.double
        )
    }

    /// Rebuilds the rest of the plan from today, keeping the past (`replan`). Throws a ``ReplanError`` when the plan
    /// is over, misaligned, or no rebuild passes the guardrails.
    public func replan(plan: TrainingPlan, progress: PlanProgress?, options: ReplanOptions) throws -> ReplanResult {
        let json = try Bridge.json(options)
        let k = try Bridge.call {
            try Bridge.kotlin.replan(plan: plan.ref.value, progress: progress?.ref.value, optionsJson: json)
        }
        return ReplanResult(
            plan: TrainingPlan(k.plan), progress: k.progress.map(PlanProgress.init),
            validation: PlanValidation(k.validation), inputs: PlanInputs(k.inputs), replannedFrom: k.replannedFrom,
            fromWeek: Int(k.fromWeek), keptDays: k.keptDays, regeneratedDays: k.regeneratedDays,
            repairs: k.repairs.map(GuardrailViolation.init), savedPlanEased: k.savedPlanEased,
            extraLongRuns: k.extraLongRuns.map {
                ExtraLongRuns(on: $0.on, refusal: $0.refusal.map { Bridge.wire($0) }, reason: $0.reason)
            })
    }

    /// The Monday of the week a re-plan as of `asOf` starts from (`replanWeekStart`).
    public func replanWeekStart(plan: TrainingPlan, asOf: String) throws -> String {
        try Bridge.call { try Bridge.kotlin.replanWeekStart(plan: plan.ref.value, asOf: asOf) }
    }

    /// The phase-allocation options a re-plan enters with after `pastWeeks` (`replanEntryOptions`).
    public func replanEntryOptions(pastWeeks: [PlanWeek]) throws -> EntryOptions {
        let k = try Bridge.call { try Bridge.kotlin.replanEntryOptions(pastWeeks: pastWeeks.map(\.ref.value)) }
        return EntryOptions(
            skipPhaseI: k.skipPhaseI.bool, startAtIII: k.startAtIII.bool, returningFromBreak: k.returningFromBreak.bool)
    }

    /// `progress` with the regenerated days' entries and overrides dropped (`replanProgress`).
    public func replanProgress(plan: TrainingPlan, progress: PlanProgress?, regenerated: [String]) throws
        -> PlanProgress?
    {
        try Bridge.call {
            try Bridge.kotlin.replanProgress(
                plan: plan.ref.value, progress: progress?.ref.value, regenerated: regenerated)
        }.map(PlanProgress.init)
    }

    /// The date of `day` in `week` of `plan` (`planDayDate`).
    public func planDayDate(plan: TrainingPlan, week: PlanWeek, day: PlanDay) throws -> String {
        try Bridge.call {
            try Bridge.kotlin.planDayDate(plan: plan.ref.value, week: week.ref.value, day: day.ref.value)
        }
    }
}
