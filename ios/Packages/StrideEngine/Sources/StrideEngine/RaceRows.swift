import Foundation
internal import StrideEngineKt

// What the runner entered for a race, read from the app's own rows (IOS-141, core:shared's `StoredRaceRows`), so that a
// stored value means the same here as on Android.

extension TrainingPlan {
    /// The day of the plan's race (YYYY-MM-DD); nil for a plan to build fitness.
    public var raceDate: String? { RaceRowsBridge.shared.raceDate(plan: ref.value) }
}

extension StrideEngine {
    /// Saving `next` gives the race on its day another distance: the target, the course and the saved splits were for the
    /// old one. `before` is the plan it replaces, else the one just deleted; `profile` is nil when the runner's own race
    /// stays out of it, as in the demo.
    public func raceDistanceChanged(
        to next: TrainingPlan, from before: TrainingPlan?, profile: RunnerProfile?
    ) throws -> Bool {
        let stored = try profile.map { String(decoding: try JSONEncoder().encode($0), as: UTF8.self) }
        return try Bridge.call {
            try RaceRowsBridge.shared.distanceChanged(
                next: next.ref.value, before: before?.ref.value, profileJson: stored
            ).boolValue
        }
    }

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
