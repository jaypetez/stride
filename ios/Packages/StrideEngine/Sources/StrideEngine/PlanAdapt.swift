internal import StrideEngineKt

// The adaptive plan (IOS-047): the plan adaptation loop Android's `PlanAdaptation` runs (core:shared `PlanAdapt`).
// The engine decides every change (a VDOT raise, a break, "Re-plan now", the check-in, the undo); Swift loads the
// stored rows, passes them in, and stores the plan and the state it gets back. The state is an engine document (the
// guardrail context a revision passed and the loop's log): Swift stores it as text next to the plan and never reads
// it, except through ``StrideEngine/adaptBanner(stateJson:)``.

/// One day's resting HR as stored (`daily_wellness`), bpm.
public struct AdaptWellnessRow: Codable, Sendable, Equatable {
    public let date: String
    public let restingHr: Int

    public init(date: String, restingHr: Int) {
        self.date = date
        self.restingHr = restingHr
    }
}

/// One `daily_load` row as the loop reads it.
public struct AdaptLoadRow: Codable, Sendable, Equatable {
    public let date: String
    public let load: Double
    public let ctl: Double
    public let atl: Double
    public let tsb: Double

    public init(date: String, load: Double, ctl: Double, atl: Double, tsb: Double) {
        self.date = date
        self.load = load
        self.ctl = ctl
        self.atl = atl
        self.tsb = tsb
    }
}

/// What the loop reads from the store, as rows.
public struct PlanAdaptRows: Codable, Sendable, Equatable {
    /// Every stored activity, oldest first.
    public var activities: [RecordedActivity] = []
    /// The runner's profile as stored (the engine resolves its anchors from the activities).
    public var profile = RunnerProfile()
    /// The saved plan's stored progress.
    public var entries: [ProgressRow] = []
    public var overrides: [ProgressOverrideRow] = []
    public var races: [RaceResultRow] = []
    public var raceOverrides: [StoredRaceVerdict] = []
    /// Resting HR by day (the engine keeps the days the loop reads).
    public var wellness: [AdaptWellnessRow] = []
    /// The daily-load series, sorted by date.
    public var dailyLoads: [AdaptLoadRow] = []
    /// Every stored wellness day in full: readiness as Android scores it, from resting HR, HRV, sleep and load. Nil keeps
    /// the older score over `wellness`, which knows less.
    public var recovery: [TodayWellnessRow]?
    /// The stored load of every activity: the limits on running are seeded from the runs alone. Nil uses `dailyLoads`.
    public var loads: [AdaptActivityLoad]?
    /// The runner's answers about energy, soreness and stress. They stay on the phone (ADR 0011).
    public var selfReports: [SelfReport] = []
    /// The time trials and race conditions the runner typed in, for their fitness score.
    public var vdotInputs = VdotUserInputs()

    public init() {}

    private enum CodingKeys: String, CodingKey {
        case activities, profile, entries, overrides, races, raceOverrides, wellness, dailyLoads, recovery, loads
        case selfReports, vdotInputs
    }

    /// A key that is absent is empty, as the engine reads it.
    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        func rows<T: Decodable>(_ key: CodingKeys) throws -> [T] { try c.decodeIfPresent([T].self, forKey: key) ?? [] }
        activities = try rows(.activities)
        profile = try c.decodeIfPresent(RunnerProfile.self, forKey: .profile) ?? RunnerProfile()
        entries = try rows(.entries)
        overrides = try rows(.overrides)
        races = try rows(.races)
        raceOverrides = try rows(.raceOverrides)
        wellness = try rows(.wellness)
        dailyLoads = try rows(.dailyLoads)
        recovery = try c.decodeIfPresent([TodayWellnessRow].self, forKey: .recovery)
        loads = try c.decodeIfPresent([AdaptActivityLoad].self, forKey: .loads)
        selfReports = try rows(.selfReports)
        vdotInputs = try c.decodeIfPresent(VdotUserInputs.self, forKey: .vdotInputs) ?? VdotUserInputs()
    }
}

/// One activity's stored load and how it was worked out (`activity_metrics`).
public struct AdaptActivityLoad: Codable, Sendable, Equatable {
    public let activityId: Int64
    public let load: Double
    /// The stored `loadMethod`.
    public let method: String

    public init(activityId: Int64, load: Double, method: String) {
        self.activityId = activityId
        self.load = load
        self.method = method
    }
}

/// How the runner says they feel on a day, each from 1 to 5. A health answer: it stays on the phone (ADR 0011).
public struct SelfReport: Codable, Sendable, Equatable {
    public let date: String
    public let energy: Int
    public let soreness: Int
    public let stress: Int

    public init(date: String, energy: Int, soreness: Int, stress: Int) {
        self.date = date
        self.energy = energy
        self.soreness = soreness
        self.stress = stress
    }
}

/// One call of the loop: the state stored with the plan, the rows and the clock.
public struct PlanAdaptRequest: Codable, Sendable, Equatable {
    /// The state stored with the plan revision (nil for a plan saved before IOS-047).
    public var stateJson: String?
    public var rows: PlanAdaptRows
    /// YYYY-MM-DD in the phone's zone.
    public var today: String
    /// The current instant (ISO-8601) in the phone's zone: the engine reads its first ten characters as the day.
    public var now: String
    /// The phone's zone (IANA or offset).
    public var zone: String
    /// The kept illness answer as it is stored, from an app that keeps no other; nil without one.
    public var checkIn: String?
    /// Everything kept of the check-ins, pain too (``KeptCheckIns/stored``). It counts in place of `checkIn`.
    public var checkIns: String?

    public init(
        stateJson: String?, rows: PlanAdaptRows, today: String, now: String, zone: String, checkIn: String? = nil
    ) {
        self.stateJson = stateJson
        self.rows = rows
        self.today = today
        self.now = now
        self.zone = zone
        self.checkIn = checkIn
    }

    /// With everything `kept` of the check-ins.
    public init(stateJson: String?, rows: PlanAdaptRows, today: String, now: String, zone: String, kept: KeptCheckIns) {
        self.init(stateJson: stateJson, rows: rows, today: today, now: now, zone: zone)
        checkIns = kept.stored
    }
}

/// One day a change touched: the session before and after, and why.
public struct PlanDayChange: Codable, Sendable, Equatable {
    public let date: String
    public let before: String
    public let after: String
    public let reason: String
}

/// A change saved into the plan (`AppliedAdaptation`).
public struct PlanChange: Codable, Sendable, Equatable {
    public enum Kind: String, Codable, Sendable {
        /// A VDOT checkpoint raised the plan's training VDOT.
        case checkpointRaise = "checkpoint_raise"
        /// The plan adapted to a break.
        case gap
        /// The plan was made easier for now at its old paces, while a raise waits.
        case eased
        /// The runner re-planned by hand ("Re-plan now").
        case manual
    }

    public let key: String
    public let kind: Kind
    /// The day it was applied (YYYY-MM-DD).
    public let date: String
    /// The plan's revision after it.
    public let revision: Int
    /// Why, most important first.
    public let reasons: [String]
    public let changes: [PlanDayChange]
}

/// What one run of the loop decided.
public struct PlanAdaptDecision: Sendable {
    /// A new revision to save (the saved one becomes the previous revision, for one undo); nil: the plan stays.
    public let plan: TrainingPlan?
    /// The state to store with the plan (the new revision, or the saved plan when ``logChanged``).
    public let stateJson: String
    public let logChanged: Bool
    public let applied: PlanChange?
    /// Changes waiting for a later day ("Tomorrow: ...") or not applied, with why.
    public let pending: [String]
    /// The safety layer halted coaching: nothing changed.
    public let halted: Bool
}

/// What "Re-plan now" decided.
public enum ManualReplanOutcome: Sendable {
    /// Save `plan` with `stateJson` as a new revision (the saved one kept for one undo).
    case replanned(plan: TrainingPlan, stateJson: String, change: PlanChange)
    /// Nothing changed: `code` says why (nil: the rebuilt plan broke the guardrails).
    case refused(code: ReplanError.Code?)
    /// The plan predates Daniels plans and cannot be re-planned.
    case legacy
    /// A check-in stopped training: nothing is rebuilt until it ends.
    case paused
}

/// What an undo decided.
public enum PlanUndo: Sendable {
    /// Save `plan` with `stateJson` in place of the plan; `reasons` says why some longer long runs did not come back.
    /// `daysHeld`: a day a kept check-in holds stays easier than it was.
    case restored(plan: TrainingPlan, stateJson: String, reasons: [String], daysHeld: Bool)
    /// The change keeps the runner within limits that still hold: the plan stays as it is.
    case stays(reasons: [String])
}

/// The neck-check answers of the illness check-in.
public enum CheckInSymptom: String, CaseIterable, Codable, Sendable {
    case none = "NONE"
    case aboveNeck = "ABOVE_NECK"
    case systemic = "SYSTEMIC"
    case cardiac = "CARDIAC"
}

/// What the check-in did to today's plan. The saved plan never changes.
public struct CheckInResult: Codable, Sendable, Equatable {
    /// A red flag: only the safety message, no plan.
    public let halted: Bool
    /// Why, most important first.
    public let reasons: [String]
    public let changes: [PlanDayChange]
    /// Today's session titles after the rules; empty when halted or on a rest day.
    public let today: [String]
}

/// What the plan-changes banner shows.
public struct PlanAdaptBanner: Sendable, Equatable {
    /// The change behind the current revision; nil when there is none or it was undone.
    public let lastChange: PlanChange?
    /// What waits for a later day.
    public let pending: [String]
    /// The last day the loop ran (YYYY-MM-DD); the first open of a new day runs it again.
    public let checkedOn: String?
}

// MARK: - Entry points

extension StrideEngine {
    static var adapt: PlanAdaptBridge { PlanAdaptBridge.shared }

    /// A plan's stored progress rows as the engine's progress (the plan view's status marks).
    public func planProgress(planId: String, rows: ProgressRows) throws -> PlanProgress {
        struct Rows: Encodable {
            let entries: [ProgressRow]
            let overrides: [ProgressOverrideRow]
        }
        let json = try Bridge.json(Rows(entries: rows.entries, overrides: rows.overrides))
        return PlanProgress(try Bridge.call { try Self.adapt.progressFromRows(planId: planId, rowsJson: json) })
    }

    /// Runs the loop as of the request's day: a VDOT raise or a break the runner is back from may re-plan the rest
    /// of the plan, at most once a day; the rest waits.
    public func adaptPlan(_ plan: TrainingPlan, request: PlanAdaptRequest) throws -> PlanAdaptDecision {
        let json = try Bridge.json(request)
        let k = try Bridge.call { try Self.adapt.decide(plan: plan.ref.value, requestJson: json) }
        return PlanAdaptDecision(
            plan: k.plan.map { TrainingPlan($0) }, stateJson: k.stateJson, logChanged: k.logChanged,
            applied: k.applied.map { PlanChange($0) }, pending: k.pending, halted: k.halted)
    }

    /// "Re-plan now": rebuilds the rest of the plan as of the request's day, keeping the past.
    public func replanNow(_ plan: TrainingPlan, request: PlanAdaptRequest, reason: String?) throws
        -> ManualReplanOutcome
    {
        let json = try Bridge.json(request)
        let k = try Bridge.call { try Self.adapt.replanNow(plan: plan.ref.value, requestJson: json, reason: reason) }
        switch k.outcome {
        case "replanned":
            guard let next = k.plan, let state = k.stateJson, let change = k.change else {
                throw EngineError(message: "replanNow: a re-plan without a plan")
            }
            return .replanned(plan: TrainingPlan(next), stateJson: state, change: PlanChange(change))
        case "legacy":
            return .legacy
        case "paused":
            return .paused
        default:
            return .refused(code: k.code.map { ReplanError.Code(rawValue: $0) ?? .unknown })
        }
    }

    /// The illness check-in: today's adapted plan for `symptom`, read-only. The kept answer in the request decides, so
    /// a milder answer never shows an end to a stricter hold.
    public func checkIn(_ plan: TrainingPlan, request: PlanAdaptRequest, symptom: CheckInSymptom) throws
        -> CheckInResult
    {
        let json = try Bridge.json(request)
        let k = try Bridge.call {
            try Self.adapt.checkIn(plan: plan.ref.value, requestJson: json, symptom: symptom.rawValue)
        }
        return CheckInResult(
            halted: k.halted, reasons: k.reasons, changes: k.changes.map { PlanDayChange($0) }, today: k.today)
    }

    /// An undo of the last change of `plan`: `previous` comes back with its own state, and the undone change is
    /// dismissed. When that change had worked the days ahead out again, no day a kept check-in holds gets more running than
    /// it has now, or anything hard (#1277). No longer long run comes back over its limits (#1219).
    public func undo(_ plan: TrainingPlan, request: PlanAdaptRequest, previous: TrainingPlan, previousState: String?)
        throws -> PlanUndo
    {
        let json = try Bridge.json(request)
        let k = try Bridge.call {
            try Self.adapt.undo(
                plan: plan.ref.value, requestJson: json, previous: previous.ref.value, previousStateJson: previousState)
        }
        guard let next = k.plan, let state = k.stateJson else { return .stays(reasons: k.reasons) }
        return .restored(plan: TrainingPlan(next), stateJson: state, reasons: k.reasons, daysHeld: k.daysHeld)
    }

    /// The deleted `plan` and its state as they may come back: no longer long run comes back too soon after a break, an
    /// illness or pain (#1219). Nil when it comes back as it was. The request has the state and progress kept with it.
    public func broughtBack(_ plan: TrainingPlan, request: PlanAdaptRequest) throws
        -> (plan: TrainingPlan, stateJson: String)?
    {
        let json = try Bridge.json(request)
        let k = try Bridge.call { try Self.adapt.broughtBack(plan: plan.ref.value, requestJson: json) }
        guard let next = k.plan, let state = k.stateJson else { return nil }
        return (TrainingPlan(next), state)
    }

    /// False once a run was done on a day the last change of `plan`, one of single sessions, is about (#1330): its undo
    /// is then refused, so it is not offered. `previous` is the kept revision, `state` the saved plan's own.
    public func mayUndo(_ plan: TrainingPlan, state: String?, previous: TrainingPlan, progress: PlanProgress) -> Bool {
        Self.adapt.mayUndo(
            plan: plan.ref.value, stateJson: state, previous: previous.ref.value, progress: progress.ref.value)
    }

    /// The banner's facts from a stored state.
    public func adaptBanner(stateJson: String?) throws -> PlanAdaptBanner {
        let k = try Bridge.call { try Self.adapt.banner(stateJson: stateJson) }
        return PlanAdaptBanner(
            lastChange: k.lastChange.map { PlanChange($0) }, pending: k.pending, checkedOn: k.checkedOn)
    }
}

// MARK: - Mapping

extension PlanDayChange {
    init(_ k: StrideEngineKt.EngineDayChange) {
        self.init(date: k.date, before: k.before, after: k.after, reason: k.reason)
    }
}

extension PlanChange {
    init(_ k: StrideEngineKt.EnginePlanChange) {
        self.init(
            key: k.key, kind: Kind(rawValue: k.kind) ?? .manual, date: k.date, revision: Int(k.revision),
            reasons: k.reasons, changes: k.changes.map { PlanDayChange($0) })
    }
}
