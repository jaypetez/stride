import Foundation
import GRDB
import StrideEngine

extension StrideStore {
    /// `next` gives the race on its day another distance than the plan it replaces, the one just deleted or the
    /// runner's own race had: the target, the course and the splits made ready were for the old one (Android
    /// `forgetRaceDistance`). The start time, the forecast and the pacing choices belong to the day and stay.
    static func forgetRaceDistance(
        _ db: Database, next: SavedPlanRecord, replacing: SavedPlanRecord?, profile: RunnerProfile?,
        engine: StrideEngine = .shared
    ) throws {
        // A plan that cannot be read has no race to compare.
        guard let plan = try? TrainingPlan(json: next.planJson), let raceDate = plan.raceDate,
            var row = try RacePlanRecord.fetchOne(db, key: raceDate)
        else { return }
        let old = try replacing ?? SavedPlanRecord.fetchOne(db, key: SavedPlanRecord.Slot.deleted)
        let before = old.flatMap { try? TrainingPlan(json: $0.planJson) }
        guard try engine.raceDistanceChanged(to: plan, from: before, profile: profile) else { return }
        row.targetSec = nil
        row.courseName = nil
        row.course = nil
        row.splitsReady = false
        try row.update(db)
    }
}
