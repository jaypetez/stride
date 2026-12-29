import Foundation
import GRDB
import StrideEngine

/// A deleted plan kept for one undo until another plan is saved (Android `PlanRepository.deleteForUndo`): the plan, the
/// revision before it and its sessions' progress, each under a slot of its own in `saved_plan`. Nothing else reads them:
/// the app is without a plan. Deleting the check-in answers rewords the copies too (`rewordPlans`), and "Delete all
/// data" takes them with the table.
extension StrideStore {
    /// A deleted plan's progress rows, as its `deletedProgress` slot keeps them.
    private struct KeptProgress: Codable {
        let entries: [PlanProgressRecord]
        let overrides: [PlanProgressOverrideRecord]
    }

    /// The plan ``deletePlanForUndo()`` deleted, until another one is saved.
    func deletedPlan() throws -> SavedPlanRecord? {
        try read { db in
            guard try SavedPlanRecord.fetchOne(db, key: SavedPlanRecord.Slot.current) == nil else { return nil }
            return try SavedPlanRecord.fetchOne(db, key: SavedPlanRecord.Slot.deleted)
        }
    }

    /// The progress kept with ``deletedPlan()``.
    func deletedProgress() throws -> ProgressRows {
        let kept = try read { db in try SavedPlanRecord.fetchOne(db, key: SavedPlanRecord.Slot.deletedProgress) }
            .map { try JSONDecoder().decode(KeptProgress.self, from: Data($0.planJson.utf8)) }
        return ProgressRows(
            entries: (kept?.entries ?? []).map(ProgressRow.init),
            overrides: (kept?.overrides ?? []).map(ProgressOverrideRow.init))
    }

    /// Deletes the plan but keeps it for ``restoreDeletedPlan()``. False without a plan.
    @discardableResult
    func deletePlanForUndo() throws -> Bool {
        try write { db in
            guard let current = try SavedPlanRecord.fetchOne(db, key: SavedPlanRecord.Slot.current) else {
                return false
            }
            let previous = try SavedPlanRecord.fetchOne(db, key: SavedPlanRecord.Slot.previous)
            let mine = Column("plan_id") == current.planId
            let progress = KeptProgress(
                entries: try PlanProgressRecord.filter(mine).fetchAll(db),
                overrides: try PlanProgressOverrideRecord.filter(mine).fetchAll(db))
            _ = try SavedPlanRecord.deleteAll(db)
            _ = try PlanProgressRecord.deleteAll(db)
            _ = try PlanProgressOverrideRecord.deleteAll(db)
            try Self.keep(current, as: .deleted, db)
            if let previous { try Self.keep(previous, as: .deletedPrevious, db) }
            let json = try String(bytes: JSONEncoder().encode(progress), encoding: .utf8) ?? ""
            try SavedPlanRecord(slot: .deletedProgress, planId: current.planId, planJson: json).insert(db)
            return true
        }
    }

    /// Brings back the plan ``deletePlanForUndo()`` deleted; false without one or when a plan was saved since. `json`
    /// and `state` are what the engine left of it (nil: as it was).
    @discardableResult
    func restoreDeletedPlan(json: String? = nil, state: String? = nil) throws -> Bool {
        try write { db in
            guard try SavedPlanRecord.fetchOne(db, key: SavedPlanRecord.Slot.current) == nil,
                var deleted = try SavedPlanRecord.fetchOne(db, key: SavedPlanRecord.Slot.deleted)
            else { return false }
            deleted.planJson = json ?? deleted.planJson
            deleted.stateJson = state ?? deleted.stateJson
            let previous = try SavedPlanRecord.fetchOne(db, key: SavedPlanRecord.Slot.deletedPrevious)
            let kept = try SavedPlanRecord.fetchOne(db, key: SavedPlanRecord.Slot.deletedProgress)
            let progress = try kept.map { try JSONDecoder().decode(KeptProgress.self, from: Data($0.planJson.utf8)) }
            _ = try SavedPlanRecord.deleteAll(db)
            try Self.keep(deleted, as: .current, db)
            if let previous { try Self.keep(previous, as: .previous, db) }
            for row in progress?.entries ?? [] { try row.save(db) }
            for row in progress?.overrides ?? [] { try row.save(db) }
            return true
        }
    }

    /// Another plan was saved: the deleted one is gone.
    static func forgetDeletedPlan(_ db: Database) throws {
        for slot in [SavedPlanRecord.Slot.deleted, .deletedPrevious, .deletedProgress] {
            try SavedPlanRecord.deleteOne(db, key: slot)
        }
    }

    private static func keep(_ record: SavedPlanRecord, as slot: SavedPlanRecord.Slot, _ db: Database) throws {
        var copy = record
        copy.slot = slot
        try copy.insert(db)
    }
}
