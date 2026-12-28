import GRDB
import StrideEngine

extension StrideStore {
    /// Hands the saved plan and the revision an undo brings back to `change`, stores those whose words it changed (a
    /// plan eased for pain says so until the answer ends) and returns what to keep. `save` keeps it: when that throws,
    /// the plans stay as they were. A copy that does not read is not shown anywhere, so it is left out.
    func rewordPlans(
        _ change: ([KeptPlan]) throws -> CheckInChange, saving save: (KeptCheckIns) throws -> Void
    ) throws -> KeptCheckIns {
        try write { db in
            let copies = try SavedPlanRecord.fetchAll(db).compactMap { record in
                (try? TrainingPlan(json: record.planJson)).map {
                    (record: record, plan: KeptPlan(plan: $0, stateJson: record.stateJson))
                }
            }
            let changed = try change(copies.map(\.plan))
            for (copy, next) in zip(copies, changed.plans)
            where next.plan.json != copy.plan.plan.json || next.stateJson != copy.plan.stateJson {
                var record = copy.record
                record.planJson = next.plan.json
                record.stateJson = next.stateJson
                try record.update(db)
            }
            try save(changed.kept)
            return changed.kept
        }
    }

    /// Saves `json` as a new revision of `record`, which is kept for one undo; false, with nothing written, when the
    /// saved plan is no longer `record`.
    func savePlan(
        id: String, json: String, state: String?, replacing record: SavedPlanRecord
    ) throws -> Bool {
        try write { db in
            guard try SavedPlanRecord.fetchOne(db, key: SavedPlanRecord.Slot.current) == record else { return false }
            try Self.replacePlan(
                db, with: SavedPlanRecord(slot: .current, planId: id, planJson: json, stateJson: state),
                keepingPrevious: true)
            return true
        }
    }
}
