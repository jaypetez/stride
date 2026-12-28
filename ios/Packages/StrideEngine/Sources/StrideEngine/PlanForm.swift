import Foundation
internal import StrideEngineKt

// What the plan builder shows before a plan is made (IOS-128), from core:shared's `PlanForm`. The same steps make the
// plan that ``StrideEngine/buildFormPlan(_:context:kept:replacing:state:progress:deleted:log:)`` returns.

/// How long a form's plan is, in whole weeks that end on race day, and its first day (YYYY-MM-DD).
public struct PlanFormLength: Sendable, Equatable {
    public let weeks: Int
    public let startDate: String

    public init(weeks: Int, startDate: String) {
        self.weeks = weeks
        self.startDate = startDate
    }
}

/// The switch for longer marathon long runs (#1219): off and refused with the reason in ``detail``, or what they cost.
/// ``needs`` says who they are for.
public struct LongRunSwitch: Codable, Sendable, Equatable {
    public let available: Bool
    public let on: Bool
    public let title: String
    public let detail: String
    public let needs: String
}

/// A goal time against the runner's fitness, in the words of the race page.
public struct GoalTimeCheck: Codable, Sendable, Equatable {
    public let timeSec: Double?
    public let timeText: String?
    /// The average pace of the goal, "4:30 /km".
    public let paceText: String?
    /// "realistic", "stretch" or "unrealistic"; nil when it cannot be judged.
    public let rating: String?
    /// "Within reach".
    public let ratingText: String
    public let summary: String
    public let gapSec: Double?
    public let gapText: String?
}

/// One day of a new plan that a check-in keeps short, easy or free: "Long run, 9.4 km" before; nil for a rest day.
public struct LightDay: Codable, Sendable, Equatable {
    /// YYYY-MM-DD.
    public let date: String
    public let before: String?
    public let after: String?
}

/// What the plan of a form would be, to read before it is made. For the app's own screen only. Nothing of it is saved.
public struct PlanFormPreview: Codable, Sendable, Equatable {
    /// The plan by week, as the Season view draws it once it is made; nil when no plan can be made.
    public let season: PlanSeason?
    /// Nil when the race is no marathon, or no plan can be made.
    public let longRuns: LongRunSwitch?
    /// Nil without a goal time, and for a race that a check-in holds.
    public let goal: GoalTimeCheck?
    public let lightDays: [LightDay]
    /// What the plan says on a race a check-in holds; nil when it holds none, or says nothing.
    public let heldRace: String?
    /// Why no plan can be made, in plain words; empty when one can, or when nothing more is known than that.
    public let refusals: [String]
    /// A plan can be made.
    public let fits: Bool
}

extension StrideEngine {
    /// The length and first day of the plan a form asks for; `raceDate` is nil for a build of `weeks` weeks.
    public func planFormLength(raceDate: String?, weeks: Int, today: String) throws -> PlanFormLength {
        let k = try Bridge.call {
            try PlanFormBridge.shared.length(raceDate: raceDate, weeks: Int32(weeks), today: today)
        }
        return PlanFormLength(weeks: Int(k.weeks), startDate: k.startDate)
    }

    /// What ``buildFormPlan(_:context:kept:replacing:state:progress:deleted:log:)`` would make of the same arguments
    /// now; nil while a check-in has stopped training. `rows` are the stored rows a goal time is judged by, in the runner's
    /// `zone`; nil without a goal time.
    public func planFormPreview(
        _ request: PlanFormRequest, context: PlanBuildContext, kept: KeptCheckIns,
        replacing before: TrainingPlan? = nil, state: String? = nil, progress: PlanProgress? = nil,
        deleted: TrainingPlan? = nil, log: PlanDayLog, rows: PlanAdaptRows? = nil, zone: String,
        units: Units
    ) throws -> PlanFormPreview? {
        let requestJson = try Bridge.json(request)
        let contextJson = try Bridge.json(context)
        let rowsJson = try rows.map(Bridge.json)
        let json = try Bridge.call {
            try PlanFormBridge.shared.previewJson(
                requestJson: requestJson, contextJson: contextJson, kept: kept.kotlin, before: before?.ref.value,
                beforeState: state, progress: progress?.ref.value, deleted: deleted?.ref.value, log: log.stored,
                rowsJson: rowsJson, zone: zone, imperial: units == .imperial)
        }
        return try json.map { try JSONDecoder().decode(PlanFormPreview.self, from: Data($0.utf8)) }
    }
}
