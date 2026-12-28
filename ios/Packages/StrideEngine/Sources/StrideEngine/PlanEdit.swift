import Foundation
internal import StrideEngineKt

// The runner's own changes to the plan, and the weeks on plan (IOS-115): core:shared's rules, which Android uses too.
// The check-ins come first: while they stop training there is no edit, no run goes onto a day they hold, and a preview is
// saved only while the plan and the check-ins are still the ones it was worked out with.

/// One change to the plan. Dates are YYYY-MM-DD; a day moves with everything on it.
public enum PlanEditRequest: Codable, Sendable, Equatable {
    case move(from: String, to: String)
    case swap(first: String, second: String)
    case shorten(date: String, minutes: Double)
    case skip(date: String)
    case timeOff(from: String, to: String)
    case days(Days)
    case goal(Goal)
    case addTuneUp(date: String, distanceM: Double, name: String?)
    case removeTuneUp(date: String)
    case moveTuneUp(from: String, to: String)

    /// Days are 1 (Monday) to 7 (Sunday); nil keeps what the plan has.
    public struct Days: Codable, Sendable, Equatable {
        public var runDaysPerWeek: Int?
        public var longRunDay: Int?
        public var qualityDays: [Int]?
        public var unavailableDays: [Int]?

        public init(
            runDaysPerWeek: Int? = nil, longRunDay: Int? = nil, qualityDays: [Int]? = nil, unavailableDays: [Int]? = nil
        ) {
            self.runDaysPerWeek = runDaysPerWeek
            self.longRunDay = longRunDay
            self.qualityDays = qualityDays
            self.unavailableDays = unavailableDays
        }
    }

    /// What changes of the race; nil keeps it. A new distance drops the goal time.
    public struct Goal: Codable, Sendable, Equatable {
        public var date: String?
        public var distance: RaceDistance?
        public var customDistanceM: Double?
        public var name: String?
        public var goalTimeSec: Double?
        public var clearGoalTime: Bool?

        public init(
            date: String? = nil, distance: RaceDistance? = nil, customDistanceM: Double? = nil, name: String? = nil,
            goalTimeSec: Double? = nil, clearGoalTime: Bool? = nil
        ) {
            self.date = date
            self.distance = distance
            self.customDistanceM = customDistanceM
            self.name = name
            self.goalTimeSec = goalTimeSec
            self.clearGoalTime = clearGoalTime
        }
    }

    /// The engine's name of each change.
    private enum Kind: String, Codable {
        case move, swap, shorten, skip, days, goal
        case timeOff = "time_off"
        case addTuneUp = "add_tune_up"
        case removeTuneUp = "remove_tune_up"
        case moveTuneUp = "move_tune_up"
    }

    private enum CodingKeys: String, CodingKey {
        case kind, from, to, first, second, date, minutes, distanceM, name
    }

    public init(from decoder: any Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        func text(_ key: CodingKeys) throws -> String { try c.decode(String.self, forKey: key) }
        switch try c.decode(Kind.self, forKey: .kind) {
        case .move: self = .move(from: try text(.from), to: try text(.to))
        case .swap: self = .swap(first: try text(.first), second: try text(.second))
        case .shorten: self = .shorten(date: try text(.date), minutes: try c.decode(Double.self, forKey: .minutes))
        case .skip: self = .skip(date: try text(.date))
        case .timeOff: self = .timeOff(from: try text(.from), to: try text(.to))
        case .days: self = .days(try Days(from: decoder))
        case .goal: self = .goal(try Goal(from: decoder))
        case .addTuneUp:
            self = .addTuneUp(
                date: try text(.date), distanceM: try c.decode(Double.self, forKey: .distanceM),
                name: try c.decodeIfPresent(String.self, forKey: .name))
        case .removeTuneUp: self = .removeTuneUp(date: try text(.date))
        case .moveTuneUp: self = .moveTuneUp(from: try text(.from), to: try text(.to))
        }
    }

    public func encode(to encoder: any Encoder) throws {
        var c = encoder.container(keyedBy: CodingKeys.self)
        func days(_ kind: Kind, _ from: String, _ to: String) throws {
            try c.encode(kind, forKey: .kind)
            try c.encode(from, forKey: .from)
            try c.encode(to, forKey: .to)
        }
        func day(_ kind: Kind, _ date: String) throws {
            try c.encode(kind, forKey: .kind)
            try c.encode(date, forKey: .date)
        }
        switch self {
        case .move(let from, let to): try days(.move, from, to)
        case .swap(let first, let second):
            try c.encode(Kind.swap, forKey: .kind)
            try c.encode(first, forKey: .first)
            try c.encode(second, forKey: .second)
        case .shorten(let date, let minutes):
            try day(.shorten, date)
            try c.encode(minutes, forKey: .minutes)
        case .skip(let date): try day(.skip, date)
        case .timeOff(let from, let to): try days(.timeOff, from, to)
        case .days(let change):
            try c.encode(Kind.days, forKey: .kind)
            try change.encode(to: encoder)
        case .goal(let change):
            try c.encode(Kind.goal, forKey: .kind)
            try change.encode(to: encoder)
        case .addTuneUp(let date, let distanceM, let name):
            try day(.addTuneUp, date)
            try c.encode(distanceM, forKey: .distanceM)
            try c.encodeIfPresent(name, forKey: .name)
        case .removeTuneUp(let date): try day(.removeTuneUp, date)
        case .moveTuneUp(let from, let to): try days(.moveTuneUp, from, to)
        }
    }
}

/// What a change would do, for the sheet that asks the runner to confirm it. For the app's own screens only: a refused
/// one can say that a day is held.
public struct PlanEditPreview: Codable, Sendable, Equatable {
    public enum Status: String, Codable, Sendable {
        /// The plan as asked.
        case ready
        /// As asked it would break ``PlanEditPreview/limits``, so what is offered is eased until it does not.
        case adjusted
        /// ``PlanEditPreview/message`` says why; there is nothing to confirm.
        case refused
    }

    /// The closest change that would be allowed: offer `text` as a button that previews `request`.
    public struct Alternative: Codable, Sendable, Equatable {
        public let text: String
        public let request: PlanEditRequest
    }

    public let status: Status
    /// What was asked, in one line.
    public let title: String
    public let message: String
    /// Each training limit the change, as asked, would break.
    public let limits: [String]
    public let changes: [PlanPreviewDay]
    public let weeks: [PlanPreviewWeek]
    public let notes: [String]
    public let alternative: Alternative?
    /// False when there is nothing to confirm.
    public let canApply: Bool
}

/// A change shown to the runner and not saved. Hold it until they confirm or close the sheet, and never store it.
public struct PlanEditDraft: Sendable {
    public let preview: PlanEditPreview
    fileprivate let ref: KotlinRef<EnginePlanEdit>
}

/// What confirming a change does.
public enum PlanEditSave: Sendable {
    /// Save this as a new revision, and keep the plan it replaces for one undo.
    case save(KeptPlan)
    /// The plan, the check-ins, the runs or the day changed since the preview. Say so and show a new preview; never save the old one.
    case planChanged
    /// Nothing to save, or training is stopped by now.
    case nothingToSave
}

/// What the weeks on plan need of days the saved plan cannot tell of. It shows which days were held, so it is kept as
/// the check-ins are (ADR 0011): in the app's own file next to them, never read, exported, backed up, logged or sent.
/// Always replace the value you hold with the one a call returns. A text that cannot be read starts over and breaks no
/// week.
public struct PlanDayLog: Sendable, Equatable {
    /// The one text to store; nil: nothing was kept yet.
    public let stored: String?

    public init(stored: String?) {
        self.stored = stored
    }

    /// For the calls that take no log at all: an empty text is one with nothing in it.
    var text: String { stored ?? "" }
}

/// What the app knows on `today` of the days that asked for less than the plan. It never leaves the phone.
public struct PlanPast: Sendable, Equatable {
    public let kept: KeptCheckIns
    public let log: PlanDayLog
    /// YYYY-MM-DD in the phone's zone.
    public let today: String

    public init(kept: KeptCheckIns, log: PlanDayLog, today: String) {
        self.kept = kept
        self.log = log
        self.today = today
    }
}

/// The weeks in a row in which the runner did what the plan asked.
public struct WeeksOnPlan: Codable, Sendable, Equatable {
    public enum State: String, Codable, Sendable {
        case kept
        case notKept = "not_kept"
        /// It depends on days that are not synced yet.
        case waiting
        /// The plan covered too few of its days, or it was replaced before a sync could tell.
        case notCounted = "not_counted"
    }

    public struct Week: Codable, Sendable, Equatable {
        /// A Monday.
        public let weekStart: String
        public let state: State
    }

    public let asOf: String
    /// Weeks kept in a row, up to the last week that is over.
    public let current: Int
    /// Every week kept so far; it never goes down.
    public let total: Int
    /// This week is under way and not judged.
    public let inProgress: Bool
    /// The last week that is over waits for a sync.
    public let waiting: Bool
    /// The weeks that are over with a plan in them, oldest first.
    public let weeks: [Week]
}

extension StrideEngine {
    static var planEdit: PlanEditBridge { PlanEditBridge.shared }

    /// Works out `edit` on the saved `plan` as of the request's day; nothing is saved. Nil while `kept` stops training:
    /// then offer no change at all. The preview shows both plans as the screens do. A plan or rows that cannot be read
    /// throw, and then there is no change to offer either. The request's own `checkIn` is not read.
    public func planEditPreview(
        _ edit: PlanEditRequest, plan: TrainingPlan, kept: KeptCheckIns, request: PlanAdaptRequest, units: Units
    ) throws -> PlanEditDraft? {
        let request = try Bridge.json(request)
        let edit = try Bridge.json(edit)
        let k = try Bridge.call {
            try Self.planEdit.preview(
                kept: kept.kotlin, plan: plan.ref.value, requestJson: request, editJson: edit,
                imperial: units == .imperial)
        }
        return try k.map {
            PlanEditDraft(preview: try read(PlanEditPreview.self, $0.previewJson), ref: KotlinRef($0))
        }
    }

    /// What confirming `draft` does. `saved` is the plan as it is stored at this moment (nil: none), `request` its state
    /// and rows on the day it is now, `kept` the check-ins: read all of it again, never what the preview had.
    public func planEditConfirmed(
        _ draft: PlanEditDraft, saved: TrainingPlan?, kept: KeptCheckIns, request: PlanAdaptRequest
    ) throws -> PlanEditSave {
        let request = try Bridge.json(request)
        let k = try Bridge.call {
            try Self.planEdit.confirm(
                edit: draft.ref.value, kept: kept.kotlin, plan: saved?.ref.value, requestJson: request)
        }
        if k.outcome == "plan_changed" { return .planChanged }
        guard k.outcome == "save", let plan = k.plan else { return .nothingToSave }
        return .save(KeptPlan(plan: TrainingPlan(plan), stateJson: k.stateJson))
    }

    /// The weeks on plan with `plan` saved (nil: none); nil when there is nothing to say.
    public func weeksOnPlan(_ log: PlanDayLog, plan: TrainingPlan?, request: PlanAdaptRequest) throws -> WeeksOnPlan? {
        let request = try Bridge.json(request)
        return try Bridge.call {
            try Self.planEdit.weeksOnPlanJson(log: log.stored, plan: plan?.ref.value, requestJson: request)
        }.map { try read(WeeksOnPlan.self, $0) }
    }

    /// The log with what the request's day asks under `kept`: to be called whenever today was worked out.
    public func planDayNoted(
        _ log: PlanDayLog, kept: KeptCheckIns, plan: TrainingPlan, request: PlanAdaptRequest
    ) throws -> PlanDayLog {
        let request = try Bridge.json(request)
        return PlanDayLog(
            stored: try Bridge.call {
                try Self.planEdit.dayNoted(
                    log: log.stored, kept: kept.kotlin, plan: plan.ref.value, requestJson: request)
            })
    }

    /// The log with the days before `today` that `kept` held: before a pain answer given today takes its place, which keeps
    /// only the days it hurt.
    public func planDaysHeld(_ log: PlanDayLog, kept: KeptCheckIns, today: String) throws -> PlanDayLog {
        PlanDayLog(
            stored: try Bridge.call { try Self.planEdit.heldKept(log: log.stored, kept: kept.kotlin, today: today) })
    }

    /// The log after a sync on `today`.
    public func planDaysSynced(_ log: PlanDayLog, today: String) -> PlanDayLog {
        PlanDayLog(stored: Self.planEdit.synced(log: log.stored, today: today))
    }

    /// The log once the illness answer given `today` was taken back. Note the day again right after.
    public func planDayTakenBack(_ log: PlanDayLog, today: String) -> PlanDayLog {
        PlanDayLog(stored: Self.planEdit.takenBack(log: log.stored, today: today))
    }

    /// The log with how the past days of `plan` went: before every change to the plan, a new one and deleting it.
    public func planDaysLeaving(_ log: PlanDayLog, plan: TrainingPlan, request: PlanAdaptRequest) throws -> PlanDayLog {
        let request = try Bridge.json(request)
        return PlanDayLog(
            stored: try Bridge.call {
                try Self.planEdit.planLeaving(log: log.stored, plan: plan.ref.value, requestJson: request)
            })
    }

    /// The log once `plan`, deleted before, is back on `today`: the days without it asked for nothing.
    public func planDaysRestored(_ log: PlanDayLog, plan: TrainingPlan, today: String) throws -> PlanDayLog {
        PlanDayLog(
            stored: try Bridge.call {
                try Self.planEdit.planRestored(log: log.stored, plan: plan.ref.value, today: today)
            })
    }

    /// The log without the days too old to keep: at every app start and after a sync. With `all`, for a runner who
    /// deletes their answers, without those of every week that is over. The weeks stay as they were judged.
    public func planDaysForgotten(_ log: PlanDayLog, plan: TrainingPlan?, request: PlanAdaptRequest, all: Bool = false)
        throws -> PlanDayLog
    {
        let request = try Bridge.json(request)
        return PlanDayLog(
            stored: try Bridge.call {
                try Self.planEdit.daysForgotten(
                    log: log.stored, plan: plan?.ref.value, requestJson: request, all: all)
            })
    }

    /// The error never carries the text: a refusal can say that a day is held.
    private func read<T: Decodable>(_ type: T.Type, _ json: String) throws -> T {
        do {
            return try JSONDecoder().decode(T.self, from: Data(json.utf8))
        } catch {
            throw EngineError(message: "could not read the engine's plan change")
        }
    }
}
