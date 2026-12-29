import Foundation
internal import StrideEngineKt

/// The race You counts down to (IOS-134; core:shared's `RaceCountdowns`, as on Android): the saved plan's until it is
/// over, then the profile's. While a kept check-in stops training, or a hold for illness or pain covers race day, there
/// are no days to go, no goal time and no plan week; it never says why.
public struct GoalRace: Sendable, Equatable {
    /// The race day (YYYY-MM-DD).
    public let raceDate: String
    /// Whole days left, 0 on race day; nil while a check-in rules the race out.
    public let daysToGo: Int?
    /// The race's own name, when it has one.
    public let name: String?
    /// "5k", "10k", "half", "marathon" or "custom".
    public let distance: String
    /// A custom race's distance, "15.0 km"; nil for the standard ones.
    public let customDistanceText: String?
    /// "1:45:00".
    public let goalTimeText: String?
    /// The plan week holding today, 1-based, of ``weekCount``.
    public let weekNumber: Int?
    public let weekCount: Int?
    /// The race is the saved plan's, not the profile's.
    public let fromPlan: Bool

    public init(
        raceDate: String, daysToGo: Int?, name: String? = nil, distance: String, customDistanceText: String? = nil,
        goalTimeText: String? = nil, weekNumber: Int? = nil, weekCount: Int? = nil, fromPlan: Bool = false
    ) {
        self.raceDate = raceDate
        self.daysToGo = daysToGo
        self.name = name
        self.distance = distance
        self.customDistanceText = customDistanceText
        self.goalTimeText = goalTimeText
        self.weekNumber = weekNumber
        self.weekCount = weekCount
        self.fromPlan = fromPlan
    }
}

extension StrideEngine {
    /// The goal race on `today` (YYYY-MM-DD), or nil without one. `profile` is nil when the runner's own race stays out
    /// of it, as in the demo; `kept` is what is kept of the check-ins.
    public func goalRace(
        plan: TrainingPlan?, profile: RunnerProfile?, kept: KeptCheckIns, today: String, units: Units
    ) throws -> GoalRace? {
        let stored = try profile.map { String(decoding: try JSONEncoder().encode($0), as: UTF8.self) }
        let race = try Bridge.call {
            try GoalRaceBridge.shared.goalRace(
                plan: plan?.ref.value, profileJson: stored, kept: kept.kotlin, today: today,
                imperial: units == .imperial)
        }
        return race.map {
            GoalRace(
                raceDate: $0.raceDate, daysToGo: $0.daysToGo.int, name: $0.name, distance: $0.distance,
                customDistanceText: $0.customDistanceText, goalTimeText: $0.goalTimeText,
                weekNumber: $0.weekNumber.int, weekCount: $0.weekCount.int, fromPlan: $0.fromPlan)
        }
    }
}
