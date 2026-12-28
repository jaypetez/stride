import Foundation
internal import StrideEngineKt

// What the runner entered for a race, read from the app's own rows (IOS-141, core:shared's `StoredRaceRows`), so that a
// stored value means the same here as on Android.

extension TrainingPlan {
    /// The day of the plan's race (YYYY-MM-DD); nil for a plan to build fitness.
    public var raceDate: String? { RaceRowsBridge.shared.raceDate(plan: ref.value) }
}

extension StrideEngine {
    /// What is stored about the race itself, for ``DayRequest/racePlan``; nil when nothing is. `rows` encode to
    /// `StoredRaceRows`' names: `racePlan`, `raceChecklist`, `fuelProducts`, `fuelLog` and `fuelSettings`.
    public func racePlanInputs(_ rows: some Encodable) throws -> RacePlanInputs? {
        let json = try Bridge.json(rows)
        let plan = try Bridge.call { try RaceRowsBridge.shared.planJson(rowsJson: json) }
        return try plan.map { try JSONDecoder().decode(RacePlanInputs.self, from: Data($0.utf8)) }
    }

    /// The rest of the same rows. `hasHealthFlags`: the runner answered yes to a health-screening question.
    public func raceEntries(_ rows: some Encodable, hasHealthFlags: Bool) throws -> RaceEntries {
        let json = try Bridge.json(rows)
        let entries = try Bridge.call {
            try RaceRowsBridge.shared.entriesJson(rowsJson: json, hasHealthFlags: hasHealthFlags)
        }
        return try JSONDecoder().decode(RaceEntries.self, from: Data(entries.utf8))
    }
}
